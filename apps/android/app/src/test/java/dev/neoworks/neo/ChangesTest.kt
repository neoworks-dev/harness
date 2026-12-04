package dev.neoworks.neo

import dev.neoworks.neo.protocol.CardComponent
import dev.neoworks.neo.protocol.DiffComponent
import dev.neoworks.neo.protocol.DiffLine
import dev.neoworks.neo.protocol.TextComponent
import dev.neoworks.neo.protocol.ViewItem
import dev.neoworks.neo.session.changedFiles
import org.junit.Assert.assertEquals
import org.junit.Test

class ChangesTest {
    private fun diff(path: String, add: Int, remove: Int) = DiffComponent(
        path = path,
        lines = List(add) { DiffLine("add", "+") } + List(remove) { DiffLine("remove", "-") } + DiffLine("context", " "),
    )

    private fun edit(ref: String, vararg diffs: DiffComponent, state: String = "done") =
        ViewItem(ref = ref, kind = "tool", state = state, component = CardComponent(children = diffs.toList()))

    @Test
    fun diffsAreGatheredByFileNewestChangedFirst() {
        val files = changedFiles(
            listOf(
                edit("1", diff("a.kt", 3, 1)),
                ViewItem(ref = "t", kind = "agent", component = TextComponent()),
                edit("2", diff("b.kt", 1, 0)),
                edit("3", diff("a.kt", 2, 2)),
            ),
        )
        assertEquals(listOf("a.kt", "b.kt"), files.map { it.path })
        assertEquals(5 to 3, files[0].added to files[0].removed)
        assertEquals(2, files[0].diffs.size)
    }

    @Test
    fun failedEditsAndDiffsWithoutAPathDoNotCount() {
        val files = changedFiles(listOf(edit("1", diff("a.kt", 1, 0), state = "failed"), edit("2", DiffComponent(lines = emptyList()))))
        assertEquals(emptyList<String>(), files.map { it.path })
    }
}
