package com.kmab.duplete

import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class KeeperSelectionTest {
    @get:Rule val temp = TemporaryFolder()

    private fun track(
        id: String, title: String = "Home", artist: String? = "Fern", codec: String? = "audio/mpeg",
        kbps: Int? = 192, ms: Long? = 120000, tags: Map<String, String> = emptyMap(),
    ) = AudioFile(id, title, "$id.test", "Music", artist, buildMap {
        put("Title", title)
        codec?.let { put("Codec", it) }
        kbps?.let { put("Bitrate (bps)", (it * 1000).toString()) }
        ms?.let { put("Duration (ms)", it.toString()) }
        putAll(tags)
    }, size = 100, modified = 400)

    private fun group(vararg members: AudioFile) = SongGroup(members.toList(), emptyMap(), false)

    @Test fun separateTakesNeedExplicitSongWideAction() {
        val best = track("studio", codec = "audio/flac")
        val weaker = track("mp3")
        val live = track("live", title = "Home (Live in London)")
        val cover = track("cover", artist = "Grace")
        val titleOnly = track("unknown", artist = null)
        val g = group(best, weaker, live, cover, titleOnly)
        val safe = suggestKeepers(g)
        assertEquals(setOf("mp3"), safe.selected)
        assertTrue(safe.reasons.getValue("mp3").contains("lossless FLAC"))
        assertEquals(setOf("mp3", "live", "cover", "unknown"), suggestKeepers(g, KeeperMode.PER_SONG).selected)
    }

    @Test fun durationsMustAgreeDirectlyAndBothMustExistUnlessAnIdentifierMatches() {
        val early = track("a", ms = 100000, kbps = 64)
        val middle = track("b", ms = 101900, kbps = 128)
        val late = track("c", ms = 103800, kbps = 320)
        val untimed = track("d", ms = null, kbps = 96)
        val suggestion = suggestKeepers(group(early, middle, late, untimed))
        assertEquals(mapOf("a" to "b"), suggestion.keepersFor)
        val isrc = mapOf("ISRC" to "USABC2400001")
        val identified = track("x", title = "Translated title", artist = null, ms = null, kbps = 64, tags = isrc)
        val master = track("y", codec = "audio/flac", tags = isrc)
        assertEquals(setOf("x"), suggestKeepers(group(identified, master)).selected)
        val conflict = track("z", tags = mapOf("ISRC" to "USABC2400002"))
        assertTrue(suggestKeepers(group(conflict, master)).selected.isEmpty())
        val live = track("live", title = "Home (Live)", tags = isrc)
        assertTrue(suggestKeepers(group(live, master)).selected.isEmpty())
    }

    @Test fun titleOnlyAndPlaceholdersNeverProveTakeIdentity() {
        val unknown = track("a", artist = "<unknown>", codec = "audio/flac")
        assertTrue(suggestKeepers(group(unknown, track("b", artist = "<unknown>"))).selected.isEmpty())
        val untitled = track("a", title = "Track 01", codec = "audio/flac").copy(filename = "track 01.flac", tagTitle = null)
        val untitledMp3 = track("b", title = "Track 01").copy(filename = "track 01.mp3", tagTitle = null)
        assertTrue(suggestKeepers(group(untitled, untitledMp3)).selected.isEmpty())
    }

    @Test fun releaseCreditsCanConnectRipsWithMissingArtistsOrMisspelledTitles() {
        val tags = mapOf("Album" to "Map Room", "Track" to "03/12", "Composer" to "June Downs", "Disc" to "01")
        val high = track("high", title = "Green River", artist = null, codec = "audio/flac", tags = tags)
        val low = track("low", title = "Green River", artist = null, tags = tags + ("Track" to "3"))
        val suggestion = suggestKeepers(group(high, low))
        assertEquals(setOf("low"), suggestion.selected)
        assertTrue(suggestion.reasons.getValue("low").contains("durations within 2 s"))
        for (conflict in listOf(mapOf("Disc" to "2"), mapOf("Track" to "8"), mapOf("Composer" to "Someone Else"))) {
            assertTrue(suggestKeepers(group(high, low.copy(tags = low.tags + conflict))).selected.isEmpty())
        }
        val noSlot = tags - "Track"
        val original = track("best", title = "Green River", codec = "audio/flac", tags = noSlot)
        val typo = track("typo", title = "Gren River", tags = noSlot)
        assertEquals(setOf("typo"), suggestKeepers(group(original, typo)).selected)
        assertTrue(suggestKeepers(group(original, typo.copy(tags = typo.tags - "Album"))).selected.isEmpty())
        val repeats = noSlot + ("Composer" to "Fern")
        assertTrue(suggestKeepers(group(original.copy(tags = original.tags + repeats),
            typo.copy(tags = typo.tags + repeats))).selected.isEmpty())
    }

    @Test fun sameCodecBitrateExplainedButMissingMetadataAndDifferentLossyCodecsStayUnresolved() {
        val high = track("high", kbps = 320)
        val low = track("low", kbps = 128)
        val opus = track("opus", codec = "audio/opus", kbps = 96)
        val unknown = track("unknown", codec = null)
        val almost = track("near", kbps = 316)
        val result = suggestKeepers(group(high, low, opus, unknown, almost))
        assertEquals(setOf("low"), result.selected)
        assertTrue(result.reasons.getValue("low").contains("128 kb/s"))
        assertEquals(setOf("high", "opus", "unknown", "near"), result.unresolved)
    }

    @Test fun doNotOrderByContainerSizeFolderSourceOrFilename() {
        val a = track("a", codec = null, tags = mapOf("Media type" to "audio/mp4"))
        val b = a.copy(id = "b", identity = "b", filename = "lossless.flac", source = "original", folder = "Masters", size = 9999999)
        val result = suggestKeepers(group(a, b))
        assertTrue(result.selected.isEmpty())
        assertEquals(setOf("a","b"), result.unresolved)
    }

    @Test fun losslessResolutionOnlyRanksWhenComparableAndConflictingChannelsStayUnresolved() {
        fun pcm(id: String, depth: Int, rate: Int, channels: Int) = track(id, codec = "audio/raw",
            tags = mapOf("Bit depth" to "$depth", "Sample rate (Hz)" to "$rate", "Channels" to "$channels"))
        val high = pcm("high", 24, 96000, 2)
        val low = pcm("low", 16, 44100, 2)
        assertEquals(setOf("low"), suggestKeepers(group(high, low)).selected)
        assertTrue(suggestKeepers(group(high, pcm("mono", 16, 44100, 1))).selected.isEmpty())
        assertTrue(suggestKeepers(group(high, pcm("mixed", 16, 192000, 2))).selected.isEmpty())
    }

    @Test fun exactCopiesHaveStableKeeperWhileEquallyRankedIndependentFilesStayUnresolved() {
        val first = track("a").copy(digest = "0".repeat(64))
        val copy = first.copy(id = "b", identity = "b", filename = "B.test", folder = "Downloads")
        val tied = track("c")
        val expected = suggestKeepers(group(copy, tied, first))
        assertEquals(mapOf("b" to "a"), expected.keepersFor)
        assertEquals(setOf("a","c"), expected.unresolved)
        assertEquals(expected, suggestKeepers(group(first, copy, tied)))
    }

    @Test fun manualOverridesSurviveBatchesAndSelectingSuggestedKeeperReleasesDependentFiles() {
        val winner = track("winner", codec = "audio/flac")
        val lower = track("lower")
        val first = group(winner, lower)
        val better = track("better", kbps = 320)
        val weaker = track("weaker", kbps = 96)
        val other = group(better, weaker)
        val applied = SelectionDraft().apply(listOf(first, other))
        assertEquals(setOf("lower","weaker"), applied.selected)
        val override = applied.toggle(lower).apply(listOf(first, other))
        assertEquals(mapOf("lower" to false), override.overrides)
        assertEquals(setOf("weaker"), override.selected)
        val keeperChanged = applied.toggle(winner).apply(listOf(first, other))
        assertEquals(setOf("winner","weaker"), keeperChanged.selected)
        assertEquals(setOf("weaker"), keeperChanged.clear(first).selected)
        assertTrue(keeperChanged.clear(first).overrides.isEmpty())
    }

    @Test fun resolvingATiePreservesExplicitKeepChoicesAndDistinctTakes() {
        val first = track("first")
        val second = track("second")
        val pinned = track("pinned")
        val live = track("live", title = "Home (Live)")
        val group = group(first, second, live, pinned)
        val suggestion = suggestKeepers(group)
        val resolved = SelectionDraft().keep(pinned).resolveTie(first, suggestion.tiedPools.getValue(first.identity))
        assertEquals(setOf(second.identity), resolved.selected)
        assertEquals(resolved.selected, resolved.apply(listOf(group)).selected)
        assertFalse(live.identity in resolved.overrides)
    }

    @Test fun rescansAndRegroupingReleaseAffectedSuggestionsOnly() {
        val keeper = track("keep", codec = "audio/flac")
        val loser = track("remove")
        val manual = track("manual")
        val original = SelectionDraft().apply(listOf(group(keeper, loser))).toggle(manual)
        val left = setOf("manual")
        assertEquals(left, original.reconcile(listOf(loser, manual)).selected)
        assertEquals(left, original.reconcile(listOf(keeper.copy(modified = 401), loser, manual)).selected)
        assertEquals(left, original.reconcile(listOf(keeper, loser.copy(size = 101), manual)).selected)
        assertEquals(left, original.reconcile(listOf(keeper, loser, manual), listOf(group(keeper, manual))).selected)
        assertEquals(setOf("remove"), original.reconcile(listOf(keeper, loser, manual.copy(digest = "new"))).selected)
    }

    @Test fun atomicStoreRoundtripValidatesFilesAndKeeperAndIgnoresDamagedData() {
        val keeper = track("k", codec = "audio/flac")
        val loser = track("s")
        val manual = track("m")
        val files = listOf(keeper, loser, manual)
        val draft = SelectionDraft().apply(listOf(group(keeper, loser))).toggle(manual).keep(keeper)
        val file = File(temp.root, "selection.bin")
        val store = SelectionStore(file)
        assertTrue(store.read(files).selected.isEmpty())
        store.write(draft)
        assertEquals(draft.selected, store.read(files.reversed()).selected)
        assertEquals(draft.overrides, store.read(files).overrides)
        assertEquals(setOf("m"), store.read(listOf(loser, manual)).selected)
        assertEquals(setOf("m"), store.read(listOf(loser, manual, keeper.copy(tagTitle = "Other"))).selected)
        val data = file.readBytes()
        file.writeBytes(data.copyOf(data.size / 2))
        assertTrue(store.read(files).selected.isEmpty())
        store.write(SelectionDraft())
        assertTrue(store.read(files).selected.isEmpty())
    }
}
