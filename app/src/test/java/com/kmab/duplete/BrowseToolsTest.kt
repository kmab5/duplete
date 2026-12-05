package com.kmab.duplete

import org.junit.Assert.*
import org.junit.Test

class BrowseToolsTest {
    private val audio = AudioFile("a", "Blue Sky", "01 demo.mp3", "Music/", "North", mapOf("Album" to "Solar", "Duration (ms)" to "62000"))

    @Test fun searchCanCombineArtistFilenameAndAlbum() {
        assertTrue(audio.matchesQuery(searchTerms(" NORTH  demo solar ")))
        assertFalse(audio.matchesQuery(searchTerms("north moon")))
    }

    @Test fun finalPageClampsWhenResultsShrink() {
        assertEquals(40, BrowsePage(41, 5).start)
        assertEquals(41, BrowsePage(41, 5).end)
        assertEquals(0, BrowsePage(0, 2).index)
    }

    @Test fun comparisonUsesFileBytesAndOmitsAnUnknownSize() {
        assertEquals("128 bytes", audio.copy(size = 128).comparisonFields()["Size"])
        assertFalse(audio.comparisonFields().containsKey("Size"))
    }

    @Test fun comparisonExplainsTheSelectedPairAndFormatsDurations() {
        assertEquals("1:02", audio.comparisonFields()["Duration"])
        val other = AudioFile("b", "Unrelated", "other.ogg", "Music/", "Elsewhere")
        assertEquals("Grouped by you", pairEvidence(audio, other, true))
        assertTrue(pairEvidence(audio, other, false).contains("through another version"))
    }
}
