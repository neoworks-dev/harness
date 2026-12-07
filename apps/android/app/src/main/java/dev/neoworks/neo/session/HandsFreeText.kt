// What hands-free voice mode says and when it stops listening, as pure functions: the reply of the
// turn that just ended made into something to read aloud, and the end of the user's speech found
// from the microphone's level. No Android in here, so the JVM tests reach it.
package dev.neoworks.neo.session

import dev.neoworks.neo.protocol.Block
import dev.neoworks.neo.protocol.CodeBlock
import dev.neoworks.neo.protocol.HeadingBlock
import dev.neoworks.neo.protocol.ListBlock
import dev.neoworks.neo.protocol.ParagraphBlock
import dev.neoworks.neo.protocol.QuoteBlock
import dev.neoworks.neo.protocol.Span
import dev.neoworks.neo.protocol.TableBlock
import dev.neoworks.neo.protocol.TextComponent
import dev.neoworks.neo.protocol.ViewItem

/** The words spoken where the screen has something that can't be read out. */
class SpokenNotes(
    val code: String = "There is some code on screen.",
    val table: String = "There is a table on screen.",
    val link: String = "a link",
    val more: String = "The rest is on screen.",
)

/** Code of one short line is read as it is; anything longer is left to the screen. */
private const val SHORT_CODE_CHARS = 60

/** About how much is read aloud; a long answer is cut at a sentence and the screen has the rest. */
const val SPOKEN_MAX_CHARS = 600

/**
 * The closing reply of the turn that ended: the agent's messages after its last step (a tool call)
 * and after the user's message, oldest first. Empty when the turn said nothing (it ended on a tool).
 */
fun finalReply(items: List<ViewItem>): List<ViewItem> {
    val reply = ArrayList<ViewItem>()
    for (item in items.asReversed()) {
        when (item.kind) {
            "agent" -> reply += item
            "tool", "user" -> break
        }
    }
    return reply.asReversed()
}

/** [finalReply] as the text to read aloud. */
fun spokenReply(items: List<ViewItem>, notes: SpokenNotes = SpokenNotes(), maxChars: Int = SPOKEN_MAX_CHARS): String =
    spoken(finalReply(items).flatMap { (it.component as? TextComponent)?.blocks.orEmpty() }, notes, maxChars)

/**
 * The [blocks] of a message as speech: markup is gone (bold, headings, bullets, link addresses),
 * a short line of code is read and longer code or a table becomes one sentence saying so, and
 * the whole is cut near [maxChars] at the end of a sentence.
 */
fun spoken(blocks: List<Block>, notes: SpokenNotes = SpokenNotes(), maxChars: Int = SPOKEN_MAX_CHARS): String {
    val sentences = ArrayList<String>()
    fun note(text: String) {
        // Two of the same kind in a row are one mention.
        if (sentences.lastOrNull() != text) sentences += text
    }
    fun walk(list: List<Block>) {
        for (block in list) {
            when (block) {
                is ParagraphBlock -> add(sentences, speak(block.spans, notes))
                is HeadingBlock -> add(sentences, speak(block.spans, notes))
                is ListBlock -> block.items.forEach { walk(it.blocks) }
                is QuoteBlock -> walk(block.blocks)
                is CodeBlock -> {
                    val code = block.code.trim()
                    if (code.isNotEmpty() && '\n' !in code && code.length <= SHORT_CODE_CHARS) add(sentences, code) else note(notes.code)
                }
                is TableBlock -> note(notes.table)
                else -> Unit
            }
        }
    }
    walk(blocks)
    return cut(sentences, notes, maxChars)
}

private fun speak(spans: List<Span>, notes: SpokenNotes): String =
    URL.replace(spans.filter { it.strike != true }.joinToString("") { it.text }, notes.link)
        .replace(Regex("\\s+"), " ")
        .trim()

private val URL = Regex("""(https?://|www\.)\S+""")

private fun add(into: MutableList<String>, text: String) {
    val line = text.trim()
    if (line.isEmpty()) return
    // A bullet or heading has no full stop of its own; the voice needs one to pause.
    into += if (line.last() in ".!?:;…") line else "$line."
}

/** The sentences joined up to about [maxChars], with [SpokenNotes.more] when some were left out. */
private fun cut(sentences: List<String>, notes: SpokenNotes, maxChars: Int): String {
    val out = StringBuilder()
    for ((index, sentence) in sentences.withIndex()) {
        if (out.isNotEmpty() && out.length + 1 + sentence.length > maxChars) return "$out ${notes.more}"
        if (out.isEmpty() && sentence.length > maxChars) return cutSentence(sentence, maxChars) + " " + notes.more
        if (out.isNotEmpty()) out.append(' ')
        out.append(sentence)
        if (index == sentences.lastIndex) return out.toString()
    }
    return out.toString()
}

/** One overlong sentence cut at a space before [max] characters. */
private fun cutSentence(sentence: String, max: Int): String {
    val at = sentence.lastIndexOf(' ', max).takeIf { it > max / 2 } ?: max
    return sentence.substring(0, at).trimEnd(',', ';', ':') + "."
}

// ---- Listening ---------------------------------------------------------------------------------

/** What to do with the recording after a look at the microphone's level. */
enum class Heard {
    /** Keep listening. */
    Going,

    /** The user spoke and has stopped: transcribe it. */
    Done,

    /** Nobody spoke for long enough: stop listening. */
    Nothing,
}

/**
 * Finds the end of what the user says from the microphone's level (MediaRecorder's amplitude, 0 to
 * 32767), polled now and then: speech is a level over [speech]; it ends after [quietMs] below it.
 * A recording where nothing is said ends after [waitMs], and one that never stops after [limitMs].
 */
class SpeechEnd(
    private val speech: Int = 2_000,
    private val quietMs: Long = 1_500,
    private val waitMs: Long = 9_000,
    private val limitMs: Long = 60_000,
) {
    private var startedAt = -1L
    private var lastLoud = -1L

    fun feed(level: Int, now: Long): Heard {
        if (startedAt < 0) startedAt = now
        if (level >= speech) lastLoud = now
        val spoke = lastLoud >= 0
        return when {
            spoke && now - lastLoud >= quietMs -> Heard.Done
            spoke && now - startedAt >= limitMs -> Heard.Done
            !spoke && now - startedAt >= waitMs -> Heard.Nothing
            else -> Heard.Going
        }
    }
}
