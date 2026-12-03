package com.kmab.duplete

import android.content.ContentUris
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.CancellationSignal
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.MediaStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine

data class ScanSource(val uri: Uri, val label: String)
private data class Directory(val id: String, val path: String)

internal class LibraryScanner(private val context: Context, private val progress: suspend (Int) -> Unit) {
    private val index = ScanIndex()
    private val unavailable = linkedSetOf<String>()
    private val visited = hashSetOf<Pair<String?, String>>()
    private var rowsRead = 0

    suspend fun read(device: Boolean, sources: List<ScanSource>): LibraryState.Results {
        if (device) attempt("device audio") {
            for (volume in MediaStore.getExternalVolumeNames(context).sorted()) {
                attempt(volume) { readVolume(volume) }
            }
        }
        for (source in sources) {
            attempt(source.label) {
                if (DocumentsContract.isTreeUri(source.uri)) readTree(source) else readFile(source)
            }
        }
        return LibraryState.Results(index.sorted(), unavailable.toList())
    }

    private suspend fun attempt(label: String, block: suspend () -> Unit) {
        currentCoroutineContext().ensureActive()
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            unavailable += label
        }
    }

    private suspend fun tick() {
        currentCoroutineContext().ensureActive()
        if (++rowsRead % 64 == 0) progress(index.size)
    }

    private suspend fun readVolume(volume: String) {
        val collection = MediaStore.Audio.Media.getContentUri(volume)
        val columns = arrayOf("_id", "_display_name", "title", "artist", "relative_path")
        query(collection, columns).use { cursor ->
            while (cursor.moveToNext()) {
                tick()
                val uri = ContentUris.withAppendedId(collection, cursor.getLong(0))
                val filename = cursor.getString(1).orEmpty()
                val folder = cursor.getString(4).orEmpty()
                val artist = cursor.getString(3)?.takeUnless { it.isBlank() || it == MediaStore.UNKNOWN_STRING }
                val key = if (filename.isEmpty() || cursor.isNull(4)) uri.toString() else storageKey(volume, folder + filename)
                index.add(key, AudioFile(uri.toString(), cursor.getString(2), filename, folder, artist))
            }
        }
    }

    private val documentColumns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE)

    private suspend fun readTree(source: ScanSource) {
        val tree = source.uri
        val directories = ArrayDeque<Directory>()
        val attempted = hashSetOf<String>()
        directories.add(Directory(DocumentsContract.getTreeDocumentId(tree), source.label + "/"))
        while (directories.isNotEmpty()) {
            val directory = directories.removeFirst()
            val identity = tree.authority to directory.id
            if (identity in visited || !attempted.add(directory.id)) continue
            attempt(directory.path) {
                val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, directory.id)
                query(children, documentColumns).use { cursor ->
                    while (cursor.moveToNext()) {
                        tick()
                        val id = cursor.getString(0) ?: continue
                        val name = cursor.getString(1).orEmpty()
                        val mime = cursor.getString(2)
                        if (mime == Document.MIME_TYPE_DIR) {
                            directories.add(Directory(id, directory.path + name + "/"))
                        } else if (isAudioDocument(name, mime)) {
                            addDocument(DocumentsContract.buildDocumentUriUsingTree(tree, id), id, name, directory.path)
                        }
                    }
                }
                visited.add(identity)
            }
        }
    }

    private suspend fun readFile(source: ScanSource) {
        query(source.uri, arrayOf(Document.COLUMN_DISPLAY_NAME)).use { cursor ->
            check(cursor.moveToFirst())
            val name = cursor.getString(0).orEmpty()
            if (isAudioDocument(name, context.contentResolver.getType(source.uri))) {
                if (DocumentsContract.isDocumentUri(context, source.uri)) {
                    addDocument(source.uri, DocumentsContract.getDocumentId(source.uri), name, "")
                } else {
                    index.add(source.uri.toString(), AudioFile(source.uri.toString(), null, name, "", null))
                }
            } else {
                unavailable += "${source.label} (unsupported file type)"
            }
        }
    }

    private suspend fun addDocument(uri: Uri, id: String, name: String, folder: String) {
        val authority = uri.authority.orEmpty()
        var key = documentKey(authority, id)
        var displayFolder = folder
        if (authority == "com.android.externalstorage.documents" && ':' in id) {
            displayFolder = id.substringAfter(':').substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
        } else if (authority == "com.android.providers.downloads.documents" || authority == "com.android.providers.media.documents") {
            // Downloads and media pickers may expose the same local item through different document IDs.
            val audioId = id.removePrefix("audio:").toLongOrNull()
            val media = if (authority == "com.android.providers.media.documents" && id.startsWith("audio:") && audioId != null) {
                ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, audioId)
            } else {
                try { MediaStore.getMediaUri(context, uri) } catch (_: RuntimeException) { null }
            }
            if (media != null) {
                try {
                    query(media, arrayOf("volume_name", "relative_path", "_display_name")).use { row ->
                        if (row.moveToFirst() && !row.isNull(0) && !row.isNull(1) && !row.isNull(2)) {
                            displayFolder = row.getString(1)
                            key = storageKey(row.getString(0), displayFolder + row.getString(2))
                        }
                    }
                } catch (e: CancellationException) { throw e }
                catch (_: RuntimeException) { /* Keep the provider's own identity when MediaStore access is limited. */ }
            }
        }
        index.add(key, AudioFile(uri.toString(), null, name, displayFolder, null))
    }

    // Runs on Dispatchers.IO. Cancellation also interrupts a blocked provider query.
    private suspend fun query(uri: Uri, columns: Array<String>): Cursor = suspendCancellableCoroutine { continuation ->
        val signal = CancellationSignal()
        continuation.invokeOnCancellation { signal.cancel() }
        try {
            val cursor = checkNotNull(context.contentResolver.query(uri, columns, null, null, null, signal))
            continuation.resume(cursor) { cursor.close() }
        } catch (error: Exception) {
            continuation.resumeWith(Result.failure(error))
        }
    }
}
