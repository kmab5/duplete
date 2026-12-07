package com.kmab.duplete

import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class AudioFile(
    val id: String,
    val tagTitle: String?,
    val filename: String,
    val folder: String,
    val artist: String?,
    val tags: Map<String, String> = emptyMap(),
    val size: Long? = null,
    val modified: Long? = null,
    val identity: String = id,
    val source: String = "Device audio",
    val digest: String? = null,
) {
    internal val name = identifySong(tagTitle, filename, artist, tags.containsKey("Title"))
    val title = name.title
}

sealed interface LibraryState {
    data object Ready : LibraryState
    data class Scanning(val found: Int, val previous: Results?, val phase: String = "Discovering files", val total: Int? = null) : LibraryState
    data class Results(val files: List<AudioFile>, val unavailable: List<String>, val notice: String? = null, val completedAt: Long? = null) : LibraryState
    data object Cancelled : LibraryState
    data class Failed(val message: String) : LibraryState
}

class AudioLibrary(application: Application) : AndroidViewModel(application) {
    private val resolver = application.contentResolver
    private val preferences = application.getSharedPreferences("scan_sources", 0)
    private val options = application.getSharedPreferences("library_settings", 0)
    private val mutableSettings = MutableStateFlow(LibrarySettings.read(options))
    val settings = mutableSettings.asStateFlow()

    fun configure(next: LibrarySettings, device: Boolean) {
        val old = settings.value
        next.save(options)
        mutableSettings.value = next
        if (old.deviceAudio != next.deviceAudio || old.nestedFolders != next.nestedFolders) sourcesChanged(device)
    }

    private fun sourcesChanged(device: Boolean) {
        job?.cancel()
        job = null
        accessJob?.cancel()
        scope = null
        options.edit().putString("scopeRevision", UUID.randomUUID().toString()).apply()
        mutableState.value = LibraryState.Ready
        refreshAccess()
        if (settings.value.autoScan && (device && settings.value.deviceAudio || sources.value.isNotEmpty())) scan()
    }
    private fun savedSources() = preferences.all.mapNotNull { (key, value) ->
        (value as? String)?.let { ScanSource(Uri.parse(key), it) }
    }.sortedBy { it.label.lowercase() }

    private val mutableSources = MutableStateFlow(savedSources())
    val sources = mutableSources.asStateFlow()
    private val mutableState = MutableStateFlow<LibraryState>(LibraryState.Ready)
    val state = mutableState.asStateFlow()
    private val decisions = application.getSharedPreferences("song_groups", 0)
    private val mutableOverrides = MutableStateFlow(decisions.all.mapNotNull { (id, token) ->
        (token as? String)?.let { id to it }
    }.toMap())
    val overrides = mutableOverrides.asStateFlow()
    private val cleanupBackend = AndroidCleanup(application)
    internal val cleanup = CleanupController(cleanupBackend, viewModelScope,
        CleanupJournal(File(application.noBackupFilesDir, "cleanup.journal")),
        { record -> cleanupBackend.verifyTrash(record.item, requireNotNull(record.mediaUri), record.generation) },
        ::reconcileCleanup)

    internal val player = ReviewPlayer(application)

    override fun onCleared() {
        player.close()
    }

    private val draftStore = SelectionStore(File(application.noBackupFilesDir, "cleanup.selection"))
    private val draftWrites = kotlinx.coroutines.channels.Channel<SelectionDraft>(kotlinx.coroutines.channels.Channel.CONFLATED)
    internal val selection = ReviewSelection(viewModelScope) { draftWrites.trySend(it) }
    private var draftLoaded = false

