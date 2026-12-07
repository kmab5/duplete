package com.kmab.duplete

import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

/** A reproducible offline library with common title words, alternate encodes, and a 160-file song. */
internal fun syntheticSelectionLibrary(): List<AudioFile> {
    val words = "amber anchor arbor arch ash aster atlas bay bell birch bloom blue brook cedar clay cliff cloud coral cove crane crest dune dusk echo elm ember fern field fjord flint frost gale gate glade glass glen grove harbor hazel hill iris jade lake lark leaf light lunar marsh mint moss night oak opal orbit pine plain pond rain reed ridge river rose salt sand shore sky slate snow sound spark stone storm sun tide trail vale violet wave west wind wren".split(" ")
    val random = Random(4471)
    val titles = linkedSetOf<String>()
    while (titles.size < 1920) titles += List(4) { words.random(random) }.joinToString(" ")
    fun track(index: Int, title: String, artist: String, best: Boolean) = AudioFile(
        id = index.toString(), tagTitle = title, filename = "$artist - $title.mp3", folder = "Music", artist = artist,
        tags = mapOf("Title" to title, "Duration (ms)" to "200000", "Codec" to "audio/mpeg",
            "Bitrate (bps)" to if (best) "320000" else "128000"),
    )
    return buildList {
        titles.forEachIndexed { i, title ->
            add(track(i * 2, title, "Artist $i", true))
            add(track(i * 2 + 1, title, "Artist $i", false))
        }
        repeat(160) { i -> add(track(3840 + i, "One shared title", "Cover ${i / 8}", i % 8 == 0)) }
    }
}

class LargeLibraryTest {
    @Test fun boundedSpellingComparisonAgreesWithFullDistanceForEditsAndTranspositions() {
        val random = Random(2060)
        val alphabet = "abcdefghijk"
        repeat(750) {
            val text = List(random.nextInt(4, 22)) { alphabet.random(random) }.joinToString("")
            val changed = StringBuilder(text)
            repeat(random.nextInt(1, 5)) {
                val index = random.nextInt(changed.length)
                when (random.nextInt(4)) {
                    0 -> changed.setCharAt(index, alphabet.random(random))
                    1 -> changed.insert(index, alphabet.random(random))
                    2 -> if (changed.length > 1) changed.deleteCharAt(index)
                    else -> if (index > 0) {
                        val previous = changed[index - 1]
                        changed.setCharAt(index - 1, changed[index])
                        changed.setCharAt(index, previous)
                    }
                }
            }
            val variant = changed.toString()
            val length = minOf(text.length, variant.length)
            val limit = if (length >= 10) 2 else 1
            val expected = text == variant || length >= 4 && fullDistance(text, variant) <= limit
            fun file(title: String) = AudioFile(title, title, "$title.mp3", "", null)
            val reason = pairEvidence(file(text), file(variant), false)
            assertEquals("$text and $variant", expected, text == variant || "Similar title spelling" in reason)
        }
    }

    private fun fullDistance(a: String, b: String): Int {
        val distances = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) distances[i][0] = i
        for (j in 0..b.length) distances[0][j] = j
        for (i in 1..a.length) for (j in 1..b.length) {
            val substitution = if (a[i - 1] == b[j - 1]) 0 else 1
            distances[i][j] = minOf(distances[i - 1][j] + 1, distances[i][j - 1] + 1,
                distances[i - 1][j - 1] + substitution)
            if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) {
                distances[i][j] = minOf(distances[i][j], distances[i - 2][j - 2] + 1)
            }
        }
        return distances[a.length][b.length]
    }

    @Test fun pairedEncodesAndTwentyDifferentCoversKeepTheirBestFiles() {
        val groups = matchSongs(syntheticSelectionLibrary(), emptyMap())
        val largest = groups.maxBy { it.files.size }
        assertEquals(1921, groups.size)
        assertEquals(160, largest.files.size)
        assertTrue(groups.filter { it !== largest }.all { group ->
            group.files.size == 2 && group.files[0].artist == group.files[1].artist
        })
        assertEquals(4000, groups.sumOf { it.files.size })
        val selected = groups.flatMapTo(mutableSetOf()) { suggestKeepers(it).selected }
        val expected = (0 until 4000).filter { if (it < 3840) it % 2 == 1 else (it - 3840) % 8 != 0 }
        assertEquals(expected.map(Int::toString).toSet(), selected)
    }
}
