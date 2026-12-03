package com.kmab.duplete

import org.junit.Assert.*
import org.junit.Test

class ScanIndexTest {
    private val external = "com.android.externalstorage.documents"
    private val file = AudioFile("media:123", "Song", "copy.mp3", "Music/", null)

    @Test fun overlappingTreeFileAndMediaEntriesKeepIndexedMetadata() {
        val index = ScanIndex()
        index.add(storageKey("external_primary", "Music/copy.mp3"), file)
        val key = documentKey(external, "primary:Music/copy.mp3")
        index.add(key, file.copy(id = "tree/123", tagTitle = null))
        index.add(key, file.copy(id = "document/123", tagTitle = null))
        assertEquals(listOf(file), index.sorted())
    }

    @Test fun separateCopiesRemainDistinctAcrossFoldersVolumesAndProviders() {
        val keys = listOf(
            storageKey("external_primary", "Music/song.mp3"),
            storageKey("external_primary", "Download/song.mp3"),
            documentKey(external, "1234-ABCD:Music/song.mp3"),
            documentKey("first.provider", "1234-ABCD:Music/song.mp3"),
            documentKey("second.provider", "1234-ABCD:Music/song.mp3"),
        )
        val index = ScanIndex()
        keys.forEach { index.add(it, file.copy(id = it)) }
        assertEquals(5, index.size)
        assertEquals(keys[2], storageKey("1234-abcd", "Music/song.mp3"))
    }

    @Test fun recognizesUnindexedAudioWithoutCountingOtherFiles() {
        assertTrue(isAudioDocument("untitled", "audio/opus"))
        assertTrue(isAudioDocument("track.FLAC", "application/octet-stream"))
        assertTrue(isAudioDocument("untagged", "application/ogg"))
        assertFalse(isAudioDocument("cover.jpg", "image/jpeg"))
        assertFalse(isAudioDocument("file.mp3.txt", null))
    }
}
