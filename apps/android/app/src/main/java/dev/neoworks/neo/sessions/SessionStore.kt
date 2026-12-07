// The sessions the daemon told us about, live: the session.list reply, then session.changed and
// session.removed. One per app, so the list survives screen changes and the service and
// notifications read the same thing the list screen does.
//
// [SessionStore] holds them (pure, testable); [SessionSync] feeds it from the bus.
package dev.neoworks.neo.sessions

import dev.neoworks.neo.bus.BusClient
import dev.neoworks.neo.bus.BusState
import dev.neoworks.neo.protocol.Incoming
import dev.neoworks.neo.protocol.Outgoing
import dev.neoworks.neo.protocol.SessionInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** What happened to one session. [old] is what the store held before (null: not known until now). */
sealed interface SessionEvent {
    val id: String

    data class Changed(val old: SessionInfo?, val session: SessionInfo) : SessionEvent {
        override val id: String get() = session.id
    }

    data class Removed(val session: SessionInfo) : SessionEvent {
        override val id: String get() = session.id
    }
}

/** The sessions as the screens read them: one computer's (SessionStore) or every one's (Machines). */
interface SessionsView {
    /** Newest activity first. Subagent sessions (parent set) included. */
    val sessions: StateFlow<List<SessionInfo>>
    /** Whether the full lists have arrived. */
    val loaded: StateFlow<Boolean>
    /** Changes after the first full list (see SessionStore.events). */
    val events: SharedFlow<SessionEvent>
    fun get(id: String): SessionInfo?
}

class SessionStore : SessionsView {
    private val byId = LinkedHashMap<String, SessionInfo>()

    private val _sessions = MutableStateFlow<List<SessionInfo>>(emptyList())
    /** Newest activity first. Subagent sessions (parent set) included. */
    override val sessions: StateFlow<List<SessionInfo>> = _sessions.asStateFlow()

    private val _loaded = MutableStateFlow(false)
    /** Whether a full list has arrived since the app (or the last [clear]) started. */
    override val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    private val _events = MutableSharedFlow<SessionEvent>(extraBufferCapacity = 256)
    /**
     * Changes after the first full list: each session.changed, and for a later full list (after a
     * reconnect) whatever differs from what was held, so things that happened while away show up.
     */
    override val events: SharedFlow<SessionEvent> = _events.asSharedFlow()

    @Synchronized
    override fun get(id: String): SessionInfo? = byId[id]

    /** A full list (session.list): replaces everything. */
    fun replaceAll(list: List<SessionInfo>) {
        val events = ArrayList<SessionEvent>()
        synchronized(this) {
            val first = !_loaded.value
            val old = LinkedHashMap(byId)
            byId.clear()
            list.forEach { byId[it.id] = it }
            if (!first) {
                for (session in list) {
                    val before = old[session.id]
                    if (before != session) events += SessionEvent.Changed(before, session)
                }
                for ((id, session) in old) if (id !in byId) events += SessionEvent.Removed(session)
            }
            publish()
            _loaded.value = true
        }
        events.forEach { _events.tryEmit(it) }
    }

    /** One session changed (session.changed). */
    fun put(session: SessionInfo) {
        val event = synchronized(this) {
            val before = byId.put(session.id, session)
            publish()
            if (before == session) null else SessionEvent.Changed(before, session)
        }
        if (event != null && _loaded.value) _events.tryEmit(event)
    }

    /** A session was deleted (session.removed). */
    fun remove(id: String) {
        val removed = synchronized(this) {
            byId.remove(id).also { publish() }
        }
        if (removed != null) _events.tryEmit(SessionEvent.Removed(removed))
    }

    /** Forgets everything: another daemon, or unpaired. */
    @Synchronized
    fun clear() {
        byId.clear()
        publish()
        _loaded.value = false
    }

    private fun publish() {
        _sessions.value = byId.values.sortedByDescending { it.lastActivity }
    }
}

/** Keeps a [SessionStore] current from the bus: lists on every (re)connect, then applies the live frames. */
class SessionSync(
    private val bus: BusClient,
    private val store: SessionStore,
    scope: CoroutineScope,
) {
    private val _error = MutableStateFlow<String?>(null)
    /** Why the last session.list failed; null once one succeeded. */
    val error: StateFlow<String?> = _error.asStateFlow()

    init {
        scope.launch {
            bus.incoming.collect { frame ->
                when (frame) {
                    is Incoming.SessionChanged -> store.put(frame.session)
                    is Incoming.SessionRemoved -> store.remove(frame.id)
                    else -> Unit
                }
            }
        }
        scope.launch {
            bus.state.collectLatest { state ->
                when (state) {
                    is BusState.Connected -> refresh()
                    // Unpaired or disconnected on purpose: nothing of the old daemon should linger.
                    is BusState.Disconnected -> store.clear()
                    else -> Unit
                }
            }
        }
    }

    /** Fetches the full list; the store takes it. Returns whether it worked. */
    suspend fun refresh(): Boolean {
        val reply = runCatching { bus.request { Outgoing.sessionList(it) } }
        val list = reply.getOrNull() as? Incoming.SessionList
        if (list == null) {
            _error.value = reply.exceptionOrNull()?.message ?: "unexpected reply"
            return false
        }
        _error.value = null
        store.replaceAll(list.sessions)
        return true
    }
}
