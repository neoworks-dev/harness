// One session: its resolved view (view.subscribe with a tail, then view.patch), its info, and what
// the user does in it: press a button, send a message, stop the turn.
//
// The view survives a reconnect: the old one stays (marked [SessionState.stale]) until the
// snapshot of the new subscription replaces it. The daemon sends that snapshot before any patch of
// the subscription, in one WebSocket; so the snapshot is applied from the same frame stream the
// patches come from ([reduce]), never from the request's reply, which resumes on its own time and
// could land after a patch already arrived.
package dev.neoworks.neo.session

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.neoworks.neo.NeoApp
import dev.neoworks.neo.bus.BusClient
import dev.neoworks.neo.bus.BusException
import dev.neoworks.neo.bus.BusState
import dev.neoworks.neo.bus.Reconnect
import dev.neoworks.neo.bus.ViewLeases
import dev.neoworks.neo.protocol.Incoming
import dev.neoworks.neo.protocol.Outgoing
import dev.neoworks.neo.protocol.DiffLine
import dev.neoworks.neo.protocol.HarnessSettings
import dev.neoworks.neo.protocol.SessionInfo
import dev.neoworks.neo.protocol.SlashCommand
import dev.neoworks.neo.protocol.Subagent
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import dev.neoworks.neo.sessions.SessionEvent
import dev.neoworks.neo.sessions.SessionsView
import dev.neoworks.neo.view.SessionView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

data class SessionState(
    val id: String,
    /** From the session list at once, then kept current. Null if the session isn't known. */
    val info: SessionInfo? = null,
    /** Null until the first snapshot. */
    val view: SessionView? = null,
    val loadingOlder: Boolean = false,
    /** The last request that failed, for a snackbar; cleared by [SessionViewModel.dismissError]. */
    val error: String? = null,
    val connection: BusState = BusState.Disconnected,
    /** Why the connection is down and when the next try is, while it is retried. */
    val reconnect: Reconnect? = null,
    /** A message, button press or cancel is waiting for the daemon's answer. */
    val sending: Boolean = false,
    /** [view] is from before the connection dropped; a fresh snapshot is pending. Nothing live reaches it. */
    val stale: Boolean = false,
    /** The daemon deleted the session. */
    val removed: Boolean = false,
    /** The slash commands each harness offers in this session, beyond the daemon's own. */
    val commands: Map<String, List<SlashCommand>> = emptyMap(),
    /** Set when this follows one subagent's work (its `agent` label), not the session's own view. */
    val agent: String? = null,
    /** The session's subagents, the newest started first (only with withCommands). */
    val subagents: List<SubagentRun> = emptyList(),
)

/** A subagent and how its run went; [endedAt] null while it runs. */
data class SubagentRun(
    val subagent: Subagent,
    val startedAt: Long,
    val endedAt: Long? = null,
    val stopReason: String? = null,
    val error: String? = null,
) {
    val running: Boolean get() = endedAt == null
}

