// Bus frames (protocol/schemas/envelope.schema.json): `{topic, id?, payload?}` JSON over the
// WebSocket. Only the topics the app uses are typed; every other one arrives as Incoming.Other.
package dev.neoworks.neo.protocol

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** The protocol version this app speaks (bus.hello); the daemon refuses others. */
const val PROTOCOL_VERSION = 1

/** What the app calls itself on the bus and in session.input's `app`. */
const val CLIENT_NAME = "phone"

val NeoJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    encodeDefaults = false
    isLenient = true
}

// ---- Sessions (session.schema.json) --------------------------------------------------------

/** state: idle | running. */
@Serializable
data class SessionInfo(
    val id: String,
    val title: String? = null,
    val cwd: String,
    val createdAt: Long,
    val lastActivity: Long,
    val lastSeq: Long,
    val state: String,
    val queued: Int = 0,
    val waiting: List<WaitingInput>? = null,
    /** Open permission requests and choices waiting for the user. */
    val asking: Int? = null,
    val waitingOn: List<String>? = null,
    /** A turn ended since anyone last had the session open. */
    val unseen: Boolean? = null,
    val preview: String? = null,
    val added: Int? = null,
    val removed: Int? = null,
    /** The session that delegated a task into this one. */
    val parent: String? = null,
    val harness: String? = null,
    val usage: SessionUsage? = null,
) {
    val running: Boolean get() = state == "running"
}

@Serializable
data class WaitingInput(val app: String? = null, val text: String = "", val agent: String? = null)

@Serializable
data class SessionUsage(
    val cost: Double? = null,
    val inputTokens: Long? = null,
    val outputTokens: Long? = null,
    val contextUsed: Long? = null,
    val contextSize: Long? = null,
)

@Serializable
data class Welcome(val protocol: Int, val daemonVersion: String, val pid: Int, val startedAt: Long)

/** code: bad_request | not_found | unsupported_protocol | internal. */
@Serializable
data class ErrorInfo(val code: String, val message: String)

/** A stored asset: `handle` is asset://…, `path` where the desktop keeps it. */
@Serializable
data class Asset(val handle: String, val path: String, val name: String? = null, val mime: String? = null, val size: Long? = null)

/** An agent a session can run on: neo's own, or a guest (Claude Code, Codex…). */
@Serializable
data class HarnessInfo(
    val name: String,
    val title: String,
    val own: Boolean = false,
    val installed: Boolean = true,
    val signedIn: Boolean? = null,
)

@Serializable
private data class HarnessesPayload(val harnesses: List<HarnessInfo> = emptyList())

@Serializable
private data class SessionListPayload(val sessions: List<SessionInfo> = emptyList())

@Serializable
private data class SessionRemovedPayload(val id: String)

// ---- Incoming ------------------------------------------------------------------------------

sealed interface Incoming {
    data class Welcomed(val welcome: Welcome) : Incoming
    data class Ack(val id: String) : Incoming
    /** A failed request (id set) or a frame the daemon could not handle (no id). */
    data class Error(val id: String?, val error: ErrorInfo) : Incoming
    data class SessionList(val id: String, val sessions: List<SessionInfo>) : Incoming
    data class SessionChanged(val session: SessionInfo) : Incoming
    data class SessionRemoved(val id: String) : Incoming
    data class Snapshot(val id: String, val snapshot: ViewSnapshot) : Incoming
    data class Patch(val patch: ViewPatch) : Incoming
    data class Page(val id: String, val page: ViewPage) : Incoming
    data class ThemeChanged(val theme: Theme) : Incoming
    /** Reply to asset.put / asset.get. */
    data class AssetInfo(val id: String, val asset: Asset) : Incoming
    /** Reply to session.create. */
    data class SessionCreated(val id: String, val session: SessionInfo) : Incoming
    /** Reply to harnesses.list. */
    data class Harnesses(val id: String, val harnesses: List<HarnessInfo>) : Incoming
    /** Any other topic, or a known one whose payload didn't decode. */
    data class Other(val topic: String, val id: String?, val payload: JsonElement?) : Incoming

    /** The request id this frame answers, if it answers one. */
    val replyTo: String?
        get() = when (this) {
            is Ack -> id
            is Error -> id
            is SessionList -> id
            is Snapshot -> id
            is Page -> id
            is AssetInfo -> id
            is SessionCreated -> id
            is Harnesses -> id
            is Other -> id
            else -> null
        }

