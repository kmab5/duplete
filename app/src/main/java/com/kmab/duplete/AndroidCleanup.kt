package com.kmab.duplete

import android.app.PendingIntent
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.Process
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.MediaStore
import android.provider.OpenableColumns
import java.io.FileNotFoundException
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal data class TrashBatch(
    val request: PendingIntent?,
    val items: List<CleanupItem>,
    val outcomes: List<CleanupOutcome>,
    val mediaUris: Map<String, String> = emptyMap(),
    val generations: Map<String, Long> = emptyMap(),
)

internal interface CleanupBackend {
    suspend fun preview(items: List<CleanupItem>): List<CleanupCheck>
    suspend fun prepareTrash(items: List<CleanupItem>): TrashBatch
    suspend fun finishTrash(batch: TrashBatch, approved: Boolean): List<CleanupOutcome>
    suspend fun deleteConfirmed(items: List<CleanupItem>): List<CleanupOutcome>
}

internal class AndroidCleanup(private val context: Context) : CleanupBackend {
    private val resolver = context.contentResolver

    private data class MediaRow(
        val uri: Uri,
        val generation: Long?,
        val trashed: Boolean,
        val stamp: CheckedFile,
    )

    private data class LiveFile(
        val physicalId: String,
        val route: CleanupRoute,
        val detail: String,
        val media: MediaRow? = null,
    )

    private data class Inspected(val item: CleanupItem, val live: LiveFile?, val detail: String) {
        val route get() = live?.route ?: CleanupRoute.Skip
    }

