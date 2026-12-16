// Suggestions for the word being typed, as github.com offers them: in the search, a qualifier's
// name (`lab` → `label:`) and its values (labels, people, states); in a comment, people after `@`.
// A strip of chips shows them over the keyboard's reach; a tap puts one in place of the word.
package dev.neoworks.neo.github

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import dev.neoworks.neo.ui.cardColor
import dev.neoworks.neo.ui.pressable
import dev.neoworks.ui.NeoTheme
import dev.neoworks.ui.Text
import dev.neoworks.ui.tokens.NeoTypography

enum class SuggestMode { Search, Comment }

/** The word at the cursor: where it starts and ends in the text, and what it says. */
data class Word(val start: Int, val end: Int, val text: String)

/** One suggestion: what the chip says, what replaces the word, and a label's colour. */
data class Suggestion(val shown: String, val insert: String, val rgb: Long? = null, val person: Boolean = false)

private val PEOPLE_QUALIFIERS = listOf("author", "assignee", "mentions", "involves", "commenter", "reviewed-by", "review-requested")
private val LABEL_QUALIFIERS = listOf("label")
private val STATES = listOf("open", "closed", "merged", "draft")
private val QUALIFIERS = LABEL_QUALIFIERS + PEOPLE_QUALIFIERS + listOf("is", "no", "milestone", "sort")

/** The word the cursor is in or just after; in the search a quoted value is one word (`label:"needs review"`). */
fun wordAt(text: String, cursor: Int): Word? {
    if (cursor < 0 || cursor > text.length) return null
    var quoted = false
    var start = 0
    for (i in 0 until cursor) {
        val c = text[i]
        if (c == '"') quoted = !quoted
        if (c.isWhitespace() && !quoted) start = i + 1
    }
    var end = cursor
    while (end < text.length && (quoted || !text[end].isWhitespace())) {
        if (text[end] == '"') quoted = !quoted
        end++
    }
    if (start == cursor) return null
    return Word(start, end, text.substring(start, end))
}

private fun rank(candidates: List<Suggestion>, typed: String, key: (Suggestion) -> String): List<Suggestion> {
    val t = typed.lowercase()
    val prefix = candidates.filter { key(it).lowercase().startsWith(t) }
    val inside = candidates.filter { key(it).lowercase().contains(t) && it !in prefix }
    return (prefix + inside).take(12)
}

private fun quote(value: String) = if (value.any { it.isWhitespace() }) "\"$value\"" else value

/** What to offer for [word]; empty when nothing fits or the word is already one of them. */
fun suggest(mode: SuggestMode, word: Word, labels: List<Label>, people: List<String>): List<Suggestion> {
    val w = word.text
    val out = when (mode) {
        SuggestMode.Comment -> {
            if (!w.startsWith("@")) return emptyList()
            rank(people.map { Suggestion("@$it", "@$it ", person = true) }, w.drop(1)) { it.shown.drop(1) }
        }
        SuggestMode.Search -> {
            val colon = w.indexOf(':')
            if (colon < 0) {
                val bare = w.removePrefix("-")
                if (bare.isEmpty()) return emptyList()
                QUALIFIERS.filter { it.startsWith(bare.lowercase()) && it != bare }
                    .map { Suggestion("$it:", w.take(w.length - bare.length) + "$it:") }
            } else {
                val negated = w.startsWith("-")
                val name = w.substring(if (negated) 1 else 0, colon).lowercase()
                val value = w.substring(colon + 1).trim('"').removePrefix("@")
                val sign = if (negated) "-" else ""
                // `labels:` is what people type; GitHub knows `label:`.
                val qualifier = if (name == "labels") "label" else name
                when (qualifier) {
                    in LABEL_QUALIFIERS -> rank(labels.map { Suggestion(it.name, "$sign$qualifier:${quote(it.name)} ", it.rgb) }, value) { it.shown }
                    in PEOPLE_QUALIFIERS -> rank(people.map { Suggestion(it, "$sign$qualifier:$it ", person = true) }, value) { it.shown }
                    "is" -> rank(STATES.map { Suggestion(it, "${sign}is:$it ") }, value) { it.shown }
                    else -> emptyList()
                }
            }
        }
    }
    return out.filter { it.insert.trimEnd() != w }
}