    init {
        viewModelScope.launch {
            for (draft in draftWrites) {
                selection.saveFailed = withContext(Dispatchers.IO) {
                    try { draftStore.write(draft); false } catch (_: IOException) { true }
                }
            }
        }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val groups = combine(state.map {
        when (it) {
            is LibraryState.Results -> it.files
            is LibraryState.Scanning -> it.previous?.files
            else -> null
        }
    }.distinctUntilChanged(), overrides) { files, rules -> files to rules }.mapLatest { (files, rules) ->
        if (files == null) {
            selection.hideGroups()
            return@mapLatest emptyList()
        }
        val current = withContext(Dispatchers.Default) { matchSongs(files, rules) }
        if (!draftLoaded) {
            selection.restoreDraft(withContext(Dispatchers.IO) { draftStore.read(files) })
            draftLoaded = true
        }
        selection.updateGroups(current)
        current
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun group(selected: Set<String>, removed: Set<String>) {
        if (selected.size < 2) return
        val token = UUID.randomUUID().toString()
        updateRules(selected.associateWith { token } + removed.associateWith { UUID.randomUUID().toString() })
    }

    fun separate(id: String) = updateRules(mapOf(id to UUID.randomUUID().toString()))
    fun resetGrouping(id: String) = updateRules(mapOf(id to null))

    private fun updateRules(updates: Map<String, String?>) {
        val rules = mutableOverrides.value.toMutableMap()
        val editor = decisions.edit()
        updates.forEach { (id, token) ->
            if (token == null) {
                rules.remove(id)
                editor.remove(id)
            } else {
                rules[id] = token
                editor.putString(id, token)
            }
        }
        editor.apply()
        mutableOverrides.value = rules
    }
    private val snapshot = LibrarySnapshot(File(application.noBackupFilesDir, "library.snapshot"))
    private var scope: SnapshotScope? = null
    private var job: Job? = null
    private var accessJob: Job? = null

    private suspend fun scanScope(): SnapshotScope {
        val revision = options.getString("scopeRevision", "").orEmpty()
        val config = settings.value
        val selected = sources.value
        return withContext(Dispatchers.IO) {
            val device = getApplication<Application>().checkSelfPermission(audioPermission) == PackageManager.PERMISSION_GRANTED
            val grants = resolver.persistedUriPermissions.filter { it.isReadPermission }.map { it.uri }.toSet()
            SnapshotScope(revision, device && config.deviceAudio, config.nestedFolders,
                selected.associate { it.uri.toString() to (it.uri in grants) })
        }
    }

    fun refreshAccess() {
        accessJob?.cancel()
        accessJob = viewModelScope.launch {
            val actual = try {
                scanScope()
            } catch (_: SecurityException) {
                job?.cancel()
                job = null
                scope = null
                mutableState.value = LibraryState.Failed("Android couldn’t verify access to the library. Try again.")
                return@launch
            }
            if (scope == actual) return@launch
            if (mutableState.value is LibraryState.Scanning) {
                job?.cancel()
                job = null
            }
            scope = null
            mutableState.value = LibraryState.Ready
            val restored = withContext(Dispatchers.IO) {
                val context = currentCoroutineContext()
                snapshot.read(actual) { context.ensureActive() }
            }
            scope = actual
            mutableState.value = restored ?: LibraryState.Ready
        }
    }

    fun add(uris: List<Uri>, device: Boolean) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val rejected = mutableListOf<String>()
            for (uri in uris.distinct()) {
                val label = withContext(Dispatchers.IO) {
                    try {
                        try {
                            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                        } catch (_: SecurityException) {
                            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                    } catch (_: SecurityException) {
                        return@withContext null
                    }
                    val tree = DocumentsContract.isTreeUri(uri)
                    val id = if (tree) DocumentsContract.getTreeDocumentId(uri) else uri.lastPathSegment.orEmpty()
                    val root = if (tree) DocumentsContract.buildDocumentUriUsingTree(uri, id) else uri
                    val fallback = id.substringAfterLast(':').substringAfterLast('/').ifBlank { "Selected location" }
                    try {
                        resolver.query(root, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                            if (it.moveToFirst()) it.getString(0) else null
                        } ?: fallback
                    } catch (_: RuntimeException) { fallback }
                }
                if (label == null) rejected += uri.lastPathSegment.orEmpty()
                else preferences.edit().putString(uri.toString(), label).apply()
            }
            val updated = savedSources()
            if (updated != mutableSources.value) {
                mutableSources.value = updated
                sourcesChanged(device)
            } else if (uris.size > rejected.size) {
                // Re-selecting the same URI can renew a revoked grant.
                if (settings.value.autoScan) scan() else refreshAccess()
            }
            if (rejected.isNotEmpty()) {
                accessJob?.join()
                job?.join()
                val message = "Android could not retain access to " + rejected.joinToString() + ". Choose the source again."
                val previous = state.value as? LibraryState.Results
                if (previous != null) mutableState.value = previous.copy(notice = message)
                else if (state.value !is LibraryState.Scanning) mutableState.value = LibraryState.Failed(message)
            }
        }
    }

    fun remove(source: ScanSource, device: Boolean) {
        try {
            resolver.persistedUriPermissions.firstOrNull { it.uri == source.uri }?.let { grant ->
                val flags = (if (grant.isReadPermission) Intent.FLAG_GRANT_READ_URI_PERMISSION else 0) or
                    (if (grant.isWritePermission) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
                resolver.releasePersistableUriPermission(source.uri, flags)
            }
        } catch (_: SecurityException) { /* The grant may have already been revoked. */ }
        preferences.edit().remove(source.uri.toString()).apply()
        mutableSources.value = savedSources()
        sourcesChanged(device)
    }

    fun cancel() {
        val scanning = state.value as? LibraryState.Scanning ?: return
        job?.cancel()
        job = null
        mutableState.value = scanning.previous ?: LibraryState.Cancelled
    }

    private suspend fun reconcileCleanup(outcomes: List<CleanupOutcome>) {
        if (outcomes.all { it.status == CleanupStatus.Cancelled }) return
        job?.cancel()
        job = null
        refreshAccess()
        do {
            val check = accessJob
            check?.join()
        } while (check !== accessJob)
        val previous = when (val current = state.value) {
            is LibraryState.Results -> current
            is LibraryState.Scanning -> current.previous
            else -> null
        }
        val actual = scope
        if (previous != null && actual != null) {
            val retained = previous.copy(files = survivingFiles(previous.files, outcomes))
            // Invalidate the pre-cleanup snapshot even if the replacement cannot be saved.
            val revision = UUID.randomUUID().toString()
            withContext(Dispatchers.IO) { options.edit().putString("scopeRevision", revision).commit() }
            val revised = actual.copy(revision = revision)
            scope = revised
            mutableState.value = retained
            try { withContext(Dispatchers.IO) { snapshot.write(revised, retained) } }
            catch (_: IOException) { /* The following scan retries snapshot persistence. */ }
        }
        scan(acceptPartial = true)
    }

    fun scan(acceptPartial: Boolean = false) {
        if (job?.isActive == true) return
        refreshAccess()
        job = viewModelScope.launch {
            // A lifecycle resume can replace the permission check while a scan is waiting.
            do {
                val checking = accessJob
                checking?.join()
            } while (checking !== accessJob)
            val activeScope = scope ?: return@launch
            val selected = sources.value
            val previous = state.value as? LibraryState.Results
            mutableState.value = LibraryState.Scanning(0, previous)
            try {
                val scanner = LibraryScanner(getApplication(), activeScope.nested, previous?.files.orEmpty()) { found, phase, total ->
                    withContext(Dispatchers.Main.immediate) { mutableState.value = LibraryState.Scanning(found, previous, phase, total) }
                }
                val scanned = withContext(Dispatchers.IO) { scanner.read(activeScope.device, selected) }.copy(completedAt = System.currentTimeMillis())
                if (scanScope() != activeScope) {
                    refreshAccess()
                    return@launch
                }
                if (!acceptPartial && previous != null && scanned.unavailable.isNotEmpty() && previous.files.isNotEmpty() &&
                    (previous.unavailable.isEmpty() || scanned.files.size < previous.files.size)) {
                    mutableState.value = previous.copy(notice =
                        "Showing your previous scan. Couldn’t read " + scanned.unavailable.joinToString() + ".")
                    return@launch
                }
                val result = withContext(Dispatchers.IO) {
                    val context = currentCoroutineContext()
                    try {
                        snapshot.write(activeScope, scanned) { context.ensureActive() }
                        scanned
                    } catch (_: IOException) {
                        scanned.copy(notice = "Scan complete. Android couldn’t save this library for the next launch.")
                    }
                }
                mutableState.value = result
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                val message = "Android couldn’t finish reading the audio library. Try scanning again."
                mutableState.value = previous?.copy(notice = message) ?: LibraryState.Failed(message)
            }
        }
    }
}
