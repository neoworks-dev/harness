// What the changes sheet lists, worked out from session.changes: each file named by its last part
// with its folder below, relative to the folder all of them share, and a bar showing how much
// of the biggest change it is. The daemon counts over the whole chat; this only arranges.
package dev.neoworks.neo.session

import dev.neoworks.neo.protocol.SessionChange

/** One listed file: the [name], the [folder] it is in (relative to the shared root), and its bar. */
data class ChangeRow(
    val change: SessionChange,
    val name: String,
    val folder: String,
    /** Share of the bar's full width that is added lines (green) and removed ones (red); 0 when it changed nothing. */
    val addedShare: Float,
    val removedShare: Float,
)

/** The listed files with the folder they all share and the totals. */
data class ChangeList(val rows: List<ChangeRow>, val root: String, val added: Int, val removed: Int)

/** A bar never gets thinner than this, so a one-line change is still seen next to a big one. */
private const val LEAST_BAR = 0.06f

fun changeList(files: List<SessionChange>): ChangeList {
    val root = sharedFolder(files.map { it.path.substringBeforeLast('/', "") })
    val biggest = files.maxOfOrNull { it.added + it.removed } ?: 0
    val rows = files.map { file ->
        val size = file.added + file.removed
        val width = if (size == 0 || biggest == 0) 0f else maxOf(LEAST_BAR, size.toFloat() / biggest)
        ChangeRow(
            change = file,
            name = file.path.substringAfterLast('/'),
            folder = file.path.substringBeforeLast('/', "").removePrefix(root).trim('/'),
            addedShare = if (size == 0) 0f else width * file.added / size,
            removedShare = if (size == 0) 0f else width * file.removed / size,
        )
    }
    return ChangeList(rows, root, files.sumOf { it.added }, files.sumOf { it.removed })
}

/** The folder every one of [folders] is in or under; empty when they share none. */
internal fun sharedFolder(folders: List<String>): String {
    val first = folders.firstOrNull()?.split('/') ?: return ""
    var shared = first.size
    for (folder in folders) {
        val parts = folder.split('/')
        var i = 0
        while (i < shared && i < parts.size && parts[i] == first[i]) i++
        shared = i
    }
    return first.take(shared).joinToString("/")
}
