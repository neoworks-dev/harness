package dev.neoworks.neo

import dev.neoworks.neo.github.FRESH_MS
import dev.neoworks.neo.github.GithubCache
import dev.neoworks.neo.github.Label
import dev.neoworks.neo.github.MemoryStore
import dev.neoworks.neo.github.cacheKey
import dev.neoworks.neo.github.colorsOf
import dev.neoworks.neo.github.prefetchDue
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GithubCacheTest {
    private val issueArgs = buildJsonObject {
        put("repo", "acme/site")
        put("number", 12)
    }

    @Test
    fun theSameCallIsTheSameKeyWhateverTheOrderOfItsArgs() {
        val reordered = buildJsonObject {
            put("number", 12)
            put("repo", "acme/site")
        }
        assertEquals(cacheKey("/w", "issue", issueArgs), cacheKey("/w", "issue", reordered))
    }

    @Test
    fun aReadIsKeptAndAWriteIsNot() {
        val cache = GithubCache()
        cache.put("/w", "issue", issueArgs, JsonPrimitive("kept"))
        cache.put("/w", "comment", issueArgs, JsonPrimitive("never"))
        assertEquals(JsonPrimitive("kept"), cache.get("/w", "issue", issueArgs))
        assertNull(cache.get("/w", "comment", issueArgs))
        assertNull(cache.get("/elsewhere", "issue", issueArgs))
    }

    @Test
    fun whatWasKeptOutlastsTheAppInItsStore() {
        val store = MemoryStore()
        GithubCache(store).put("/w", "issue", issueArgs, JsonPrimitive("from before"))
        // A new cache over the same store: the app started again.
        assertEquals(JsonPrimitive("from before"), GithubCache(store).get("/w", "issue", issueArgs))
    }

    @Test
    fun theLabelsKeptGiveTheirColoursByName() {
        val labels = listOf(Label("bug", 0xD73A4A), Label("docs", 0x0075CA))
        assertEquals(mapOf("bug" to 0xD73A4AL, "docs" to 0x0075CAL), colorsOf(labels))
    }

    @Test
    fun aRepositoryIsPrefetchedAgainOnlyOnceItsLastOneIsOld() {
        assertTrue(prefetchDue(last = null, now = 0))
        assertFalse(prefetchDue(last = 1_000, now = 1_000 + FRESH_MS - 1))
        assertTrue(prefetchDue(last = 1_000, now = 1_000 + FRESH_MS))
    }
}
