package dev.neoworks.neo

import dev.neoworks.neo.github.Label
import dev.neoworks.neo.github.SuggestMode
import dev.neoworks.neo.github.applySuggestion
import dev.neoworks.neo.github.hasQualifier
import dev.neoworks.neo.github.toggleQualifier
import dev.neoworks.neo.github.suggest
import dev.neoworks.neo.github.wordAt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SuggestTest {
    private val labels = listOf(Label("bug"), Label("area:neo"), Label("needs review"))
    private val people = listOf("moritz", "neoworks-bot", "alice")

    private fun search(text: String, cursor: Int = text.length) =
        suggest(SuggestMode.Search, wordAt(text, cursor)!!, labels, people).map { it.insert }

    @Test
    fun theWordIsWhereTheCursorIsAndAQuotedValueIsOne() {
        assertEquals("label:bu", wordAt("is:open label:bu", 16)?.text)
        assertEquals("label:\"needs re", wordAt("label:\"needs re", 15)?.text)
        assertEquals("is:open", wordAt("is:open label:x", 3)?.text)
        assertNull(wordAt("is:open ", 8))
    }

    @Test
    fun aQualifiersNameIsOffered() {
        assertEquals(listOf("label:"), search("lab"))
        assertEquals(listOf("-label:"), search("-lab"))
        assertTrue(search("a").containsAll(listOf("author:", "assignee:")))
    }

    @Test
    fun labelsArePrefixMatchesFirstAndQuotedWithSpaces() {
        assertEquals(listOf("label:\"needs review\" "), search("label:nee"))
        assertEquals(listOf("label:\"needs review\" ", "label:area:neo "), search("label:ne"))
        // What people type, as GitHub spells it.
        assertEquals(listOf("label:bug "), search("labels:b"))
    }

    @Test
    fun peopleFollowPeopleQualifiersAndAnAt() {
        assertEquals(listOf("author:moritz "), search("author:mo"))
        val comment = suggest(SuggestMode.Comment, wordAt("thanks @neo", 11)!!, labels, people).map { it.insert }
        assertEquals(listOf("@neoworks-bot "), comment)
        assertTrue(suggest(SuggestMode.Comment, wordAt("plain", 5)!!, labels, people).isEmpty())
    }

    @Test
    fun aFinishedWordOffersNothing() {
        assertTrue(search("label:bug").isEmpty())
    }

    @Test
    fun aFilterChipAddsItsQualifierOrTakesItOut() {
        assertEquals("bug author:@me", toggleQualifier("bug", "author:@me"))
        assertEquals("bug", toggleQualifier("bug author:@me", "author:@me"))
        assertEquals("author:@me", toggleQualifier("", "author:@me"))
        assertTrue(hasQualifier("x author:@me", "author:@me"))
        assertTrue(!hasQualifier("author:@meow", "author:@me"))
    }

    @Test
    fun pickingReplacesTheWordAndPutsTheCursorAfter() {
        val text = "is:open lab rest"
        val word = wordAt(text, 11)!!
        val next = applySuggestion(text, word, "label:")
        assertEquals("is:open label: rest", next.text)
        assertEquals(14, next.selection.start)
        val done = applySuggestion("hi @mo there", wordAt("hi @mo there", 6)!!, "@moritz ")
        assertEquals("hi @moritz there", done.text)
        assertEquals(11, done.selection.start)
    }
}
