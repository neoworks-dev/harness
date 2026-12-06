package dev.neoworks.neo

import dev.neoworks.neo.protocol.Incoming
import dev.neoworks.neo.protocol.SearchHit
import dev.neoworks.neo.protocol.SessionInfo
import dev.neoworks.neo.sessions.groupHits
import dev.neoworks.neo.sessions.snippetRuns
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SearchTest {
    private fun hit(session: String, seq: Long) = SearchHit(session, seq, "agent", 0, "…")

    @Test
    fun hitsAreGroupedByChatBestFirstAFewEach() {
        val sessions = listOf(SessionInfo(id = "a", cwd = "/a", createdAt = 0, lastActivity = 0, lastSeq = 0, state = "idle"))
        val groups = groupHits(listOf(hit("b", 1), hit("a", 2), hit("b", 3), hit("b", 4), hit("b", 5)), sessions)
        assertEquals(listOf("b", "a"), groups.map { it.session })
        assertEquals(3, groups[0].hits.size)
        assertNull(groups[0].info)
        assertEquals("a", groups[1].info?.id)
    }

    @Test
    fun matchedWordsAreSetOff() {
        assertEquals(
            listOf("in " to false, "Kotlin" to true, " with " to false, "Glance" to true),
            snippetRuns("in [Kotlin] with [Glance]"),
        )
        assertEquals(listOf("an [open bracket" to false), snippetRuns("an [open bracket"))
    }

    @Test
    fun theReplyIsRead() {
        val reply = Incoming.parse(
            """{"topic":"session.search_result","id":"7","payload":{"hits":[{"session":"s","seq":3,"kind":"user","ts":1,"snippet":"[x]"}]}}""",
        )
        assertEquals(Incoming.SearchResult("7", listOf(SearchHit("s", 3, "user", 1, "[x]"))), reply)
    }
}
