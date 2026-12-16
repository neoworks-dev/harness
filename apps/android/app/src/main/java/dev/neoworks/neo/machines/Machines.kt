// The computers the phone is paired with, each with its own connection, sessions, assets and
// GitHub, all at once. A session is on one of them: its id (random per daemon) says which, so a
// chat's screens, notifications and actions reach the right computer without being told. The
// screens that show every computer's chats read the merged list here.
package dev.neoworks.neo.machines

import android.content.Context
import dev.neoworks.neo.assets.Assets
import dev.neoworks.neo.bus.BusClient
import dev.neoworks.neo.bus.BusState
import dev.neoworks.neo.bus.NetworkWatcher
import dev.neoworks.neo.bus.Reconnect
import dev.neoworks.neo.github.GithubAlert
import dev.neoworks.neo.github.GithubCache
import dev.neoworks.neo.github.GithubClient
import dev.neoworks.neo.github.GithubPrefetch
import dev.neoworks.neo.pairing.Paired
import dev.neoworks.neo.pairing.Pairing
import dev.neoworks.neo.pairing.PairingStore
import dev.neoworks.neo.pairing.withPairing
import dev.neoworks.neo.phone.AndroidPhoneTools
import dev.neoworks.neo.phone.PhoneApp
import dev.neoworks.neo.phone.PhoneRequests
import dev.neoworks.neo.phone.phoneSkills
import dev.neoworks.neo.protocol.SessionInfo
import dev.neoworks.neo.sessions.SessionEvent
import dev.neoworks.neo.sessions.SessionStore
import dev.neoworks.neo.sessions.SessionSync
import dev.neoworks.neo.sessions.SessionsView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn

/** One paired computer: its connection and everything that goes over it. */
class Machine internal constructor(
    paired: Paired,
    context: Context,
    parent: CoroutineScope,
    cache: GithubCache,
    requests: PhoneRequests,
    alert: (machine: Machine, cwd: String, repo: String, alert: GithubAlert) -> Unit,
) {
    /** Its address (ws://host:port): what tells two computers apart. */
    val id: String = paired.url
    var paired: Paired = paired
        internal set
    val name: String get() = paired.name

    internal val scope = CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext[kotlinx.coroutines.Job]))
    val bus = BusClient()
    val store = SessionStore()
    val sync = SessionSync(bus, store, scope)
    val assets = Assets(bus, paired.pairing)
    val github = GithubClient(bus, cache)
    val prefetch = GithubPrefetch(github, scope, alert = { cwd, repo, found -> alert(this, cwd, repo, found) })
    private val network = NetworkWatcher(context, bus)
    /** The phone as an app on this computer's bus: the agent there knows the user is on a phone, and has its tools. */
    private val phone = PhoneApp(bus, scope, AndroidPhoneTools(context, requests, assets) { name }) { phoneSkills(context) }

    internal fun start() {
        phone.start()
        network.start()
        bus.connect(paired.pairing)
    }

    /** Connects again (after Disconnect, or a start that found nothing). */
    fun connect() {
        if (bus.state.value is BusState.Disconnected) bus.connect(paired.pairing)
    }

    internal fun close() {
        network.stop()
        bus.disconnect()
        scope.cancel()
    }
}

/**
 * Where the computers stand together: connected when any is (the others say so on their own),
 * else connecting when any tries, else the first one's failure; disconnected with none.
 */
fun overall(states: List<BusState>): BusState = when {
    states.any { it is BusState.Connected } -> states.first { it is BusState.Connected }
    states.any { it is BusState.Connecting } -> BusState.Connecting
    else -> states.firstOrNull { it is BusState.Failed } ?: BusState.Disconnected
}

/** Every computer's sessions in one list, newest activity first. */
fun mergedSessions(lists: List<List<SessionInfo>>): List<SessionInfo> =
    lists.flatten().sortedByDescending { it.lastActivity }

