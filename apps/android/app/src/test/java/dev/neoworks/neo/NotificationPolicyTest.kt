package dev.neoworks.neo

import dev.neoworks.neo.notify.NoteAction
import dev.neoworks.neo.notify.NoteKind
import dev.neoworks.neo.notify.NotificationPolicy.decide
import dev.neoworks.neo.notify.displayTitle
import dev.neoworks.neo.protocol.SessionInfo
import org.junit.Assert.assertEquals
import org.junit.Test

class NotificationPolicyTest {
    private fun session(
        id: String = "s1",
        state: String = "idle",
        asking: Int? = null,
        parent: String? = null,
        title: String? = null,
    ) = SessionInfo(
        id = id, title = title, cwd = "/home/me/project", createdAt = 1, lastActivity = 2, lastSeq = 3,
        state = state, asking = asking, parent = parent,
    )

    @Test
    fun aRisingAskingCountNotifies() {
        val action = decide(session(state = "running"), session(state = "running", asking = 1), foreground = null, posted = null)
        assertEquals(NoteAction.Post(NoteKind.Asking), action)
    }

    @Test
    fun anotherQuestionOnTopOfOpenOnesNotifiesAgain() {
        val action = decide(session(asking = 1), session(asking = 2), foreground = null, posted = NoteKind.Asking)
        assertEquals(NoteAction.Post(NoteKind.Asking), action)
    }

    @Test
    fun aSessionFirstSeenAskingNotifies() {
        assertEquals(NoteAction.Post(NoteKind.Asking), decide(null, session(asking = 1), null, null))
    }

    @Test
    fun theSameQuestionsStillOpenDoNotNotifyAgain() {
        val action = decide(session(state = "running", asking = 1), session(state = "running", asking = 1), null, NoteKind.Asking)
        assertEquals(NoteAction.None, action)
    }

    @Test
    fun answeringClearsTheQuestionNotification() {
        val action = decide(session(state = "running", asking = 1), session(state = "running"), null, NoteKind.Asking)
        assertEquals(NoteAction.Clear, action)
    }

    @Test
    fun aRunningSessionGoingIdleNotifies() {
        assertEquals(NoteAction.Post(NoteKind.Finished), decide(session(state = "running"), session(), null, null))
    }

    @Test
    fun aSessionThatWasIdleAndStaysIdleDoesNot() {
        assertEquals(NoteAction.None, decide(session(), session(), null, null))
    }

    @Test
    fun aSessionNotKnownBeforeAndIdleDoesNot() {
        assertEquals(NoteAction.None, decide(null, session(), null, null))
    }

    @Test
    fun aTurnEndingWhileAQuestionIsOpenKeepsTheQuestion() {
        val action = decide(session(state = "running", asking = 1), session(asking = 1), null, NoteKind.Asking)
        assertEquals(NoteAction.None, action)
    }

    @Test
    fun theSessionOnScreenNeverNotifies() {
        assertEquals(NoteAction.None, decide(session(state = "running"), session(), foreground = "s1", posted = null))
        assertEquals(NoteAction.None, decide(session(), session(asking = 1), foreground = "s1", posted = null))
    }

    @Test
    fun otherSessionsStillNotifyWhileOneIsOnScreen() {
        val action = decide(session(id = "s2", state = "running"), session(id = "s2"), foreground = "s1", posted = null)
        assertEquals(NoteAction.Post(NoteKind.Finished), action)
    }

    @Test
    fun openingASessionClearsItsNotification() {
        assertEquals(NoteAction.Clear, decide(session(), session(asking = 1), foreground = "s1", posted = NoteKind.Asking))
    }

    @Test
    fun aSessionRunningAgainClearsItsFinishedNotification() {
        assertEquals(NoteAction.Clear, decide(session(), session(state = "running"), null, NoteKind.Finished))
    }

    @Test
    fun delegatedSessionsStaySilent() {
        assertEquals(NoteAction.None, decide(session(parent = "s0"), session(parent = "s0", asking = 1), null, null))
        assertEquals(NoteAction.None, decide(session(state = "running", parent = "s0"), session(parent = "s0"), null, null))
    }

    @Test
    fun aSessionIsNamedByItsTitleElseItsDirectory() {
        assertEquals("fix the build", session(title = "fix the build").displayTitle())
        assertEquals("project", session(title = " ").displayTitle())
    }
}
