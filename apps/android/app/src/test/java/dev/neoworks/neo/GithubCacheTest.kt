package dev.neoworks.neo

import dev.neoworks.neo.github.GithubCache
import dev.neoworks.neo.github.cacheKey
import java.nio.file.Files
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
        val cache = GithubCache(null)
        cache.put("/w", "issue", issueArgs, JsonPrimitive("kept"))
        cache.put("/w", "comment", issueArgs, JsonPrimitive("never"))
        assertEquals(JsonPrimitive("kept"), cache.get("/w", "issue", issueArgs))
        assertNull(cache.get("/w", "comment", issueArgs))
        assertNull(cache.get("/elsewhere", "issue", issueArgs))
    }

    @Test
    fun whatWasKeptOutlastsTheAppInItsFiles() {
        val dir = Files.createTempDirectory("gh-cache").toFile()
        GithubCache(dir).put("/w", "issue", issueArgs, JsonPrimitive("from before"))
        assertEquals(JsonPrimitive("from before"), GithubCache(dir).get("/w", "issue", issueArgs))
        dir.deleteRecursively()
    }

    @Test
    fun theOldestFilesGoPastTheLimit() {
        val dir = Files.createTempDirectory("gh-cache").toFile()
        val cache = GithubCache(dir)
        repeat(310) { i ->
            cache.put("/w", "issue", buildJsonObject { put("number", i) }, JsonPrimitive(i))
        }
        assertEquals(300, dir.listFiles()!!.size)
        dir.deleteRecursively()
    }
}
