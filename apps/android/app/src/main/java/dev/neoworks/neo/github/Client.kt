// GitHub through the daemon (docs/github.md): one github.call per command, the reply's `value`
// decoded into the models. A failure comes as bus.error whose message starts with its kind; it
// is thrown as a [GithubException] with that kind and a sentence the screens can show as it is.
package dev.neoworks.neo.github

import dev.neoworks.neo.bus.BusClient
import dev.neoworks.neo.bus.BusException
import dev.neoworks.neo.protocol.Incoming
import dev.neoworks.neo.protocol.NeoJson
import dev.neoworks.neo.protocol.Outgoing
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.put

/** `gh` goes over the network: a command waits this long. */
const val GITHUB_TIMEOUT_MS = 30_000L

/** The decoder of the answers: a null where a string is expected is an empty one, not a failure. */
val GithubJson = Json(from = NeoJson) { coerceInputValues = true }

/** What failed: [kind] is GhMissing, NotRepo, NotAuth, GhFailed, or Offline / Timeout of the phone's own. */
class GithubException(val kind: String, val detail: String) : Exception("$kind: $detail") {
    /** What to tell the user. */
    val friendly: String
        get() = when (kind) {
            "GhMissing" -> "The GitHub CLI (gh) isn't installed on your PC."
            "NotRepo" -> "This folder isn't a GitHub repository."
            "NotAuth" -> "Log in with gh auth login on your PC."
            "Offline" -> "Not connected to your desktop."
            "Timeout" -> "GitHub took too long to answer."
            else -> detail.ifBlank { "GitHub failed." }
        }
}

private val KINDS = setOf("GhMissing", "NotRepo", "NotAuth", "GhFailed")

/** The failure a bus.error message says: `NotAuth: …` is kind NotAuth; anything else is GhFailed. */
fun githubError(message: String): GithubException {
    val kind = message.substringBefore(':', "")
    return if (kind in KINDS) {
        GithubException(kind, message.substringAfter(':').trim())
    } else {
        GithubException("GhFailed", message.trim())
    }
}

class GithubClient(private val bus: BusClient, val cache: GithubCache = GithubCache()) {
    private val repos = ConcurrentHashMap<String, String>()

    /** Runs [command] in [cwd] and returns its answer as the daemon sent it; a read's is kept (GithubCache). */
    suspend fun call(cwd: String, command: String, args: JsonObject = JsonObject(emptyMap())): JsonElement {
        val value = ask(cwd, command, args)
        // The store is SQLite: not written on the caller's thread, which may be the main one.
        withContext(Dispatchers.IO) { cache.put(cwd, command, args, value) }
        return value
    }

    /** The last answer kept for this read, or null; decoded like the live one. */
    private fun <T> kept(serializer: KSerializer<T>, cwd: String, command: String, args: JsonObject): T? {
        val value = cache.get(cwd, command, args) ?: return null
        return runCatching { GithubJson.decodeFromJsonElement(serializer, value) }.getOrNull()
    }

    /** What the page showed last time: the repository of [cwd], a list, an item. Null when none is kept. */
    fun cachedRepo(cwd: String): String? =
        repos[cwd] ?: kept(String.serializer(), cwd, "repo", JsonObject(emptyMap()))

    fun cachedList(cwd: String, repo: String, kind: Kind, all: Boolean, query: String): List<Summary>? =
        kept(ListSerializer(Summary.serializer()), cwd, kind.listCommand, listArgs(repo, all, query))

    fun cachedDetail(cwd: String, repo: String, kind: Kind, number: Long): Detail? =
        kept(Detail.serializer(), cwd, kind.wire, numberArgs(repo, number))

    /** The repository's labels, with their colours, as last read: they dress a page from its first paint. */
    fun cachedLabels(cwd: String, repo: String): List<Label>? =
        kept(ListSerializer(Label.serializer()), cwd, "labels", args(repo))

    fun cachedPeople(cwd: String, repo: String): List<Person>? =
        kept(ListSerializer(Person.serializer()), cwd, "people", args(repo))

