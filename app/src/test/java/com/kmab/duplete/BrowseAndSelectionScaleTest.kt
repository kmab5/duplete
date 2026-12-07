package com.kmab.duplete

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class BrowseAndSelectionScaleTest {
    private val files by lazy {
        List(8192) { index ->
            AudioFile(id = "clip-$index", tagTitle = "Song $index", filename = "clip-$index.flac",
                folder = "Archive/", artist = "Orchestra",
                tags = mapOf("Publisher" to if (index % 512 == 0) "Beacon" else "Other"),
                size = if (index == 0) null else 30L)
        }
    }

    @Test fun searchKeepsOrderAndCombinesFieldsAcrossEightThousandRecordings() = runBlocking {
        val expected = files.filterIndexed { index, _ -> index % 512 == 0 }
        val hits = searchBrowsePage(files, emptyList(), false, searchTerms("beACOn archive"), "All")
        assertEquals(expected, hits.files)
        val same = files[0].copy(digest = "same")
        val duplicate = files[1].copy(digest = "same")
        val exact = SongGroup(listOf(same, duplicate), emptyMap(), false)
        val others = SongGroup(files, emptyMap(), true)
        val groups = listOf(others, exact)
        assertEquals(listOf(exact), searchBrowsePage(files, groups, true, listOf("beacon"), "Exact copies").groups)
        assertEquals(listOf(others), searchBrowsePage(files, groups, true, listOf("beacon"), "Edited").groups)
    }

    @Test fun rapidSparseSelectionsVisitOnlyTheMarkedFiles() {
        val index = SelectionSizes(listOf(SongGroup(files, emptyMap(), false)))
        var visits = 0
        repeat(256) { step ->
            val marks = setOf("clip-0", "clip-${step + 1}")
            val counted = object : Set<String> by marks {
                override fun contains(element: String): Boolean {
                    visits++
                    return element in marks
                }

                override fun iterator(): Iterator<String> {
                    val source = marks.iterator()
                    return object : Iterator<String> by source {
                        override fun next(): String {
                            visits++
                            return source.next()
                        }
                    }
                }
            }
            assertEquals(SelectionTotals(2, files.size - 2, 30L, 1), index.count(counted))
        }
        assertEquals(512, visits)
    }

    @Test fun groupTotalsIgnoreSelectionsInOtherGroupsAndCountZeroByteFiles() {
        val empty = files.first().copy(size = 0)
        val group = SongGroup(listOf(empty, files[1]), emptyMap(), false)
        val index = SelectionSizes(listOf(group))
        assertEquals(SelectionTotals(1, 1, 0L, 0), index.count(setOf(empty.id, "outside", "another")))
    }
}
