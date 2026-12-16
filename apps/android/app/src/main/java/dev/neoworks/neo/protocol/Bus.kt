// Bus frames (protocol/schemas/envelope.schema.json): `{topic, id?, payload?}` JSON over the
// WebSocket. Only the topics the app uses are typed; every other one arrives as Incoming.Other.
package dev.neoworks.neo.protocol

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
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
    /** What the agents ask before they act: ask | review | edits | auto (/approvals). */
    val approvals: String? = null,
    val usage: SessionUsage? = null,
    /** Prompts waiting to be sent to the session (schedule.add), the next due first. */
    val scheduled: List<ScheduledPrompt>? = null,
) {
    val running: Boolean get() = state == "running"
}

@Serializable
data class WaitingInput(val app: String? = null, val text: String = "", val agent: String? = null)

/**
 * A prompt the daemon sends to a session later: at [at] (Unix ms), or, with [afterTurn], when the
 * turn that runs now ends.
 */
@Serializable
data class ScheduledPrompt(
    val id: String,
    val session: String,
    val app: String,
    val text: String,
    val at: Long? = null,
    val afterTurn: Boolean? = null,
    val createdAt: Long = 0,
)

/** What the agents cost over some days (spend.get), in USD; each list has the biggest first. */
@Serializable
data class Spend(
    val total: Double = 0.0,
    val days: List<SpendDay> = emptyList(),
    val projects: List<SpendProject> = emptyList(),
    val harnesses: List<SpendHarness> = emptyList(),
)

/** [day] is YYYY-MM-DD. */
@Serializable
data class SpendDay(val day: String, val cost: Double)

@Serializable
data class SpendProject(val cwd: String, val cost: Double, val sessions: Int = 0)

@Serializable
data class SpendHarness(val harness: String, val cost: Double)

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

/** What a harness offers to set in a session (model, effort, mode); session.settings_result. */
@Serializable
data class HarnessSettings(
    val name: String,
    val title: String,
    val current: Boolean = false,
    val options: List<ConfigOption> = emptyList(),
    val error: String? = null,
)

/** category: model | thought_level | mode (/model, /effort, /mode). */
@Serializable
data class ConfigOption(val category: String, val current: String? = null, val values: List<ConfigValue> = emptyList())

@Serializable
data class ConfigValue(val value: String, val name: String, val description: String? = null)

/** A command of the / menu. */
@Serializable
data class SlashCommand(val name: String, val description: String? = null, val hint: String? = null)

@Serializable
private data class SettingsPayload(val harnesses: List<HarnessSettings> = emptyList())

@Serializable
private data class DiffResultPayload(
    val session: String = "",
    val ref: String = "",
    val path: String = "",
    val lines: List<DiffLine> = emptyList(),
)

@Serializable
private data class SpeechTextPayload(val text: String = "")

@Serializable
private data class UnqueuedPayload(val inputs: List<WaitingInput> = emptyList())

@Serializable
private data class EventRecord(val session: String, val ts: Long = 0, val event: JsonObject)

/**
 * A subagent (subagent_started). [agent] labels its work: view.subscribe {session, agent} shows
 * it. [child] is set when it runs as a session of its own. [id] is what neo.cancel_agent takes.
 */
@Serializable
data class Subagent(
    val id: String,
    val agent: String,
    val name: String? = null,
    val task: String? = null,
    val model: String? = null,
    val child: String? = null,
    val background: Boolean? = null,
    val native: Boolean? = null,
)

@Serializable
private data class SubagentEndedEvent(val id: String, val stopReason: String? = null, val error: String? = null)

@Serializable
private data class CommandsOffer(val harness: String, val commands: List<SlashCommand> = emptyList())

@Serializable
private data class HarnessesPayload(val harnesses: List<HarnessInfo> = emptyList())

@Serializable
private data class SessionListPayload(val sessions: List<SessionInfo> = emptyList())

@Serializable
private data class SessionRemovedPayload(val id: String)

/** A picture of what an app shows live (live.frame): a JPEG, base64, sized in CSS pixels. */
@Serializable
data class LiveFrame(
    val app: String,
    val stream: String,
    val session: String? = null,
    val data: String,
    val width: Int,
    val height: Int,
    val url: String? = null,
    val title: String? = null,
    /** The user holds it (taken over): the agent waits. */
    val controlled: Boolean = false,
)

/** A text that matched a search (session.search): where it is and the words around the [match]. */
@Serializable
data class SearchHit(val session: String, val seq: Long, val kind: String, val ts: Long, val snippet: String)

