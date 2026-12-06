// The last answer to each GitHub read, so a page opens at once with what it showed last time and
// the fresh answer replaces it when it comes. Kept in memory and in files (a cold start is instant
// too), keyed by the folder, the command and its args; the oldest go past [MAX_ENTRIES].
package dev.neoworks.neo.github

import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** The commands whose answers are kept: reads only; a write changes what they say. */
internal val CACHED_COMMANDS = setOf(
    "repo", "issues", "prs", "issue", "pr", "pr_diff", "labels", "people", "milestones",
    "issue_types", "org_fields", "projects", "field_values",
)

private const val MAX_ENTRIES = 300

/** The key of a call: the same folder, command and args (in any order) give the same key. */
internal fun cacheKey(cwd: String, command: String, args: JsonObject): String {
    val sorted = JsonObject(args.toSortedMap())
    return "$cwd\n$command\n$sorted"
}

class GithubCache(private val dir: File?) {
    private val memory = ConcurrentHashMap<String, JsonElement>()

    fun get(cwd: String, command: String, args: JsonObject): JsonElement? {
        if (command !in CACHED_COMMANDS) return null
        val key = cacheKey(cwd, command, args)
        memory[key]?.let { return it }
        val file = fileOf(key) ?: return null
        val value = runCatching { GithubJson.parseToJsonElement(file.readText()) }.getOrNull() ?: return null
        memory[key] = value
        return value
    }

    fun put(cwd: String, command: String, args: JsonObject, value: JsonElement) {
        if (command !in CACHED_COMMANDS) return
        val key = cacheKey(cwd, command, args)
        memory[key] = value
        val file = fileOf(key) ?: return
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(value.toString())
            trim()
        }
    }

    private fun fileOf(key: String): File? {
        val base = dir ?: return null
        val hash = MessageDigest.getInstance("SHA-1").digest(key.toByteArray())
            .joinToString("") { "%02x".format(it) }
        return File(base, "$hash.json")
    }

    /** Drops the files written longest ago past [MAX_ENTRIES]. */
    private fun trim() {
        val files = dir?.listFiles() ?: return
        if (files.size <= MAX_ENTRIES) return
        files.sortedBy { it.lastModified() }.take(files.size - MAX_ENTRIES).forEach { it.delete() }
    }
}
