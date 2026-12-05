package com.kmab.duplete

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream

class SongNameTest {
    @Test fun distinguishesTrackNumbersFromTitlesAndKeepsActualEmbeddedPunctuation() {
        assertEquals("Blue Sky", identifySong(null, "01 - Band - Blue Sky.mp3", null).title)
        assertEquals("99 Problems", identifySong(null, "99 Problems.flac", null).title)
        assertEquals("Blue Sky", identifySong(null, "Band-Blue Sky.mp3", "Band").title)
        assertEquals("Up - Down", identifySong("Up - Down", "Up - Down.mp3", null, embedded = true).title)
    }
    @Test fun filenameFallbackAndVersionSurviveBadTags() {
        val name = identifySong("Track 01", "yt1s.com - 03 Artist - Night Drive (Live at Home) [Official Audio].mp3", null)
        assertEquals("Artist", name.artist)
        assertEquals("Night Drive (Live at Home)", name.title)
        assertEquals("Night Drive", baseSong(name.title))
        assertEquals("Live at Home", name.version)
    }

    @Test fun meaningfulTagWinsEvenWithConflictingFilename() {
        val name = identifySong("Original", "Singer - Completely Different.flac", "Singer")
        assertEquals("Original", name.title)
        assertEquals("Completely Different", name.filenameTitle)
        assertEquals("Title tag", name.origin)
        assertEquals("Night", identifySong(null, "Night - Singer.mp3", "Singer").title)
    }

    @Test fun publisherAndRecordingIdAreDecodedFromId3() {
        fun frame(id: String, value: String): ByteArray {
            val data = byteArrayOf(3) + value.toByteArray()
            return id.toByteArray() + byteArrayOf(0,0,0,data.size.toByte(),0,0) + data
        }
        val payload = frame("TPUB", "Example label") + frame("TSRC", "US1232400001")
        val bytes = "ID3".toByteArray() + byteArrayOf(3,0,0,0,0,0,payload.size.toByte()) + payload
        val tags = id3Text(ByteArrayInputStream(bytes))
        assertEquals("Example label", tags["Publisher"])
        assertEquals("US1232400001", tags["ISRC"])
    }
}
