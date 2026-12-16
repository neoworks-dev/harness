package dev.neoworks.neo

import dev.neoworks.neo.protocol.SessionInfo
import dev.neoworks.neo.sessions.ACTIVE_LINGER_MS
import dev.neoworks.neo.sessions.sidebar
import org.junit.Assert.assertEquals
import org.junit.Test

class SidebarTest {
    private fun session(
        id: String,
        cwd: String = "/w/a",
        at: Long = 0,
        running: Boolean = false,
        asking: Int? = null,
        parent: String? = null,
        unseen: Boolean? = null,
        waitingOn: List<String>? = null,
    ) = SessionInfo(
        id = id, cwd = cwd, createdAt = 0, lastActivity = at, lastSeq = 0,
        state = if (running) "running" else "idle", asking = asking, parent = parent,
        unseen = unseen, waitingOn = waitingOn,
    )

    @Test
    fun activeKeepsWhatWaitsOnTheUserOrEndedAMomentAgo() {
        val now = 100 * 60_000L
        val lists = sidebar(
            listOf(
                session("old", at = 0),
                session("reply", at = 1, unseen = true),
                session("subs", at = 2, waitingOn = listOf("researcher")),
                session("ask", at = 3, asking = 1),
                session("just", at = now - 60_000),
            ),
            emptySet(),
            null,
            now,
        )
        // Asking, then working (waiting on subagents), then a reply not read, then a moment ago.
        assertEquals(listOf("ask", "subs", "reply", "just"), lists.active.map { it.info.id })
        assertEquals(listOf("old"), lists.chats.map { it.info.id })
        val later = sidebar(listOf(session("just", at = now - 60_000)), emptySet(), null, now + ACTIVE_LINGER_MS)
        assertEquals(listOf("just"), later.chats.map { it.info.id })
    }

    @Test
    fun projectsComeFromTheWorkingDirectoriesNewestFirst() {
        val lists = sidebar(
            listOf(session("1", "/w/a", 10), session("2", "/w/b/", 30, running = true), session("3", "/w/a", 20)),
            emptySet(),
            null,
        )
        assertEquals(listOf("b" to 1, "a" to 2), lists.projects.map { it.name to it.chats })
        assertEquals(1, lists.projects.first().busy)
    }

    @Test
    fun chatsInTheHomeDirectoryAreNotProjects() {
        val lists = sidebar(
            listOf(
                session("plain", "/home/moritz", 30),
                session("mac", "/Users/moritz/", 20),
                session("code", "/w/a", 10),
            ),
            emptySet(),
            null,
        )
        assertEquals(listOf("a"), lists.projects.map { it.name })
        assertEquals(1, lists.projects.single().chats)
        // They are still chats: listed with the rest when no project is picked.
        assertEquals(listOf("plain", "mac", "code"), lists.chats.map { it.info.id })
    }

    @Test
    fun aPickedHomeDirectoryPicksNoProject() {
        val lists = sidebar(listOf(session("plain", "/home/moritz", 2), session("code", "/w/a", 1)), emptySet(), "/home/moritz")
        assertEquals(listOf("plain", "code"), lists.chats.map { it.info.id })
    }

    @Test
    fun aPickedProjectListsOnlyItsChats() {
        val lists = sidebar(listOf(session("plain", "/home/moritz", 2), session("code", "/w/a", 1)), emptySet(), "/w/a")
        assertEquals(listOf("code"), lists.chats.map { it.info.id })
    }

    @Test
    fun aChatIsListedOnceFirstPinnedThenActiveThenTheProjects() {
        val lists = sidebar(
            listOf(
                session("pin", at = 1, running = true),
                session("ask", at = 2, asking = 1),
                session("run", at = 5, running = true),
                session("idle", at = 4),
                session("other", "/w/b", at = 3),
            ),
            setOf("pin"),
            "/w/a",
        )
        assertEquals(listOf("pin"), lists.pinned.map { it.info.id })
        assertEquals(listOf("ask", "run"), lists.active.map { it.info.id })
        assertEquals(listOf("idle"), lists.chats.map { it.info.id })
        assertEquals(1, lists.asking)
    }

    @Test
    fun withNoProjectPickedEveryOtherChatIsListed() {
        val lists = sidebar(listOf(session("a", "/w/a", 1), session("b", "/w/b", 2)), emptySet(), null)
        assertEquals(listOf("b", "a"), lists.chats.map { it.info.id })
    }

    @Test
    fun subagentsStayInsideTheirParent() {
        val lists = sidebar(listOf(session("main", at = 1), session("sub", at = 2, running = true, parent = "main")), emptySet(), null)
        assertEquals(listOf("main"), lists.active.map { it.info.id })
        assertEquals(emptyList<String>(), lists.chats.map { it.info.id })
    }
}
