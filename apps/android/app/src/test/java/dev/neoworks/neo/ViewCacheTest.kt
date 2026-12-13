package dev.neoworks.neo

import dev.neoworks.neo.protocol.CardComponent
import dev.neoworks.neo.protocol.CodeBlock
import dev.neoworks.neo.protocol.ParagraphBlock
import dev.neoworks.neo.protocol.RuleBlock
import dev.neoworks.neo.protocol.Span
import dev.neoworks.neo.protocol.TextComponent
import dev.neoworks.neo.protocol.UnknownComponent
import dev.neoworks.neo.protocol.ViewItem
import dev.neoworks.neo.protocol.ViewSnapshot
import dev.neoworks.neo.session.ViewCache
import dev.neoworks.neo.view.SessionView
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ViewCacheTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun view(session: String) = SessionView.of(ViewSnapshot(session, null, 1, emptyList()))

    private fun rich(session: String) = SessionView.of(
        ViewSnapshot(
            session = session,
            seq = 7,
            before = 12,
            items = listOf(
                ViewItem(
                    "a", "agent",
                    component = CardComponent(
                        title = "t",
                        children = listOf(
                            TextComponent(blocks = listOf(ParagraphBlock(listOf(Span("hi"))), RuleBlock, CodeBlock("x", "kt"))),
                            UnknownComponent("newer"),
                        ),
                    ),
                ),
                ViewItem("p", "panel", component = TextComponent(), place = "side"),
            ),
        ),
    )

    @Test
    fun theLeastRecentlyOpenedIsDroppedWhenFull() {
        val cache = ViewCache(capacity = 2)
        cache.put("a", view("a"))
        cache.put("b", view("b"))
        cache.get("a")
        cache.put("c", view("c"))
        assertNotNull(cache.get("a"))
        assertNull(cache.get("b"))
        assertNotNull(cache.get("c"))
    }

    @Test
    fun removingASessionDropsItsAgentsToo() {
        val cache = ViewCache()
        cache.put("s", view("s"))
        cache.put("s#worker", view("s"))
        cache.put("sx", view("sx"))
        cache.remove("s")
        assertNull(cache.get("s"))
        assertNull(cache.get("s#worker"))
        assertNotNull(cache.get("sx"))
    }

    @Test
    fun aWrittenViewReadsBackTheSameAfterARestart() = runBlocking {
        val dir = folder.newFolder()
        val written = rich("s")
        ViewCache(dir).apply { put("s#a/b", written); flush().join() }
        assertEquals(written, ViewCache(dir).load("s#a/b"))
    }

    @Test
    fun oneLeavingMemoryIsWrittenFirst() = runBlocking {
        val dir = folder.newFolder()
        val cache = ViewCache(dir, capacity = 1)
        cache.put("a", rich("a"))
        cache.put("b", view("b"))
        assertNull(cache.get("a"))
        assertEquals(rich("a"), cache.load("a"))
    }

    @Test
    fun aRemovedSessionIsGoneFromDisk() = runBlocking {
        val dir = folder.newFolder()
        val cache = ViewCache(dir)
        cache.put("s", rich("s"))
        cache.flush().join()
        cache.remove("s")
        assertNull(cache.load("s"))
    }
}
