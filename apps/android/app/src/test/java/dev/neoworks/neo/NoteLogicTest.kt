package dev.neoworks.neo

import dev.neoworks.neo.notify.MAX_ACTIONS
import dev.neoworks.neo.notify.findQuestion
import dev.neoworks.neo.notify.progressLine
import dev.neoworks.neo.notify.progressOf
import dev.neoworks.neo.notify.progressTarget
import dev.neoworks.neo.notify.askingSessions
import dev.neoworks.neo.notify.replyFits
import dev.neoworks.neo.notify.throttleLatest
import dev.neoworks.neo.protocol.ButtonComponent
import dev.neoworks.neo.protocol.Component
import dev.neoworks.neo.protocol.OptionInput
import dev.neoworks.neo.protocol.ParagraphBlock
import dev.neoworks.neo.protocol.RowComponent
import dev.neoworks.neo.protocol.SessionInfo
import dev.neoworks.neo.protocol.Span
import dev.neoworks.neo.protocol.StackComponent
import dev.neoworks.neo.protocol.TextComponent
import dev.neoworks.neo.protocol.ViewItem
import dev.neoworks.neo.view.SessionView
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NoteLogicTest {
    private fun permit(label: String, option: String) =
        ButtonComponent(label, "neo.permit", buildJsonObject { put("id", "r1"); put("option", option) })

    private fun choose(label: String, option: String, input: OptionInput? = null) =
        ButtonComponent(label, "neo.choose", buildJsonObject { put("id", "c1"); put("option", option) }, input = input)

    private fun asking(ref: String, vararg buttons: ButtonComponent, label: String? = "Run ls") = ViewItem(
        ref = ref, kind = "tool", label = label, state = "pending",
        component = StackComponent(children = listOf(RowComponent(children = buttons.toList()))),
    )

    private fun text(s: String): Component = TextComponent(blocks = listOf(ParagraphBlock(listOf(Span(s)))))

    private fun item(kind: String, ref: String = kind, label: String? = null, state: String? = null, command: String? = null, body: String = "") =
        ViewItem(ref = ref, kind = kind, label = label, state = state, command = command, component = text(body))

    private fun session(id: String, running: Boolean = false, asking: Int? = null, parent: String? = null, last: Long = 1) = SessionInfo(
        id = id, cwd = "/p/$id", createdAt = 0, lastActivity = last, lastSeq = 0,
        state = if (running) "running" else "idle", asking = asking, parent = parent,
    )

    // ---- questions ----

    @Test
    fun aPermissionRequestOffersItsOptions() {
        val q = findQuestion(listOf(asking("p-1", permit("Allow", "allow"), permit("Deny", "deny"))))!!
        assertEquals("p-1", q.ref)
        assertEquals(listOf("Allow", "Deny"), q.answers.map { it.label })
        assertEquals("neo.permit", q.answers[0].action)
        assertNotNull(q.answers[0].args)
    }

    @Test
    fun aQuestionAlreadyAnsweredIsNotOneAnyMore() {
        val answered = ViewItem(ref = "p-1", kind = "tool", state = "done", component = text("Allow"))
        assertNull(findQuestion(listOf(answered)))
    }

    @Test
    fun theOldestOpenQuestionComesFirstAndSkippedOnesAreLeftOut() {
        val items = listOf(
            asking("p-1", permit("Allow", "a"), permit("Deny", "d")),
            asking("p-2", permit("Yes", "a"), permit("No", "d")),
        )
        assertEquals("p-1", findQuestion(items)!!.ref)
        assertEquals("p-2", findQuestion(items, skip = setOf("p-1"))!!.ref)
        assertNull(findQuestion(items, skip = setOf("p-1", "p-2")))
    }

    @Test
    fun aPermissionRequestWithManyOptionsKeepsThreeAndDropsTheAlwaysOnes() {
        val q = findQuestion(
            listOf(
                asking(
                    "p-1",
                    permit("Allow once", "ao"), permit("Allow always", "aa"),
                    permit("Deny once", "do"), permit("Deny always", "da"),
                ),
            ),
        )!!
        assertEquals(listOf("Allow once", "Deny once"), q.answers.map { it.label })
        assertTrue(q.answers.size <= MAX_ACTIONS)
    }

    @Test
    fun aChoiceThatCannotBeAnsweredFromTheShadeOffersNothing() {
        val tooMany = asking("q-1", choose("a", "1"), choose("b", "2"), choose("c", "3"), choose("d", "4"))
        val needsText = asking("q-2", choose("a", "1"), choose("Other", "2", OptionInput()))
        assertTrue(findQuestion(listOf(tooMany))!!.answers.isEmpty())
        assertTrue(findQuestion(listOf(needsText))!!.answers.isEmpty())
        assertEquals(3, findQuestion(listOf(asking("q-3", choose("a", "1"), choose("b", "2"), choose("c", "3"))))!!.answers.size)
    }

    @Test
    fun replyOnlyWhenThereIsRoom() {
        assertTrue(replyFits(0))
        assertTrue(replyFits(2))
        assertFalse(replyFits(3))
    }

    @Test
    fun onlyTopLevelSessionsNotOnScreenAreFollowedForQuestions() {
        val sessions = listOf(
            session("a", asking = 1), session("b", asking = 1), session("c"), session("d", asking = 1, parent = "a"),
        )
        assertEquals(listOf("a"), askingSessions(sessions, foreground = "b").map { it.id })
    }

    // ---- progress ----

    @Test
    fun theLatestToolCallIsWhatTheAgentIsDoing() {
        val items = listOf(
            item("user", body = "fix it"),
            item("agent", body = "Looking at it."),
            item("tool", label = "Read main.kt", state = "done"),
            item("tool", label = "Edit main.kt", state = "running"),
        )
        assertEquals("Edit main.kt", progressLine(items))
    }

    @Test
    fun aShellCommandIsShownWithItsTitleUnlessTheTitleIsTheCommand() {
        assertEquals("Run tests: bun test", progressLine(listOf(item("tool", label = "Run tests", command = "bun test"))))
        assertEquals("bun test", progressLine(listOf(item("tool", label = "bun test", command = "bun test"))))
        assertEquals("bun test", progressLine(listOf(item("tool", command = "bun test"))))
    }

    @Test
    fun withoutAToolItIsTheLastLineOfTheReply() {
        val items = listOf(item("user", body = "go"), item("agent", body = "First line\n\nSecond line\n"))
        assertEquals("Second line", progressLine(items))
    }

    @Test
    fun aQuestionIsNotWhatItIsDoing() {
        val items = listOf(item("agent", body = "Let me run it"), asking("p-1", permit("Allow", "a"), permit("Deny", "d")))
        assertEquals("Let me run it", progressLine(items))
    }

    @Test
    fun nothingYetOfThisTurnSaysNothingEvenIfAnOlderTurnDid() {
        val items = listOf(item("agent", body = "Done."), item("user", body = "and now?"))
        assertNull(progressLine(items))
    }

    @Test
    fun aLongLineIsCut() {
        assertEquals(10, progressLine(listOf(item("agent", body = "x".repeat(500))), max = 10)!!.length)
    }

    @Test
    fun theNewestRunningSessionNotAskingNotOnScreenIsFollowed() {
        val sessions = listOf(
            session("old", running = true, last = 1),
            session("new", running = true, last = 5),
            session("asks", running = true, asking = 1, last = 9),
            session("sub", running = true, parent = "new", last = 8),
            session("idle", last = 10),
        )
        assertEquals("new", progressTarget(sessions, visible = false, foreground = null)?.id)
        assertEquals("old", progressTarget(sessions, visible = false, foreground = "new")?.id)
    }

    @Test
    fun noProgressNotificationWhileTheAppIsOnScreen() {
        assertNull(progressTarget(listOf(session("a", running = true)), visible = true, foreground = null))
    }

    @Test
    fun progressUsesTheViewWhenHeldAndStillExistsWithout() {
        val sessions = listOf(session("a", running = true))
        val view = SessionView(session = "a", seq = 1, items = listOf(item("tool", label = "Edit", state = "running")))
        assertEquals("Edit", progressOf(sessions, mapOf("a" to view), false, null)!!.line)
        assertNull(progressOf(sessions, emptyMap(), false, null)!!.line)
        assertNull(progressOf(listOf(session("a")), mapOf("a" to view), false, null))
    }

    // ---- throttling ----

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun aBurstPassesTheFirstThenOnlyTheLatestOncePerInterval() = runTest {
        val seen = ArrayList<Pair<Long, Int>>()
        val source = flow {
            emit(1)
            delay(100); emit(2)
            delay(100); emit(3)
            delay(2_000); emit(4)
        }
        launch { source.throttleLatest(1_000).collect { seen += currentTime to it } }.join()
        assertEquals(listOf(0L to 1, 1_000L to 3, 2_200L to 4), seen.map { it })
    }

    @Test
    fun aSteadyStreamIsLimitedToTheInterval() = runTest {
        val source = flow { for (i in 1..50) { emit(i); delay(100) } }
        val got = source.throttleLatest(1_000).toList()
        assertTrue("got ${got.size}", got.size in 5..7)
        assertEquals(1, got.first())
        assertEquals(50, got.last())
    }
}
