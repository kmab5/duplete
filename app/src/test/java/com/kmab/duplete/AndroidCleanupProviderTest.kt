package com.kmab.duplete

import android.Manifest
import android.content.ComponentName
import android.content.ContentProvider
import android.content.ContentValues
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsProvider
import android.provider.MediaStore
import java.io.File
import java.io.FileNotFoundException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
class AndroidCleanupProviderTest {
    @get:Rule val directory = TemporaryFolder()
    private val app get() = RuntimeEnvironment.getApplication()
    private lateinit var provider: TestDocuments
    private lateinit var backend: AndroidCleanup
    private val writable = mutableSetOf<Uri>()
    private val authority = "com.kmab.duplete.test.documents"

    @Before fun connectProvider() {
        provider = TestDocuments(directory.root)
        val info = ProviderInfo().apply {
            name = TestDocuments::class.java.name
            packageName = app.packageName
            applicationInfo = app.applicationInfo
            authority = this@AndroidCleanupProviderTest.authority
            exported = true
            grantUriPermissions = true
            readPermission = Manifest.permission.MANAGE_DOCUMENTS
            writePermission = Manifest.permission.MANAGE_DOCUMENTS
        }
        val manager = shadowOf(app.packageManager)
        manager.addOrUpdateProvider(info)
        manager.addIntentFilterForProvider(ComponentName(info.packageName, info.name), IntentFilter(DocumentsContract.PROVIDER_INTERFACE))
        provider.attachInfo(app, info)
        ShadowContentResolver.registerProviderInternal(authority, provider)
        // The Android URI grant service lives in system_server. Model only its grant answer.
        backend = AndroidCleanup(object : ContextWrapper(app) {
            override fun checkUriPermission(uri: Uri, pid: Int, uid: Int, modeFlags: Int): Int =
                if (modeFlags == Intent.FLAG_GRANT_WRITE_URI_PERMISSION && uri in writable)
                    PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED
        })
    }

    private fun document(id: String, canWrite: Boolean = true): AudioFile {
        val backing = File(directory.root, id).apply { writeText("audio fixture " + id) }
        val uri = DocumentsContract.buildDocumentUri(authority, id)
        assertTrue(DocumentsContract.isDocumentUri(app, uri))
        if (canWrite) writable += uri
        return AudioFile(uri.toString(), null, id, "Fixture/", null, size = backing.length(),
            modified = backing.lastModified(), identity = documentKey(authority, id), source = "Fixture")
    }

    @Test fun permanentDeletionUsesTheDocumentProviderAndChecksTheSurvivingKeeper() = runBlocking {
        val keeper = document("keeper.mp3")
        val target = document("remove.mp3")
        val item = CleanupItem(target, listOf(keeper))
        backend.preview(listOf(item)).single().let { assertEquals(it.detail, CleanupRoute.Permanent, it.route) }
        assertEquals(emptyList<String>(), provider.deletions)
        assertEquals(CleanupStatus.Completed, backend.deleteConfirmed(listOf(item)).single().status)
        assertEquals(listOf(target.filename), provider.deletions)
        assertFalse(File(directory.root, target.filename).exists())
        assertTrue(File(directory.root, keeper.filename).isFile)
    }

    @Test fun changesAfterPreviewSkipOnlyUnsafeTargets() = runBlocking {
        val keep = document("keeper.mp3")
        val lost = document("lost.mp3")
        val changed = CleanupItem(document("changed.mp3"), listOf(keep))
        val orphaned = CleanupItem(document("orphan.mp3"), listOf(lost))
        val safe = CleanupItem(document("safe.mp3"), listOf(keep))
        val items = listOf(changed, orphaned, safe)
        assertTrue(backend.preview(items).all { it.route == CleanupRoute.Permanent })
        File(directory.root, changed.file.filename).appendText("replaced")
        assertTrue(File(directory.root, lost.filename).delete())
        assertEquals(listOf(CleanupStatus.Skipped, CleanupStatus.Skipped, CleanupStatus.Completed),
            backend.deleteConfirmed(items).map { it.status })
        assertEquals(listOf(safe.file.filename), provider.deletions)
    }

    @Test fun revokedWriteGrantPreventsConfirmedDeletion() = runBlocking {
        val file = document("read-only.mp3")
        val item = CleanupItem(file, emptyList())
        backend.preview(listOf(item)).single().let { assertEquals(it.detail, CleanupRoute.Permanent, it.route) }
        writable.clear()
        assertEquals(CleanupStatus.Skipped, backend.deleteConfirmed(listOf(item)).single().status)
        assertTrue(provider.deletions.isEmpty())
        assertTrue(File(directory.root, file.filename).isFile)
    }