    private suspend fun ask(cwd: String, command: String, args: JsonObject): JsonElement {
        val reply = try {
            bus.request(GITHUB_TIMEOUT_MS) { id -> Outgoing.githubCall(id, cwd, command, args) }
        } catch (e: BusException) {
            // The daemon's own refusal (a daemon without GitHub says bad_request/unknown topic) is a failure too.
            throw githubError(e.error.message)
        } catch (e: TimeoutCancellationException) {
            throw GithubException("Timeout", "")
        } catch (e: IllegalStateException) {
            throw GithubException("Offline", "")
        }
        return (reply as? Incoming.GithubResult)?.value ?: JsonNull
    }

    private suspend fun <T> decode(serializer: KSerializer<T>, cwd: String, command: String, args: JsonObject): T {
        val value = call(cwd, command, args)
        return try {
            GithubJson.decodeFromJsonElement(serializer, value)
        } catch (e: Exception) {
            throw GithubException("GhFailed", "The answer to $command wasn't what the app expects.")
        }
    }

    private fun args(repo: String, build: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit = {}): JsonObject =
        buildJsonObject {
            put("repo", repo)
            build()
        }

    /** `owner/name` of [cwd]'s repository, asked once per folder (and kept across starts: it hardly moves). */
    suspend fun repo(cwd: String): String {
        repos[cwd]?.let { return it }
        val name = withContext(Dispatchers.IO) { cachedRepo(cwd) } ?: decode(String.serializer(), cwd, "repo", JsonObject(emptyMap()))
        repos[cwd] = name
        return name
    }

    suspend fun list(cwd: String, repo: String, kind: Kind, all: Boolean, query: String): List<Summary> =
        decode(ListSerializer(Summary.serializer()), cwd, kind.listCommand, listArgs(repo, all, query))

    suspend fun detail(cwd: String, repo: String, kind: Kind, number: Long): Detail =
        decode(Detail.serializer(), cwd, kind.wire, numberArgs(repo, number))

    suspend fun prDiff(cwd: String, repo: String, number: Long): String =
        decode(String.serializer(), cwd, "pr_diff", numberArgs(repo, number))

    /** A file's text at a commit or branch. */
    suspend fun fileAt(cwd: String, repo: String, ref: String, path: String): String =
        decode(String.serializer(), cwd, "file_at", fileAtArgs(repo, ref, path))

    suspend fun labels(cwd: String, repo: String): List<Label> =
        decode(ListSerializer(Label.serializer()), cwd, "labels", args(repo))

    /** Who `gh` is logged in as on the desktop: the user. Asked once a run. */
    suspend fun viewer(cwd: String): String =
        viewer ?: decode(String.serializer(), cwd, "viewer", JsonObject(emptyMap())).also { viewer = it }

    @Volatile private var viewer: String? = null

    suspend fun people(cwd: String, repo: String): List<Person> =
        decode(ListSerializer(Person.serializer()), cwd, "people", args(repo))

    suspend fun milestones(cwd: String, repo: String): List<String> =
        decode(ListSerializer(String.serializer()), cwd, "milestones", args(repo))

    suspend fun issueTypes(cwd: String, repo: String, owner: String): List<String> =
        decode(ListSerializer(String.serializer()), cwd, "issue_types", args(repo) { put("owner", owner) })

    suspend fun orgFields(cwd: String, repo: String, owner: String): List<OrgField> =
        decode(ListSerializer(OrgField.serializer()), cwd, "org_fields", args(repo) { put("owner", owner) })

    /** The issue's organization fields as name to value. */
    suspend fun fieldValues(cwd: String, repo: String, number: Long): Map<String, String> {
        val pairs = call(cwd, "field_values", numberArgs(repo, number)).let { value ->
            runCatching { value.jsonArray }.getOrNull().orEmpty()
        }
        return pairs.mapNotNull { pair ->
            val both = runCatching { pair.jsonArray }.getOrNull() ?: return@mapNotNull null
            val name = (both.getOrNull(0) as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            name to ((both.getOrNull(1) as? JsonPrimitive)?.contentOrNull ?: "")
        }.toMap()
    }

    /** A writing command: it answers null, and a failure throws. */
    suspend fun write(cwd: String, command: String, args: JsonObject) {
        call(cwd, command, args)
    }
}
