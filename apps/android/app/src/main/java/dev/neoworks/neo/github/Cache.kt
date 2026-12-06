// The last answer to each GitHub read, so a page opens at once with what it showed last time and
// the fresh answer replaces it when it comes. In memory, and in a GithubStore (SQLite on the phone)
// so a cold start is instant too; keyed by the folder, the command and its args.
package dev.neoworks.neo.github

import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** The commands whose answers are kept: reads only; a write changes what they say. */
internal val CACHED_COMMANDS = setOf(
    "repo", "issues", "prs", "issue", "pr", "pr_diff", "labels", "people", "milestones",
    "issue_types", "org_fields", "projects", "field_values",
)

/** The key of a call: the same folder, command and args (in any order) give the same key. */
internal fun cacheKey(cwd: String, command: String, args: JsonObject): String {
    val sorted = JsonObject(args.toSortedMap())
    return "$cwd\n$command\n$sorted"
}

class GithubCache(val store: GithubStore = MemoryStore()) {
    private val memory = ConcurrentHashMap<String, JsonElement>()

    fun get(cwd: String, command: String, args: JsonObject): JsonElement? {
        if (command !in CACHED_COMMANDS) return null
        val key = cacheKey(cwd, command, args)
        memory[key]?.let { return it }
        val text = runCatching { store.get(key) }.getOrNull() ?: return null
        val value = runCatching { GithubJson.parseToJsonElement(text) }.getOrNull() ?: return null
        memory[key] = value
        return value
    }

    fun put(cwd: String, command: String, args: JsonObject, value: JsonElement) {
        if (command !in CACHED_COMMANDS) return
        val key = cacheKey(cwd, command, args)
        memory[key] = value
        runCatching { store.put(key, value.toString()) }
    }
}
