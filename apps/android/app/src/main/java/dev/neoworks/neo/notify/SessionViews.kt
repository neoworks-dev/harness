// The views of the few sessions the notifications need to read: the question a session asks, what
// it is doing now. Followed through the same lease and subscription the chat screen uses, so the
// daemon's one-subscription-per-session rule holds: a session is only unsubscribed when nobody
// (chat, inbox, this) follows it any more. Each session is followed on the computer it is on.
package dev.neoworks.neo.notify

import dev.neoworks.neo.bus.BusState
import dev.neoworks.neo.bus.ViewLeases
import dev.neoworks.neo.machines.Machine
import dev.neoworks.neo.machines.Machines
import dev.neoworks.neo.protocol.Incoming
import dev.neoworks.neo.protocol.Outgoing
import dev.neoworks.neo.view.SessionView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class SessionViews(
    private val machines: Machines,
    private val leases: ViewLeases,
    private val scope: CoroutineScope,
) {
    private val _views = MutableStateFlow<Map<String, SessionView>>(emptyMap())
    /** The view of every followed session that has had its snapshot on its computer's connection. */
    val views: StateFlow<Map<String, SessionView>> = _views.asStateFlow()

    private val lock = Any()
    private val followed = LinkedHashSet<String>()

    init {
        scope.launch {
            machines.list.collectLatest { list ->
                for (machine in list) {
                    launch { frames(machine) }
                    launch { connections(machine) }
                }
            }
        }
    }

    private suspend fun frames(machine: Machine) {
        machine.bus.incoming.collect { frame ->
            when (frame) {
                is Incoming.Snapshot -> {
                    val snapshot = frame.snapshot
                    if (snapshot.agent == null && snapshot.session in followedNow()) {
                        _views.update { it + (snapshot.session to SessionView.of(snapshot)) }
                    }
                }
                is Incoming.Patch -> {
                    val held = _views.value[frame.patch.session]
                    if (held != null) {
                        val next = held.apply(frame.patch)
                        if (next !== held) _views.update { it + (frame.patch.session to next) }
                    }
                }
                else -> Unit
            }
        }
    }

    private suspend fun connections(machine: Machine) {
        machine.bus.state.collectLatest { state ->
            // A new connection has no subscriptions, and what was held of its sessions predates it.
            val mine = followedNow().filter { machine.store.get(it) != null }
            _views.update { it - mine.toSet() }
            if (state is BusState.Connected) mine.forEach { subscribe(it) }
        }
    }

    private fun followedNow(): List<String> = synchronized(lock) { followed.toList() }

    /** Follows exactly [sessions]: subscribes the new ones, lets go of the ones no longer wanted. */
    fun follow(sessions: Set<String>) {
        val added: List<String>
        val dropped: List<String>
        synchronized(lock) {
            added = sessions.filter { it !in followed }
            dropped = followed.filter { it !in sessions }
            followed.addAll(added)
            followed.removeAll(dropped.toSet())
        }
        for (id in dropped) {
            val bus = machines.of(id)?.bus
            if (leases.release(id) && bus != null) bus.send(Outgoing.viewUnsubscribe(bus.nextId(), id))
        }
        if (dropped.isNotEmpty()) _views.update { held -> held - dropped.toSet() }
        for (id in added) {
            leases.take(id)
            subscribe(id)
        }
    }

    private fun subscribe(id: String) {
        scope.launch {
            repeat(TRIES) { attempt ->
                val bus = machines.of(id)?.bus
                if (id !in followedNow() || bus == null || bus.state.value !is BusState.Connected) return@launch
                val failed = try {
                    // The chat's own tail: a second subscribe resends the snapshot to every follower.
                    bus.request { Outgoing.viewSubscribe(it, id, tail = TAIL) }
                    false
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    true
                }
                if (!failed) return@launch
                if (attempt < TRIES - 1) delay(RETRY_MS)
            }
        }
    }

    private companion object {
        const val TAIL = 40
        const val TRIES = 3
        const val RETRY_MS = 2_000L
    }
}
