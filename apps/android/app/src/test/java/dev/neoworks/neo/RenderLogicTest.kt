package dev.neoworks.neo

import dev.neoworks.neo.protocol.ButtonComponent
import dev.neoworks.neo.protocol.CardComponent
import dev.neoworks.neo.protocol.NeoJson
import dev.neoworks.neo.protocol.ParagraphBlock
import dev.neoworks.neo.protocol.RowComponent
import dev.neoworks.neo.protocol.Span
import dev.neoworks.neo.protocol.StackComponent
import dev.neoworks.neo.protocol.TextComponent
import dev.neoworks.neo.protocol.ViewItem
import dev.neoworks.neo.ui.render.asksUser
import dev.neoworks.neo.ui.render.buttons
import dev.neoworks.neo.ui.render.countdown
import dev.neoworks.neo.ui.render.parseUnifiedDiff
import dev.neoworks.neo.ui.render.plainText
import dev.neoworks.neo.ui.render.pressArgs
import dev.neoworks.neo.ui.render.tailLines
import dev.neoworks.neo.ui.render.takesNote
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RenderLogicTest {
    private val permit = buildJsonObject {
        put("id", "7")
        put("option", "allow")
    }

    @Test
    fun aPressKeepsTheButtonsArgsAndAddsOnlyWhatTheUserGave() {
        assertEquals(permit, pressArgs(permit, note = null, value = null, stays = false))
        assertEquals(permit, pressArgs(permit, note = "  ", value = null, stays = false))

        val args = pressArgs(permit, note = " use b.ts ", value = "x", stays = true)!!.jsonObject
        assertEquals("7", args["id"]!!.jsonPrimitive.content)
        assertEquals("allow", args["option"]!!.jsonPrimitive.content)
        assertEquals("use b.ts", args["note"]!!.jsonPrimitive.content)
        assertEquals("x", args["value"]!!.jsonPrimitive.content)
        assertEquals(true, args["stay"]!!.jsonPrimitive.content.toBoolean())
    }

    @Test
    fun aButtonWithoutArgsStillTakesANote() {
        val args = pressArgs(null, note = "careful", value = null, stays = false) as JsonObject
        assertEquals(mapOf("note" to JsonPrimitive("careful")), args.toMap())
        assertNull(pressArgs(null, null, null, false))
    }

    @Test
    fun theCountdownIsTheTimeLeftAndNeverNegative() {
        assertEquals("2:41", countdown(161_000, 0))
        assertEquals("0:01", countdown(1_000, 1))
        assertEquals("1:02:03", countdown(3_723_000, 0))
        assertEquals("0:00", countdown(1_000, 5_000))
    }

    private fun button(label: String, action: String, note: Boolean? = null) =
        ButtonComponent(label, action, note = note)

    private fun permission(note: Boolean?) = StackComponent(
        children = listOf(
            TextComponent(blocks = listOf(ParagraphBlock(listOf(Span("Run rm -rf build?"))))),
            RowComponent(children = listOf(button("Allow", "neo.permit", note), button("Reject", "neo.permit", note))),
        ),
    )

    @Test
    fun anItemAsksTheUserWhenItHoldsAPermissionOrChoiceButton() {
        assertTrue(permission(null).asksUser())
        assertTrue(CardComponent(children = listOf(button("gpt", "neo.choose"))).asksUser())
        assertFalse(CardComponent(children = listOf(button("Copy", "copy:abc"), button("Go", "app.tool"))).asksUser())
        assertEquals(listOf("Allow", "Reject"), permission(null).buttons().map { it.label })
    }

    @Test
    fun theNoteFieldIsOnlyForButtonsThatTakeOne() {
        assertTrue(permission(true).takesNote())
        assertFalse(permission(null).takesNote())
    }

    @Test
    fun aPreviewIsTheFirstTextWithoutMarkup() {
        assertEquals("Run rm -rf build?", permission(null).plainText())
        val item = ViewItem("a", "thought", component = TextComponent(blocks = listOf(ParagraphBlock(listOf(Span("one "), Span("two", bold = true))))))
        assertEquals("one two", item.component.plainText())
    }

    @Test
    fun aUnifiedDiffBecomesTypedLines() {
        val lines = parseUnifiedDiff("--- a/x\n+++ b/x\n@@ -1,2 +1,2 @@\n keep\n-old\n+new\n")
        assertEquals(listOf("hunk", "hunk", "hunk", "context", "remove", "add"), lines.map { it.kind })
        assertEquals(listOf("keep", "old", "new"), lines.drop(3).map { it.text })
    }

    @Test
    fun longOutputKeepsItsTail() {
        val text = (1..10).joinToString("\n")
        assertEquals("8\n9\n10" to 7, tailLines(text, 3))
        assertEquals(text to 0, tailLines(text + "\n", 10))
    }

    @Test
    fun unknownComponentsAndBlocksDecodeInsteadOfFailing() {
        val item = NeoJson.decodeFromString(
            ViewItem.serializer(),
            """{"ref":"a","kind":"agent","component":{"type":"stack","children":[{"type":"hologram"},
               {"type":"text","blocks":[{"type":"mystery"},{"type":"paragraph","spans":[{"text":"hi"}]}]}]}}""",
        )
        assertEquals("hi", item.component.plainText())
    }
}