class SessionViewModel(
    private val bus: BusClient,
    private val id: String,
    private val store: SessionsView? = null,
    /** Shared with every other holder of a view of this session (ViewLeases). */
    private val leases: ViewLeases? = null,
    /** Follow the event log for the harnesses' slash commands and the subagents (the open chat). */
    private val withCommands: Boolean = false,
    /** Follow one subagent's work (view.subscribe with agent) instead of the session's view. */
    private val agent: String? = null,
    /** Told when the user sends a message from here: the turn it starts is the phone's (a live notification). */
    private val onPrompt: (session: String) -> Unit = {},
    /** The last view of chats opened before: this one opens into its own, stale, while it subscribes. */
    private val cache: ViewCache? = null,
) : ViewModel() {
    /** The daemon keeps a subscription per session and agent: a subagent's view leases on its own. */
    private val lease = if (agent == null) id else "$id#$agent"

    private val _state = MutableStateFlow(
        SessionState(id, info = store?.get(id), connection = bus.state.value, agent = agent)
            .let { start -> cache?.get(lease)?.let { start.copy(view = it, stale = true) } ?: start },
    )
    val state: StateFlow<SessionState> = _state.asStateFlow()

    private val lock = Any()
    private var inFlight = 0

    /**
     * What an app shows live for this session (Kit's tab while the agent drives it), decoded; null
     * when nothing is. Apart from [state]: ten frames a second must not redraw the chat.
     */
    private val _live = MutableStateFlow<LiveShot?>(null)
    val live: StateFlow<LiveShot?> = _live.asStateFlow()

    init {
        leases?.take(lease)
        // Collectors first: they must be listening before the first subscribe's snapshot comes.
        viewModelScope.launch {
            bus.incoming.collect { frame -> _state.update { reduce(it, frame) } }
        }
        cache?.let { cache ->
            // Not in memory: the one on disk, unless the snapshot came first.
            if (_state.value.view == null) {
                viewModelScope.launch {
                    val saved = cache.load(lease) ?: return@launch
                    _state.update { if (it.view == null) it.copy(view = saved, stale = true) else it }
                }
            }
            // Only a live view is kept: a stale one is what the cache already holds, or older.
            viewModelScope.launch {
                _state.collect { s -> if (s.view != null && !s.stale && !s.removed) cache.put(lease, s.view) }
            }
        }
        if (agent == null) {
            viewModelScope.launch(Dispatchers.Default) {
                // The newest frame wins: one still decoding when the next comes is dropped.
                bus.incoming.collectLatest { frame ->
                    when (frame) {
                        is Incoming.LiveFrameIn -> if (frame.frame.session == id) decodeLive(frame.frame)?.let { _live.value = it }
                        is Incoming.LiveEnded -> if (frame.session == id && _live.value?.frame?.stream == frame.stream) _live.value = null
                        else -> Unit
                    }
                }
            }
            // A dropped connection ends what was live; a stream still running sends its frame again.
            viewModelScope.launch { bus.state.collect { if (it !is BusState.Connected) _live.value = null } }
        }
        store?.let { store ->
            viewModelScope.launch {
                store.sessions.collect { list ->
                    list.firstOrNull { it.id == id }?.let { info -> _state.update { it.copy(info = info) } }
                }
            }
            viewModelScope.launch {
                store.events.collect { event ->
                    if (event is SessionEvent.Removed && event.id == id) {
                        cache?.remove(id)
                        _state.update { it.copy(removed = true) }
                    }
                }
            }
        }
        viewModelScope.launch {
            bus.reconnect.collect { reconnect -> _state.update { it.copy(reconnect = reconnect) } }
        }
        viewModelScope.launch {
            bus.state.collectLatest { connection ->
                // Whatever view is held predates this connection until its snapshot comes.
                _state.update { it.copy(connection = connection, stale = it.view != null) }
                if (connection is BusState.Connected) {
                    if (withCommands) {
                        // A fresh replay rebuilds the subagent list.
                        _state.update { it.copy(subagents = emptyList()) }
                        bus.send(Outgoing.sessionSubscribe(bus.nextId(), id, LOG_TYPES))
                    }
                    subscribe()
                }
            }
        }
    }

    /** What the session's harnesses offer to set; empty when the daemon couldn't say. */
    suspend fun settings(): List<HarnessSettings> =
        (ask { Outgoing.sessionSettings(it, id) }.first as? Incoming.Settings)?.harnesses.orEmpty()

    /** Writes out a recording; null when it failed (the error goes to the snackbar). */
    /** A new chat that knows this one up to the item [ref]; null (and a failure shown) when it couldn't be made. */
    suspend fun branch(ref: String): Incoming.Branched? {
        val (reply, error) = ask { Outgoing.sessionBranch(it, id, ref) }
        error?.let(::fail)
        return reply as? Incoming.Branched
    }

    /** What fills the chat's agent's context; null when the daemon couldn't say (an older one). */
    suspend fun context(): dev.neoworks.neo.protocol.ContextBreakdown? {
        val (reply, _) = ask { Outgoing.sessionContext(it, id) }
        return (reply as? Incoming.ContextResult)?.context
    }

    /** The files the chat changed, over all of it, the latest first; null when the daemon couldn't say. */
    suspend fun changes(): List<dev.neoworks.neo.protocol.SessionChange>? {
        val (reply, _) = ask { Outgoing.sessionChanges(it, id) }
        return (reply as? Incoming.ChangesResult)?.files
    }

    /** [path] as one diff from the chat's first version of it to its last, every line; null when it has none. */
    suspend fun change(path: String): List<DiffLine>? {
        val (reply, _) = ask { Outgoing.sessionChange(it, id, path) }
        return (reply as? Incoming.ChangeResult)?.lines
    }

    suspend fun transcribe(base64: String, format: String): String? {
        val (reply, error) = ask { Outgoing.speechTranscribe(it, base64, format) }
        error?.let(::fail)
        return (reply as? Incoming.SpeechText)?.text
    }

    /**
     * The whole file of the diff at [path] in the view item [ref], as context lines; null when the
     * daemon has no such diff (or didn't answer), which shows nothing: the hunks stay.
     */
    suspend fun wholeDiff(ref: String, path: String): List<DiffLine>? {
        val (reply, error) = ask { Outgoing.viewDiff(it, id, ref, path, agent) }
        if (error != null && !(error is BusException && error.error.code == "not_found")) fail(error)
        return (reply as? Incoming.DiffResult)?.lines
    }

    private suspend fun subscribe() {
        var failures = 0
        while (true) {
            val error = call { Outgoing.viewSubscribe(it, id, tail = TAIL, agent = agent) } ?: return
            if (error is BusException) {
                if (error.error.code == "not_found") _state.update { it.copy(removed = true) }
                fail(error)
                return
            }
            // A timeout on a live connection: try again. A dropped one resubscribes when it is back.
            if (++failures >= SUBSCRIBE_TRIES || bus.state.value !is BusState.Connected) {
                fail(error)
                return
            }
            delay(SUBSCRIBE_RETRY_MS)
        }
    }

    /** Loads the items just ahead of the oldest one held. */
    fun loadOlder() {
        val view = _state.value.view ?: return
        val oldest = view.items.firstOrNull() ?: return
        if (view.before == 0 || _state.value.loadingOlder || _state.value.stale) return
        _state.update { it.copy(loadingOlder = true) }
        viewModelScope.launch {
            val (reply, error) = ask { Outgoing.viewPage(it, id, oldest.ref, TAIL, agent) }
            if (reply is Incoming.Page) _state.update { s -> s.copy(view = s.view?.prepend(reply.page)) }
            error?.let(::fail)
            _state.update { it.copy(loadingOlder = false) }
        }
    }

    /**
     * A button in item [ref] was pressed. For neo.permit / neo.choose, [args] is the button's args,
     * with `note`, `value` or `stay` added when the user gave them. copy: actions are the UI's.
     */
    fun press(ref: String, action: String, args: JsonElement?) = act { Outgoing.uiAction(it, id, ref, action, args) }

    /** [images]: desktop paths of pictures already uploaded (Assets.upload). */
    fun send(text: String, steer: Boolean = false, images: List<String> = emptyList()) {
        if (text.isBlank() && images.isEmpty()) return
        if (agent == null) onPrompt(id)
        act { Outgoing.sessionInput(it, id, text, steer, images) }
    }

    fun cancel() = act { Outgoing.sessionCancel(it, id) }

    /**
     * Has the daemon send [text] to the chat later: at [at] (Unix ms), or, with null, when the turn
     * that runs now ends. The chat's info lists it (scheduled) from then until it is sent.
     */
    fun schedule(text: String, at: Long?) {
        if (text.isBlank()) return
        act { Outgoing.scheduleAdd(it, id, text, at) }
    }

    /** Drops a scheduled prompt of the chat before it is sent. */
    fun cancelScheduled(prompt: String) = act { Outgoing.scheduleCancel(it, prompt) }

    /** Takes over what is shown live ([take]) or hands it back; the agent's calls to it wait meanwhile. */
    fun liveControl(take: Boolean) {
        val shown = _live.value?.frame ?: return
        act { Outgoing.liveControl(it, shown.app, shown.stream, take) }
    }

    /** The user's input into what they took over, in the frame's CSS pixels. */
    fun liveInput(events: JsonArray) {
        val shown = _live.value?.frame ?: return
        bus.send(Outgoing.liveInput(shown.app, shown.stream, events))
    }

    /** The user's queued messages, taken back out of the queue to edit, oldest first. */
    suspend fun unqueue(): List<String> {
        val (reply, error) = ask { Outgoing.sessionUnqueue(it, id) }
        error?.let(::fail)
        return (reply as? Incoming.Unqueued)?.inputs.orEmpty().map { it.text }
    }

    /** Stops a running subagent of this session (neo.cancel_agent, by its subagent_started id). */
    fun stopSubagent(subagentId: String) = act {
        Outgoing.uiAction(it, id, "", "neo.cancel_agent", buildJsonObject { put("id", subagentId) })
    }

    fun dismissError() = _state.update { it.copy(error = null) }

    /** Tries the connection now: ends a backoff wait, or starts over after a refusal. */
    fun reconnectNow() {
        if (bus.state.value is BusState.Failed) bus.retryNow() else bus.reconnectNow()
    }

    private fun act(build: (String) -> JsonObject) {
        viewModelScope.launch {
            sending(+1)
            try {
                call(build)?.let(::fail)
            } finally {
                sending(-1)
            }
        }
    }

    private fun sending(delta: Int) {
        val busy = synchronized(lock) { (inFlight + delta).also { inFlight = it } > 0 }
        _state.update { it.copy(sending = busy) }
    }

    /** Sends a request; the error it ended in, or null. Cancellation of the caller passes through. */
    private suspend fun call(build: (String) -> JsonObject): Throwable? = ask(build).second

    /** The reply, or the error the request ended in. */
    private suspend fun ask(build: (String) -> JsonObject): Pair<Incoming?, Throwable?> = try {
        bus.request(build = build) to null
    } catch (e: TimeoutCancellationException) {
        null to e
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null to e
    }

    private fun fail(error: Throwable) = _state.update {
        it.copy(
            error = when (error) {
                is TimeoutCancellationException -> "the daemon didn't answer"
                else -> error.message ?: error.toString()
            },
        )
    }

    override fun onCleared() {
        cache?.flush()
        if (leases?.release(lease) != false) bus.send(Outgoing.viewUnsubscribe(bus.nextId(), id, agent))
        if (withCommands) bus.send(Outgoing.sessionUnsubscribe(bus.nextId(), id))
    }

    companion object {
        /** Items a session opens with; older ones page in. */
        const val TAIL = 40
        private const val SUBSCRIBE_TRIES = 3

        /** What the chat reads from the event log; the view carries everything else. */
        private val LOG_TYPES = setOf("commands_available", "subagent_started", "subagent_ended")
        private const val SUBSCRIBE_RETRY_MS = 2_000L

        fun factory(app: NeoApp, id: String, withCommands: Boolean = false, agent: String? = null): ViewModelProvider.Factory =
            viewModelFactory {
                // The computer the session is on (or, before any list says, the only one there may be).
                val bus = (app.machines.of(id) ?: app.machines.any)?.bus ?: BusClient()
                initializer { SessionViewModel(bus, id, app.sessionStore, app.viewLeases, withCommands, agent, app.notifier::prompted, app.viewCache) }
            }

        /**
         * The state after a frame from the bus. The main view's snapshot replaces whatever is held
         * (and ends [SessionState.stale]); patches apply to a live view only, since while stale the
         * next frame for it is its snapshot.
         */
        fun reduce(state: SessionState, frame: Incoming): SessionState = when (frame) {
            is Incoming.Snapshot ->
                if (frame.snapshot.session == state.id && frame.snapshot.agent == state.agent) {
                    state.copy(view = SessionView.of(frame.snapshot), stale = false)
                } else {
                    state
                }
            is Incoming.Patch ->
                if (state.stale || state.view == null) state else state.copy(view = state.view.apply(frame.patch))
            is Incoming.SessionChanged ->
                if (frame.session.id == state.id) state.copy(info = frame.session) else state
            // The latest offer of a harness replaces its earlier one.
            is Incoming.Commands ->
                if (frame.session == state.id) state.copy(commands = state.commands + (frame.harness to frame.commands)) else state
            is Incoming.SubagentStarted ->
                if (frame.session != state.id || state.subagents.any { it.subagent.id == frame.subagent.id }) {
                    state
                } else {
                    state.copy(subagents = listOf(SubagentRun(frame.subagent, frame.ts)) + state.subagents)
                }
            is Incoming.SubagentEnded ->
                if (frame.session != state.id) {
                    state
                } else {
                    state.copy(
                        subagents = state.subagents.map {
                            if (it.subagent.id == frame.id) it.copy(endedAt = frame.ts, stopReason = frame.stopReason, error = frame.error) else it
                        },
                    )
                }
            else -> state
        }
    }
}
