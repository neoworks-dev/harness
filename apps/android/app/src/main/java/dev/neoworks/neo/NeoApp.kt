package dev.neoworks.neo

import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import dev.neoworks.neo.assets.Assets
import dev.neoworks.neo.bus.BusClient
import dev.neoworks.neo.bus.ViewLeases
import dev.neoworks.neo.bus.BusState
import dev.neoworks.neo.github.GithubCache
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
import dev.neoworks.neo.sessions.SessionsView
import dev.neoworks.neo.machines.Machine
import dev.neoworks.neo.machines.Machines
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * The app's single instances: the paired computers (each its own connection, sessions, assets
 * and GitHub) and every computer's sessions as one list, shared by the screens, the notifications
 * and the connection service.
 */
class NeoApp : Application(), coil3.SingletonImageLoader.Factory {
    /** Coil's loader for every image: the network from coil-network-okhttp, and SVG for the projects' icons. */
    override fun newImageLoader(context: coil3.PlatformContext): coil3.ImageLoader =
        coil3.ImageLoader.Builder(context)
            .components { add(coil3.svg.SvgDecoder.Factory()) }
            .build()

    lateinit var pairings: PairingStore
        private set
    /** The paired computers. */
    lateinit var machines: Machines
        private set
    /** Every computer's sessions, as the lists and notifications read them. */
    val sessionStore: SessionsView get() = machines
    /** Notifications for the sessions; the UI sets [SessionNotifier.foregroundSession]. */
    lateinit var notifier: SessionNotifier
        private set
    /** Who follows which session's view, so one closing doesn't unsubscribe the others. */
    val viewLeases = ViewLeases()
    /** The last view of the chats opened lately, so opening one again shows it at once, after a restart too. */
    lateinit var viewCache: dev.neoworks.neo.session.ViewCache
        private set
    /** What waits to go into a chat's input (sent from GitHub's page). */
    val drafts = dev.neoworks.neo.home.Drafts()
    /** What agents asked the user to pick on the phone (a photo, a file) and wait for; MainActivity shows it. */
    val phoneRequests = dev.neoworks.neo.phone.PhoneRequests()
    /** Pinned chats, the last one open, the project picked: kept on the phone. */
    lateinit var places: Places
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var serviceUp = false

    /** The connection a session is on; null when no computer's list has it. */
    fun busOf(session: String): BusClient? = machines.of(session)?.bus

    /** The images and uploads of a session's computer (any computer's without one). */
    fun assetsOf(session: String?): Assets? = (session?.let { machines.of(it) } ?: machines.any)?.assets

    override fun onCreate() {
        super.onCreate()
        pairings = PairingStore(this)
        places = Places(this)
        viewCache = dev.neoworks.neo.session.ViewCache(java.io.File(cacheDir, "views"))
        Notifications.createChannels(this)
        // What changed on GitHub that needs the user (checks, reviews, mentions) is a notification.
        machines = Machines(this, scope, pairings, GithubCache(SqliteStore(this)), phoneRequests) { machine, cwd, repo, found ->
            Notifications.github(this, machine.id, cwd, repo, found)
        }
        notifier = SessionNotifier(this, machines, viewLeases, scope)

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

        // The service runs while any computer is being connected, and not when all are off or refused.
        scope.launch { machines.connection.collect { syncService(it) } }

        // Each computer's connection, once its chats are known: GitHub of every project, ahead of
        // the user (a repository prefetched lately is left; a folder that isn't one is skipped).
        scope.launch {
            machines.list.collectLatest { list ->
                for (machine in list) launch { prefetch(machine) }
            }
        }

        // Coming back to the app after Disconnect (or a start that found nothing to connect to) reconnects.
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                notifier.visible = true
                machines.connectAll()
                // The system may have refused to start the service from the background earlier.
                syncService(machines.connection.value)
            }

            override fun onStop(owner: LifecycleOwner) {
                notifier.visible = false
                // The app may be killed from here on: what the open chats show goes to disk.
                viewCache.flush()
            }
        })
    }

    /** One computer's GitHub prefetch, while it is connected, again as each repository's goes stale. */
    private suspend fun prefetch(machine: Machine) {
        machine.bus.state.collectLatest { state ->
            if (state !is BusState.Connected) return@collectLatest
            machine.store.sessions.first { it.isNotEmpty() }
            // What it finds changed is what the GitHub notifications say.
            while (true) {
                val sessions = machine.store.sessions.value
                machine.prefetch.folders(sessions.filter { it.parent == null }.map { it.cwd.trimEnd('/') })
                delay(FRESH_MS)
            }
        }
    }

    private fun syncService(state: BusState) {
        val wanted = state is BusState.Connecting || state is BusState.Connected
        if (wanted && !serviceUp) serviceUp = ConnectionService.start(this)
        if (!wanted && serviceUp) {
            serviceUp = false
            ConnectionService.stop(this)
        }
    }

    /** Pairs with a computer (another one, or a known one again); the others stay connected. */
    fun pair(pairing: Pairing) {
        machines.pair(pairing)
    }

    /** Forgets a computer and closes its connection; its chats leave the lists. */
    fun unpair(machine: String) {
        machines.forget(machine)
    }

    /** Disconnects every computer (the service's Disconnect); coming back to the app reconnects. */
    fun disconnectAll() {
        machines.list.value.forEach { it.bus.disconnect() }
    }
}
