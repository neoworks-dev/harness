// GitHub-flavoured markdown, as much as an issue or a comment uses, into the blocks the chat
// draws (protocol Block / Span): paragraphs, headings, lists (nested, task items), quotes, fenced
// code, rules, tables, and inline bold, italic, strike, code and links. HTML comments are
// dropped and other HTML tags left out; what isn't understood stays as plain text.
package dev.neoworks.neo.github

import dev.neoworks.neo.protocol.Block
import dev.neoworks.neo.protocol.CodeBlock
import dev.neoworks.neo.protocol.HeadingBlock
import dev.neoworks.neo.protocol.ListBlock
import dev.neoworks.neo.protocol.ListEntry
import dev.neoworks.neo.protocol.ParagraphBlock
import dev.neoworks.neo.protocol.QuoteBlock
import dev.neoworks.neo.protocol.RuleBlock
import dev.neoworks.neo.protocol.Span
import dev.neoworks.neo.protocol.TableBlock
import dev.neoworks.neo.protocol.TableCell

private val COMMENT = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL)
private val HEADING = Regex("""^ {0,3}(#{1,6})\s+(.*?)(?:\s+#+)?\s*$""")
private val RULE = Regex("""^ {0,3}([-*_])(?: *\1){2,} *$""")
private val ITEM = Regex("""^( *)([-*+]|\d{1,9}[.)])\s+(.*)$""")
private val FENCE = Regex("""^ {0,3}(`{3,}|~{3,})\s*([^`\s]*).*$""")
private val TABLE_RULE = Regex("""^\s*\|?\s*:?-+:?\s*(\|\s*:?-+:?\s*)*\|?\s*$""")
private val TAG = Regex("""^</?([a-zA-Z][a-zA-Z0-9]*)(?:\s[^<>]*)?/?>""")

fun parseMarkdown(text: String): List<Block> =
    blocksOf(text.replace("\r\n", "\n").replace(COMMENT, "").split('\n'))

private fun indentOf(line: String) = line.length - line.trimStart(' ').length

private fun startsBlock(line: String): Boolean =
    HEADING.matches(line) || RULE.matches(line) || FENCE.matches(line) || line.trimStart().startsWith(">") || ITEM.matches(line)

private fun blocksOf(lines: List<String>): List<Block> {
    val out = ArrayList<Block>()
    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        if (line.isBlank()) {
            i++
            continue
        }
        val fence = FENCE.matchEntire(line)
        if (fence != null) {
            val mark = fence.groupValues[1]
            val body = ArrayList<String>()
            i++
            while (i < lines.size && !lines[i].trimStart().startsWith(mark)) body += lines[i++]
            i++ // the closing fence, if there is one
            out += CodeBlock(body.joinToString("\n"), fence.groupValues[2].ifEmpty { null })
            continue
        }
        val heading = HEADING.matchEntire(line)
        if (heading != null) {
            out += HeadingBlock(heading.groupValues[1].length, parseInline(heading.groupValues[2]))
            i++
            continue
        }
        if (RULE.matches(line)) {
            out += RuleBlock
            i++
            continue
        }
        if (line.trimStart().startsWith(">")) {
            val quoted = ArrayList<String>()
            while (i < lines.size && lines[i].trimStart().startsWith(">")) {
                quoted += lines[i].trimStart().removePrefix(">").removePrefix(" ")
                i++
            }
            out += QuoteBlock(blocksOf(quoted))
            continue
        }
        if (ITEM.matches(line)) {
            val (list, next) = listAt(lines, i)
            out += list
            i = next
            continue
        }
        if (line.contains('|') && i + 1 < lines.size && TABLE_RULE.matches(lines[i + 1]) && lines[i + 1].contains('-')) {
            val header = cells(line)
            val rows = ArrayList<List<TableCell>>()
            val align = cells(lines[i + 1]).map { c ->
                val t = c.spans.joinToString("") { it.text }.trim()
                when {
                    t.startsWith(":") && t.endsWith(":") -> "center"
                    t.endsWith(":") -> "right"
                    else -> "left"
                }
            }
            i += 2
            while (i < lines.size && lines[i].isNotBlank() && lines[i].contains('|')) rows += cells(lines[i++])
            out += TableBlock(header, rows, align)
            continue
        }
        val paragraph = ArrayList<String>()
        while (i < lines.size && lines[i].isNotBlank() && (paragraph.isEmpty() || !startsBlock(lines[i]))) {
            paragraph += lines[i].trim()
            i++
        }
        out += ParagraphBlock(parseInline(paragraph.joinToString("\n")))
    }
    return out
}

