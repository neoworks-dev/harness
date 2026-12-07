package dev.neoworks.neo

import dev.neoworks.neo.protocol.CodeComponent
import dev.neoworks.neo.protocol.Component
import dev.neoworks.neo.protocol.DiffComponent
import dev.neoworks.neo.protocol.ImageComponent
import dev.neoworks.neo.protocol.StackComponent
import dev.neoworks.neo.protocol.ViewItem
import dev.neoworks.neo.session.CallField
import dev.neoworks.neo.session.CallView
import dev.neoworks.neo.session.callOf
import dev.neoworks.neo.session.callView
import dev.neoworks.neo.session.containsImage
import dev.neoworks.neo.session.hasContent
import dev.neoworks.neo.session.onlyDiffs
import dev.neoworks.neo.session.opensAtOnce
import dev.neoworks.neo.session.prettifyResult
import dev.neoworks.neo.session.prettyJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StepContentTest {
    private fun step(label: String, component: Component, command: String? = null, input: String? = null) =
        ViewItem(ref = "t", kind = "tool", label = label, state = "done", command = command, input = input, component = component)

    @Test
    fun jsonIsIndentedAndNothingElseIs() {
        assertEquals("{\n  \"a\": 1,\n  \"b\": [\n    true\n  ]\n}", prettyJson("""{"a":1,"b":[true]}"""))
        assertEquals("[\n  1,\n  2\n]", prettyJson(" [1,2]\n"))
        assertNull(prettyJson("42"))
        assertNull(prettyJson("{not json}"))
        assertNull(prettyJson("done: {ok}"))
    }

    @Test
    fun aFlatInputIsALinePerKey() {
        val view = callView("""{"file_path":"/a/b.png","limit":40,"all":true}""")
        assertEquals(
            CallView.Fields(
                listOf(CallField("file_path", "/a/b.png", false), CallField("limit", "40", false), CallField("all", "true", false)),
            ),
            view,
        )
    }

    @Test
    fun aNestedValueKeepsItsKeyAndIsIndented() {
        val view = callView("""{"name":"crop","args":{"w":512}}""") as CallView.Fields
        assertEquals(CallField("name", "crop", false), view.fields[0])
        val args = view.fields[1]
        assertEquals("args", args.key)
        assertTrue(args.json)
        assertTrue(args.block)
        assertEquals("{\n  \"w\": 512\n}", args.value)
    }

    @Test
    fun aMultilineValueGoesUnderItsKey() {
        val view = callView("""{"content":"one\ntwo"}""") as CallView.Fields
        assertTrue(view.fields.single().block)
        assertEquals("one\ntwo", view.fields.single().value)
    }

    @Test
    fun otherInputsAreShownAsTheyAre() {
        assertEquals(CallView.Plain("[\n  1\n]", json = true), callView("[1]"))
        assertEquals(CallView.Plain("just words", json = false), callView("just words\n"))
        // Cut by the daemon's cap: not JSON any more, so not pretended to be.
        assertEquals(CallView.Plain("{\"a\": \"long…", json = false), callView("{\"a\": \"long…"))
        assertEquals(CallView.Plain("{}", json = true), callView("{}"))
    }

    @Test
    fun theCommandIsTheCallBeforeTheInput() {
        val component = StackComponent(children = emptyList())
        assertEquals(CallView.Command("ls -la"), callOf(step("Bash", component, command = "ls -la", input = """{"x":1}""")))
        assertTrue(callOf(step("Grep", component, input = """{"pattern":"x"}""")) is CallView.Fields)
        assertNull(callOf(step("Plan", component)))
        assertNull(callOf(step("Plan", component, input = "  ")))
    }

    @Test
    fun aJsonResultIsIndentedWhereverItSits() {
        val raw = CodeComponent("""{"ok":true}""")
        val shown = prettifyResult(StackComponent(children = listOf(raw, CodeComponent("plain output")))) as StackComponent
        assertEquals(CodeComponent("{\n  \"ok\": true\n}", "json"), shown.children[0])
        assertEquals(CodeComponent("plain output"), shown.children[1])
        // Code in another language is left alone, even when it happens to be JSON-shaped.
        val py = CodeComponent("[1, 2]", "python")
        assertEquals(py, prettifyResult(py))
    }

    @Test
    fun aStepThatReadAnImageOpensAtOnce() {
        val image = StackComponent(children = listOf(ImageComponent(src = "/tmp/a.png")))
        assertTrue(containsImage(image))
        assertTrue(opensAtOnce(step("Read a.png", image)))
        assertFalse(opensAtOnce(step("Read a.kt", CodeComponent("fun main() {}"))))
        assertFalse(opensAtOnce(step("Bash", CodeComponent("ok"), command = "ls")))
    }

    @Test
    fun anEditOpensAtOnce() {
        assertTrue(opensAtOnce(step("Edit a.kt", DiffComponent(path = "a.kt"))))
    }

    @Test
    fun anEmptyResultIsNotShownAndDiffsAreRecognized() {
        assertFalse(hasContent(StackComponent(children = emptyList())))
        assertFalse(hasContent(StackComponent(children = listOf(CodeComponent("  ")))))
        assertTrue(hasContent(CodeComponent("x")))
        assertTrue(onlyDiffs(StackComponent(children = listOf(DiffComponent(), DiffComponent()))))
        assertFalse(onlyDiffs(StackComponent(children = listOf(DiffComponent(), CodeComponent("x")))))
        assertFalse(onlyDiffs(StackComponent(children = emptyList())))
    }
}
