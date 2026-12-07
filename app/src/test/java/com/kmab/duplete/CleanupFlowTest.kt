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

    @Test fun interruptedOperationsAreInspectedWithoutReplayingDeletion() = runBlocking {
        val dir = Files.createTempDirectory("cleanup-recovery").toFile()
        try {
            val journal = CleanupJournal(dir.resolve("journal"))
            val pendingTrash = CleanupRecord(CleanupItem(remove, emptyList()), "content://media/audio/2", 42L)
            val pendingPermanent = CleanupRecord(CleanupItem(changed, emptyList()))
            journal.save(listOf(pendingTrash, pendingPermanent))
            val backend = object : CleanupBackend {
                override suspend fun preview(items: List<CleanupItem>): List<CleanupCheck> = error("Unexpected mutation flow")
                override suspend fun prepareTrash(items: List<CleanupItem>): TrashBatch = error("Must not resubmit")
                override suspend fun finishTrash(batch: TrashBatch, approved: Boolean): List<CleanupOutcome> = error("No new prompt")
                override suspend fun deleteConfirmed(items: List<CleanupItem>): List<CleanupOutcome> = error("Must not repeat deletion")
            }
            val controller = CleanupController(backend, this, journal, { row ->
                assertEquals(42L, row.generation)
                CleanupOutcome(row.item, CleanupStatus.Completed, "Verified in trash")
            }) { }
            controller.recover()
            kotlinx.coroutines.withTimeout(5000) { while (controller.stage != CleanupStage.Report) kotlinx.coroutines.delay(5) }
            assertEquals(listOf(CleanupStatus.Completed, CleanupStatus.Unverified), controller.outcomes.map { it.status })
            assertEquals(listOf(keep, changed), survivingFiles(listOf(keep, remove, changed), controller.outcomes))
            val replacement = remove.copy(modified = 200)
            assertEquals(listOf(replacement), survivingFiles(listOf(replacement), controller.outcomes))
            controller.dismiss()
            kotlinx.coroutines.withTimeout(5000) { while (controller.stage != CleanupStage.Idle) kotlinx.coroutines.delay(5) }
            assertTrue(journal.load().isEmpty())
        } finally { dir.deleteRecursively() }
    }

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
