package dev.neoworks.neo

import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import dev.neoworks.neo.assets.Assets
import dev.neoworks.neo.bus.BusClient
import dev.neoworks.neo.bus.ViewLeases
import dev.neoworks.neo.bus.BusState
import dev.neoworks.neo.bus.NetworkWatcher
import dev.neoworks.neo.github.GithubCache
import dev.neoworks.neo.github.GithubClient
import dev.neoworks.neo.github.GithubPrefetch
import dev.neoworks.neo.github.FRESH_MS
import kotlinx.coroutines.delay
import dev.neoworks.neo.github.SqliteStore
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import dev.neoworks.neo.glance.SessionsTile
import dev.neoworks.neo.glance.SessionsWidget
import dev.neoworks.neo.glance.overviewOf
import dev.neoworks.neo.notify.Notifications
import dev.neoworks.neo.notify.SessionNotifier
import dev.neoworks.neo.pairing.Pairing
import dev.neoworks.neo.pairing.PairingStore
import dev.neoworks.neo.service.ConnectionService
import dev.neoworks.neo.sessions.Places
import dev.neoworks.neo.sessions.SessionStore
import dev.neoworks.neo.sessions.SessionSync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * The app's single instances: one bus connection and the session list it feeds, shared by the
 * screens, the notifications and the connection service.
 */
class NeoApp : Application() {
    lateinit var bus: BusClient
        private set
    lateinit var pairings: PairingStore
        private set
    lateinit var sessionStore: SessionStore
        private set
    lateinit var sessionSync: SessionSync
        private set
    /** Notifications for the sessions; the UI sets [SessionNotifier.foregroundSession]. */
    lateinit var notifier: SessionNotifier
        private set
    /** Images from the desktop, pictures to it. */
    lateinit var assets: Assets
        private set
    /** GitHub through the daemon: issues and pull requests of a chat's repository. */
    lateinit var github: GithubClient
        private set
    /** Fills GitHub's cache for the projects ahead of the user. */
    lateinit var githubPrefetch: GithubPrefetch
        private set
    /** Who follows which session's view, so one closing doesn't unsubscribe the others. */
    val viewLeases = ViewLeases()
    /** What waits to go into a chat's input (sent from GitHub's page). */
    val drafts = dev.neoworks.neo.home.Drafts()
    /** Pinned chats, the last one open, the project picked: kept on the phone. */
    lateinit var places: Places
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var network: NetworkWatcher
    private var serviceUp = false

    override fun onCreate() {
        super.onCreate()
        bus = BusClient()
        pairings = PairingStore(this)
        assets = Assets(bus, pairings)
        github = GithubClient(bus, GithubCache(SqliteStore(this)))
        // What changed on GitHub that needs the user (checks, reviews, mentions) is a notification.
        githubPrefetch = GithubPrefetch(github, scope, alert = { cwd, repo, found -> Notifications.github(this, cwd, repo, found) })
        places = Places(this)
        sessionStore = SessionStore()
        sessionSync = SessionSync(bus, sessionStore, scope)
        Notifications.createChannels(this)
        notifier = SessionNotifier(this, sessionStore, bus, viewLeases, scope)
        network = NetworkWatcher(this, bus).also { it.start() }

        // The tile and the widget show what runs and waits: redrawn when that changes, not on every
        // preview line of a running chat.
        scope.launch {
            sessionStore.sessions.map { sessions ->
                val overview = overviewOf(sessions, limit = 8)
                overview.copy(rows = overview.rows.map { it.copy(doing = null) })
            }.distinctUntilChanged().collect {
                SessionsTile.refresh(this@NeoApp)
                runCatching { SessionsWidget.refresh(this@NeoApp) }
            }
        }

        // The service runs while the bus is trying to be connected, and not when it is off or refused.
        scope.launch { bus.state.collect { syncService(it) } }

        // Each connection, once the chats are known: GitHub of every project, ahead of the user
        // (a repository prefetched lately is left; a folder that isn't one is skipped).
        scope.launch {
            bus.state.collectLatest { state ->
                if (state !is BusState.Connected) return@collectLatest
                sessionStore.sessions.first { it.isNotEmpty() }
                // And again while connected, as each repository's prefetch goes stale: what it finds
                // changed is what the GitHub notifications say.
                while (true) {
                    val sessions = sessionStore.sessions.value
                    githubPrefetch.folders(sessions.filter { it.parent == null }.map { it.cwd.trimEnd('/') })
                    delay(FRESH_MS)
                }
            }
        }

        // Coming back to the app after Disconnect (or a start that found nothing to connect to) reconnects.
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                notifier.visible = true
                if (bus.state.value is BusState.Disconnected) pairings.load()?.let { bus.connect(it) }
                // The system may have refused to start the service from the background earlier.
                syncService(bus.state.value)
            }

            override fun onStop(owner: LifecycleOwner) {
                notifier.visible = false
            }
        })
        pairings.load()?.let { bus.connect(it) }
    }

    private fun syncService(state: BusState) {
        val wanted = state is BusState.Connecting || state is BusState.Connected
        if (wanted && !serviceUp) serviceUp = ConnectionService.start(this)
        if (!wanted && serviceUp) {
            serviceUp = false
            ConnectionService.stop(this)
        }
    }

    /** Pairs with a (maybe other) daemon: the old connection and its sessions go first. */
    fun pair(pairing: Pairing) {
        unpair()
        pairings.save(pairing)
        bus.connect(pairing)
    }

    /** Forgets the pairing and closes the connection (which stops the service and clears the list). */
    fun unpair() {
        bus.disconnect()
        pairings.clear()
    }
}
