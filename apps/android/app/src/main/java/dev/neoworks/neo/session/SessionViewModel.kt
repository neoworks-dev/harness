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
import dev.neoworks.neo.bus.ViewLeases
import dev.neoworks.neo.protocol.Incoming
import dev.neoworks.neo.protocol.Outgoing
import dev.neoworks.neo.protocol.SessionInfo
import dev.neoworks.neo.sessions.SessionEvent
import dev.neoworks.neo.sessions.SessionStore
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
    /** A message, button press or cancel is waiting for the daemon's answer. */
    val sending: Boolean = false,
    /** [view] is from before the connection dropped; a fresh snapshot is pending. Nothing live reaches it. */
    val stale: Boolean = false,
    /** The daemon deleted the session. */
    val removed: Boolean = false,
)

class SessionViewModel(
    private val bus: BusClient,
    private val id: String,
    private val store: SessionStore? = null,
    /** Shared with every other holder of a view of this session (ViewLeases). */
    private val leases: ViewLeases? = null,
) : ViewModel() {
    private val _state = MutableStateFlow(SessionState(id, info = store?.get(id), connection = bus.state.value))
    val state: StateFlow<SessionState> = _state.asStateFlow()

    private val lock = Any()
    private var inFlight = 0

    init {
        leases?.take(id)
        // Collectors first: they must be listening before the first subscribe's snapshot comes.
        viewModelScope.launch {
            bus.incoming.collect { frame -> _state.update { reduce(it, frame) } }
        }
        store?.let { store ->
            viewModelScope.launch {
                store.sessions.collect { list ->
                    list.firstOrNull { it.id == id }?.let { info -> _state.update { it.copy(info = info) } }
                }
            }
            viewModelScope.launch {
                store.events.collect { event ->
                    if (event is SessionEvent.Removed && event.id == id) _state.update { it.copy(removed = true) }
                }
            }
        }
        viewModelScope.launch {
            bus.state.collectLatest { connection ->
                // Whatever view is held predates this connection until its snapshot comes.
                _state.update { it.copy(connection = connection, stale = it.view != null) }
                if (connection is BusState.Connected) subscribe()
            }
        }
    }

    private suspend fun subscribe() {
        var failures = 0
        while (true) {
            val error = call { Outgoing.viewSubscribe(it, id, tail = TAIL) } ?: return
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
            val (reply, error) = ask { Outgoing.viewPage(it, id, oldest.ref, TAIL) }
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
        act { Outgoing.sessionInput(it, id, text, steer, images) }
    }

    fun cancel() = act { Outgoing.sessionCancel(it, id) }

    fun dismissError() = _state.update { it.copy(error = null) }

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
        if (leases?.release(id) != false) bus.send(Outgoing.viewUnsubscribe(bus.nextId(), id))
    }

    companion object {
        /** Items a session opens with; older ones page in. */
        const val TAIL = 40
        private const val SUBSCRIBE_TRIES = 3
        private const val SUBSCRIBE_RETRY_MS = 2_000L

        fun factory(app: NeoApp, id: String): ViewModelProvider.Factory = viewModelFactory {
            initializer { SessionViewModel(app.bus, id, app.sessionStore, app.viewLeases) }
        }

        /**
         * The state after a frame from the bus. The main view's snapshot replaces whatever is held
         * (and ends [SessionState.stale]); patches apply to a live view only, since while stale the
         * next frame for it is its snapshot.
         */
        fun reduce(state: SessionState, frame: Incoming): SessionState = when (frame) {
            is Incoming.Snapshot ->
                if (frame.snapshot.session == state.id && frame.snapshot.agent == null) {
                    state.copy(view = SessionView.of(frame.snapshot), stale = false)
                } else {
                    state
                }
            is Incoming.Patch ->
                if (state.stale || state.view == null) state else state.copy(view = state.view.apply(frame.patch))
            is Incoming.SessionChanged ->
                if (frame.session.id == state.id) state.copy(info = frame.session) else state
            else -> state
        }
    }
}
