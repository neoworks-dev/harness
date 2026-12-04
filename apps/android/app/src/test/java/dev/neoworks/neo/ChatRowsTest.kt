package dev.neoworks.neo

import dev.neoworks.neo.protocol.ButtonComponent
import dev.neoworks.neo.protocol.CardComponent
import dev.neoworks.neo.protocol.TextComponent
import dev.neoworks.neo.protocol.ViewItem
import dev.neoworks.neo.session.ChatRow
import dev.neoworks.neo.session.chatRows
import dev.neoworks.neo.session.shortenPaths
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatRowsTest {
    private fun item(ref: String, kind: String, state: String? = null) =
        ViewItem(ref = ref, kind = kind, state = state, label = ref, component = TextComponent())

    private fun ask(ref: String) = ViewItem(
        ref = ref,
        kind = "tool",
        component = CardComponent(children = listOf(ButtonComponent(label = "Allow", action = "neo.permit"))),
    )

    private fun shape(rows: List<ChatRow>) = rows.map {
        when (it) {
            is ChatRow.Single -> it.item.ref
            is ChatRow.Steps -> it.items.joinToString("+", "[", "]") { i -> i.ref }
        }
    }

    @Test
    fun toolsAndThoughtsBetweenMessagesFoldIntoOneRow() {
        val rows = chatRows(
            listOf(item("u", "user"), item("t1", "thought"), item("a", "tool"), item("b", "tool"), item("r", "agent"), item("c", "tool")),
        )
        assertEquals(listOf("u", "[t1+a+b]", "r", "[c]"), shape(rows))
    }

    @Test
    fun pathsAreCutToTheirLastTwoParts() {
        assertEquals("Read …/neo-phone/4.png", shortenPaths("Read /tmp/neo-phone/4.png"))
        assertEquals("Edit …/session/Composer.kt", shortenPaths("Edit /home/m/app/session/Composer.kt"))
        assertEquals("Read /etc/hosts and ~/x", shortenPaths("Read /etc/hosts and ~/x"))
        assertEquals("a 1/2 b", shortenPaths("a 1/2 b"))
    }

    @Test
    fun aQuestionIsNeverFolded() {
        val rows = chatRows(listOf(item("a", "tool"), ask("q"), item("b", "tool")))
        assertEquals(listOf("[a]", "q", "[b]"), shape(rows))
    }

    @Test
    fun aRunKeepsItsKeyAsItGrowsAndSaysWhatItDoesNow() {
        val first = chatRows(listOf(item("a", "tool", "done"))).single() as ChatRow.Steps
        val grown = chatRows(listOf(item("a", "tool", "done"), item("t", "thought"), item("b", "tool", "running"))).single() as ChatRow.Steps
        assertEquals(first.key, grown.key)
        assertEquals("b", grown.headline.ref)
        assertEquals(2, grown.tools)
        assertTrue(grown.running)
        assertFalse(first.running)
    }
}
