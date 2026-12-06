package dev.neoworks.neo

import dev.neoworks.neo.session.rowAt
import dev.neoworks.neo.session.thumbAt
import dev.neoworks.neo.session.thumbShare
import org.junit.Assert.assertEquals
import org.junit.Test

class ScrollbarTest {
    @Test
    fun theThumbIsAtTheBottomForTheNewestAndAtTheTopForTheOldest() {
        // 100 rows, 10 on screen: the newest at the bottom is row 0.
        assertEquals(1f, thumbAt(first = 0, visible = 10, total = 100), 0.001f)
        assertEquals(0f, thumbAt(first = 90, visible = 10, total = 100), 0.001f)
        assertEquals(0.5f, thumbAt(first = 45, visible = 10, total = 100), 0.001f)
        // All on screen: nothing to scroll, the thumb rests at the bottom.
        assertEquals(1f, thumbAt(first = 0, visible = 5, total = 5), 0.001f)
    }

    @Test
    fun draggingTheThumbPicksTheRowItStandsFor() {
        assertEquals(0, rowAt(1f, visible = 10, total = 100))
        assertEquals(90, rowAt(0f, visible = 10, total = 100))
        assertEquals(45, rowAt(0.5f, visible = 10, total = 100))
        // Past the ends of the track it stays at the ends.
        assertEquals(90, rowAt(-0.3f, visible = 10, total = 100))
        assertEquals(0, rowAt(1.4f, visible = 10, total = 100))
        // Where the thumb is drawn is where a drag there leads.
        assertEquals(30, rowAt(thumbAt(30, 10, 100), 10, 100))
    }

    @Test
    fun theThumbIsWhatIsOnScreenOfAllButNeverASliver() {
        assertEquals(0.5f, thumbShare(visible = 10, total = 20), 0.001f)
        assertEquals(0.08f, thumbShare(visible = 1, total = 1000), 0.001f)
    }
}
