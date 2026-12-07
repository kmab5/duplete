package com.kmab.duplete

import java.io.File
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CleanupJournalTest {
    @get:Rule val directory = TemporaryFolder()
    private val file get() = File(directory.root, "cleanup.journal")
    private val target = AudioFile("content://audio/41", null, "🎵.mp3", "Music/Été/", null,
        size = 4_500_000_000, modified = 123L, identity = "device:41", source = "Selected folder", digest = "abc")
    private val item = CleanupItem(target, emptyList())

    @Test fun reopensPendingReceiptsAndEveryOutcomeWithoutKeepersOrMusicTags() {
        val music = target.copy(tagTitle = "Private title", artist = "Private artist", tags = mapOf("Album" to "Private album"))
        val keeper = music.copy(id = "content://audio/42", identity = "other")
        val pending = CleanupRecord(CleanupItem(music, listOf(keeper)), "content://media/audio/41", 7L)
        val outcomes = CleanupStatus.entries.map { status ->
            CleanupRecord(item, status = status, detail = "Outcome ${status.name}")
        }
        CleanupJournal(file).save(listOf(pending) + outcomes)
        assertEquals(listOf(pending.copy(item = item)) + outcomes, CleanupJournal(file).load())
        val storedText = file.readBytes().toString(Charsets.UTF_8)
        assertFalse(storedText.contains("Private album"))
        assertFalse(storedText.contains(keeper.id))
    }

    @Test fun absentAndClearedJournalsHaveNoPendingWork() {
        val journal = CleanupJournal(file)
        assertTrue(journal.load().isEmpty())
        journal.save(listOf(CleanupRecord(item)))
        journal.clear()
        journal.clear()
        assertFalse(file.exists())
        assertTrue(journal.load().isEmpty())
    }

    @Test fun failedReplacementPreservesLastDurableOutcome() {
        val journal = CleanupJournal(file)
        val previous = listOf(CleanupRecord(item, status = CleanupStatus.Completed))
        journal.save(previous)
        expectIoError { journal.save(listOf(CleanupRecord(item, detail = "x".repeat(1024 * 1024 + 1)))) }
        assertEquals(previous, CleanupJournal(file).load())
        assertEquals(listOf(file), directory.root.listFiles().orEmpty().toList())
    }

    @Test fun corruptOrTruncatedJournalDoesNotReturnPartialSuccess() {
        val journal = CleanupJournal(file)
        journal.save(listOf(CleanupRecord(item, status = CleanupStatus.Completed, detail = "Verified")))
        val original = file.readBytes()
        // A valid UTF-8 field with a changed character must still fail the checksum.
        val changed = original.copyOf()
        changed[changed.size - 9] = 'x'.code.toByte()
        for (damaged in listOf(changed, original.copyOf(original.size - 2), original + 0.toByte())) {
            file.writeBytes(damaged)
            expectIoError { journal.load() }
        }
    }

    @Test fun newerSaveAtomicallyReplacesInterruptedAction() {
        val first = CleanupRecord(item)
        val complete = first.copy(status = CleanupStatus.Unverified, detail = "Provider disconnected")
        CleanupJournal(file).save(listOf(first))
        CleanupJournal(file).save(listOf(complete))
        assertEquals(listOf(complete), CleanupJournal(file).load())
    }

    private fun expectIoError(action: () -> Unit) {
        try {
            action()
            throw AssertionError("Expected an I/O error")
        } catch (_: IOException) {
            // The caller must display an unknown outcome.
        }
    }
}
