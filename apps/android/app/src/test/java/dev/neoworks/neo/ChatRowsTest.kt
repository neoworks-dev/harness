package dev.neoworks.neo

import dev.neoworks.neo.protocol.ButtonComponent
import dev.neoworks.neo.protocol.Component
import dev.neoworks.neo.protocol.ParagraphBlock
import dev.neoworks.neo.protocol.Span
import dev.neoworks.neo.protocol.TextComponent
import dev.neoworks.neo.protocol.ViewItem
import dev.neoworks.neo.session.ChatRow
import dev.neoworks.neo.session.chatRows
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatRowsTest {
    private fun text(s: String): Component = TextComponent(blocks = listOf(ParagraphBlock(listOf(Span(s)))))

    private fun refs(items: List<ViewItem>): List<String> = chatRows(items).flatMap { row ->
        when (row) {
            is ChatRow.Single -> listOf(row.item.ref)
            is ChatRow.Steps -> row.items.map { it.ref }
        }
    }

    private val call = ViewItem(ref = "t1", kind = "tool", label = "ls", state = "done", component = text("out"))

    @Test
    fun anAllowedPermissionIsNotARow() {
        val allowed = ViewItem(ref = "p-1", kind = "tool", label = "ls", state = "done", component = text("Allow"))
        assertEquals(listOf("t1"), refs(listOf(allowed, call)))
    }

    @Test
    fun aRefusedOrOpenPermissionStays() {
        val refused = ViewItem(ref = "p-1", kind = "tool", label = "rm", state = "failed", component = text("Reject"))
        val open = ViewItem(
            ref = "p-2", kind = "tool", label = "ls", state = "pending",
            component = ButtonComponent("Allow", "neo.permit", buildJsonObject { put("id", "2"); put("option", "allow") }),
        )
        assertEquals(listOf("p-1", "t1", "p-2"), refs(listOf(refused, call, open)))
    }
}
