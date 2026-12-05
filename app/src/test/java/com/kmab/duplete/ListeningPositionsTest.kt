package com.kmab.duplete

import org.junit.Assert.assertEquals
import org.junit.Test

class ListeningPositionsTest {
    @Test fun linkedSwitchCarriesTimeAndShorterTakeStopsAtEnd() {
        val positions = ListeningPositions()
        assertEquals(0L, positions.switch(null, 9000, "a"))
        assertEquals(9000L, positions.switch("a", 9000, "b"))
        assertEquals(3500L, limitPosition(9000, 3500))
    }

    @Test fun independentSwitchRestoresEachTakeEvenAfterChangingPair() {
        val positions = ListeningPositions().apply { linked = false }
        assertEquals(0L, positions.switch("a", 6000, "b"))
        assertEquals(6000L, positions.switch("b", 12000, "a"))
        assertEquals(0L, positions.switch("a", 7100, "c"))
        assertEquals(12000L, positions.switch("c", 2000, "b"))
        positions.clear()
        assertEquals(0L, positions.switch(null, 0, "a"))
    }

    @Test fun switchingModeUsesCurrentPositionOrLastBookmarkImmediately() {
        val positions = ListeningPositions()
        positions.switch("a", 3000, "b")
        positions.linked = false
        assertEquals(3000L, positions.switch("b", 8000, "a"))
        positions.linked = true
        assertEquals(12000L, positions.switch("a", 12000, "b"))
        assertEquals(0L, limitPosition(-5000, 15000))
    }
}