/** [value] with [word] replaced by [insert], the cursor after it. */
fun applySuggestion(value: String, word: Word, insert: String): TextFieldValue {
    val rest = value.substring(word.end)
    // Don't double a space the text already has.
    val ins = if (insert.endsWith(' ') && rest.startsWith(' ')) insert.dropLast(1) else insert
    val text = value.substring(0, word.start) + ins + rest
    val cursor = word.start + ins.length + if (ins != insert) 1 else 0
    return TextFieldValue(text, TextRange(cursor.coerceAtMost(text.length)))
}

/** People to offer: those in the thread first, newest voice first, then whoever can be assigned. */
fun peopleOf(detail: Detail?, assignable: List<Person>): List<String> {
    val thread = buildList {
        detail?.comments?.asReversed()?.forEach { add(it.author) }
        detail?.reviewComments?.asReversed()?.forEach { add(it.author) }
        detail?.reviews?.asReversed()?.forEach { add(it.author) }
        detail?.author?.let { add(it) }
    }
    return (thread + assignable.map { it.login }).filter { it.isNotEmpty() }.distinct()
}

/**
 * GhField with suggestions: the strip shows under it ([above] puts it over, for a box at the
 * screen's foot) while the word at the cursor has some.
 */
@Composable
fun GhSuggestField(
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    mode: SuggestMode,
    labels: List<Label>,
    people: List<String>,
    modifier: Modifier = Modifier,
    above: Boolean = false,
    minHeight: Int = 48,
    singleLine: Boolean = false,
    keyboard: KeyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
) {
    var field by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    // Changed from outside (cleared after sending): the field follows.
    if (field.text != value) field = TextFieldValue(value, TextRange(value.length))
    val word = if (field.selection.collapsed) wordAt(field.text, field.selection.start) else null
    val suggestions = remember(word, mode, labels, people) { word?.let { suggest(mode, it, labels, people) }.orEmpty() }
    val strip: @Composable () -> Unit = {
        if (word != null && suggestions.isNotEmpty()) {
            SuggestionStrip(suggestions) { s ->
                field = applySuggestion(field.text, word, s.insert)
                onChange(field.text)
            }
        }
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (above) strip()
        GhField(
            field,
            {
                field = it
                if (it.text != value) onChange(it.text)
            },
            placeholder,
            minHeight = minHeight,
            singleLine = singleLine,
            keyboard = keyboard,
        )
        if (!above) strip()
    }
}

/** Somebody's GitHub picture, round. */
@Composable
fun Avatar(login: String, size: Int, modifier: Modifier = Modifier) {
    AsyncImage(
        model = "https://github.com/$login.png?size=${size * 3}",
        contentDescription = null,
        modifier = modifier.size(size.dp).clip(CircleShape).background(NeoTheme.colors.sunken),
    )
}

@Composable
private fun SuggestionStrip(suggestions: List<Suggestion>, onPick: (Suggestion) -> Unit) {
    val colors = NeoTheme.colors
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        suggestions.forEach { s ->
            Row(
                Modifier
                    .heightIn(min = 36.dp)
                    .clip(CircleShape)
                    .pressable({ onPick(s) }, shape = CircleShape)
                    .clip(CircleShape)
                    .background(cardColor())
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                s.rgb?.let { Box(Modifier.size(10.dp).background(Color(0xFF000000 or it), CircleShape)) }
                if (s.person) Avatar(s.shown.removePrefix("@"), 18)
                Text(s.shown, style = NeoTypography.BodySmall, color = colors.text, maxLines = 1)
            }
        }
    }
}
