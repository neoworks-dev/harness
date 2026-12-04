// Reconnects the bus when the phone's network changes: a connection opened on wifi is dead after
// walking out of range, and waiting for the ping to notice costs seconds the user would see.
package dev.neoworks.neo.bus

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network

/** What a network event means for the connection: [Wake] ends a backoff wait, [Force] also drops a live socket. */
enum class NetworkReaction { Wake, Force, None }

/** Decides, from the default network coming and going, whether to reconnect. Pure, so it is testable. */
class NetworkTracker {
    private var seen = false
    private var current: Any? = null

    @Synchronized
    fun available(network: Any): NetworkReaction {
        val first = !seen
        val previous = current
        seen = true
        current = network
        return when {
            first -> NetworkReaction.Wake // The registration's first callback: what we already run on.
            previous == network -> NetworkReaction.None
            else -> NetworkReaction.Force // Another network, or the same one back after a loss.
        }
    }

    @Synchronized
    fun lost(network: Any) {
        if (current == network) current = null
    }
}

class NetworkWatcher(context: Context, private val bus: BusClient) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val tracker = NetworkTracker()
    private var started = false

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            when (tracker.available(network)) {
                NetworkReaction.Wake -> bus.reconnectNow(force = false)
                NetworkReaction.Force -> bus.reconnectNow(force = true)
                NetworkReaction.None -> Unit
            }
        }

        override fun onLost(network: Network) = tracker.lost(network)
    }

    @Synchronized
    fun start() {
        if (started) return
        started = true
        runCatching { connectivity.registerDefaultNetworkCallback(callback) }
    }

    @Synchronized
    fun stop() {
        if (!started) return
        started = false
        runCatching { connectivity.unregisterNetworkCallback(callback) }
    }
}