    companion object {
        /** Parses one frame; never throws for a well-formed JSON object. */
        fun parse(text: String): Incoming? {
            val frame = runCatching { NeoJson.parseToJsonElement(text).jsonObject }.getOrNull() ?: return null
            val topic = (frame["topic"] as? JsonPrimitive)?.content ?: return null
            val id = (frame["id"] as? JsonPrimitive)?.content
            val payload = frame["payload"]
            return runCatching { typed(topic, id, payload) }.getOrNull() ?: Other(topic, id, payload)
        }

        private fun typed(topic: String, id: String?, payload: JsonElement?): Incoming? {
            fun <T> decode(serializer: kotlinx.serialization.KSerializer<T>): T =
                NeoJson.decodeFromJsonElement(serializer, payload ?: JsonObject(emptyMap()))
            return when (topic) {
                "bus.welcome" -> Welcomed(decode(Welcome.serializer()))
                "bus.ack" -> Ack(id ?: return null)
                "bus.error" -> Error(id, decode(ErrorInfo.serializer()))
                "session.list_result" -> SessionList(id ?: return null, decode(SessionListPayload.serializer()).sessions)
                "session.changed" -> SessionChanged(decode(SessionInfo.serializer()))
                "session.removed" -> SessionRemoved(decode(SessionRemovedPayload.serializer()).id)
                "view.snapshot" -> Snapshot(id ?: return null, decode(ViewSnapshot.serializer()))
                "view.patch" -> Patch(decode(ViewPatch.serializer()))
                "view.page_result" -> Page(id ?: return null, decode(ViewPage.serializer()))
                "theme" -> ThemeChanged(decode(Theme.serializer()))
                "asset.info" -> AssetInfo(id ?: return null, decode(Asset.serializer()))
                "session.info" -> SessionCreated(id ?: return null, decode(SessionInfo.serializer()))
                "harnesses.list_result" -> Harnesses(id ?: return null, decode(HarnessesPayload.serializer()).harnesses)
                else -> null
            }
        }
    }
}

// ---- Outgoing ------------------------------------------------------------------------------

/** Builds the frames the app sends. Requests carry an id; the reply (or bus.ack/error) echoes it. */
object Outgoing {
    fun hello(): JsonObject = frame("bus.hello", null) {
        put("protocol", PROTOCOL_VERSION)
        put("client", CLIENT_NAME)
    }

    fun sessionList(id: String): JsonObject = buildJsonObject {
        put("topic", "session.list")
        put("id", id)
    }

    /** The resolved view of a session; `tail` = only the last that many items (view.page for more). */
    fun viewSubscribe(id: String, session: String, tail: Int? = null): JsonObject = frame("view.subscribe", id) {
        put("session", session)
        if (tail != null) put("tail", tail)
    }

    fun viewUnsubscribe(id: String, session: String): JsonObject = frame("view.unsubscribe", id) {
        put("session", session)
    }

    /** The `count` items just ahead of item `before` (a ref). */
    fun viewPage(id: String, session: String, before: String, count: Int): JsonObject = frame("view.page", id) {
        put("session", session)
        put("before", before)
        put("count", count)
    }

    /** A button press: `ref` is the item the button is in. */
    fun uiAction(id: String, session: String, ref: String, action: String, args: JsonElement?): JsonObject =
        frame("ui.action", id) {
            put("session", session)
            put("ref", ref)
            put("action", action)
            if (args != null) put("args", args)
        }

    /**
     * What the user typed; `steer` puts it into the running turn instead of queueing it. `images`
     * are absolute paths on the desktop: the asset store's paths of what the phone uploaded.
     */
    fun sessionInput(
        id: String,
        session: String,
        text: String,
        steer: Boolean = false,
        images: List<String> = emptyList(),
    ): JsonObject = frame("session.input", id) {
        put("session", session)
        put("app", CLIENT_NAME)
        put("text", text)
        if (steer) put("steer", true)
        if (images.isNotEmpty()) put("images", JsonArray(images.map { JsonPrimitive(it) }))
    }

    /** Copies a file on the desktop into the asset store, so the phone can load it from /assets. */
    fun assetPutPath(id: String, path: String): JsonObject = frame("asset.put", id) {
        put("path", path)
    }

    /** Uploads bytes (base64) into the asset store. */
    fun assetPutData(id: String, base64: String, name: String?, mime: String?): JsonObject = frame("asset.put", id) {
        put("data", base64)
        if (name != null) put("name", name)
        if (mime != null) put("mime", mime)
    }

    fun sessionCancel(id: String, session: String): JsonObject = frame("session.cancel", id) {
        put("session", session)
    }

    /** A new session working in [cwd]; replied to with session.info. */
    fun sessionCreate(id: String, cwd: String): JsonObject = frame("session.create", id) {
        put("cwd", cwd)
    }

    /** The agents a session can run on; replied to with harnesses.list_result. */
    fun harnessesList(id: String): JsonObject = buildJsonObject {
        put("topic", "harnesses.list")
        put("id", id)
    }

    private fun frame(
        topic: String,
        id: String?,
        payload: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit,
    ): JsonObject = buildJsonObject {
        put("topic", topic)
        if (id != null) put("id", id)
        put("payload", buildJsonObject(payload))
    }
}

/** A JSON string, or null when the element isn't one. */
fun JsonElement?.stringOrNull(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.jsonPrimitive?.content