private fun cells(line: String): List<TableCell> {
    val inner = line.trim().removePrefix("|").removeSuffix("|")
    val parts = ArrayList<String>()
    val cell = StringBuilder()
    var k = 0
    while (k < inner.length) {
        val c = inner[k]
        if (c == '\\' && k + 1 < inner.length && inner[k + 1] == '|') {
            cell.append('|')
            k += 2
            continue
        }
        if (c == '|') {
            parts += cell.toString()
            cell.clear()
        } else {
            cell.append(c)
        }
        k++
    }
    parts += cell.toString()
    return parts.map { TableCell(parseInline(it.trim())) }
}

/** The list starting at [start] and the index of the line after it. Deeper lines belong to an item. */
private fun listAt(lines: List<String>, start: Int): Pair<ListBlock, Int> {
    val first = ITEM.matchEntire(lines[start])!!
    val base = first.groupValues[1].length
    val ordered = first.groupValues[2].first().isDigit()
    val items = ArrayList<ListEntry>()
    var i = start
    while (i < lines.size) {
        val m = ITEM.matchEntire(lines[i]) ?: break
        if (m.groupValues[1].length != base || m.groupValues[2].first().isDigit() != ordered) break
        val contentIndent = base + m.groupValues[2].length + 1
        val content = arrayListOf(m.groupValues[3])
        i++
        while (i < lines.size) {
            val l = lines[i]
            if (l.isBlank()) {
                // A blank line keeps the item going only when the next line is indented under it.
                var j = i
                while (j < lines.size && lines[j].isBlank()) j++
                if (j < lines.size && indentOf(lines[j]) > base) {
                    while (i < j) content += lines[i++]
                    continue
                }
                break
            }
            if (indentOf(l) > base) {
                content += l.drop(minOf(indentOf(l), contentIndent))
                i++
            } else if (!startsBlock(l)) {
                content += l.trim() // a line carried on without its indent
                i++
            } else {
                break
            }
        }
        var checked: Boolean? = null
        val head = content[0]
        if (head.startsWith("[ ] ") || head == "[ ]") {
            checked = false
            content[0] = head.removePrefix("[ ]").trimStart()
        } else if (head.startsWith("[x] ", ignoreCase = true) || head.equals("[x]", ignoreCase = true)) {
            checked = true
            content[0] = head.drop(3).trimStart()
        }
        items += ListEntry(checked, blocksOf(content))
    }
    val number = if (ordered) first.groupValues[2].dropLast(1).toIntOrNull() else null
    return ListBlock(ordered, number, items) to i
}

// ---- Inline ----------------------------------------------------------------------------------

