// Which steps are worth looking at. Reading a file, a search, `sed -n 1,40p`, `git status`: the
// agent looking around, which the user rarely wants to read. A run of those folds into one
// faint line that opens to them; builds, tests, installs, edits and anything that failed or
// still runs show as they are.
package dev.neoworks.neo.session

import dev.neoworks.neo.protocol.ViewItem

/** Programs that only look: their command changes nothing (sed and find only without -i, -delete…). */
private val LOOKING = setOf(
    "cat", "head", "tail", "less", "grep", "rg", "ag", "ls", "find", "fd", "wc", "pwd", "echo", "which", "type",
    "file", "stat", "tree", "du", "df", "jq", "sort", "uniq", "cut", "tr", "column", "basename", "dirname",
    "realpath", "readlink", "diff", "cmp", "sed", "awk", "nl", "true", "date", "env", "printenv", "cd", "test", "[",
)

/** git and gh subcommands that only read. */
private val GIT_LOOKING = setOf("status", "log", "diff", "show", "branch", "rev-parse", "ls-files", "blame", "grep", "remote", "describe", "shortlog")
private val GH_LOOKING = setOf("view", "list", "status", "diff", "checks")

/** Whether one simple command (no `&&`, `;` or `|` in it) only looks. */
private fun looks(command: String): Boolean {
    val words = command.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        // Leading VAR=value assignments set the environment for the command.
        .dropWhile { Regex("^[A-Za-z_][A-Za-z0-9_]*=.*").matches(it) }
    val program = words.firstOrNull()?.substringAfterLast('/') ?: return true
    val args = words.drop(1)
    return when (program) {
        "sed" -> args.none { it.startsWith("-i") || it == "--in-place" }
        "find" -> args.none { it == "-delete" || it == "-exec" || it == "-execdir" }
        "git" -> args.firstOrNull { !it.startsWith("-") } in GIT_LOOKING
        "gh" -> args.filter { !it.startsWith("-") }.getOrNull(1) in GH_LOOKING
        else -> program in LOOKING
    }
}

/** Whether a shell command only looks: each part of it does, and nothing is written to a file. */
fun looksOnly(command: String): Boolean {
    // A write to a file (not to /dev/null or a descriptor) is doing something.
    if (Regex(">{1,2}\\s*(?!/dev/null|&)[^\\s]").containsMatchIn(command)) return false
    return command.split(Regex("&&|\\|\\||;|\\||\\n")).all { looks(it) }
}

/** Tool titles of reading and searching (Claude Code's Read, Grep, Glob; neo's read, search…). */
private val LOOKING_TITLES = listOf("read", "view", "list", "grep", "glob", "search", "find", "ls")

/** Whether a step is the agent looking around: done, and a read, a search or a command that only looks. */
fun isQuiet(item: ViewItem): Boolean {
    if (item.kind != "tool" || item.state != "done") return false
    val command = item.command
    if (command != null) return looksOnly(command)
    val title = (item.label ?: return false).substringAfter(": ").lowercase()
    return LOOKING_TITLES.any { title == it || title.startsWith("$it ") }
}

/** A run of steps as drawn: one step, or several quiet ones folded into a line. */
sealed interface StepGroup {
    data class One(val item: ViewItem) : StepGroup
    data class Quiet(val items: List<ViewItem>) : StepGroup
}

/** [items] with each run of two or more quiet steps folded; a lone quiet step stays as it is. */
fun groupQuiet(items: List<ViewItem>): List<StepGroup> {
    val out = ArrayList<StepGroup>()
    var run = ArrayList<ViewItem>()
    fun flush() {
        if (run.size >= 2) out += StepGroup.Quiet(run) else run.forEach { out += StepGroup.One(it) }
        run = ArrayList()
    }
    for (item in items) {
        if (isQuiet(item)) {
            run += item
        } else {
            flush()
            out += StepGroup.One(item)
        }
    }
    flush()
    return out
}

/** The folded line: `Looked around · 4 steps`. */
fun quietSummary(count: Int): String = "Looked around · $count steps"
