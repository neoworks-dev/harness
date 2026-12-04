// A session's view as the app holds it: the snapshot from view.subscribe with every view.patch
// and view.page applied in order. Pure and immutable, so the UI can hold it in a StateFlow and
// tests can drive it without a daemon.
package dev.neoworks.neo.view

import dev.neoworks.neo.protocol.BlocksViewOp
import dev.neoworks.neo.protocol.CardComponent
import dev.neoworks.neo.protocol.Component
import dev.neoworks.neo.protocol.RemoveViewOp
import dev.neoworks.neo.protocol.RowComponent
import dev.neoworks.neo.protocol.SetViewOp
import dev.neoworks.neo.protocol.StackComponent
import dev.neoworks.neo.protocol.TextComponent
import dev.neoworks.neo.protocol.UnknownViewOp
import dev.neoworks.neo.protocol.ViewItem
import dev.neoworks.neo.protocol.ViewPage
import dev.neoworks.neo.protocol.ViewPatch
import dev.neoworks.neo.protocol.ViewSnapshot

data class SessionView(
    val session: String,
    /** The seq of the last patch applied; patches at or below it are already in. */
    val seq: Long,
    /** Chat items, oldest first. */
    val items: List<ViewItem>,
    /** Surfaces (items with `place`), by ref. */
    val surfaces: Map<String, ViewItem> = emptyMap(),
    /** Items older than the first one held, not loaded yet (view.page brings them). */
    val before: Int = 0,
    /** Set for one subagent's view (view.subscribe with agent); null for the session's own. */
    val agent: String? = null,
) {
    companion object {
        fun of(snapshot: ViewSnapshot): SessionView = SessionView(
            agent = snapshot.agent,
            session = snapshot.session,
            seq = snapshot.seq,
            items = snapshot.items.filter { it.place == null },
            surfaces = (snapshot.surfaces.orEmpty() + snapshot.items.filter { it.place != null }).associateBy { it.ref },
            before = snapshot.before ?: 0,
        )
    }

    /** This view with a patch applied; one that is not newer than [seq] changes nothing. */
    fun apply(patch: ViewPatch): SessionView {
        if (patch.session != session || patch.agent != agent || patch.seq <= seq) return this
        var items = items
        var surfaces = surfaces
        for (op in patch.ops) {
            when (op) {
                is SetViewOp -> {
                    val item = op.item
                    if (item.place != null) {
                        surfaces = surfaces + (item.ref to item)
                        continue
                    }
                    val at = items.indexOfFirst { it.ref == item.ref }
                    items = when {
                        at >= 0 -> items.toMutableList().also { it[at] = item }
                        // Not held: new at the end, or an older item outside the tail we hold.
                        op.appended == true -> items + item
                        else -> items
                    }
                }
                is BlocksViewOp -> {
                    val at = items.indexOfFirst { it.ref == op.ref }
                    if (at >= 0) {
                        val old = items[at]
                        val component = replaceBlocks(old.component, op.path, op.from, op)
                        if (component !== old.component) {
                            items = items.toMutableList().also { it[at] = old.copy(component = component) }
                        }
                    }
                }
                is RemoveViewOp -> {
                    if (surfaces.containsKey(op.ref)) surfaces = surfaces - op.ref
                    else items = items.filterNot { it.ref == op.ref }
                }
                is UnknownViewOp -> Unit
            }
        }
        return copy(seq = patch.seq, items = items, surfaces = surfaces)
    }

    /** This view with an older page put in front (the reply to view.page). */
    fun prepend(page: ViewPage): SessionView {
        if (page.session != session || page.agent != agent) return this
        val held = items.mapTo(HashSet()) { it.ref }
        val older = page.items.filter { it.place == null && it.ref !in held }
        return copy(items = older + items, before = page.before ?: 0)
    }
}

/** The component with the text at `path` having blocks[from..] replaced; the same one when the path is wrong. */
private fun replaceBlocks(component: Component, path: List<Int>, from: Int, op: BlocksViewOp): Component {
    if (path.isEmpty()) {
        if (component !is TextComponent) return component
        val kept = component.blocks.take(from.coerceIn(0, component.blocks.size))
        return component.copy(blocks = kept + op.blocks)
    }
    val index = path.first()
    val rest = path.drop(1)
    fun swap(children: List<Component>): List<Component>? {
        val child = children.getOrNull(index) ?: return null
        val replaced = replaceBlocks(child, rest, from, op)
        if (replaced === child) return null
        return children.toMutableList().also { it[index] = replaced }
    }
    return when (component) {
        is CardComponent -> swap(component.children)?.let { component.copy(children = it) } ?: component
        is StackComponent -> swap(component.children)?.let { component.copy(children = it) } ?: component
        is RowComponent -> swap(component.children)?.let { component.copy(children = it) } ?: component
        else -> component
    }
}
