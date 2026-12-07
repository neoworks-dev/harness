// What an opened step shows, as data: the call (the command, or the tool's input read as JSON) and
// the result (the output, JSON in it indented). Drawing is StepBody.kt.
package dev.neoworks.neo.session

import dev.neoworks.neo.protocol.CardComponent
import dev.neoworks.neo.protocol.CodeComponent
import dev.neoworks.neo.protocol.Component
import dev.neoworks.neo.protocol.DiffComponent
import dev.neoworks.neo.protocol.ImageComponent
import dev.neoworks.neo.protocol.RowComponent
import dev.neoworks.neo.protocol.StackComponent
import dev.neoworks.neo.protocol.TextComponent
import dev.neoworks.neo.protocol.ViewItem
import dev.neoworks.neo.ui.render.Lang
import dev.neoworks.neo.ui.render.langOf
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** One key of a call's input. [json]: its value is an object or a list, indented; else the text as it is. */
internal data class CallField(val key: String, val value: String, val json: Boolean) {
    /** Whether the value goes under its key rather than after it. */
    val block: Boolean get() = json || '\n' in value
}

/** What a call was asked, ready to draw. */
internal sealed interface CallView {
    /** A shell command. */
    data class Command(val text: String) : CallView

    /** The input is an object: a line per key. */
    data class Fields(val fields: List<CallField>) : CallView

    /** Any other input: text as it is, or indented JSON. */
    data class Plain(val text: String, val json: Boolean) : CallView
}

/** The longest JSON read to be indented: a bigger answer is shown as it came. */
internal const val PRETTY_MAX = 200_000

private val INDENTED = Json {
    prettyPrint = true
    prettyPrintIndent = "  "
}

private fun indent(element: JsonElement): String = INDENTED.encodeToString(JsonElement.serializer(), element)

private fun parseContainer(text: String): JsonElement? {
    val t = text.trim()
    if (t.length < 2 || t.length > PRETTY_MAX) return null
    val framed = (t.first() == '{' && t.last() == '}') || (t.first() == '[' && t.last() == ']')
    if (!framed) return null
    val element = runCatching { Json.parseToJsonElement(t) }.getOrNull()
    return if (element is JsonObject || element is JsonArray) element else null
}

/** [text] as indented JSON when it is a JSON object or list; null when it is anything else. */
internal fun prettyJson(text: String): String? = parseContainer(text)?.let(::indent)

/** The call of a step: its command, else its input; null when it says nothing the title doesn't. */
internal fun callOf(item: ViewItem): CallView? {
    item.command?.takeIf { it.isNotBlank() }?.let { return CallView.Command(it) }
    return item.input?.takeIf { it.isNotBlank() }?.let(::callView)
}

/** A call's input: a line per key where it is an object, indented where it is other JSON, else as it is. */
internal fun callView(input: String): CallView {
    val element = parseContainer(input)
    if (element is JsonObject && element.isNotEmpty()) {
        return CallView.Fields(
            element.map { (key, value) ->
                if (value is JsonPrimitive) CallField(key, value.content, json = false) else CallField(key, indent(value), json = true)
            },
        )
    }
    if (element != null) return CallView.Plain(indent(element), json = true)
    return CallView.Plain(input.trim('\n'), json = false)
}

/** The result with each JSON text in it indented (and drawn as JSON). */
internal fun prettifyResult(component: Component): Component = when (component) {
    is CodeComponent ->
        if (component.language.isNullOrBlank() || langOf(component.language) == Lang.Json) {
            prettyJson(component.code)?.let { CodeComponent(it, "json") } ?: component
        } else {
            component
        }
    is StackComponent -> component.copy(children = component.children.map(::prettifyResult))
    else -> component
}

/** Whether the component shows an image. */
internal fun containsImage(component: Component): Boolean = when (component) {
    is ImageComponent -> true
    is StackComponent -> component.children.any(::containsImage)
    is RowComponent -> component.children.any(::containsImage)
    is CardComponent -> component.children.any(::containsImage)
    else -> false
}

/** Whether the component shows anything (a call that has not answered yet is an empty stack). */
internal fun hasContent(component: Component): Boolean = when (component) {
    is StackComponent -> component.children.any(::hasContent)
    is RowComponent -> component.children.any(::hasContent)
    is TextComponent -> component.blocks.isNotEmpty()
    is CodeComponent -> component.code.isNotBlank()
    else -> true
}

/** Whether the component is nothing but diffs: those frame and open themselves. */
internal fun onlyDiffs(component: Component): Boolean = when (component) {
    is DiffComponent -> true
    is StackComponent -> component.children.isNotEmpty() && component.children.all(::onlyDiffs)
    else -> false
}
