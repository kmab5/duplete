package com.kmab.duplete

import java.io.ByteArrayInputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CleanupChecksTest {
    private val file = AudioFile("content://audio/41", "Song", "recording.mp3", "Music/", "Singer",
        size = 650L, modified = 100L, identity = "storage:primary:Music/recording.mp3")
    private val stamp = CheckedFile(file.identity, file.filename, file.size, file.modified)
    private val keeper = file.copy(id = "content://audio/42", identity = "other")

    @Test fun movedReplacedOrUnverifiableFilesAreSkipped() {
        assertTrue(file.matchesForCleanup(stamp))
        for (changed in listOf(stamp.copy(identity = "elsewhere"), stamp.copy(filename = "other.mp3"),
            stamp.copy(size = 651L), stamp.copy(modified = 101L), stamp.copy(size = null), stamp.copy(modified = null))) {
            assertFalse(file.matchesForCleanup(changed))
        }
        assertTrue(file.copy(modified = null).matchesForCleanup(stamp))
        assertFalse(file.copy(size = null, modified = null).matchesForCleanup(stamp))
    }

    @Test fun unavailableOrMarkedKeeperCannotAuthorizeASuggestion() {
        val item = CleanupItem(file, listOf(keeper))
        assertFalse(item.hasLiveKeeper(emptySet()) { false })
        assertFalse(item.hasLiveKeeper(setOf(keeper.identity)) { true })
        assertFalse(item.hasLiveKeeper(setOf(keeper.id)) { true })
        assertTrue(item.hasLiveKeeper(setOf(file.identity)) { it == keeper })
    }

    @Test fun multipleKeepersNeedOneVerifiedAlternativeAndManualAllRemainsExplicit() {
        val alternatives = CleanupItem(file, listOf(file, keeper))
        assertTrue(alternatives.hasLiveKeeper(setOf(file.identity)) { it == keeper })
        assertFalse(alternatives.hasLiveKeeper(setOf(file.identity)) { it == file })
        assertTrue(CleanupItem(file, emptyList()).hasLiveKeeper(setOf(file.identity)) { false })
    }

    @Test fun contentDigestDetectsSameSizeReplacementsAndIncompleteReads() = runBlocking {
        val first = ByteArrayInputStream("abc".toByteArray()).checkedDigest(3)
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", first)
        assertFalse(first == ByteArrayInputStream("abd".toByteArray()).checkedDigest(3))
        assertNull(ByteArrayInputStream("ab".toByteArray()).checkedDigest(3))
    }

    @Test fun missingMediaMappingIsDistinctFromAmbiguityAndDeniedAccess() {
        val absent = java.io.FileNotFoundException("No item at content://media/external_primary/file")
        assertTrue(absent.isMissingMediaRow())
        assertTrue(IllegalArgumentException(absent).isMissingMediaRow())
        assertTrue(IllegalArgumentException(absent.toString()).isMissingMediaRow())
        assertFalse(SecurityException(absent).isMissingMediaRow())
        assertFalse(IllegalArgumentException("Multiple items at content://media/external_primary/file").isMissingMediaRow())
        assertFalse(java.io.FileNotFoundException("Volume not found for content://media/card/file").isMissingMediaRow())
    }
}
