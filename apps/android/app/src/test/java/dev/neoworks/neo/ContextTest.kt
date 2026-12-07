package dev.neoworks.neo

import dev.neoworks.neo.protocol.ContextBreakdown
import dev.neoworks.neo.protocol.ContextItem
import dev.neoworks.neo.protocol.ContextPart
import dev.neoworks.neo.protocol.Incoming
import org.junit.Assert.assertEquals
import org.junit.Test

class ContextTest {
    @Test
    fun theBreakdownIsRead() {
        val reply = Incoming.parse(
            """{"topic":"session.context_result","id":"4","payload":{"used":900,"size":1000,"since":"compaction",""" +
                """"parts":[{"kind":"system","tokens":600,"count":0},{"kind":"read","tokens":300,"count":2}],""" +
                """"largest":[{"kind":"read","label":"Read a.ts","tokens":250,"seq":7}]}}""",
        )
        val expected = ContextBreakdown(
            used = 900,
            size = 1000,
            since = "compaction",
            parts = listOf(ContextPart("system", 600, 0), ContextPart("read", 300, 2)),
            largest = listOf(ContextItem("read", "Read a.ts", 250, 7)),
        )
        assertEquals(Incoming.ContextResult("4", expected), reply)
    }
}
