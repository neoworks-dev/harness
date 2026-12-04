package dev.neoworks.neo

import dev.neoworks.neo.protocol.BlocksViewOp
import dev.neoworks.neo.protocol.CardComponent
import dev.neoworks.neo.protocol.ParagraphBlock
import dev.neoworks.neo.protocol.RemoveViewOp
import dev.neoworks.neo.protocol.SetViewOp
import dev.neoworks.neo.protocol.Span
import dev.neoworks.neo.protocol.TextComponent
import dev.neoworks.neo.protocol.ViewItem
import dev.neoworks.neo.protocol.ViewOp
import dev.neoworks.neo.protocol.ViewPage
import dev.neoworks.neo.protocol.ViewPatch
import dev.neoworks.neo.protocol.ViewSnapshot
import dev.neoworks.neo.view.SessionView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class SessionViewTest {
    private fun text(vararg lines: String) = TextComponent(blocks = lines.map { ParagraphBlock(listOf(Span(it))) })
    private fun item(ref: String, vararg lines: String) = ViewItem(ref = ref, kind = "agent", component = text(*lines))
    private fun lines(item: ViewItem, vararg path: Int): List<String> {
        var component = item.component
        for (i in path) component = (component as CardComponent).children[i]
        return (component as TextComponent).blocks.map { (it as ParagraphBlock).spans.joinToString("") { s -> s.text } }
    }

    private fun patch(seq: Long, vararg ops: ViewOp) = ViewPatch(session = "s", seq = seq, ops = ops.toList())

    private val start =SessionView.of(ViewSnapshot(session = "s", seq = 5, items = listOf(item("a", "one")), before = 2))

    @Test
    fun setReplacesHeldItemsAndAppendsNewOnes() {
        val view = start.apply(
            ViewPatch("s", seq = 6, ops = listOf(SetViewOp(item("a", "uno")), SetViewOp(item("b", "two"), appended = true))),
        )
        assertEquals(listOf("a", "b"), view.items.map { it.ref })
        assertEquals(listOf("uno"), lines(view.items[0]))
    }

    @Test
    fun anItemOutsideTheTailIsNotPulledIn() {
        val view = start.apply(ViewPatch("s", seq = 6, ops = listOf(SetViewOp(item("old", "x")))))
        assertEquals(listOf("a"), view.items.map { it.ref })
    }

    @Test
    fun blocksReplaceFromAnIndexAtAPath() {
        val card = ViewItem(ref = "c", kind = "agent", component = CardComponent(children = listOf(text("x"), text("p1", "p2"))))
        val view = start
            .apply(patch(6, SetViewOp(card, appended = true)))
            .apply(patch(7, BlocksViewOp("c", path = listOf(1), from = 1, blocks = listOf(ParagraphBlock(listOf(Span("p2 longer")))))))
        assertEquals(listOf("p1", "p2 longer"), lines(view.items[1], 1))
        assertEquals(listOf("x"), lines(view.items[1], 0))
    }

    @Test
    fun oldOrForeignPatchesChangeNothing() {
        assertSame(start, start.apply(ViewPatch("s", seq = 5, ops = listOf(RemoveViewOp("a")))))
        assertSame(start, start.apply(ViewPatch("other", seq = 9, ops = listOf(RemoveViewOp("a")))))
        assertEquals(emptyList<String>(), start.apply(patch(6, RemoveViewOp("a"))).items.map { it.ref })
    }

    @Test
    fun surfacesAreKeptApartFromTheChat() {
        val surface = item("s-plan", "todo").copy(place = "bottom")
        val view = start.apply(patch(6, SetViewOp(surface, appended = true)))
        assertEquals(listOf("a"), view.items.map { it.ref })
        assertEquals(setOf("s-plan"), view.surfaces.keys)
        assertEquals(emptySet<String>(), view.apply(patch(7, RemoveViewOp("s-plan"))).surfaces.keys)
    }

    @Test
    fun aPageGoesInFrontWithoutDuplicates() {
        val view = start.prepend(ViewPage("s", items = listOf(item("z", "zero"), item("a", "dup")), before = 0))
        assertEquals(listOf("z", "a"), view.items.map { it.ref })
        assertEquals(listOf("one"), lines(view.items[1]))
        assertEquals(0, view.before)
    }
}