@Serializable
private data class SearchResultPayload(val hits: List<SearchHit> = emptyList())

/** What fills an agent's context (session.context): parts biggest first, and the biggest entries. */
@Serializable
data class ContextBreakdown(
    val used: Long? = null,
    val size: Long? = null,
    /** start | compaction | clear: where the context last started over. */
    val since: String = "start",
    val parts: List<ContextPart> = emptyList(),
    val largest: List<ContextItem> = emptyList(),
)

/** One file a session changed (session.changes): from the first version the session saw to the last. */
@Serializable
data class SessionChange(
    val path: String,
    val added: Int = 0,
    val removed: Int = 0,
    val created: Boolean = false,
    val deleted: Boolean = false,
)

@Serializable
private data class ChangesPayload(val files: List<SessionChange> = emptyList())

@Serializable
private data class ChangeResultPayload(val session: String = "", val path: String = "", val lines: List<DiffLine> = emptyList())

/** A shell on the daemon's machine (terminal.*): its id, where it started, its program and size. */
@Serializable
data class TerminalInfo(
    val terminal: String,
    val cwd: String = "",
    val shell: String = "",
    val cols: Int = 80,
    val rows: Int = 24,
    val createdAt: Long = 0,
)

@Serializable
private data class TerminalListPayload(val terminals: List<TerminalInfo> = emptyList())

@Serializable
private data class TerminalAttachedPayload(val terminal: TerminalInfo, val scrollback: String = "")

@Serializable
private data class TerminalOutputPayload(val terminal: String, val data: String)

@Serializable
private data class TerminalExitedPayload(val terminal: String, val code: Int? = null)

@Serializable
private data class BranchedPayload(val session: SessionInfo, val draft: String? = null)

/** kind: system, summary, user, agent, thinking, read, edit, execute, search, fetch, tools. */
@Serializable
data class ContextPart(val kind: String, val tokens: Long, val count: Int = 0)

@Serializable
data class ContextItem(val kind: String, val label: String, val tokens: Long, val seq: Long)

@Serializable
private data class ToolCallPayload(val app: String, val tool: String, val args: JsonObject? = null)

