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
import dev.neoworks.neo.protocol.Incoming
import dev.neoworks.neo.protocol.Outgoing
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.mapLatest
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

@OptIn(kotlinx.coroutines.FlowPreview::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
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

    // ---- Search ------------------------------------------------------------------------------

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    /** The hits for [query], grouped by chat; null while there is no query (the list shows). */
    val results: StateFlow<SearchResults?> = _query
        .debounce(SEARCH_DELAY_MS)
        .mapLatest { text ->
            if (text.isBlank()) return@mapLatest null
            val reply = runCatching { bus.request { Outgoing.sessionSearch(it, text.trim()) } }.getOrNull()
            val hits = (reply as? Incoming.SearchResult)?.hits
            SearchResults(text, hits?.let { groupHits(it, neo.sessionStore.sessions.value) }, failed = hits == null)
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun search(text: String) {
        _query.value = text
    }
}

/** What a search found: [groups] null when the daemon couldn't be asked. */
data class SearchResults(val query: String, val groups: List<SearchGroup>?, val failed: Boolean)

/** How long typing in the search waits before asking. */
private const val SEARCH_DELAY_MS = 300L
