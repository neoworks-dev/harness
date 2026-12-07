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
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf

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
    private val machines = neo.machines

    /** Why a computer's last session.list failed: the first such computer's, else null. */
    private val listError: Flow<String?> = machines.list.flatMapLatest { list ->
        if (list.isEmpty()) flowOf(null) else combine(list.map { it.sync.error }) { errors -> errors.firstOrNull { it != null } }
    }

    val state: StateFlow<SessionsState> = combine(
        machines.connection,
        machines.reconnect,
        neo.sessionStore.sessions,
        machines.settled,
        listError,
    ) { connection, reconnect, sessions, settled, error ->
        SessionsState(
            connection = connection,
            sessions = sessions,
            loading = !settled,
            reconnect = reconnect,
            error = error,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, SessionsState())

    /** Asks every computer for its list again (pull to refresh); connects now those that aren't. */
    fun refresh() {
        for (machine in machines.list.value) {
            viewModelScope.launch {
                when (machine.bus.state.value) {
                    is BusState.Connected -> machine.sync.refresh()
                    is BusState.Failed -> machine.bus.retryNow()
                    else -> machine.bus.reconnectNow()
                }
            }
        }
    }

    // ---- Search ------------------------------------------------------------------------------

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    /** The hits for [query] on every computer, grouped by chat; null while there is no query (the list shows). */
    val results: StateFlow<SearchResults?> = _query
        .debounce(SEARCH_DELAY_MS)
        .mapLatest { text ->
            if (text.isBlank()) return@mapLatest null
            val answers = coroutineScope {
                machines.list.value.map { machine ->
                    async {
                        val reply = runCatching { machine.bus.request { Outgoing.sessionSearch(it, text.trim()) } }.getOrNull()
                        (reply as? Incoming.SearchResult)?.hits
                    }
                }.awaitAll()
            }
            val found = answers.filterNotNull()
            val hits = if (found.isEmpty()) null else interleave(found)
            SearchResults(text, hits?.let { groupHits(it, neo.sessionStore.sessions.value) }, failed = hits == null)
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun search(text: String) {
        _query.value = text
    }
}

/** Lists that are each best first, as one: the first of each, then the second of each, and so on. */
fun <T> interleave(lists: List<List<T>>): List<T> {
    val out = ArrayList<T>(lists.sumOf { it.size })
    val longest = lists.maxOfOrNull { it.size } ?: 0
    for (i in 0 until longest) for (list in lists) list.getOrNull(i)?.let { out += it }
    return out
}

/** What a search found: [groups] null when the daemon couldn't be asked. */
data class SearchResults(val query: String, val groups: List<SearchGroup>?, val failed: Boolean)

/** How long typing in the search waits before asking. */
private const val SEARCH_DELAY_MS = 300L
