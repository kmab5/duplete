package com.kmab.duplete

import android.app.Application
import android.content.Intent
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
    internal val name = identifySong(tagTitle, filename, artist)
    val title = name.title
}

sealed interface LibraryState {
    data object Ready : LibraryState
    data class Scanning(val found: Int, val previous: Results?, val phase: String = "Discovering files") : LibraryState
    data class Results(val files: List<AudioFile>, val unavailable: List<String>) : LibraryState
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
        forgetResults()
        if (settings.value.autoScan && (device && settings.value.deviceAudio || sources.value.isNotEmpty())) scan(device)
    }
    private fun savedSources() = preferences.all.mapNotNull { (key, value) ->
        (value as? String)?.let { ScanSource(Uri.parse(key), it) }
    }.sortedBy { it.label.lowercase() }

    private val mutableSources = MutableStateFlow(savedSources())
    val sources = mutableSources.asStateFlow()
    private val mutableState = MutableStateFlow<LibraryState>(LibraryState.Ready)
    val state = mutableState.asStateFlow()
    private var job: Job? = null

    fun add(uris: List<Uri>, device: Boolean) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val rejected = mutableListOf<String>()
            for (uri in uris.distinct()) {
                val label = withContext(Dispatchers.IO) {
                    try {
                        resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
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
            mutableSources.value = savedSources()
            sourcesChanged(device)
            if (rejected.isNotEmpty()) {
                forgetResults()
                mutableState.value = LibraryState.Failed("Android could not retain access to " + rejected.joinToString() + ". Choose the source again.")
            }
        }
    }

    fun remove(source: ScanSource, device: Boolean) {
        try {
            resolver.releasePersistableUriPermission(source.uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) { /* The grant may have already been revoked. */ }
        preferences.edit().remove(source.uri.toString()).apply()
        mutableSources.value = savedSources()
        sourcesChanged(device)
    }

    fun forgetResults() {
        job?.cancel()
        job = null
        mutableState.value = LibraryState.Ready
    }

    fun cancel() {
        val previous = (state.value as? LibraryState.Scanning)?.previous
        forgetResults()
        mutableState.value = previous ?: LibraryState.Cancelled
    }

    fun scan(device: Boolean) {
        if (job?.isActive == true) return
        val selected = sources.value
        val config = settings.value
        val previous = state.value as? LibraryState.Results
        mutableState.value = LibraryState.Scanning(0, previous)
        job = viewModelScope.launch {
            try {
                val scanner = LibraryScanner(getApplication(), config.nestedFolders, previous?.files.orEmpty()) { found, phase ->
                    withContext(Dispatchers.Main.immediate) { mutableState.value = LibraryState.Scanning(found, previous, phase) }
                }
                mutableState.value = withContext(Dispatchers.IO) { scanner.read(device && config.deviceAudio, selected) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                mutableState.value = LibraryState.Failed("Android couldn’t finish reading the audio library. Try scanning again.")
            }
        }
    }
}
