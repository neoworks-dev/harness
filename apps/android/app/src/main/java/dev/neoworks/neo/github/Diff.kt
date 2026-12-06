// A pull request's diff for reviewing: split into its files, every line numbered as the file has
// it (old and new), and the two questions a review asks of it: which lines did a tap select,
// and under which line does an existing comment go.
package dev.neoworks.neo.github

import dev.neoworks.neo.protocol.DiffLine

/** One file of a diff. [lines] hold hunk headers (`@@`) and the numbered lines; the file headers are left out. */
data class DiffFile(val path: String, val oldPath: String?, val lines: List<DiffLine>) {
    val added: Int get() = lines.count { it.kind == "add" }
    val removed: Int get() = lines.count { it.kind == "remove" }
    val renamed: Boolean get() = oldPath != null && oldPath != path

    /** Nothing but removed lines: the file is gone (or emptied), and its head version has no text to show. */
    val deleted: Boolean
        get() = lines.any { it.kind == "remove" } && lines.none { it.kind == "add" || it.kind == "context" }
}

private val HUNK = Regex("""^@@ -(\d+)(?:,\d+)? \+(\d+)(?:,\d+)? @@""")

/** The files of a `git diff` / `gh pr diff` text, in order. Anything before the first file is dropped. */
fun splitDiff(diff: String): List<DiffFile> {
    val files = ArrayList<DiffFile>()
    var path: String? = null
    var oldPath: String? = null
    var lines = ArrayList<DiffLine>()
    var inHunk = false
    var old = 0
    var new = 0

    fun finish() {
        val p = path ?: return
        files += DiffFile(p, oldPath, lines)
    }

    // Without the text's last newline, which would read as one more empty context line.
    for (line in diff.removeSuffix("\n").lines()) {
        if (line.startsWith("diff --git ")) {
            finish()
            val (a, b) = namesOf(line)
            path = b
            oldPath = a
            lines = ArrayList()
            inHunk = false
            continue
        }
        if (path == null) continue
        val hunk = HUNK.find(line)
        if (hunk != null) {
            inHunk = true
            old = hunk.groupValues[1].toInt()
            new = hunk.groupValues[2].toInt()
            lines += DiffLine("hunk", line)
            continue
        }
        if (!inHunk) {
            // The file's header lines: the names, as they are when git's own line can't be split.
            when {
                line.startsWith("--- ") -> line.removePrefix("--- ").pathOrNull("a/")?.let { oldPath = it }
                line.startsWith("+++ ") -> line.removePrefix("+++ ").pathOrNull("b/")?.let { path = it }
                line.startsWith("rename from ") -> oldPath = line.removePrefix("rename from ")
                line.startsWith("rename to ") -> path = line.removePrefix("rename to ")
            }
            continue
        }
        when {
            line.startsWith("+") -> lines += DiffLine("add", line.substring(1), null, new++)
            line.startsWith("-") -> lines += DiffLine("remove", line.substring(1), old++, null)
            line.startsWith("\\") -> Unit // "\ No newline at end of file"
            else -> lines += DiffLine("context", if (line.startsWith(" ")) line.substring(1) else line, old++, new++)
        }
    }
    finish()
    return files
}

/** `a/x b/x` of a `diff --git` line as (old, new); a path with spaces is cut at the middle ` b/`. */
private fun namesOf(line: String): Pair<String?, String> {
    val rest = line.removePrefix("diff --git ")
    val at = rest.indexOf(" b/")
    if (at < 0) return null to rest.substringAfterLast(' ')
    return rest.substring(0, at).removePrefix("a/") to rest.substring(at + 3)
}

/** The path in a `---` / `+++` header; null for /dev/null. */
private fun String.pathOrNull(prefix: String): String? {
    val name = substringBefore('\t').trim()
    return if (name == "/dev/null") null else name.removePrefix(prefix)
}

/** A file's text as its lines, without the empty one a closing newline would make. */
fun fileLines(text: String): List<String> = if (text.isEmpty()) emptyList() else text.removeSuffix("\n").lines()

// ---- Selecting lines to comment on ---------------------------------------------------------

/** Lines a comment goes on: of the new version, or with [old] of the old one (a removed line). */
data class LineTarget(val path: String, val start: Int, val end: Int, val old: Boolean) {
    val single: Boolean get() = start == end
}

/**
 * The indices from the tapped line [anchor] to [to], clamped so the range stays in one hunk (a
 * comment can't span two) and in order.
 */
fun selectRange(lines: List<DiffLine>, anchor: Int, to: Int): IntRange {
    if (anchor !in lines.indices) return IntRange.EMPTY
    val target = to.coerceIn(lines.indices)
    var lo = anchor
    var hi = anchor
    if (target >= anchor) {
        while (hi < target && lines[hi + 1].kind != "hunk") hi++
    } else {
        while (lo > target && lines[lo - 1].kind != "hunk") lo--
    }
    return lo..hi
}

/**
 * Where a comment on [range] of [file]'s lines goes: the new version's lines when any is there
 * (removed lines in the range are skipped), the old version's when the range is only removed
 * lines. Null for a range with no line to comment on, such as a hunk header.
 */
fun targetOf(file: DiffFile, range: IntRange): LineTarget? {
    val picked = range.mapNotNull { file.lines.getOrNull(it) }.filter { it.kind != "hunk" }
    if (picked.isEmpty()) return null
    val new = picked.filter { it.kind != "remove" }.mapNotNull { it.new }
    if (new.isNotEmpty()) return LineTarget(file.path, new.min(), new.max(), old = false)
    val old = picked.mapNotNull { it.old }
    if (old.isEmpty()) return null
    return LineTarget(file.path, old.min(), old.max(), old = true)
}

// ---- Existing comments ----------------------------------------------------------------------

/** The comments of a file placed under its lines (by index), and the ones that fit no line. */
data class Placed(val byLine: Map<Int, List<ReviewComment>>, val loose: List<ReviewComment>)

/**
 * Places the review comments of [file] under the line each is on: a removed line by its old
 * number, any other by its new one. The ones without a line, outdated by a later push, or on a
 * line this diff doesn't show are [Placed.loose].
 */
fun placeComments(file: DiffFile, comments: List<ReviewComment>): Placed {
    val byLine = LinkedHashMap<Int, MutableList<ReviewComment>>()
    val loose = ArrayList<ReviewComment>()
    for (comment in comments) {
        if (comment.path != file.path) continue
        val at = if (comment.line == null || comment.outdated) {
            -1
        } else {
            file.lines.indexOfFirst { l ->
                if (comment.old) l.kind == "remove" && l.old == comment.line else l.kind != "remove" && l.kind != "hunk" && l.new == comment.line
            }
        }
        if (at >= 0) byLine.getOrPut(at) { ArrayList() } += comment else loose += comment
    }
    return Placed(byLine, loose)
}
