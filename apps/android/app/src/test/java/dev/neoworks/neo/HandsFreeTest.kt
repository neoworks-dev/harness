package dev.neoworks.neo

import dev.neoworks.neo.protocol.CodeBlock
import dev.neoworks.neo.protocol.HeadingBlock
import dev.neoworks.neo.protocol.ListBlock
import dev.neoworks.neo.protocol.ListEntry
import dev.neoworks.neo.protocol.ParagraphBlock
import dev.neoworks.neo.protocol.Span
import dev.neoworks.neo.protocol.TextComponent
import dev.neoworks.neo.protocol.ViewItem
import dev.neoworks.neo.session.Heard
import dev.neoworks.neo.session.SpeechEnd
import dev.neoworks.neo.session.SpokenNotes
import dev.neoworks.neo.session.finalReply
import dev.neoworks.neo.session.spoken
import dev.neoworks.neo.session.spokenReply
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HandsFreeTest {
    private val notes = SpokenNotes(code = "CODE.", table = "TABLE.", link = "LINK", more = "MORE.")

    private fun para(vararg spans: Span) = ParagraphBlock(spans.toList())
    private fun say(vararg blocks: dev.neoworks.neo.protocol.Block, max: Int = 600) = spoken(blocks.toList(), notes, max)

    private fun message(kind: String, vararg blocks: dev.neoworks.neo.protocol.Block) =
        ViewItem(ref = "$kind-${blocks.hashCode()}", kind = kind, component = TextComponent(blocks = blocks.toList()))

    // ---- speech ----

    @Test
    fun theFormattingOfTextIsNotRead() {
        val text = say(
            HeadingBlock(2, listOf(Span("Done"))),
            para(Span("I fixed "), Span("the bug", bold = true), Span(" in "), Span("main.kt", code = true), Span(".")),
        )
        assertEquals("Done. I fixed the bug in main.kt.", text)
    }

    @Test
    fun listItemsAreSentencesOfTheirOwn() {
        val list = ListBlock(items = listOf(ListEntry(blocks = listOf(para(Span("one")))), ListEntry(blocks = listOf(para(Span("two."))))))
        assertEquals("one. two.", say(list))
    }

    @Test
    fun addressesAreNotSpelledOut() {
        assertEquals("See LINK for more.", say(para(Span("See "), Span("https://example.com/a/b?c=1", href = "https://example.com/a/b?c=1"), Span(" for more."))))
    }

    @Test
    fun longCodeIsLeftToTheScreenAndOneShortLineIsRead() {
        val long = CodeBlock("fun a() {\n  b()\n}")
        assertEquals("Here. CODE. Then.", say(para(Span("Here")), long, long, para(Span("Then"))))
        assertEquals("Run: npm test.", say(para(Span("Run:")), CodeBlock("npm test")))
    }

    @Test
    fun aLongAnswerIsCutAtASentenceAndSaysTheRestIsOnScreen() {
        val sentences = (1..10).map { para(Span("Sentence number $it is here.")) }
        val text = say(*sentences.toTypedArray(), max = 70)
        assertEquals("Sentence number 1 is here. Sentence number 2 is here. MORE.", text)
        assertEquals((1..10).joinToString(" ") { "Sentence number $it is here." }, say(*sentences.toTypedArray(), max = 1_000))
    }

    @Test
    fun oneEndlessSentenceIsCutAtAWord() {
        val text = say(para(Span("word ".repeat(100))), max = 50)
        assertTrue(text.endsWith(". MORE."))
        assertTrue(text.length < 70)
    }

    // ---- which reply ----

    @Test
    fun theReplyIsWhatTheAgentSaidAfterItsLastStepAndNotWhatCameBefore() {
        val items = listOf(
            message("user", para(Span("fix it"))),
            message("agent", para(Span("Looking."))),
            ViewItem(ref = "t", kind = "tool", component = TextComponent()),
            message("agent", para(Span("All fixed."))),
        )
        assertEquals("All fixed.", spokenReply(items, notes))
        assertEquals(1, finalReply(items).size)
    }

    @Test
    fun aTurnThatEndedOnAStepHasNothingToRead() {
        val items = listOf(
            message("user", para(Span("fix it"))),
            message("agent", para(Span("Looking."))),
            ViewItem(ref = "t", kind = "tool", component = TextComponent()),
        )
        assertEquals("", spokenReply(items, notes))
        assertEquals("", spokenReply(emptyList(), notes))
    }

    // ---- the end of speech ----

    @Test
    fun speechEndsAfterAPauseNotInTheMiddleOfIt() {
        val end = SpeechEnd(speech = 2_000, quietMs = 1_500, waitMs = 9_000)
        assertEquals(Heard.Going, end.feed(100, 0))
        assertEquals(Heard.Going, end.feed(5_000, 1_000))
        assertEquals(Heard.Going, end.feed(100, 2_000))
        assertEquals(Heard.Going, end.feed(100, 2_400))
        assertEquals(Heard.Going, end.feed(4_000, 2_500))
        assertEquals(Heard.Going, end.feed(100, 3_900))
        assertEquals(Heard.Done, end.feed(100, 4_000))
    }

    @Test
    fun silenceFromTheStartGivesUpAfterAWhile() {
        val end = SpeechEnd(waitMs = 9_000)
        assertEquals(Heard.Going, end.feed(300, 0))
        assertEquals(Heard.Going, end.feed(300, 8_900))
        assertEquals(Heard.Nothing, end.feed(300, 9_000))
    }

    @Test
    fun talkingWithoutEndStopsAtTheLimit() {
        val end = SpeechEnd(limitMs = 10_000)
        var verdict = Heard.Going
        var now = 0L
        while (verdict == Heard.Going && now < 20_000) {
            verdict = end.feed(9_000, now)
            now += 500
        }
        assertEquals(Heard.Done, verdict)
        assertFalse(now > 11_000)
    }
}
