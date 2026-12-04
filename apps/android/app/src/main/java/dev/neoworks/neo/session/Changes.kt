// A session's changed files: every diff in the chat's items, gathered by path, newest edit last.
// The view carries an edit's diff in its tool item, so what is listed is what the loaded part of
// the chat changed; the session's totals (SessionInfo.added/removed) cover all of it.
package dev.neoworks.neo.session

import dev.neoworks.neo.protocol.CardComponent
import dev.neoworks.neo.protocol.Component
import dev.neoworks.neo.protocol.DiffComponent
import dev.neoworks.neo.protocol.RowComponent
import dev.neoworks.neo.protocol.StackComponent
import dev.neoworks.neo.protocol.ViewItem

data class FileChange(val path: String, val added: Int, val removed: Int, val diffs: List<DiffComponent>)

/** The files [items] change, the most recently changed first. */
fun changedFiles(items: List<ViewItem>): List<FileChange> {
    val byPath = LinkedHashMap<String, MutableList<DiffComponent>>()
    for (item in items) {
        if (item.kind != "tool" || item.state == "failed") continue
        for (diff in diffsIn(item.component)) {
            val path = diff.path ?: continue
            byPath.remove(path)?.let { byPath[path] = it }
            byPath.getOrPut(path) { ArrayList() } += diff
        }
    }
    return byPath.entries.reversed().map { (path, diffs) ->
        FileChange(
            path = path,
            added = diffs.sumOf { d -> d.lines.count { it.kind == "add" } },
            removed = diffs.sumOf { d -> d.lines.count { it.kind == "remove" } },
            diffs = diffs,
        )
    }
}

private fun diffsIn(component: Component): List<DiffComponent> = when (component) {
    is DiffComponent -> listOf(component)
    is CardComponent -> component.children.flatMap(::diffsIn)
    is StackComponent -> component.children.flatMap(::diffsIn)
    is RowComponent -> component.children.flatMap(::diffsIn)
    else -> emptyList()
}