    override suspend fun preview(items: List<CleanupItem>): List<CleanupCheck> = withContext(Dispatchers.IO) {
        val pinned = mutableMapOf<String, AudioFile>()
        suspend fun pin(file: AudioFile): AudioFile {
            if (file.modified != null || file.digest != null) return file
            pinned[file.id]?.let { return it }
            val hash = resolver.openInputStream(Uri.parse(file.id))?.use { it.checkedDigest(file.size) }
                ?: throw IOException("Cannot fingerprint this document.")
            return file.copy(digest = hash).also { pinned[file.id] = it }
        }
        inspect(items).map { checked ->
            if (checked.route == CleanupRoute.Skip) CleanupCheck(checked.item, checked.route, checked.detail)
            else try {
                val item = CleanupItem(pin(checked.item.file), checked.item.keepers.map { pin(it) })
                CleanupCheck(item, checked.route, checked.detail)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { CleanupCheck(checked.item, CleanupRoute.Skip, "This provider could not verify the reviewed content.") }
        }
    }

    override suspend fun prepareTrash(items: List<CleanupItem>): TrashBatch = withContext(Dispatchers.IO) {
        if (items.size > MAX_BATCH) return@withContext TrashBatch(null, emptyList(),
            items.map { CleanupOutcome(it, CleanupStatus.Skipped, "Android accepts up to 2,000 files per request.") })
        val reviewed = inspect(items)
        val outcomes = reviewed.filter { it.route != CleanupRoute.Trash }.map {
            CleanupOutcome(it.item, CleanupStatus.Skipped, if (it.route == CleanupRoute.Permanent)
                "This file requires separate permanent deletion approval." else it.detail)
        }
        val trash = reviewed.filter { it.route == CleanupRoute.Trash }
        if (trash.isEmpty()) return@withContext TrashBatch(null, emptyList(), outcomes)
        val media = trash.associate { it.item.file.identity to checkNotNull(it.live?.media) }
        val request = try {
            MediaStore.createTrashRequest(resolver, media.values.map { it.uri }, true)
        } catch (error: RuntimeException) {
            return@withContext TrashBatch(null, emptyList(), outcomes + trash.map {
                CleanupOutcome(it.item, CleanupStatus.Failed, "Android could not create a trash request. Check media access.")
            })
        }
        TrashBatch(request, trash.map { it.item }, outcomes, media.mapValues { it.value.uri.toString() },
            media.mapNotNull { (id, row) -> row.generation?.let { id to it } }.toMap())
    }

    override suspend fun finishTrash(batch: TrashBatch, approved: Boolean): List<CleanupOutcome> =
        batch.outcomes + batch.items.map { item ->
            if (!approved) CleanupOutcome(item, CleanupStatus.Cancelled, "System trash request cancelled.")
            else verifyTrash(item, batch.mediaUris.getValue(item.file.identity), batch.generations[item.file.identity])
        }

    /** Read-only, including after a lost activity result. Missing or hidden rows do not prove success. */
    suspend fun verifyTrash(item: CleanupItem, mediaUri: String, generation: Long? = null): CleanupOutcome =
        withContext(Dispatchers.IO) {
            val row = try { readMedia(Uri.parse(mediaUri)) } catch (_: Exception) { null }
            val original = item.file
            val sameName = row?.stamp?.filename?.let { name ->
                name == original.filename || name.replaceFirst(TRASHED_PREFIX, "") == original.filename
            } == true
            when {
                row == null || (generation != null && generation != row.generation) || !sameName ||
                    (original.size != null && original.size != row.stamp.size) ->
                    CleanupOutcome(item, CleanupStatus.Unverified, "Could not verify this item in Android trash.")
                row.trashed -> CleanupOutcome(item, CleanupStatus.Completed, "Verified in Android trash.")
                else -> CleanupOutcome(item, CleanupStatus.Failed, "Android still lists this file outside trash.")
            }
        }

    override suspend fun deleteConfirmed(items: List<CleanupItem>): List<CleanupOutcome> = withContext(Dispatchers.IO) {
        // Recheck each item and its surviving keeper immediately before the destructive call.
        val reviewed = inspect(items)
        val marked = markedIds(items) + reviewed.mapNotNull { it.live?.physicalId }
        reviewed.map { candidate ->
            currentCoroutineContext().ensureActive()
            val item = candidate.item
            val inspected = if (candidate.route == CleanupRoute.Permanent) inspectOne(item, marked) else candidate
            if (inspected.route != CleanupRoute.Permanent) {
                val why = if (inspected.route == CleanupRoute.Trash) "Android trash is available. Review the trash request." else inspected.detail
                CleanupOutcome(item, CleanupStatus.Skipped, why)
            } else deleteDocument(item)
        }
    }

    private fun deleteDocument(item: CleanupItem): CleanupOutcome {
        val uri = Uri.parse(item.file.id)
        val removed = try {
            DocumentsContract.deleteDocument(resolver, uri)
        } catch (_: FileNotFoundException) {
            return CleanupOutcome(item, CleanupStatus.Skipped, "Document is no longer available.")
        } catch (_: SecurityException) {
            return CleanupOutcome(item, CleanupStatus.Skipped, "Write access is no longer available.")
        } catch (_: Exception) {
            return CleanupOutcome(item, CleanupStatus.Unverified, "The provider stopped responding during deletion.")
        }
        if (!removed) return CleanupOutcome(item, CleanupStatus.Failed, "The provider declined deletion.")
        val remains = try {
            val cursor = resolver.query(uri, arrayOf(Document.COLUMN_DOCUMENT_ID), null as Bundle?, null)
            cursor?.use { it.moveToFirst() }
        } catch (_: FileNotFoundException) { false }
        catch (_: Exception) { null }
        return when (remains) {
            false -> CleanupOutcome(item, CleanupStatus.Completed, "Verified that the document was deleted.")
            true -> CleanupOutcome(item, CleanupStatus.Failed, "The provider still lists the document.")
            null -> CleanupOutcome(item, CleanupStatus.Unverified, "Provider reported deletion. Its result could not be independently verified.")
        }
    }

    private fun markedIds(items: List<CleanupItem>) = buildSet {
        items.forEach { add(it.file.id); add(it.file.identity) }
    }

    private suspend fun inspect(items: List<CleanupItem>): List<Inspected> {
        val marked = markedIds(items)
        val keepers = mutableMapOf<AudioFile, LiveFile?>()
        val targets = items.map { item -> inspectTarget(item) }
        val physicalTargets = marked + targets.mapNotNull { it.live?.physicalId }
        val checked = targets.map { checkKeeper(it, physicalTargets, keepers) }
        val duplicateTargets = targets.mapNotNull { it.live?.physicalId }.groupingBy { it }.eachCount()
        return checked.map {
            if ((duplicateTargets[it.live?.physicalId] ?: 0) > 1)
                Inspected(it.item, null, "Multiple selected entries refer to the same file. Rescan first.") else it
        }
    }

    private suspend fun inspectOne(item: CleanupItem, marked: Set<String>) =
        checkKeeper(inspectTarget(item), marked, mutableMapOf())

    private suspend fun checkKeeper(target: Inspected, marked: Set<String>, keepers: MutableMap<AudioFile, LiveFile?>): Inspected {
        if (target.route == CleanupRoute.Skip) return target
        val item = target.item
        val hasKeeper = item.hasLiveKeeper(marked) { keeper ->
            if (keeper !in keepers) {
                keepers[keeper] = try { readFile(keeper) } catch (e: CancellationException) { throw e }
                catch (_: Exception) { null }
            }
            val physical = keepers[keeper]?.physicalId
            physical != null && physical != target.live?.physicalId && physical !in marked
        }
        return if (hasKeeper) target else Inspected(item, null, "A reviewed keeper could not be verified. Review the group again.")
    }

    private suspend fun inspectTarget(item: CleanupItem): Inspected {
        currentCoroutineContext().ensureActive()
        return try {
            val target = readFile(item.file)
            Inspected(item, target, target.detail)
        } catch (e: CancellationException) { throw e }
        catch (_: SecurityException) { Inspected(item, null, "Read access is missing. Restore access and rescan.") }
        catch (e: Unavailable) { Inspected(item, null, e.message.orEmpty()) }
        catch (_: FileNotFoundException) { Inspected(item, null, "The original file is no longer available.") }
        catch (_: Exception) { Inspected(item, null, "The provider could not verify this file.") }
    }

    private suspend fun readFile(file: AudioFile): LiveFile {
        currentCoroutineContext().ensureActive()
        val uri = Uri.parse(file.id)
        if (uri.scheme != "content") throw Unavailable("Unsupported file location.")
        val indexed = uri.authority == MediaStore.AUTHORITY
        val document = !indexed && DocumentsContract.isDocumentUri(context, uri)
        val mediaUri = when {
            indexed -> uri
            document -> equivalentMedia(uri)
            else -> null
        }
        val media = mediaUri?.let {
            readMedia(it) ?: if (document && (it.pathSegments.getOrNull(1) == "file" && isNonMediaRow(it, file) ||
                    // Without audio access Android hides the indexed row. The folder grant still covers the document.
                    context.checkSelfPermission(audioPermission) != PackageManager.PERMISSION_GRANTED)) null
            else throw Unavailable("Android no longer lists this file. Scan again, then retry.")
        }
        if (media?.trashed == true) throw Unavailable("The file is already in Android trash.")
        var flags = 0
        val stamp = when {
            indexed -> {
                val row = checkNotNull(media)
                if (file.identity == file.id) row.stamp.copy(identity = file.id) else row.stamp
            }
            document -> {
                val id = DocumentsContract.getDocumentId(uri)
                val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_SIZE,
                    Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS, Document.COLUMN_MIME_TYPE)
                queryOne(uri, columns) { cursor ->
                    if (cursor.getString(0) != id || cursor.getString(5) == Document.MIME_TYPE_DIR)
                        throw Unavailable("The document changed since the scan.")
                    flags = cursor.getInt(4)
                    val key = documentKey(uri.authority.orEmpty(), id)
                    CheckedFile(if (file.identity == key) key else media?.stamp?.identity ?: key,
                        cursor.getString(1).orEmpty(), cursor.longOrNull(2), cursor.longOrNull(3))
                }
            }
            else -> queryOne(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)) {
                CheckedFile(uri.toString(), it.getString(0).orEmpty(), it.longOrNull(1), null)
            }
        }
        if (!file.matchesForCleanup(stamp)) throw Unavailable("The file changed or moved since the scan.")
        if (media != null && !indexed &&
            (media.stamp.filename != stamp.filename || (file.size != null && media.stamp.size != file.size) ||
                (file.identity.startsWith("storage:") && media.stamp.identity != file.identity)))
            throw Unavailable("The indexed file no longer matches the reviewed document.")
        resolver.openInputStream(uri)?.use { stream ->
            if (file.digest != null) {
                if (stream.checkedDigest(file.size) != file.digest) throw Unavailable("The file contents changed since the scan.")
            } else if (stream.read() == -1 && file.size != 0L) throw Unavailable("The file could not be read.")
        } ?: throw Unavailable("The original file could not be opened.")
        if (media != null) return LiveFile(media.stamp.identity, CleanupRoute.Trash, "Move to Android trash.", media)
        val write = context.checkUriPermission(uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_WRITE_URI_PERMISSION) ==
            PackageManager.PERMISSION_GRANTED
        return when {
            !document -> LiveFile(stamp.identity, CleanupRoute.Skip, "This provider has no supported cleanup action.")
            !write -> LiveFile(stamp.identity, CleanupRoute.Skip, "Read-only access. Choose this source again to grant write access.")
            flags and Document.FLAG_SUPPORTS_DELETE == 0 -> LiveFile(stamp.identity, CleanupRoute.Skip, "This provider does not support deletion.")
            else -> LiveFile(stamp.identity, CleanupRoute.Permanent, "Permanent deletion through the document provider.")
        }
    }

    private fun equivalentMedia(uri: Uri): Uri? {
        // With full audio read access, the exact volume and path also cover files hidden by .nomedia.
        val path = documentStoragePath(uri)
        if (path != null && context.checkSelfPermission(audioPermission) == PackageManager.PERMISSION_GRANTED)
            return findIndexedAudio(path.first, path.second)
        return when (uri.authority) {
        "com.android.providers.media.documents" -> {
            val id = DocumentsContract.getDocumentId(uri)
            val audioId = id.removePrefix("audio:").toLongOrNull()
            if (!id.startsWith("audio:") || audioId == null) throw Unavailable("The media document is not an indexed audio item.")
            ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, audioId)
        }
        "com.android.externalstorage.documents", "com.android.providers.downloads.documents" -> try {
            MediaStore.getMediaUri(context, uri)
        } catch (e: Exception) {
            if (e.isMissingMediaRow()) null else throw e
        }
        else -> null
        }
    }

    private fun documentStoragePath(uri: Uri): Pair<String, String>? {
        if (uri.authority != "com.android.externalstorage.documents" &&
            uri.authority != "com.android.providers.downloads.documents") return null
        val id = DocumentsContract.getDocumentId(uri)
        val volumes = context.getSystemService(StorageManager::class.java)?.storageVolumes.orEmpty()
        for (volume in volumes) {
            val mediaVolume = volume.mediaStoreVolumeName ?: continue
            val path = when (uri.authority) {
                "com.android.externalstorage.documents" -> {
                    val storage = id.substringBefore(':').lowercase(Locale.ROOT)
                    if (':' !in id || storage != (if (volume.isPrimary) "primary" else mediaVolume)) continue
                    id.substringAfter(':')
                }
                "com.android.providers.downloads.documents" -> {
                    val root = volume.directory?.absolutePath ?: continue
                    if (!id.startsWith("raw:$root/")) continue
                    id.removePrefix("raw:$root/")
                }
                else -> return null
            }
            if (path.isNotEmpty() && !path.startsWith('/') && path.split('/').none { it == ".." || it == "." })
                return mediaVolume to path
        }
        return null
    }

    private fun findIndexedAudio(volume: String, path: String): Uri? {
        if (volume !in MediaStore.getExternalVolumeNames(context)) throw Unavailable("The storage volume is unavailable.")
        val folder = path.substringBeforeLast('/', "")
        val name = path.substringAfterLast('/')
        val collection = MediaStore.Audio.Media.getContentUri(volume)
        val args = Bundle().apply {
            putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
            putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
            if (folder.isEmpty()) {
                putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, "(_display_name = ?) AND (relative_path IS NULL OR relative_path = '' OR relative_path = '/')")
                putStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, arrayOf(name))
            } else {
                putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, "_display_name = ? AND relative_path = ?")
                putStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, arrayOf(name, "$folder/"))
            }
        }
        val cursor = resolver.query(collection, arrayOf("_id"), args, null) ?: throw Unavailable("Android could not check the media index.")
        return cursor.use {
            if (!it.moveToFirst()) return@use null
            val row = ContentUris.withAppendedId(collection, it.getLong(0))
            if (it.moveToNext()) throw Unavailable("Multiple indexed files match this document.")
            row
        }
    }

    /** A .nomedia directory may still have rows in Files, outside all trashable media collections. */
    private fun isNonMediaRow(uri: Uri, file: AudioFile): Boolean {
        val columns = arrayOf("_id", "media_type", "_display_name", "_size", "is_trashed", "volume_name", "relative_path")
        return queryOne(uri, columns) {
            it.getLong(0) == ContentUris.parseId(uri) && !it.isNull(1) &&
                it.getInt(1) == MediaStore.Files.FileColumns.MEDIA_TYPE_NONE && it.getString(2) == file.filename &&
                (file.size == null || it.longOrNull(3) == file.size) && it.getInt(4) == 0 &&
                (!file.identity.startsWith("storage:") || !it.isNull(5) && !it.isNull(6) &&
                    storageKey(it.getString(5), it.getString(6) + file.filename) == file.identity)
        }
    }

    /**
     * Looks the row up the way the scan does first. Some devices return nothing for a single item when
     * trashed rows are requested, or lack optional columns, and that must not block a file the scan just listed.
     */
    private fun readMedia(uri: Uri): MediaRow? {
        if (uri.authority != MediaStore.AUTHORITY || uri.lastPathSegment?.toLongOrNull() == null) return null
        val id = ContentUris.parseId(uri)
        val uriVolume = MediaStore.getVolumeName(uri)
        val audio = ContentUris.withAppendedId(MediaStore.Audio.Media.getContentUri(uriVolume), id)
        val base = arrayOf("_id", "volume_name", "relative_path", "_display_name", "_size", "date_modified")
        val full = base + arrayOf("is_trashed", "generation_added")
        val withTrash = Bundle().apply { putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE) }
        fun attempt(columns: Array<String>, args: Bundle?): MediaRow? = try {
            resolver.query(audio, columns, args, null)?.use { cursor ->
                if (!cursor.moveToFirst() || cursor.getLong(0) != id) return@use null
                // Name the volume as the scan did, so the identity matches what was reviewed.
                val volume = if (uriVolume == MediaStore.VOLUME_EXTERNAL) cursor.getString(1) ?: uriVolume else uriVolume
                val audioUri = ContentUris.withAppendedId(MediaStore.Audio.Media.getContentUri(volume), id)
                val name = cursor.getString(3).orEmpty()
                val folder = cursor.getString(2)
                val key = if (folder == null || name.isEmpty()) audioUri.toString() else storageKey(volume, folder + name)
                val extended = columns.size > base.size
                MediaRow(audioUri, if (extended) cursor.longOrNull(7) else null,
                    extended && cursor.getInt(6) == 1,
                    CheckedFile(key, name, cursor.longOrNull(4), cursor.longOrNull(5)))
            }
        } catch (e: SecurityException) { throw e }
        catch (_: RuntimeException) { null }
        // Default visibility hides trashed rows, so a hit here is a live file.
        return attempt(full, null) ?: attempt(full, withTrash) ?: attempt(base, null)
    }

    private fun <T> queryOne(uri: Uri, columns: Array<String>, extract: (Cursor) -> T): T =
        resolver.query(uri, columns, null as Bundle?, null)?.use {
            if (!it.moveToFirst()) throw Unavailable("The original file is no longer available.")
            extract(it)
        } ?: throw Unavailable("The provider could not read this document.")

    private fun Cursor.longOrNull(index: Int): Long? = if (isNull(index)) null else getLong(index)
    private class Unavailable(message: String) : IOException(message)

    companion object {
        const val MAX_BATCH = 2000
        private val TRASHED_PREFIX = Regex("""^\.trashed-\d+-""")
    }
}
