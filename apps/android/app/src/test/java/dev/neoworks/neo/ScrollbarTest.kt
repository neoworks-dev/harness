package dev.neoworks.neo

import dev.neoworks.neo.session.rowAt
import dev.neoworks.neo.session.thumbAt
import org.junit.Assert.assertEquals
import org.junit.Test

class ScrollbarTest {
    @Test
    fun theThumbIsAtTheBottomForTheNewestAndAtTheTopForTheOldest() {
        // 100 rows, 10 on screen: the newest at the bottom is row 0.
        assertEquals(1f, thumbAt(first = 0f, visible = 10f, total = 100), 0.001f)
        assertEquals(0f, thumbAt(first = 90f, visible = 10f, total = 100), 0.001f)
        assertEquals(0.5f, thumbAt(first = 45f, visible = 10f, total = 100), 0.001f)
        // All on screen: nothing to scroll, the thumb rests at the bottom.
        assertEquals(1f, thumbAt(first = 0f, visible = 5f, total = 5), 0.001f)
    }

    @Test
    fun partWayThroughATallRowMovesTheThumbPartWay() {
        val start = thumbAt(first = 45f, visible = 10f, total = 100)
        val halfway = thumbAt(first = 45.5f, visible = 10f, total = 100)
        val next = thumbAt(first = 46f, visible = 10f, total = 100)
        assertEquals((start + next) / 2, halfway, 0.0001f)
    }

    @Test
    fun draggingTheThumbPicksTheRowItStandsFor() {
        assertEquals(0, rowAt(1f, visible = 10f, total = 100))
        assertEquals(90, rowAt(0f, visible = 10f, total = 100))
        assertEquals(45, rowAt(0.5f, visible = 10f, total = 100))
        // Past the ends of the track it stays at the ends.
        assertEquals(90, rowAt(-0.3f, visible = 10f, total = 100))
        assertEquals(0, rowAt(1.4f, visible = 10f, total = 100))
        // Where the thumb is drawn is where a drag there leads.
        assertEquals(30, rowAt(thumbAt(30f, 10f, 100), 10f, 100))
    }
}