@OptIn(ExperimentalCoroutinesApi::class)
class Machines(
    private val context: Context,
    private val scope: CoroutineScope,
    private val pairings: PairingStore,
    private val cache: GithubCache,
    private val requests: PhoneRequests,
    private val alert: (machine: Machine, cwd: String, repo: String, alert: GithubAlert) -> Unit,
) : SessionsView {
    private val _list = MutableStateFlow<List<Machine>>(emptyList())
    /** In the order they were paired. */
    val list: StateFlow<List<Machine>> = _list.asStateFlow()

    init {
        _list.value = pairings.all().map { make(it) }
        _list.value.forEach { it.start() }
    }

    private fun make(paired: Paired) = Machine(paired, context, scope, cache, requests, alert)

    /** Pairs with a computer, or with a known one again (a new token); connects it. */
    fun pair(pairing: Pairing): Machine {
        val saved = withPairing(pairings.all(), pairing)
        pairings.save(saved)
        val paired = saved.first { it.url == pairing.url }
        _list.value.firstOrNull { it.id == paired.url }?.let { old ->
            old.close()
            _list.value = _list.value - old
        }
        val machine = make(paired)
        _list.value = _list.value + machine
        machine.start()
        return machine
    }

    /** Forgets a computer: its connection closes and its chats leave the lists. */
    fun forget(id: String) {
        val machine = _list.value.firstOrNull { it.id == id } ?: return
        machine.close()
        machine.store.clear()
        _list.value = _list.value - machine
        pairings.save(pairings.all().filter { it.url != id })
    }

    fun rename(id: String, name: String) {
        val clean = name.trim().ifEmpty { return }
        val saved = pairings.all().map { if (it.url == id) it.copy(name = clean) else it }
        pairings.save(saved)
        _list.value.firstOrNull { it.id == id }?.paired = saved.first { it.url == id }
        // A new list, so what shows the names draws them again.
        _list.value = _list.value.toList()
    }

    fun byId(id: String): Machine? = _list.value.firstOrNull { it.id == id }

    /**
     * Which computer each session was last seen on, kept across restarts: the chat open last
     * opens before the lists come, and a session made from here before its computer's list has it.
     */
    private val prefs = context.getSharedPreferences("machines", Context.MODE_PRIVATE)
    private val placed = java.util.concurrent.ConcurrentHashMap<String, String>(
        prefs.all.mapNotNull { (k, v) -> (v as? String)?.let { k to it } }.toMap(),
    )

    init {
        // Each list that comes in says where its sessions are.
        scope.launch {
            _list.collectLatest { machines ->
                for (machine in machines) {
                    launch {
                        machine.store.sessions.collect { sessions ->
                            val moved = sessions.filter { placed[it.id] != machine.id }
                            if (moved.isEmpty()) return@collect
                            moved.forEach { placed[it.id] = machine.id }
                            prefs.edit().apply { moved.forEach { putString(it.id, machine.id) } }.apply()
                        }
                    }
                }
            }
        }
    }

    /** Says which computer a session just made is on. */
    fun place(session: String, machine: String) {
        placed[session] = machine
    }

    /** The computer a session is on; null for one no list has (yet) and that wasn't made here. */
    fun of(session: String): Machine? {
        val list = _list.value
        return list.firstOrNull { it.store.get(session) != null } ?: placed[session]?.let { id -> list.firstOrNull { it.id == id } }
    }

    /** Where to go when it doesn't matter which: the first connected computer, else the first. */
    val any: Machine?
        get() = _list.value.firstOrNull { it.bus.state.value is BusState.Connected } ?: _list.value.firstOrNull()

    /** Connects every computer that isn't (coming back to the app). */
    fun connectAll() = _list.value.forEach { it.connect() }

    override val sessions: StateFlow<List<SessionInfo>> = _list
        .flatMapLatest { machines ->
            if (machines.isEmpty()) flowOf(emptyList())
            else combine(machines.map { it.store.sessions }) { lists -> mergedSessions(lists.toList()) }
        }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    /**
     * Every computer has sent its list: only then is a chat missing from the lists gone (a pin of
     * a computer that is off stays).
     */
    override val loaded: StateFlow<Boolean> = _list
        .flatMapLatest { machines ->
            if (machines.isEmpty()) flowOf(false)
            else combine(machines.map { it.store.loaded }) { all -> all.all { it } }
        }
        .stateIn(scope, SharingStarted.Eagerly, false)

    /**
     * Nothing more to wait for: each computer has sent its list, or won't soon (refused, off, or
     * waiting to try again after a failed attempt). The lists stop showing that they load.
     */
    val settled: StateFlow<Boolean> = _list
        .flatMapLatest { machines ->
            if (machines.isEmpty()) flowOf(true)
            else combine(machines.map { m ->
                combine(m.store.loaded, m.bus.state, m.bus.reconnect) { loaded, state, retry ->
                    loaded || state is BusState.Failed || state is BusState.Disconnected || retry != null
                }
            }) { all -> all.all { it } }
        }
        .stateIn(scope, SharingStarted.Eagerly, false)

    override val events: SharedFlow<SessionEvent> = _list
        .flatMapLatest { machines -> merge(*machines.map { it.store.events }.toTypedArray()) }
        .shareIn(scope, SharingStarted.Eagerly)

    override fun get(id: String): SessionInfo? = of(id)?.store?.get(id)

    /** Where the computers stand together (see overall). */
    val connection: StateFlow<BusState> = _list
        .flatMapLatest { machines ->
            if (machines.isEmpty()) flowOf(BusState.Disconnected)
            else combine(machines.map { it.bus.state }) { overall(it.toList()) }
        }
        .stateIn(scope, SharingStarted.Eagerly, BusState.Disconnected)

    /** The soonest retry of a computer that dropped, while none is connected. */
    val reconnect: StateFlow<Reconnect?> = _list
        .flatMapLatest { machines ->
            if (machines.isEmpty()) flowOf(null)
            else combine(machines.map { it.bus.reconnect }) { all -> all.filterNotNull().minByOrNull { it.at } }
        }
        .stateIn(scope, SharingStarted.Eagerly, null)
}
