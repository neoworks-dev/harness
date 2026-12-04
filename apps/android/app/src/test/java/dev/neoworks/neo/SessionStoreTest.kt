package dev.neoworks.neo

import dev.neoworks.neo.protocol.SessionInfo
import dev.neoworks.neo.sessions.SessionEvent
import dev.neoworks.neo.sessions.SessionStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SessionStoreTest {
    private fun session(id: String, activity: Long = 1, state: String = "idle", asking: Int? = null) =
        SessionInfo(id = id, cwd = "/x", createdAt = 0, lastActivity = activity, lastSeq = 1, state = state, asking = asking)

    private fun TestScope.record(store: SessionStore): MutableList<SessionEvent> {
        val seen = mutableListOf<SessionEvent>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { store.events.toList(seen) }
        return seen
    }

    @Test
    fun listsNewestActivityFirst() {
        val store = SessionStore()
        store.replaceAll(listOf(session("a", 1), session("b", 3), session("c", 2)))
        assertEquals(listOf("b", "c", "a"), store.sessions.value.map { it.id })
        assertTrue(store.loaded.value)
    }

    @Test
    fun aChangeReplacesTheSessionAndReorders() {
        val store = SessionStore()
        store.replaceAll(listOf(session("a", 1), session("b", 3)))
        store.put(session("a", 9, state = "running"))
        assertEquals(listOf("a", "b"), store.sessions.value.map { it.id })
        assertTrue(store.get("a")!!.running)
    }

    @Test
    fun removingDropsIt() {
        val store = SessionStore()
        store.replaceAll(listOf(session("a"), session("b")))
        store.remove("a")
        assertEquals(listOf("b"), store.sessions.value.map { it.id })
        assertNull(store.get("a"))
    }

    @Test
    fun aNewFullListReplacesEverything() {
        val store = SessionStore()
        store.replaceAll(listOf(session("a"), session("b")))
        store.replaceAll(listOf(session("b"), session("c")))
        assertEquals(setOf("b", "c"), store.sessions.value.map { it.id }.toSet())
    }

    @Test
    fun clearForgetsEverythingAndTheLoadedMark() {
        val store = SessionStore()
        store.replaceAll(listOf(session("a")))
        store.clear()
        assertTrue(store.sessions.value.isEmpty())
        assertFalse(store.loaded.value)
    }

    @Test
    fun theFirstListIsSilent() = runTest {
        val store = SessionStore()
        val seen = record(store)
        store.replaceAll(listOf(session("a", asking = 1)))
        assertTrue(seen.isEmpty())
    }

    @Test
    fun changesAfterTheFirstListCarryWhatWasThereBefore() = runTest {
        val store = SessionStore()
        store.replaceAll(listOf(session("a", state = "running")))
        val seen = record(store)
        store.put(session("a", state = "idle"))
        val event = seen.single() as SessionEvent.Changed
        assertTrue(event.old!!.running)
        assertFalse(event.session.running)
    }

    @Test
    fun aSessionNeverHeldArrivesWithoutAnOld() = runTest {
        val store = SessionStore()
        store.replaceAll(emptyList())
        val seen = record(store)
        store.put(session("new"))
        assertNull((seen.single() as SessionEvent.Changed).old)
    }

    @Test
    fun aRepeatedIdenticalChangeIsNoEvent() = runTest {
        val store = SessionStore()
        store.replaceAll(listOf(session("a")))
        val seen = record(store)
        store.put(session("a"))
        assertTrue(seen.isEmpty())
    }

    @Test
    fun aLaterListReportsWhatHappenedWhileAway() = runTest {
        val store = SessionStore()
        store.replaceAll(listOf(session("a"), session("gone"), session("same")))
        val seen = record(store)
        store.replaceAll(listOf(session("a", asking = 1), session("same"), session("fresh")))
        val changed = seen.filterIsInstance<SessionEvent.Changed>().associateBy { it.id }
        assertEquals(setOf("a", "fresh"), changed.keys)
        assertNull(changed.getValue("a").old!!.asking)
        assertEquals(1, changed.getValue("a").session.asking)
        assertEquals(listOf("gone"), seen.filterIsInstance<SessionEvent.Removed>().map { it.id })
    }

    @Test
    fun removalIsAnEvent() = runTest {
        val store = SessionStore()
        store.replaceAll(listOf(session("a")))
        val seen = record(store)
        store.remove("a")
        assertEquals(listOf("a"), seen.map { it.id })
        assertTrue(seen.single() is SessionEvent.Removed)
    }
}
