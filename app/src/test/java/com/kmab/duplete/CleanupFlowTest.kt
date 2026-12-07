package com.kmab.duplete

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class CleanupFlowTest {
    private val keep = AudioFile("1", "Song", "keep.mp3", "Music/", "Singer", size = 100)
    private val remove = keep.copy(id = "2", identity = "2", filename = "other.mp3")
    private val changed = keep.copy(id = "3", identity = "3", filename = "moved.mp3")
    private val groups = listOf(SongGroup(listOf(keep, remove, changed), emptyMap(), false))

    @Test fun disposableFilesRequireSeparateConsentAndStaleFilesSurvive() = runBlocking {
        val dir = Files.createTempDirectory("duplete-test").toFile()
        try {
            groups.single().files.forEach { dir.resolve(it.filename).writeBytes(ByteArray(100)) }
            val backend = object : CleanupBackend {
                override suspend fun preview(items: List<CleanupItem>) = items.map { CleanupCheck(it, CleanupRoute.Permanent, "Document") }
                override suspend fun prepareTrash(items: List<CleanupItem>): TrashBatch = error("Wrong route")
                override suspend fun finishTrash(batch: TrashBatch, approved: Boolean): List<CleanupOutcome> = error("Wrong route")
                override suspend fun deleteConfirmed(items: List<CleanupItem>) = items.map { item ->
                    val file = dir.resolve(item.file.filename)
                    val stamp = CheckedFile(item.file.identity, file.name, file.length(), null)
                    val safe = item.file.matchesForCleanup(stamp) && item.keepers.all { dir.resolve(it.filename).exists() }
                    CleanupOutcome(item, if (safe && file.delete()) CleanupStatus.Completed else CleanupStatus.Skipped, "")
                }
            }
            val results = mutableListOf<CleanupOutcome>()
            val controller = CleanupController(backend, this) { results.addAll(it) }
            controller.open(groups, SelectionDraft().toggle(remove).toggle(changed))
            yield()
            assertEquals(CleanupStage.Preview, controller.stage)
            controller.deletePermanent()
            assertTrue(dir.resolve(remove.filename).exists())
            controller.requestPermanent()
            controller.dismiss()
            assertEquals(CleanupStage.Preview, controller.stage)
            controller.requestPermanent()
            dir.resolve(changed.filename).appendBytes(byteArrayOf(1))
            controller.deletePermanent()
            controller.deletePermanent()
            yield()
            assertEquals(listOf(CleanupStatus.Completed, CleanupStatus.Skipped), results.map { it.status })
            assertTrue(dir.resolve(keep.filename).exists())
            assertTrue(dir.resolve(changed.filename).exists())
            assertFalse(dir.resolve(remove.filename).exists())
        } finally { dir.deleteRecursively() }
    }
}
