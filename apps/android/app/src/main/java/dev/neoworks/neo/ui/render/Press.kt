// What a button press sends, and what to ask of a component tree, as plain functions: no Compose
// in here, so the JVM tests reach them.
package dev.neoworks.neo.ui.render

import dev.neoworks.neo.protocol.Block
import dev.neoworks.neo.protocol.ButtonComponent
import dev.neoworks.neo.protocol.CardComponent
import dev.neoworks.neo.protocol.CodeBlock
import dev.neoworks.neo.protocol.CodeComponent
import dev.neoworks.neo.protocol.Component
import dev.neoworks.neo.protocol.DiffLine
import dev.neoworks.neo.protocol.HeadingBlock
import dev.neoworks.neo.protocol.ListBlock
import dev.neoworks.neo.protocol.ParagraphBlock
import dev.neoworks.neo.protocol.QuoteBlock
import dev.neoworks.neo.protocol.RowComponent
import dev.neoworks.neo.protocol.Span
import dev.neoworks.neo.protocol.StackComponent
import dev.neoworks.neo.protocol.TextComponent
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

const val ACTION_PERMIT = "neo.permit"
const val ACTION_CHOOSE = "neo.choose"
const val COPY_PREFIX = "copy:"

/**
 * The args of a button press: the button's own, with the user's `note` (when not blank), the typed
 * `value` of an input button and `stay` for a button that leaves its card open.
 */
fun pressArgs(base: JsonElement?, note: String?, value: String?, stays: Boolean): JsonElement? {
    val extra = LinkedHashMap<String, JsonElement>()
    note?.trim()?.takeIf { it.isNotEmpty() }?.let { extra["note"] = JsonPrimitive(it) }
    if (value != null) extra["value"] = JsonPrimitive(value)
    if (stays) extra["stay"] = JsonPrimitive(true)
    if (extra.isEmpty()) return base
    val obj = when (base) {
        null, is JsonNull -> JsonObject(emptyMap())
        is JsonObject -> base
        else -> return base
    }
    return JsonObject(obj + extra)
}

/** The time left until [deadlineMs] as `2:41` (`1:02:03` past an hour); never negative. */
fun countdown(deadlineMs: Long, nowMs: Long): String {
    val total = ((deadlineMs - nowMs).coerceAtLeast(0) + 999) / 1000
    val h = total / 3600
    val m = total % 3600 / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

// ---- Asking the tree ------------------------------------------------------------------------

/** The children a layout component holds. */
fun Component.layoutChildren(): List<Component> = when (this) {
    is CardComponent -> children
    is RowComponent -> children
    is StackComponent -> children
    else -> emptyList()
}

/** Every button in the component, in drawing order (not looking into neoui). */
fun Component.buttons(): List<ButtonComponent> = when (this) {
    is ButtonComponent -> listOf(this)
    else -> layoutChildren().flatMap { it.buttons() }
}

/** The component asks the user: it holds a permission or choice button. */
fun Component.asksUser(): Boolean = buttons().any { it.action == ACTION_PERMIT || it.action == ACTION_CHOOSE }

/** A button of the component takes a note for the agent. */
fun Component.takesNote(): Boolean = buttons().any { it.note == true }

/** The component's text, for a one-line preview: the first text in it, markup dropped. */
fun Component.plainText(): String = when (this) {
    is TextComponent -> blocks.map { it.plain() }.filter { it.isNotEmpty() }.joinToString("\n")
    is CodeComponent -> code
    else -> layoutChildren().asSequence().map { it.plainText() }.firstOrNull { it.isNotBlank() }.orEmpty()
}

fun List<Span>.plain(): String = joinToString("") { it.text }

fun Block.plain(): String = when (this) {
    is ParagraphBlock -> spans.plain()
    is HeadingBlock -> spans.plain()
    is ListBlock -> items.joinToString("\n") { e -> e.blocks.joinToString(" ") { it.plain() } }
    is CodeBlock -> code
    is QuoteBlock -> blocks.joinToString("\n") { it.plain() }
    else -> ""
}

// ---- Diffs ----------------------------------------------------------------------------------

/** A unified diff as lines: `@@` and the file headers are hunk lines, `+` add, `-` remove, the rest context. */
fun parseUnifiedDiff(diff: String): List<DiffLine> = diff.trimEnd('\n').lines().map { line ->
    when {
        line.startsWith("@@") || line.startsWith("+++") || line.startsWith("---") || line.startsWith("diff ") ||
            line.startsWith("index ") -> DiffLine("hunk", line)
        line.startsWith("+") -> DiffLine("add", line.substring(1))
        line.startsWith("-") -> DiffLine("remove", line.substring(1))
        line.startsWith(" ") -> DiffLine("context", line.substring(1))
        else -> DiffLine("context", line)
    }
}

/**
 * A diff's hunks spread over the whole new file: [file] is the new version's lines. What lies
 * between and around the hunks becomes context lines numbered on both sides; the hunks' own added,
 * removed and context lines stay where they are, and the `@@` headers go (it is one piece now).
 * Hunk lines need their numbers: `new` on added and context lines, `old` on removed ones.
 */
fun expandToFile(hunks: List<DiffLine>, file: List<String>): List<DiffLine> {
    val out = ArrayList<DiffLine>(file.size + hunks.size)
    var next = 1 // the next line of the new file to put out
    var delta = 0 // old number minus new number, for the lines outside the hunks
    fun fillTo(newLine: Int) {
        while (next < newLine && next <= file.size) {
            out += DiffLine("context", file[next - 1], next + delta, next)
            next++
        }
    }
    for (line in hunks) {
        when (line.kind) {
            "hunk" -> Unit
            "remove" -> {
                val old = line.old ?: continue
                // The removed line sits before the new line that now has its place.
                fillTo(old - delta)
                out += line
                delta++
            }
            else -> {
                val new = line.new ?: continue
                fillTo(new)
                out += line
                next = new + 1
                if (line.kind == "add") delta-- else line.old?.let { delta = it - new }
            }
        }
    }
    fillTo(file.size + 1)
    return out
}

/** The last [max] lines of [text], and how many were left out before them. */
fun tailLines(text: String, max: Int): Pair<String, Int> {
    val lines = text.trimEnd('\n').lines()
    if (lines.size <= max) return text.trimEnd('\n') to 0
    return lines.takeLast(max).joinToString("\n") to (lines.size - max)
}