@Serializable
private data class LiveEndPayload(val app: String, val stream: String, val session: String? = null)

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
    /** Reply to session.settings. */
    data class Settings(val id: String, val harnesses: List<HarnessSettings>) : Incoming
    /** Reply to speech.transcribe. */
    data class SpeechText(val id: String, val text: String) : Incoming
    /** Reply to session.unqueue: the user's queued inputs, taken back out, oldest first. */
    data class Unqueued(val id: String, val inputs: List<WaitingInput>) : Incoming
    /** Reply to view.diff: the whole file of a diff, as one hunk of context lines. */
    data class DiffResult(val id: String, val session: String, val ref: String, val path: String, val lines: List<DiffLine>) : Incoming
    /** Reply to github.call: the command's answer (docs/github.md). */
    data class GithubResult(val id: String, val value: JsonElement) : Incoming
    /** A harness's slash commands, from session.events. */
    data class Commands(val session: String, val harness: String, val commands: List<SlashCommand>) : Incoming
    /** A subagent started (session.events); [ts] Unix ms. */
    data class SubagentStarted(val session: String, val ts: Long, val subagent: Subagent) : Incoming
    /** The subagent started under [id] finished, failed or was stopped. */
    data class SubagentEnded(val session: String, val ts: Long, val id: String, val stopReason: String?, val error: String?) : Incoming
    /** Reply to session.search: the best match first. */
    data class SearchResult(val id: String, val hits: List<SearchHit>) : Incoming
    /** Reply to spend.get. */
    data class SpendResult(val id: String, val spend: Spend) : Incoming
    /** Reply to schedule.add: the prompt as the daemon keeps it. */
    data class ScheduleAdded(val id: String, val prompt: ScheduledPrompt) : Incoming
    data class ContextResult(val id: String, val context: ContextBreakdown) : Incoming
    /** Reply to session.changes: the files the session changed, the one changed last first. */
    data class ChangesResult(val id: String, val files: List<SessionChange>) : Incoming
    /** Reply to session.change: a file as one diff from the session's first version to its last, every line. */
    data class ChangeResult(val id: String, val path: String, val lines: List<DiffLine>) : Incoming
    /** The chat a branch made, and what the user said at the branch point to write again. */
    data class Branched(val id: String, val session: SessionInfo, val draft: String?) : Incoming
    /** What an app shows live while the agent drives it (Kit's tab), for a session followed. */
    data class LiveFrameIn(val frame: LiveFrame) : Incoming
    /** A live stream stopped. */
    data class LiveEnded(val app: String, val stream: String, val session: String?) : Incoming
    /** Reply to terminal.open: the shell it started. */
    data class TerminalOpened(val id: String, val terminal: TerminalInfo) : Incoming
    /** Reply to terminal.list: the running shells, oldest first. */
    data class TerminalList(val id: String, val terminals: List<TerminalInfo>) : Incoming
    /** Reply to terminal.attach: the shell and what it printed last (base64, a bounded tail). */
    data class TerminalAttached(val id: String, val terminal: TerminalInfo, val scrollback: String) : Incoming
    /** What an attached shell printed (base64). */
    data class TerminalOutput(val terminal: String, val data: String) : Incoming
    /** An attached shell ended; [code] null when a signal ended it. */
    data class TerminalExited(val terminal: String, val code: Int?) : Incoming
    /**
     * The daemon asks the phone to run one of its tools (app.tool_call); the answer goes back as
     * app.tool_result with the same [id]. [args] is an object.
     */
    data class ToolCall(val id: String, val app: String, val tool: String, val args: JsonObject) : Incoming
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
            is Settings -> id
            is SpeechText -> id
            is Unqueued -> id
            is GithubResult -> id
            is DiffResult -> id
            is SearchResult -> id
            is SpendResult -> id
            is ScheduleAdded -> id
            is ContextResult -> id
            is Branched -> id
            is ChangesResult -> id
            is ChangeResult -> id
            is TerminalOpened -> id
            is TerminalList -> id
            is TerminalAttached -> id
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
                "session.settings_result" -> Settings(id ?: return null, decode(SettingsPayload.serializer()).harnesses)
                "speech.text" -> SpeechText(id ?: return null, decode(SpeechTextPayload.serializer()).text)
                "session.unqueued" -> Unqueued(id ?: return null, decode(UnqueuedPayload.serializer()).inputs)
                "view.diff_result" -> decode(DiffResultPayload.serializer()).let {
                    DiffResult(id ?: return null, it.session, it.ref, it.path, it.lines)
                }
                "session.search_result" -> SearchResult(id ?: return null, decode(SearchResultPayload.serializer()).hits)
                "spend.result" -> SpendResult(id ?: return null, decode(Spend.serializer()))
                "schedule.added" -> ScheduleAdded(id ?: return null, decode(ScheduledPrompt.serializer()))
                "session.context_result" -> ContextResult(id ?: return null, decode(ContextBreakdown.serializer()))
                "session.changes_result" -> ChangesResult(id ?: return null, decode(ChangesPayload.serializer()).files)
                "session.change_result" -> decode(ChangeResultPayload.serializer()).let { ChangeResult(id ?: return null, it.path, it.lines) }
                "session.branched" -> decode(BranchedPayload.serializer()).let { Branched(id ?: return null, it.session, it.draft) }
                "live.frame" -> LiveFrameIn(decode(LiveFrame.serializer()))
                "terminal.info" -> TerminalOpened(id ?: return null, decode(TerminalInfo.serializer()))
                "terminal.list_result" -> TerminalList(id ?: return null, decode(TerminalListPayload.serializer()).terminals)
                "terminal.attached" -> decode(TerminalAttachedPayload.serializer()).let { TerminalAttached(id ?: return null, it.terminal, it.scrollback) }
                "terminal.output" -> decode(TerminalOutputPayload.serializer()).let { TerminalOutput(it.terminal, it.data) }
                "terminal.exited" -> decode(TerminalExitedPayload.serializer()).let { TerminalExited(it.terminal, it.code) }
                "live.end" -> decode(LiveEndPayload.serializer()).let { LiveEnded(it.app, it.stream, it.session) }
                "app.tool_call" -> decode(ToolCallPayload.serializer()).let {
                    ToolCall(id ?: return null, it.app, it.tool, it.args ?: JsonObject(emptyMap()))
                }
                "github.result" -> GithubResult(id ?: return null, (payload as? JsonObject)?.get("value") ?: JsonNull)
                "session.events" -> {
                    val record = decode(EventRecord.serializer())
                    val event = record.event
                    when (event["type"].stringOrNull()) {
                        "commands_available" -> {
                            val offer = NeoJson.decodeFromJsonElement(CommandsOffer.serializer(), event)
                            Commands(record.session, offer.harness, offer.commands)
                        }
                        "subagent_started" -> SubagentStarted(
                            record.session,
                            record.ts,
                            NeoJson.decodeFromJsonElement(Subagent.serializer(), event),
                        )
                        "subagent_ended" -> {
                            val ended = NeoJson.decodeFromJsonElement(SubagentEndedEvent.serializer(), event)
                            SubagentEnded(record.session, record.ts, ended.id, ended.stopReason, ended.error)
                        }
                        else -> null
                    }
                }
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

    /**
     * The resolved view of a session, or with [agent] of one subagent's work in it; `tail` = only
     * the last that many items (view.page for more).
     */
    fun viewSubscribe(id: String, session: String, tail: Int? = null, agent: String? = null): JsonObject =
        frame("view.subscribe", id) {
            put("session", session)
            if (agent != null) put("agent", agent)
            if (tail != null) put("tail", tail)
        }

    fun viewUnsubscribe(id: String, session: String, agent: String? = null): JsonObject = frame("view.unsubscribe", id) {
        put("session", session)
        if (agent != null) put("agent", agent)
    }

    /** The `count` items just ahead of item `before` (a ref). */
    fun viewPage(id: String, session: String, before: String, count: Int, agent: String? = null): JsonObject =
        frame("view.page", id) {
            put("session", session)
            if (agent != null) put("agent", agent)
            put("before", before)
            put("count", count)
        }

    /** The whole file of the diff at [path] in the item [ref]; replied to with view.diff_result. */
    fun viewDiff(id: String, session: String, ref: String, path: String, agent: String? = null): JsonObject =
        frame("view.diff", id) {
            put("session", session)
            if (agent != null) put("agent", agent)
            put("ref", ref)
            put("path", path)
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

    /** A project's own picture (its favicon, app icon or logo) as an asset; bus.error not_found when it has none. */
    fun projectIcon(id: String, cwd: String): JsonObject = frame("project.icon", id) {
        put("cwd", cwd)
    }

    /** Uploads bytes (base64) into the asset store. */
    fun assetPutData(id: String, base64: String, name: String?, mime: String?): JsonObject = frame("asset.put", id) {
        put("data", base64)
        if (name != null) put("name", name)
        if (mime != null) put("mime", mime)
    }

    /** Takes the user's inputs queued behind the running turn back out; replied to with session.unqueued. */
    fun sessionUnqueue(id: String, session: String): JsonObject = frame("session.unqueue", id) {
        put("session", session)
        put("app", CLIENT_NAME)
    }

    fun sessionCancel(id: String, session: String): JsonObject = frame("session.cancel", id) {
        put("session", session)
    }

    /** A new session working in [cwd], or in the computer's home directory without one; replied to with session.info. */
    fun sessionCreate(id: String, cwd: String? = null): JsonObject = frame("session.create", id) {
        if (cwd != null) put("cwd", cwd)
    }

    /** What the session's harnesses offer to set; replied to with session.settings_result. */
    fun sessionSettings(id: String, session: String): JsonObject = frame("session.settings", id) {
        put("session", session)
    }

    /** A recording to write out (format: ogg, wav, mp3, flac); replied to with speech.text. */
    /** Finds [query]'s words in every session's conversation; replied to with session.search_result. */
    fun sessionSearch(id: String, query: String, limit: Int = 60): JsonObject = frame("session.search", id) {
        put("query", query)
        put("limit", limit)
    }

    /**
     * What the agents cost in the last [days] days; replied to with spend.result. [utcOffsetMinutes]
     * is where the phone's days begin.
     */
    fun spendGet(id: String, days: Int, utcOffsetMinutes: Int): JsonObject = frame("spend.get", id) {
        put("days", days)
        put("utcOffset", utcOffsetMinutes)
    }

    /**
     * Sends [text] to [session] later: at [at] (Unix ms), or, with [at] null, when the turn that
     * runs now ends. Replied to with schedule.added.
     */
    fun scheduleAdd(id: String, session: String, text: String, at: Long?): JsonObject = frame("schedule.add", id) {
        put("session", session)
        put("app", CLIENT_NAME)
        put("text", text)
        if (at != null) put("at", at) else put("afterTurn", true)
    }

    /** Drops a scheduled prompt before it is sent. Acked. */
    fun scheduleCancel(id: String, prompt: String): JsonObject = frame("schedule.cancel", id) {
        put("id", prompt)
    }

    /** What fills [session]'s agent's context; replied to with session.context_result. */
    fun sessionContext(id: String, session: String): JsonObject = frame("session.context", id) {
        put("session", session)
    }

    /** The files [session] changed, over the whole chat; replied to with session.changes_result. */
    fun sessionChanges(id: String, session: String): JsonObject = frame("session.changes", id) {
        put("session", session)
    }

    /** [path] as one diff from the chat's first version of it to its last; replied to with session.change_result. */
    fun sessionChange(id: String, session: String, path: String): JsonObject = frame("session.change", id) {
        put("session", session)
        put("path", path)
    }

    /** A shell on the daemon's machine in [cwd] (home when null); replied to with terminal.info. */
    fun terminalOpen(id: String, cwd: String?, cols: Int, rows: Int): JsonObject = frame("terminal.open", id) {
        cwd?.let { put("cwd", it) }
        put("cols", cols)
        put("rows", rows)
    }

    /** The running shells; replied to with terminal.list_result. */
    fun terminalList(id: String): JsonObject = buildJsonObject {
        // No payload: the daemon refuses one.
        put("topic", "terminal.list")
        put("id", id)
    }

    /** Follows a shell: terminal.attached with its scrollback, then terminal.output and terminal.exited. */
    fun terminalAttach(id: String, terminal: String): JsonObject = frame("terminal.attach", id) { put("terminal", terminal) }

    /** Stops following a shell; it keeps running. */
    fun terminalDetach(id: String, terminal: String): JsonObject = frame("terminal.detach", id) { put("terminal", terminal) }

    /** What was typed, written to the shell as is. */
    fun terminalInput(id: String, terminal: String, data: String): JsonObject = frame("terminal.input", id) {
        put("terminal", terminal)
        put("data", data)
    }

    fun terminalResize(id: String, terminal: String, cols: Int, rows: Int): JsonObject = frame("terminal.resize", id) {
        put("terminal", terminal)
        put("cols", cols)
        put("rows", rows)
    }

    /** Ends a shell. */
    fun terminalClose(id: String, terminal: String): JsonObject = frame("terminal.close", id) { put("terminal", terminal) }

    /** A new chat that knows [session]'s conversation up to the view item [ref]; replied to with session.branched. */
    fun sessionBranch(id: String, session: String, ref: String): JsonObject = frame("session.branch", id) {
        put("session", session)
        put("ref", ref)
    }

    /** Takes over what a live stream shows ([take]), or hands it back. Acked. */
    fun liveControl(id: String, app: String, stream: String, take: Boolean): JsonObject = frame("live.control", id) {
        put("app", app)
        put("stream", stream)
        put("take", take)
    }

    /** The user's input into a stream they hold, in the frame's CSS pixels; no reply. */
    fun liveInput(app: String, stream: String, events: JsonArray): JsonObject = frame("live.input", null) {
        put("app", app)
        put("stream", stream)
        put("events", events)
    }

    fun speechTranscribe(id: String, base64: String, format: String): JsonObject = frame("speech.transcribe", id) {
        put("data", base64)
        put("format", format)
    }

    /**
     * The session's events with every type but [keep] left out of the replay (live events all
     * come); the app follows the log only for what the view doesn't carry, the / menu.
     */
    fun sessionSubscribe(id: String, session: String, keep: Set<String>): JsonObject = frame("session.subscribe", id) {
        put("session", session)
        put("skipTypes", JsonArray(EVENT_TYPES.filter { it !in keep }.map { JsonPrimitive(it) }))
    }

    fun sessionUnsubscribe(id: String, session: String): JsonObject = frame("session.unsubscribe", id) {
        put("session", session)
    }

    /** Every session event type (session.schema.json's SessionEvent). */
    val EVENT_TYPES = listOf(
        "user_message", "agent_message_chunk", "agent_thought_chunk", "tool_call", "tool_call_update", "turn_ended",
        "app_connected", "app_disconnected", "focus_changed", "harness_message", "tool_result", "guest_turn",
        "permission_request", "permission_resolved", "setting_changed", "choice", "choice_made", "plan", "usage",
        "edits_reverted", "user_note", "show_dont_tell", "notice", "subagent_started", "subagent_ended",
        "agent_message", "commands_available", "todos", "context_cleared", "surface_opened", "surface_closed",
    )

    /**
     * One GitHub command run by the daemon with `gh` in [cwd] (docs/github.md); replied to with
     * github.result, or bus.error whose message starts with the failure's kind.
     */
    fun githubCall(id: String, cwd: String, command: String, args: JsonObject): JsonObject = frame("github.call", id) {
        put("cwd", cwd)
        put("command", command)
        put("args", args)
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
