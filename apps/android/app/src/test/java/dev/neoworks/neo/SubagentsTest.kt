package dev.neoworks.neo

import dev.neoworks.neo.protocol.Incoming
import dev.neoworks.neo.session.SessionState
import dev.neoworks.neo.session.SessionViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubagentsTest {
    private fun event(session: String, ts: Long, json: String) =
        Incoming.parse("""{"topic":"session.events","payload":{"session":"$session","seq":1,"ts":$ts,"event":$json}}""")!!

    @Test
    fun subagentsAreFollowedFromTheLogNewestFirst() {
        var state = SessionState("s")
        val frames = listOf(
            event("s", 1000, """{"type":"subagent_started","id":"d1","agent":"claude/1a2b","name":"Explore","task":"find it","native":true}"""),
            event("s", 2000, """{"type":"subagent_started","id":"d2","agent":"neo","task":"review"}"""),
            event("s", 4000, """{"type":"subagent_ended","id":"d1","stopReason":"end_turn"}"""),
            event("other", 5000, """{"type":"subagent_started","id":"x","agent":"neo"}"""),
            // A replayed start is not counted twice.
            event("s", 1000, """{"type":"subagent_started","id":"d1","agent":"claude/1a2b"}"""),
        )
        for (frame in frames) state = SessionViewModel.reduce(state, frame)
        assertEquals(listOf("d2", "d1"), state.subagents.map { it.subagent.id })
        assertTrue(state.subagents[0].running)
        assertFalse(state.subagents[1].running)
        assertEquals(3000L, state.subagents[1].endedAt!! - state.subagents[1].startedAt)
        assertEquals("Explore", state.subagents[1].subagent.name)
    }

    @Test
    fun otherEventTypesInTheLogAreNotSubagents() {
        val frame = event("s", 1, """{"type":"agent_message_chunk","messageId":"m","text":"hi"}""")
        assertTrue(frame is Incoming.Other)
    }
}
