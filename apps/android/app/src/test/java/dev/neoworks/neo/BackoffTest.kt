package dev.neoworks.neo

import dev.neoworks.neo.bus.Backoff
import dev.neoworks.neo.bus.NetworkReaction
import dev.neoworks.neo.bus.NetworkTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackoffTest {
    private val plain = Backoff(baseMs = 1_000, maxMs = 30_000, jitter = 0.0)

    @Test
    fun doublesFromTheBaseUpToTheCap() {
        val waits = (0..7).map { plain.delayMs(it) }
        assertEquals(listOf(1_000L, 2_000, 4_000, 8_000, 16_000, 30_000, 30_000, 30_000), waits)
    }

    @Test
    fun jitterStaysWithinItsSpreadAndNeverPassesTheCap() {
        val backoff = Backoff(baseMs = 1_000, maxMs = 30_000, jitter = 0.25)
        for (attempt in 0..40) {
            for (random in listOf(0.0, 0.3, 0.999)) {
                val wait = backoff.delayMs(attempt, random)
                val exponential = minOf(30_000.0, 1_000 * Math.pow(2.0, minOf(attempt, 30).toDouble()))
                assertTrue(wait >= exponential * 0.75 - 1)
                assertTrue(wait <= 30_000)
                assertTrue(wait <= exponential * 1.25 + 1)
            }
        }
    }

    @Test
    fun jitterSpreadsTheWaitsOfTheSameAttempt() {
        val backoff = Backoff(jitter = 0.25)
        assertTrue(backoff.delayMs(2, 0.0) < backoff.delayMs(2, 0.99))
    }

    @Test
    fun aHugeAttemptCountDoesNotOverflow() {
        assertEquals(30_000L, plain.delayMs(Int.MAX_VALUE))
    }
}

class NetworkTrackerTest {
    @Test
    fun theFirstNetworkOnlyHurriesAWait() {
        assertEquals(NetworkReaction.Wake, NetworkTracker().available("wifi"))
    }

    @Test
    fun theSameNetworkAgainChangesNothing() {
        val tracker = NetworkTracker()
        tracker.available("wifi")
        assertEquals(NetworkReaction.None, tracker.available("wifi"))
    }

    @Test
    fun anotherNetworkDropsTheConnection() {
        val tracker = NetworkTracker()
        tracker.available("wifi")
        assertEquals(NetworkReaction.Force, tracker.available("cell"))
    }

    @Test
    fun aNetworkComingBackAfterALossDropsTheConnection() {
        val tracker = NetworkTracker()
        tracker.available("wifi")
        tracker.lost("wifi")
        assertEquals(NetworkReaction.Force, tracker.available("wifi"))
    }

    @Test
    fun losingAnOlderNetworkKeepsTheCurrentOne() {
        val tracker = NetworkTracker()
        tracker.available("wifi")
        tracker.available("cell")
        tracker.lost("wifi")
        assertEquals(NetworkReaction.None, tracker.available("cell"))
    }
}
