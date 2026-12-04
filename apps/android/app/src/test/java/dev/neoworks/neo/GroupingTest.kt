package dev.neoworks.neo

import dev.neoworks.neo.protocol.SessionInfo
import dev.neoworks.neo.sessions.groupSessions
import dev.neoworks.neo.sessions.shortPath
import org.junit.Assert.assertEquals
import org.junit.Test

class GroupingTest {
    private fun session(id: String, asking: Int? = null, parent: String? = null) = SessionInfo(
        id = id, cwd = "/work", createdAt = 0, lastActivity = 0, lastSeq = 0, state = "idle", asking = asking, parent = parent,
    )

    private fun ids(rows: List<dev.neoworks.neo.sessions.SessionRow>) = rows.map { it.info.id to it.depth }

    @Test
    fun sessionsWaitingForAnAnswerComeFirstAndKeepTheirOrder() {
        val groups = groupSessions(listOf(session("a"), session("b", asking = 1), session("c"), session("d", asking = 2)))
        assertEquals(listOf("b" to 0, "d" to 0), ids(groups.needsAnswer))
        assertEquals(listOf("a" to 0, "c" to 0), ids(groups.others))
    }

    @Test
    fun aSubagentSitsUnderItsParentAndItsQuestionIsTheParentsToo() {
        val groups = groupSessions(
            listOf(session("sub", parent = "main", asking = 1), session("other"), session("main"), session("sub2", parent = "sub")),
        )
        assertEquals(listOf("main" to 0, "sub" to 1, "sub2" to 2), ids(groups.needsAnswer))
        assertEquals(listOf("other" to 0), ids(groups.others))
    }

    @Test
    fun aSubagentWhoseParentIsGoneStandsOnItsOwn() {
        val groups = groupSessions(listOf(session("sub", parent = "gone")))
        assertEquals(listOf("sub" to 0), ids(groups.others))
    }

    @Test
    fun aParentCycleDoesNotLoseSessions() {
        val groups = groupSessions(listOf(session("a", parent = "b"), session("b", parent = "a")))
        assertEquals(setOf("a", "b"), (groups.others + groups.needsAnswer).map { it.info.id }.toSet())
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
}
