package dev.neoworks.neo

import dev.neoworks.neo.glance.overviewOf
import dev.neoworks.neo.protocol.SessionInfo
import org.junit.Assert.assertEquals
import org.junit.Test

class OverviewTest {
    private fun session(id: String, state: String = "idle", asking: Int = 0, at: Long = 0, parent: String? = null) =
        SessionInfo(id = id, cwd = "/p/$id", createdAt = 0, lastActivity = at, lastSeq = 0, state = state, asking = asking, parent = parent)

    @Test
    fun waitingChatsComeFirstOldestFirstThenRunningNewestFirst() {
        val overview = overviewOf(
            listOf(
                session("run-old", "running", at = 1),
                session("ask-new", "running", asking = 1, at = 9),
                session("run-new", "running", at = 5),
                session("ask-old", asking = 1, at = 2),
                session("idle"),
                session("sub", "running", parent = "run-old"),
            ),
        )
        assertEquals(listOf("ask-old", "ask-new", "run-new", "run-old"), overview.rows.map { it.id })
        assertEquals(3, overview.running)
        assertEquals(2, overview.waiting)
        assertEquals("3 running · 2 waiting", overview.summary)
        assertEquals("ask-old", overview.target)
    }

    @Test
    fun theStatusLineSaysWhatAChatDoesOrThatItWaits() {
        val running = session("r", "running").copy(title = "Fix CI", preview = "\n  Running the tests\nmore")
        val asking = session("a", asking = 1).copy(title = "Deploy", preview = "Deploying")
        val rows = overviewOf(listOf(running, asking)).rows
        assertEquals(listOf("Deploy — waiting for you", "Fix CI — Running the tests"), rows.map { it.line })
    }

    @Test
    fun nothingRunningSaysSo() {
        assertEquals("Nothing running", overviewOf(listOf(session("a"))).summary)
    }
}
