package dev.neoworks.neo

import dev.neoworks.neo.protocol.Incoming
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BranchTest {
    private val info = """{"id":"s2","cwd":"/w","createdAt":0,"lastActivity":0,"lastSeq":3,"state":"idle"}"""

    @Test
    fun theBranchAndWhatToWriteAgainAreRead() {
        val reply = Incoming.parse("""{"topic":"session.branched","id":"9","payload":{"session":$info,"draft":"try again"}}""")
        reply as Incoming.Branched
        assertEquals("9", reply.id)
        assertEquals("s2", reply.session.id)
        assertEquals("try again", reply.draft)
    }

    @Test
    fun aBranchAtAReplyHasNothingToWriteAgain() {
        val reply = Incoming.parse("""{"topic":"session.branched","id":"9","payload":{"session":$info}}""") as Incoming.Branched
        assertNull(reply.draft)
    }
}
