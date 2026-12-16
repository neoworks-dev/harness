package dev.neoworks.neo

import dev.neoworks.neo.protocol.SessionInfo
import dev.neoworks.neo.sessions.SessionRow
import dev.neoworks.neo.sessions.ago
import dev.neoworks.neo.sessions.groupSessions
import dev.neoworks.neo.sessions.isHome
import dev.neoworks.neo.sessions.projectLabel
import dev.neoworks.neo.sessions.projectName
import dev.neoworks.neo.sessions.shortPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GroupingTest {
    private fun session(id: String, asking: Int? = null, parent: String? = null, running: Boolean = false) = SessionInfo(
        id = id, cwd = "/work", createdAt = 0, lastActivity = 0, lastSeq = 0,
        state = if (running) "running" else "idle", asking = asking, parent = parent,
    )

    private fun ids(rows: List<SessionRow>) = rows.map { it.info.id to it.subagents.map { s -> s.id } }

    @Test
    fun questionsFirstThenWorkThenTheRestEachInOrder() {
        val groups = groupSessions(
            listOf(session("a"), session("b", asking = 1), session("c", running = true), session("d", asking = 2, running = true)),
        )
        assertEquals(listOf("b" to emptyList<String>(), "d" to emptyList()), ids(groups.needsAnswer))
        assertEquals(listOf("c" to emptyList<String>()), ids(groups.working))
        assertEquals(listOf("a" to emptyList<String>()), ids(groups.recent))
    }

    @Test
    fun subagentsFoldIntoTheirParentWithTheirQuestionsAndWork() {
        val groups = groupSessions(
            listOf(
                session("sub", parent = "main", asking = 1),
                session("other"),
                session("main"),
                session("sub2", parent = "sub", running = true),
                session("busy"),
                session("worker", parent = "busy", running = true),
            ),
        )
        assertEquals(listOf("main" to listOf("sub", "sub2")), ids(groups.needsAnswer))
        assertEquals(1, groups.needsAnswer.single().asking)
        assertEquals(listOf("busy" to listOf("worker")), ids(groups.working))
        assertEquals(1, groups.working.single().runningSubagents)
        assertEquals(listOf("other" to emptyList<String>()), ids(groups.recent))
    }

    @Test
    fun aSubagentWhoseParentIsGoneStandsOnItsOwn() {
        val groups = groupSessions(listOf(session("sub", parent = "gone")))
        assertEquals(listOf("sub" to emptyList<String>()), ids(groups.recent))
    }

    @Test
    fun aParentCycleDoesNotLoseSessions() {
        val groups = groupSessions(listOf(session("a", parent = "b"), session("b", parent = "a")))
        val all = (groups.needsAnswer + groups.working + groups.recent).flatMap { listOf(it.info.id) + it.subagents.map { s -> s.id } }
        assertEquals(setOf("a", "b"), all.toSet())
    }

    @Test
    fun aWorkingDirectoryIsShortened() {
        assertEquals("~", shortPath("/home/moritz"))
        assertEquals("~/neo", shortPath("/home/moritz/neo"))
        assertEquals("…/neoworks/harness", shortPath("/home/moritz/Documents/neoworks/harness"))
        assertEquals("…/c/d", shortPath("/a/b/c/d/"))
        assertEquals("/work", shortPath("/work"))
        assertEquals("/", shortPath("/"))
    }

    @Test
    fun theProjectIsTheDirectorysLastName() {
        assertEquals("harness", projectName("/home/moritz/Documents/neoworks/harness/"))
        assertEquals("~", projectName("/home/moritz"))
        assertEquals("/", projectName("/"))
    }

    @Test
    fun onlyAUsersHomeDirectoryIsHome() {
        assertTrue(isHome("/home/moritz"))
        assertTrue(isHome("/Users/moritz/"))
        assertFalse(isHome("/home/moritz/neo"))
        assertFalse(isHome("/home"))
        assertFalse(isHome("/"))
        assertFalse(isHome("/work"))
        // A general chat has no project to name.
        assertNull(projectLabel("/home/moritz"))
        assertEquals("harness", projectLabel("/home/moritz/harness"))
    }

    @Test
    fun agoIsShort() {
        val now = 10_000_000_000L
        assertEquals("now", ago(now - 30_000, now))
        assertEquals("5m", ago(now - 5 * 60_000, now))
        assertEquals("3h", ago(now - 3 * 3_600_000, now))
        assertEquals("2d", ago(now - 2 * 86_400_000L, now))
        assertEquals("now", ago(now + 5_000, now))
    }
}