/** Text with `**bold**`, `*italic*`, `~~strike~~`, `` `code` `` and links as spans. */
fun parseInline(text: String): List<Span> {
    val out = ArrayList<Span>()
    val buf = StringBuilder()
    var bold = false
    var italic = false
    var strike = false

    fun flush() {
        if (buf.isEmpty()) return
        val span = Span(buf.toString(), bold.takeIf { it }, italic.takeIf { it }, null, strike.takeIf { it }, null)
        val last = out.lastOrNull()
        if (last != null && last.copy(text = "") == span.copy(text = "")) {
            out[out.lastIndex] = last.copy(text = last.text + span.text)
        } else {
            out += span
        }
        buf.clear()
    }

    fun styled(spans: List<Span>, href: String?) {
        flush()
        for (s in spans) {
            out += s.copy(
                bold = if (bold) true else s.bold,
                italic = if (italic) true else s.italic,
                strike = if (strike) true else s.strike,
                href = href ?: s.href,
            )
        }
    }

    var i = 0
    while (i < text.length) {
        val c = text[i]
        val rest = text.substring(i)
        when {
            c == '\\' && i + 1 < text.length && text[i + 1] in "\\`*_{}[]()#+-.!|~<>" -> {
                buf.append(text[i + 1])
                i += 2
            }
            c == '`' -> {
                val run = rest.takeWhile { it == '`' }
                val close = text.indexOf(run, i + run.length)
                if (close < 0) {
                    buf.append(run)
                    i += run.length
                } else {
                    flush()
                    out += Span(text.substring(i + run.length, close).trim(), bold.takeIf { it }, italic.takeIf { it }, true, strike.takeIf { it }, null)
                    i = close + run.length
                }
            }
            c == '!' && rest.startsWith("![") && link(text, i + 1) != null -> {
                val (label, url, end) = link(text, i + 1)!!
                styled(listOf(Span(label.ifEmpty { "image" }, href = url)), null)
                i = end
            }
            c == '[' && link(text, i) != null -> {
                val (label, url, end) = link(text, i)!!
                styled(parseInline(label).ifEmpty { listOf(Span(url)) }, url)
                i = end
            }
            rest.startsWith("http://") || rest.startsWith("https://") -> {
                if (i > 0 && text[i - 1].isLetterOrDigit()) {
                    buf.append(c)
                    i++
                } else {
                    val url = rest.takeWhile { !it.isWhitespace() && it != '<' && it != '>' }.trimEnd('.', ',', ';', ':', ')', '!', '?', '"', '\'')
                    styled(listOf(Span(url)), url)
                    i += url.length
                }
            }
            c == '<' && TAG.find(rest) != null -> {
                val tag = TAG.find(rest)!!
                if (tag.groupValues[1].equals("br", ignoreCase = true)) buf.append('\n')
                i += tag.value.length
            }
            rest.startsWith("**") || rest.startsWith("__") -> {
                val mark = rest.substring(0, 2)
                if (bold || text.indexOf(mark, i + 2) > i + 2) {
                    flush()
                    bold = !bold
                } else {
                    buf.append(mark)
                }
                i += 2
            }
            rest.startsWith("~~") -> {
                if (strike || text.indexOf("~~", i + 2) > i + 2) {
                    flush()
                    strike = !strike
                } else {
                    buf.append("~~")
                }
                i += 2
            }
            c == '*' || c == '_' -> {
                val before = text.getOrNull(i - 1)
                val after = text.getOrNull(i + 1)
                // `snake_case` and `2 * 3` are not emphasis: an underscore sits at a word's edge, a star hugs its text.
                val opens = !italic && after != null && !after.isWhitespace() && (c == '*' || before == null || !before.isLetterOrDigit()) &&
                    text.indexOf(c, i + 1) > i + 1
                val closes = italic && before != null && !before.isWhitespace() && (c == '*' || after == null || !after.isLetterOrDigit())
                if (opens || closes) {
                    flush()
                    italic = !italic
                } else {
                    buf.append(c)
                }
                i++
            }
            else -> {
                buf.append(c)
                i++
            }
        }
    }
    flush()
    return out
}

/** `[label](url)` at [at]: the label, the url and the index after it; null when it isn't one. */
private fun link(text: String, at: Int): Triple<String, String, Int>? {
    if (text.getOrNull(at) != '[') return null
    var depth = 0
    var k = at
    while (k < text.length) {
        when (text[k]) {
            '[' -> depth++
            ']' -> {
                depth--
                if (depth == 0) break
            }
        }
        k++
    }
    if (k >= text.length || text.getOrNull(k + 1) != '(') return null
    val close = text.indexOf(')', k + 2)
    if (close < 0) return null
    val url = text.substring(k + 2, close).trim().substringBefore(' ')
    if (url.isEmpty()) return null
    return Triple(text.substring(at + 1, k), url, close + 1)
}
