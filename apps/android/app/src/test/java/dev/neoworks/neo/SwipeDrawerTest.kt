package dev.neoworks.neo

import dev.neoworks.neo.home.settlesOpen
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SwipeDrawerTest {
    @Test
    fun aFlingDecidesByItsDirectionHoweverFarTheDrawerIs() {
        assertTrue(settlesOpen(fraction = 0.1f, velocity = 2_000f))
        assertFalse(settlesOpen(fraction = 0.9f, velocity = -2_000f))
    }

    @Test
    fun aSlowLetGoSettlesOnTheNearerSide() {
        assertTrue(settlesOpen(fraction = 0.6f, velocity = 100f))
        assertTrue(settlesOpen(fraction = 0.6f, velocity = -100f))
        assertFalse(settlesOpen(fraction = 0.4f, velocity = 100f))
    }
}