    @Test fun trashReceiptChecksLiveRowAndGeneration() = runBlocking {
        val media = TestMedia()
        media.attachInfo(app, ProviderInfo().apply { authority = MediaStore.AUTHORITY })
        ShadowContentResolver.registerProviderInternal(MediaStore.AUTHORITY, media)
        val uri = "content://media/external_primary/audio/media/42"
        val item = CleanupItem(AudioFile(uri, null, "track.mp3", "Music/", null, size = 40), emptyList())
        assertEquals(CleanupStatus.Failed, backend.verifyTrash(item, uri, 7).status)
        media.trashed = true
        assertEquals(CleanupStatus.Completed, backend.verifyTrash(item, uri, 7).status)
        assertEquals(CleanupStatus.Unverified, backend.verifyTrash(item, uri, 8).status)
    }

    @Test fun indexedFilesAreFoundTheWayTheScanFoundThem() = runBlocking {
        val media = TestMedia()
        media.attachInfo(app, ProviderInfo().apply { authority = MediaStore.AUTHORITY })
        ShadowContentResolver.registerProviderInternal(MediaStore.AUTHORITY, media)
        val uri = "content://media/external_primary/audio/media/42"
        val item = CleanupItem(AudioFile(uri, null, "track.mp3", "Music/", null, size = 40, modified = 20,
            identity = storageKey("external_primary", "Music/track.mp3")), emptyList())
        fun detail() = runBlocking { backend.preview(listOf(item)).single().detail }
        // The row is found, so the check moves on to reading the file, which this fixture does not serve.
        media.hidesTrashLookups = true
        assertFalse(detail(), detail().contains("no longer lists"))
        media.hidesTrashLookups = false
        media.knowsGenerations = false
        assertFalse(detail(), detail().contains("no longer lists"))
    }

    private class TestDocuments(val directory: File) : DocumentsProvider() {
        val deletions = mutableListOf<String>()
        override fun onCreate() = true
        override fun queryRoots(projection: Array<out String>?): Cursor = MatrixCursor(arrayOf("root_id"))
        override fun queryChildDocuments(parentDocumentId: String, projection: Array<out String>?, sortOrder: String?): Cursor =
            MatrixCursor(projection ?: arrayOf(Document.COLUMN_DOCUMENT_ID))

        override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor {
            val columns = projection ?: arrayOf(Document.COLUMN_DOCUMENT_ID)
            val result = MatrixCursor(columns)
            val file = File(directory, documentId)
            if (file.isFile) result.addRow(columns.map { column ->
                when (column) {
                    Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME -> documentId
                    Document.COLUMN_FLAGS -> Document.FLAG_SUPPORTS_DELETE
                    Document.COLUMN_MIME_TYPE -> "audio/mpeg"
                    Document.COLUMN_SIZE -> file.length()
                    Document.COLUMN_LAST_MODIFIED -> file.lastModified()
                    else -> null
                }
            })
            return result
        }

        override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor =
            ParcelFileDescriptor.open(File(directory, documentId), ParcelFileDescriptor.MODE_READ_ONLY)

        override fun deleteDocument(documentId: String) {
            if (!File(directory, documentId).delete()) throw FileNotFoundException(documentId)
            deletions += documentId
        }
    }

    private class TestMedia : ContentProvider() {
        var trashed = false
        var hidesTrashLookups = false
        var knowsGenerations = true
        override fun query(uri: Uri, projection: Array<out String>?, queryArgs: android.os.Bundle?, signal: CancellationSignal?): Cursor? {
            if (hidesTrashLookups && queryArgs?.containsKey(MediaStore.QUERY_ARG_MATCH_TRASHED) == true) return MatrixCursor(projection)
            if (!knowsGenerations && projection.orEmpty().contains("generation_added")) throw IllegalArgumentException("Invalid column generation_added")
            return query(uri, projection, null, null, null)
        }
        override fun onCreate() = true
        override fun getType(uri: Uri) = "audio/mpeg"
        override fun insert(uri: Uri, values: ContentValues?): Uri? = error("Unexpected insert")
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = error("Unexpected delete")
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = error("Unexpected update")
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
            val columns = requireNotNull(projection)
            return MatrixCursor(columns).apply {
                addRow(columns.map { column ->
                    when (column) {
                        "_id" -> 42
                        "volume_name" -> "external_primary"
                        "relative_path" -> "Music/"
                        "_display_name" -> "track.mp3"
                        "_size" -> 40
                        "date_modified" -> 20
                        "is_trashed" -> if (trashed) 1 else 0
                        "generation_added" -> 7
                        else -> error("Unexpected column " + column)
                    }
                })
            }
        }
    }
}
