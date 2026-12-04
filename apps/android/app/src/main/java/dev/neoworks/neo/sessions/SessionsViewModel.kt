// The session list. The sessions themselves live in the app's SessionStore (kept current from the
// bus whatever screen is open); this adds the connection around them for the screen.
package dev.neoworks.neo.sessions

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.neoworks.neo.NeoApp
import dev.neoworks.neo.bus.BusState
import dev.neoworks.neo.bus.Reconnect
import dev.neoworks.neo.protocol.SessionInfo
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class SessionsState(
    val connection: BusState = BusState.Disconnected,
    /** Newest activity first. Subagent sessions (parent set) included; the UI may nest them. */
    val sessions: List<SessionInfo> = emptyList(),
    /** True until the first list arrives (or the connection fails for good). */
    val loading: Boolean = true,
    /** While Connecting after a drop: why, and when the next attempt is due. */
    val reconnect: Reconnect? = null,
    /** The last session.list that failed, for a retry hint; null otherwise. */
    val error: String? = null,
)

class SessionsViewModel(app: Application) : AndroidViewModel(app) {
    private val neo = app as NeoApp
    private val bus = neo.bus

    val state: StateFlow<SessionsState> = combine(
        bus.state,
        bus.reconnect,
        neo.sessionStore.sessions,
        neo.sessionStore.loaded,
        neo.sessionSync.error,
    ) { connection, reconnect, sessions, loaded, error ->
        SessionsState(
            connection = connection,
            sessions = sessions,
            loading = !loaded && connection !is BusState.Failed && connection !is BusState.Disconnected,
            reconnect = reconnect,
            error = error,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, SessionsState())

    /** Asks the daemon for the list again (pull to refresh); also tries to connect now if it isn't. */
    fun refresh() {
        viewModelScope.launch {
            when (bus.state.value) {
                is BusState.Connected -> neo.sessionSync.refresh()
                is BusState.Failed -> bus.retryNow()
                else -> bus.reconnectNow()
            }
        }
    }
}
