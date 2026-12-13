package dev.neoworks.neo

import dev.neoworks.neo.protocol.ViewSnapshot
import dev.neoworks.neo.session.ViewCache
import dev.neoworks.neo.view.SessionView
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ViewCacheTest {
    private fun view(session: String) = SessionView.of(ViewSnapshot(session, null, 1, emptyList()))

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
}
