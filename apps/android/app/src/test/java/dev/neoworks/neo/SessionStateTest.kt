package dev.neoworks.neo

import dev.neoworks.neo.protocol.Incoming
import dev.neoworks.neo.protocol.ParagraphBlock
import dev.neoworks.neo.protocol.SessionInfo
import dev.neoworks.neo.protocol.SetViewOp
import dev.neoworks.neo.protocol.Span
import dev.neoworks.neo.protocol.TextComponent
import dev.neoworks.neo.protocol.ViewItem
import dev.neoworks.neo.protocol.ViewPatch
import dev.neoworks.neo.protocol.ViewSnapshot
import dev.neoworks.neo.session.SessionState
import dev.neoworks.neo.session.SessionViewModel.Companion.reduce
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class SessionStateTest {
    private fun item(ref: String) = ViewItem(ref, "agent", component = TextComponent(blocks = listOf(ParagraphBlock(listOf(Span(ref))))))
    private fun snapshot(seq: Long, vararg refs: String, session: String = "s", agent: String? = null) =
        Incoming.Snapshot("a1", ViewSnapshot(session, agent, seq, refs.map(::item)))
    private fun patch(seq: Long, ref: String) =
        Incoming.Patch(ViewPatch("s", seq = seq, ops = listOf(SetViewOp(item(ref), appended = true))))

    private val empty = SessionState("s")

    @Test
    fun theSnapshotOpensTheViewAndPatchesFollow() {
        val state = listOf(snapshot(5, "a"), patch(6, "b")).fold(empty, ::reduce)
        assertEquals(listOf("a", "b"), state.view!!.items.map { it.ref })
        assertEquals(6, state.view!!.seq)
    }

    @Test
    fun aPatchBeforeAnySnapshotIsIgnored() {
        assertNull(reduce(empty, patch(1, "a")).view)
    }

    @Test
    fun aNewSnapshotReplacesTheHeldViewAndEndsStale() {
        val before = reduce(empty, snapshot(5, "a", "b")).copy(stale = true)
        val state = reduce(before, snapshot(9, "c"))
        assertEquals(listOf("c"), state.view!!.items.map { it.ref })
        assertEquals(9, state.view!!.seq)
        assertFalse(state.stale)
    }

    @Test
    fun theSnapshotAndTheFirstPatchInOrderBothLand() {
        // The new subscription's snapshot, then a patch right behind it: neither is lost.
        val stale = reduce(empty, snapshot(5, "a")).copy(stale = true)
        val state = listOf(snapshot(8, "a", "b"), patch(9, "c")).fold(stale, ::reduce)
        assertEquals(listOf("a", "b", "c"), state.view!!.items.map { it.ref })
    }

    @Test
    fun whileStaleNothingLiveReachesTheOldView() {
        val stale = reduce(empty, snapshot(5, "a")).copy(stale = true)
        assertSame(stale, reduce(stale, patch(6, "b")))
    }

    @Test
    fun otherSessionsAndPerAgentViewsAreNotThisView() {
        val held = reduce(empty, snapshot(5, "a"))
        assertSame(held, reduce(held, snapshot(9, "x", session = "other")))
        assertSame(held, reduce(held, snapshot(9, "x", agent = "sub")))
    }

    @Test
    fun theInfoFollowsItsOwnSessionOnly() {
        fun info(id: String) = SessionInfo(id, null, "/x", 0, 0, 0, "running")
        assertEquals("s", reduce(empty, Incoming.SessionChanged(info("s"))).info?.id)
        assertNull(reduce(empty, Incoming.SessionChanged(info("t"))).info)
    }
}
