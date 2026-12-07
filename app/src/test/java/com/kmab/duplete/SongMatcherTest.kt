package com.kmab.duplete

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SongMatcherTest {
    private fun track(id: String, title: String?, artist: String? = null, duration: Long = 210000L,
                      filename: String = "$id.mp3", tags: Map<String, String> = emptyMap()) =
        AudioFile(id, title, filename, "Music/", artist, tags + ("Duration (ms)" to duration.toString()))

    @Test fun coversAndLongLiveTakesShareTheSongButDifferentTakesAreVisible() {
        val files = listOf(track("a", "Night Drive", "North"), track("b", "Night Drive (Live in Oslo)", "North", 450000),
            track("c", "Night Drive", "Another artist"), track("d", "Night Drive (2016 Remaster)", "North"))
        val group = matchSongs(files, emptyMap()).single()
        assertEquals(4, group.files.size)
        assertTrue(group.reasons.getValue("b").contains("different version"))
        assertTrue(group.reasons.getValue("c").contains("Title match only"))
    }

    @Test fun punctuationAccentsTyposAndBrokenSpacingGroupAcrossFormats() {
        val files = listOf(track("a", "Lumière"), track("b", "Lu miere"), track("c", "Lumeire"))
        assertEquals(3, matchSongs(files, emptyMap()).single().files.size)
    }

    @Test fun weakLinksCannotChainAndMissingTitlesCannotMatch() {
        val chain = listOf(track("a", "blank"), track("b", "blink"), track("c", "clink"))
        assertEquals(2, matchSongs(chain, emptyMap()).single().files.size)
        val unnamed = listOf(track("a", null, filename = "Track 01.mp3"), track("b", null, filename = "Track 02.mp3"))
        assertTrue(matchSongs(unnamed, emptyMap()).isEmpty())
    }

    @Test fun conflictingTagsStillExposeFilenameAndIdentifierEvidence() {
        val first = track("a", "Unrelated tag", filename = "Band - Sunrise.mp3")
        val second = track("b", "Sunrise")
        assertTrue(matchSongs(listOf(first, second), emptyMap()).single().reasons.values.all { it.contains("Filename") })
        val tags = mapOf("ISRC" to "USABC2400001")
        val identified = listOf(track("a", "Original name", tags = tags), track("b", "Translated title", tags = tags))
        assertTrue(matchSongs(identified, emptyMap()).single().reasons.values.all { it.contains("recording identifier") })
    }

    @Test fun shortTranspositionsMatchAndExactTitlesSurviveConflictingWeakLeads() {
        val short = listOf(track("a", "Mars"), track("b", "Mras"))
        assertEquals(2, matchSongs(short, emptyMap()).single().files.size)
        val files = listOf(track("a", "blank"), track("b", "blink"), track("c", "clink"), track("d", "clink"))
        assertTrue(matchSongs(files, emptyMap()).any { group -> group.files.map { it.id }.containsAll(listOf("c", "d")) })
    }

    @Test fun closeDurationsSupportATakeOnlyAlongsideSongAndArtistEvidence() {
        val pair = listOf(track("a", "Home", "A"), track("b", "Home", "A", 210500))
        assertTrue(matchSongs(pair, emptyMap()).single().reasons.values.all { "likely same take" in it })
        assertTrue(matchSongs(listOf(pair[0], track("b", "Elsewhere", "A")), emptyMap()).isEmpty())
    }

    @Test fun manualJoinAndSeparationFollowTheStorageIdentityAcrossRescans() {
        val files = listOf(track("a", "Home"), track("b", "Home"), track("c", "Entirely different"))
        val decisions = mapOf("a" to "joined", "b" to "separated", "c" to "joined")
        val rescanned = files.map { it.copy(id = "other-route/" + it.id) }
        val group = matchSongs(rescanned, decisions).single()
        assertTrue(group.manual)
        assertEquals(setOf("a", "c"), group.files.map { it.identity }.toSet())
        assertEquals(setOf("a", "b"), matchSongs(rescanned, emptyMap()).single().files.map { it.identity }.toSet())
    }

    @Test fun missingPerformerAndTranslatedTitlesCanBeReviewedThroughReleaseCredits() {
        val tags = mapOf("Album" to "River Stones", "Composer" to "Pat Noon", "Track" to "03/12", "Disc" to "1/2")
        val first = track("a", "Morning Star", tags = tags)
        val second = track("b", "Estrella", tags = tags + ("Track" to "3"))
        val group = matchSongs(listOf(first, second), emptyMap()).single()
        assertTrue(group.reasons.values.all { "track number and credit" in it && "same composer" in it })
        assertTrue(group.reasons.values.none { "likely same take" in it })
        for (conflict in listOf(mapOf("Disc" to "2"), mapOf("Composer" to "River Stones"),
            mapOf("Track" to "4"), mapOf("Duration (ms)" to "230000"))) {
            assertTrue(matchSongs(listOf(first, second.copy(tags = second.tags + conflict)), emptyMap()).isEmpty())
        }
        val repeated = tags + ("Composer" to "River Stones")
        assertTrue(matchSongs(listOf(first.copy(tags = first.tags + repeated),
            second.copy(tags = second.tags + repeated)), emptyMap()).isEmpty())
    }

    @Test fun recordingsWithConflictingEvidenceDoNotShowLikelySameTake() {
        val base = mapOf("ISRC" to "USABC2400001", "Album" to "River", "Track" to "2", "Disc" to "1")
        val first = track("a", "Morning Star", "Fern", tags = base)
        for ((changed, reason) in listOf(
            mapOf("Track" to "3") to "different track numbers",
            mapOf("Disc" to "2") to "different disc numbers",
            mapOf("ISRC" to "USABC2400002") to "different recording identifiers",
        )) {
            val second = first.copy(id = "b", identity = "b", tags = first.tags + changed)
            val evidence = pairEvidence(first, second, false)
            assertTrue(evidence, reason in evidence)
            assertFalse(evidence, "likely same take" in evidence)
        }
    }

    @Test fun onlyFullEqualBytesConfirmAnExactCopy() = runBlocking {
        val files = listOf("a", "b", "c", "short", "unique").map { id ->
            track(id, id).copy(size = if (id == "unique") 5 else 3)
        }
        val verified = verifyCopies(files, { done, total ->
            assertEquals(4, total)
            assertTrue(done in 0 until total)
        }) { file ->
            val contents = when (file.id) {
                "a", "b" -> "abc"
                "c" -> "xyz"
                "short" -> "x"
                else -> error("A unique size should never open a stream")
            }
            contents.byteInputStream()
        }
        val group = matchSongs(verified, emptyMap()).single()
        assertEquals(setOf("a", "b"), group.files.map { it.id }.toSet())
        assertTrue(group.reasons.values.all { "SHA-256" in it })
        assertNull(verified.first { it.id == "short" }.digest)
    }
}
