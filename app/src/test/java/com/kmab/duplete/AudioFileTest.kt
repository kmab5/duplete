package com.kmab.duplete

import org.junit.Assert.assertEquals
import org.junit.Test

class AudioFileTest {
    private val file = AudioFile("content://media/1", "Song", "download_01.mp3", "Music/", null)

    @Test fun taggedTrackPreservesBothNames() {
        assertEquals("Song", file.title)
        assertEquals("download_01.mp3", file.filename)
    }

    @Test fun untaggedTrackRemainsIdentifiable() {
        assertEquals(file.filename, file.copy(tagTitle = null).title)
        assertEquals(file.filename, file.copy(tagTitle = "  ").title)
        assertEquals("Untitled audio", file.copy(tagTitle = null, filename = "").title)
    }
}
