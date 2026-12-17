// The chat's rows for a phone: a run of tool calls between two messages or thoughts is one
// "steps" row, its calls a line each. A thought is its own row, its text written out. A question
// for the user (a permission request or a choice) is never part of a run: it is its own row.
package dev.neoworks.neo.session

import dev.neoworks.neo.protocol.ViewItem
import dev.neoworks.neo.ui.render.asksUser

sealed interface ChatRow {
    val key: String

    data class Single(val item: ViewItem) : ChatRow {
        override val key: String get() = item.ref
    }

    /** Tool calls and thoughts in a row, oldest first; keyed by the first, so it stays put as it grows. */
    data class Steps(val items: List<ViewItem>) : ChatRow {
        override val key: String get() = "steps:" + items.first().ref
    }
}

private val PATH = Regex("""(?<![\w.])(?:/|~/)[^\s:'"`)]+""")

/** Every absolute path in [text] cut to its last two parts: `Read …/neo-phone/4.png`. */
fun shortenPaths(text: String): String = PATH.replace(text) { match ->
    val parts = match.value.trimEnd('/').split('/').filter { it.isNotEmpty() }
    if (parts.size <= 2) match.value else "…/" + parts.takeLast(2).joinToString("/")
}

/** Whether an item folds into a run of steps: a tool call. A thought is text, shown like a reply. */
fun isStep(item: ViewItem): Boolean = item.kind == "tool" && !item.component.asksUser()

/**
 * Whether an item is a permission request the user allowed: the call it allowed is a row of its
 * own already, so the answer only repeats it. A refused one stays, it says why the call didn't run.
 */
fun isAllowedPermission(item: ViewItem): Boolean =
    item.ref.startsWith("p-") && item.kind == "tool" && item.state == "done" && !item.component.asksUser()

/** [items] oldest first as rows, oldest first. */
fun chatRows(items: List<ViewItem>): List<ChatRow> {
    val rows = ArrayList<ChatRow>()
    var run = ArrayList<ViewItem>()
    fun flush() {
        if (run.isEmpty()) return
        rows += ChatRow.Steps(run)
        run = ArrayList()
    }
    for (item in items) {
        if (isAllowedPermission(item)) continue
        if (isStep(item)) {
            run += item
        } else {
            flush()
            rows += ChatRow.Single(item)
        }
    }
    flush()
    return rows
}
