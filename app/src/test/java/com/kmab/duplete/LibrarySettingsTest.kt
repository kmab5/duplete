package com.kmab.duplete

import org.junit.Assert.assertEquals
import org.junit.Test

class LibrarySettingsTest {
    private val first = AudioFile("one", "Alpha", "z.mp3", "B/", null)
    private val second = AudioFile("two", "Beta", "a.mp3", "A/", null)
    private val files = listOf(first, second)

    @Test fun switchesSortWithoutRemovingEitherFile() {
        assertEquals(files, LibrarySettings().arrange(files))
        for (order in listOf(LibraryOrder.Filename, LibraryOrder.Folder)) {
            assertEquals(listOf(second, first), LibrarySettings(order = order).arrange(files))
            assertEquals(files, LibrarySettings(order = order, descending = true).arrange(files))
        }
        assertEquals(listOf(second, first), LibrarySettings(descending = true).arrange(files))
    }
}
