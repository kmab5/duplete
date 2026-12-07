package com.kmab.duplete

import java.io.ByteArrayInputStream
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class PresentationTest {
    @Before fun useOneLocale() = Locale.setDefault(Locale.US)

    private fun audio(id: String, size: Long? = 100, digest: String? = null, tags: Map<String, String> = emptyMap()) =
        AudioFile(id, "Song", "$id.mp3", "Music/", "Singer", tags, size, identity = id, digest = digest)

    @Test fun sizesReadLikeAFileManagerAndKeepExactBytesForComparison() {
        assertEquals("999 bytes", fileSize(999))
        assertEquals("812 kB", fileSize(812_000))
        assertEquals("31.2 MB", fileSize(31_204_112))
        assertEquals("1.50 GB", fileSize(1_500_000_000))
        assertEquals("31.2 MB (31,204,112 bytes)", exactSize(31_204_112))
    }

    @Test fun measurementsNameTheEncodingInsteadOfItsMediaType() {
        val flac = audio("a", 31_204_112, tags = mapOf("Codec" to "audio/flac", "Bitrate (bps)" to "921000",
            "Sample rate (Hz)" to "44100", "Bit depth" to "16", "Duration (ms)" to "222000"))
        assertEquals(listOf("FLAC", "921 kb/s", "44.1 kHz", "16-bit", "3:42", "31.2 MB"), flac.measurements())
        assertEquals("MP3", codecLabel("audio/mpeg; charset=binary"))
        assertEquals("WAVPACK", codecLabel("audio/x-wavpack"))
        assertEquals(listOf("100 bytes"), audio("b").measurements())
        assertEquals("48 kHz", audio("c", tags = mapOf("Sample rate (Hz)" to "48000")).rate)
    }

    @Test fun screensSurviveBeingSavedAndRestored() {
        val routes = listOf(Route.Sources, Route.Settings, Route.Licenses, Route.Choices,
            Route.Group(listOf("storage:primary:Music/a b.mp3", "document:x:1")), Route.Compare(listOf("one")),
            Route.File("content://media/external/audio/media/7"), Route.Editor(listOf("one", "two")))
        assertEquals(routes, routes.map { Route.decode(it.encode()) })
        assertNull(Route.decode("unknown"))
    }

    @Test fun markedFilterFindsGroupsWithAPendingRemoval() = runBlocking {
        val kept = SongGroup(listOf(audio("a"), audio("b")), emptyMap(), false)
        val marked = SongGroup(listOf(audio("c"), audio("d")), emptyMap(), false)
        val hits = searchBrowsePage(emptyList(), listOf(kept, marked), true, emptyList(), "Marked", setOf("d"))
        assertEquals(listOf(marked), hits.groups)
    }

    @Test fun unchangedCopiesReuseTheirHashAndLoneSizesDropAStaleOne() = runBlocking {
        var opened = 0
        val files = listOf(audio("a", 4, "known"), audio("b", 4), audio("c", 9, "stale"))
        val checked = verifyCopies(files, { _, _ -> }) { opened++; ByteArrayInputStream(ByteArray(4)) }
        assertEquals(1, opened)
        assertEquals("known", checked[0].digest)
        assertNotNull(checked[1].digest)
        assertNull(checked[2].digest)
    }

    @Test fun previewWarnsWhenASongLosesEveryVersionAndAFailedCheckChangesNothing() = runBlocking {
        val group = SongGroup(listOf(audio("a"), audio("b")), emptyMap(), false)
        val draft = SelectionDraft().toggle(group.files[0]).toggle(group.files[1])
        var fail = false
        val backend = object : CleanupBackend {
            override suspend fun preview(items: List<CleanupItem>): List<CleanupCheck> {
                if (fail) throw IllegalStateException("provider went away")
                return items.map { CleanupCheck(it, CleanupRoute.Trash, "Move to Android trash.") }
            }
            override suspend fun prepareTrash(items: List<CleanupItem>): TrashBatch = error("not requested")
            override suspend fun finishTrash(batch: TrashBatch, approved: Boolean): List<CleanupOutcome> = error("not requested")
            override suspend fun deleteConfirmed(items: List<CleanupItem>): List<CleanupOutcome> = error("not requested")
        }
        val controller = CleanupController(backend, CoroutineScope(Dispatchers.Unconfined)) { fail("Nothing changed, so nothing to refresh") }
        controller.open(listOf(group), draft)
        assertEquals(CleanupStage.Preview, controller.stage)
        assertEquals(listOf("Song"), controller.emptied)
        controller.dismiss()
        assertTrue(controller.emptied.isEmpty())

        fail = true
        controller.open(listOf(group), draft)
        assertEquals(CleanupStage.Report, controller.stage)
        assertTrue(controller.outcomes.isEmpty())
        assertTrue(controller.message.contains("Nothing was changed"))
    }
}
