package dev.neoworks.neo

import dev.neoworks.neo.notify.PROMPT_GRACE_MS
import dev.neoworks.neo.notify.Prompt
import dev.neoworks.neo.notify.Prompts
import dev.neoworks.neo.notify.afterChange
import dev.neoworks.neo.notify.afterPrompt
import dev.neoworks.neo.notify.findQuestion
import dev.neoworks.neo.notify.liveChats
import dev.neoworks.neo.notify.liveOf
import dev.neoworks.neo.notify.needsUnlock
import dev.neoworks.neo.notify.progressOf
import dev.neoworks.neo.protocol.ButtonComponent
import dev.neoworks.neo.protocol.RowComponent
import dev.neoworks.neo.protocol.SessionInfo
import dev.neoworks.neo.protocol.StackComponent
import dev.neoworks.neo.protocol.ViewItem
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LockScreenLiveTest {
    private fun permit(label: String, option: String) =
        ButtonComponent(label, "neo.permit", buildJsonObject { put("id", "r1"); put("option", option) })

    private fun answers(vararg buttons: ButtonComponent) = findQuestion(
        listOf(
            ViewItem(
                ref = "p-1", kind = "tool", label = "Run ls", state = "pending",
                component = StackComponent(children = listOf(RowComponent(children = buttons.toList()))),
            ),
        ),
    )!!.answers

    private fun session(id: String, running: Boolean = false, asking: Int? = null, parent: String? = null, last: Long = 1, preview: String? = null) =
        SessionInfo(
            id = id, cwd = "/p/$id", createdAt = 0, lastActivity = last, lastSeq = 0,
            state = if (running) "running" else "idle", asking = asking, parent = parent, preview = preview,
        )

    // ---- the lock screen ----

    @Test
    fun onlyTheNoIsAnsweredWithoutUnlocking() {
        val offered = answers(permit("Allow", "allow"), permit("Deny", "deny"))
        assertEquals(listOf(true, false), offered.map { it.needsUnlock() })
    }

    @Test
    fun rejectingInOtherWordsDoesNotAskToUnlockEither() {
        val offered = answers(permit("Allow once", "allow_once"), permit("Reject", "reject_once"))
        assertTrue(offered[0].needsUnlock())
        assertFalse(offered[1].needsUnlock())
    }

    @Test
    fun anOptionThatIsNotKnownToBeANoNeedsTheUnlock() {
        val offered = answers(permit("Maybe later", "defer"), permit("Go", "go"))
        assertTrue(offered.all { it.needsUnlock() })
    }

    // ---- chats prompted from the phone ----

    @Test
    fun aPromptIsMarkedAndKeepsItsFirstStartWhileItsTurnRuns() {
        val marks = emptyMap<String, Prompt>().afterPrompt("a", 100)
        assertEquals(Prompt(100), marks["a"])
        assertEquals(Prompt(100), marks.afterPrompt("a", 200)["a"])
    }

    @Test
    fun theMarkEndsWithTheTurnItWasSeenRunning() {
        var marks: Prompts = emptyMap<String, Prompt>().afterPrompt("a", 0)
        // Idle at first: the prompt is on its way.
        marks = marks.afterChange(session("a"), 500)
        assertEquals(Prompt(0, seenRunning = false), marks["a"])
        marks = marks.afterChange(session("a", running = true), 1_000)
        assertEquals(Prompt(0, seenRunning = true), marks["a"])
        marks = marks.afterChange(session("a", running = true), 2_000)
        assertTrue("a" in marks)
        marks = marks.afterChange(session("a"), 3_000)
        assertFalse("a" in marks)
    }

    @Test
    fun aPromptThatNeverRanIsNotTakenForALaterTurnFromTheDesktop() {
        val marks = emptyMap<String, Prompt>().afterPrompt("a", 0)
        assertFalse("a" in marks.afterChange(session("a", running = true), PROMPT_GRACE_MS + 1))
        // A new prompt replaces the stale one.
        assertEquals(Prompt(PROMPT_GRACE_MS + 5), marks.afterPrompt("a", PROMPT_GRACE_MS + 5)["a"])
    }

    @Test
    fun onlyRunningPromptedChatsOffScreenGetALiveNotification() {
        val sessions = listOf(
            session("a", running = true), session("b", running = true), session("c", running = true, asking = 1),
            session("d"), session("e", running = true, parent = "a"),
        )
        val marks = listOf("a", "c", "d", "e").associateWith { Prompt(0, true) }
        assertEquals(listOf("a"), liveChats(sessions, marks, visible = false, foreground = null).map { it.id })
        // "b" was started on the desktop; "a" is the one on screen; with the app on screen none.
        assertTrue(liveChats(sessions, marks, visible = false, foreground = "a").isEmpty())
        assertTrue(liveChats(sessions, marks, visible = true, foreground = null).isEmpty())
    }

    @Test
    fun theLiveNotificationHasTheStartAndTheChatsLatestLine() {
        val sessions = listOf(session("a", running = true, preview = "Reading the code"))
        val live = liveOf(sessions, emptyMap(), mapOf("a" to Prompt(1_234, true)), visible = false, foreground = null).single()
        assertEquals("a", live.session)
        assertEquals("Reading the code", live.line)
        assertEquals(1_234L, live.startedAt)
        assertNull(liveOf(listOf(session("a", running = true)), emptyMap(), mapOf("a" to Prompt(0, true)), false, null).single().line)
    }

    @Test
    fun aChatWithItsOwnLiveNotificationIsLeftOutOfTheSharedOne() {
        val sessions = listOf(session("a", running = true, last = 5), session("b", running = true, last = 1))
        assertEquals("a", progressOf(sessions, emptyMap(), false, null)!!.session)
        assertEquals("b", progressOf(sessions, emptyMap(), false, null, exclude = setOf("a"))!!.session)
        assertNull(progressOf(sessions, emptyMap(), false, null, exclude = setOf("a", "b")))
    }
}
