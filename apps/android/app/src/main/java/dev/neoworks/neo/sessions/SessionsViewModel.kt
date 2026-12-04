// The session list: session.list once connected, then session.changed / session.removed live.
package dev.neoworks.neo.sessions

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.neoworks.neo.NeoApp
import dev.neoworks.neo.bus.BusState
import dev.neoworks.neo.protocol.Incoming
import dev.neoworks.neo.protocol.Outgoing
import dev.neoworks.neo.protocol.SessionInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SessionsState(
    val connection: BusState = BusState.Disconnected,
    /** Newest activity first. Subagent sessions (parent set) included; the UI may nest them. */
    val sessions: List<SessionInfo> = emptyList(),
    val loading: Boolean = true,
)

class SessionsViewModel(app: Application) : AndroidViewModel(app) {
    private val bus = (app as NeoApp).bus
    private val byId = LinkedHashMap<String, SessionInfo>()
    private val _state = MutableStateFlow(SessionsState())
    val state: StateFlow<SessionsState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            bus.state.collect { connection ->
                _state.update { it.copy(connection = connection) }
                if (connection is BusState.Connected) refresh()
            }
        }
        viewModelScope.launch {
            bus.incoming.collect { frame ->
                when (frame) {
                    is Incoming.SessionChanged -> put(frame.session)
                    is Incoming.SessionRemoved -> {
                        byId.remove(frame.id)
                        publish()
                    }
                    else -> Unit
                }
            }
        }
    }

    fun refresh() {
        viewModelScope.launch {
            val reply = runCatching { bus.request { Outgoing.sessionList(it) } }.getOrNull()
            if (reply is Incoming.SessionList) {
                byId.clear()
                reply.sessions.forEach { byId[it.id] = it }
            }
            _state.update { it.copy(loading = false) }
            publish()
        }
    }

    private fun put(session: SessionInfo) {
        byId[session.id] = session
        publish()
    }

    private fun publish() {
        _state.update { it.copy(sessions = byId.values.sortedByDescending { s -> s.lastActivity }) }
    }
}
