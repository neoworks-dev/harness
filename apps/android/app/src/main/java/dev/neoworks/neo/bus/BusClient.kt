// One WebSocket to the daemon's remote listener (NEO_REMOTE=tailscale): bus.hello on open,
// connected once bus.welcome comes back. Frames come out as Incoming on [incoming]; [request]
// sends one with a fresh id and waits for the frame that answers it.
//
// After [connect] the client keeps the connection up: a drop or a failed attempt is retried with
// [Backoff] (state stays Connecting, [reconnect] says why and when), and [reconnectNow] ends the
// wait, e.g. when the network changes. A refused token (401/403) or another protocol version is
// final: the state stays Failed until [connect] (a new pairing) or [retryNow].
//
// A new connection has no subscriptions: the daemon forgets them with the old one. Whoever holds
// subscriptions subscribes again when the state turns Connected.
package dev.neoworks.neo.bus

import android.util.Log
import dev.neoworks.neo.pairing.Pairing
import dev.neoworks.neo.protocol.ErrorInfo
import dev.neoworks.neo.protocol.Incoming
import dev.neoworks.neo.protocol.Outgoing
import dev.neoworks.neo.protocol.Welcome
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

sealed interface BusState {
    data object Disconnected : BusState
    /** Opening a connection, or waiting to try again ([BusClient.reconnect] says which). */
    data object Connecting : BusState
    /**
     * [connection] counts the connections made: a reconnect is a different Connected even to the
     * same daemon, so collectors that subscribe on Connected never miss one.
     */
    data class Connected(val welcome: Welcome, val connection: Long = 0) : BusState
    /** Final until re-paired: wrong token (401/403) or an unsupported protocol. */
    data class Failed(val reason: String) : BusState
}

/** Why the last connection ended and when the next attempt is due (epoch millis); [attempt] counts from 1. */
data class Reconnect(val reason: String, val attempt: Int, val at: Long)

class BusException(val error: ErrorInfo) : Exception("${error.code}: ${error.message}")

class BusClient(
    private val http: OkHttpClient = defaultHttp(),
    private val backoff: Backoff = Backoff(),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    /** An attempt that opened but got no bus.welcome by then is dropped. */
    private val handshakeTimeoutMs: Long = 10_000,
) {
    private val _state = MutableStateFlow<BusState>(BusState.Disconnected)
    val state: StateFlow<BusState> = _state.asStateFlow()

    private val _reconnect = MutableStateFlow<Reconnect?>(null)
    /** Set while Connecting after a connection ended or failed; null otherwise. */
    val reconnect: StateFlow<Reconnect?> = _reconnect.asStateFlow()

    private val _incoming = MutableSharedFlow<Incoming>(extraBufferCapacity = 1024)
    /** Every frame from the daemon, replies included, in the order they arrived. */
    val incoming: SharedFlow<Incoming> = _incoming.asSharedFlow()

    private val pending = ConcurrentHashMap<String, CompletableDeferred<Incoming>>()
    private val ids = AtomicLong()
    private val connections = AtomicLong()

    private val lock = Any()
    private var job: Job? = null
    private var pairing: Pairing? = null
    private var active: Attempt? = null
    private val wake = Channel<Unit>(Channel.CONFLATED)
    /** The socket once it is welcomed; what [send] writes to. */
    @Volatile private var live: WebSocket? = null

    /** Opens the connection, closing any open one first, and keeps it open. Watch [state] for the outcome. */
    fun connect(pairing: Pairing) {
        synchronized(lock) {
            stopLocked()
            this.pairing = pairing
            _state.value = BusState.Connecting
            job = scope.launch { keepConnected(pairing) }
        }
    }

    /** Closes the connection and stops reconnecting. */
    fun disconnect() {
        synchronized(lock) {
            stopLocked()
            pairing = null
            _state.value = BusState.Disconnected
        }
    }

    /** Tries again from Failed (a refused token may be fixed, a daemon downgraded), with the same pairing. */
    fun retryNow() {
        val pairing = synchronized(lock) { pairing } ?: return
        if (_state.value is BusState.Failed) connect(pairing)
    }

    /**
     * Connects now instead of when the backoff ends. With [force] a live connection is dropped and
     * reopened too (the network it ran on may be gone); without, only a waiting or opening one is hurried.
     */
    fun reconnectNow(force: Boolean = false) {
        synchronized(lock) {
            if (job?.isActive != true) return
            if (_state.value is BusState.Connected && !force) return
            wake.trySend(Unit)
            active?.finish(Outcome("the network changed", forced = true))
        }
    }

    /** A fresh request id. */
    fun nextId(): String = "a${ids.incrementAndGet()}"

    /** Sends a frame that expects no reply. False when not connected. */
    fun send(frame: JsonObject): Boolean = live?.send(frame.toString()) ?: false

    /**
     * Sends the frame [build] makes with a fresh id and returns the frame answering it: the reply
     * topic (view.snapshot, session.list_result…) or bus.ack. A bus.error throws [BusException].
     */
    suspend fun request(timeoutMs: Long = 15_000, build: (id: String) -> JsonObject): Incoming {
        val id = nextId()
        val reply = CompletableDeferred<Incoming>()
        pending[id] = reply
        try {
            if (!send(build(id))) throw IllegalStateException("not connected")
            val answer = withTimeout(timeoutMs) { reply.await() }
            if (answer is Incoming.Error) throw BusException(answer.error)
            return answer
        } finally {
            pending.remove(id)
        }
    }

    private fun stopLocked() {
        job?.cancel()
        job = null
        active?.kill()
        active = null
        live = null
        _reconnect.value = null
        wake.tryReceive()
        failPending("disconnected")
    }

    private fun failPending(reason: String) {
        for (reply in pending.values) reply.completeExceptionally(IllegalStateException(reason))
        pending.clear()
    }

    /** How one connection attempt ended. */
    private data class Outcome(
        val reason: String,
        /** No retry will help: refused token, another protocol. */
        val fatal: Boolean = false,
        /** Dropped on purpose to reconnect at once. */
        val forced: Boolean = false,
    )

    private suspend fun keepConnected(pairing: Pairing) {
        var attempt = 0
        while (true) {
            val attemptEnd = connectOnce(pairing)
            val outcome = attemptEnd.first
            // Why a connection ended, for `adb logcat -s NeoBus` (a stall shows up as one).
            val held = attemptEnd.second?.let { "after ${(System.currentTimeMillis() - it) / 1000}s" } ?: "before the welcome"
            runCatching { Log.w("NeoBus", "${pairing.httpUrl}: ${outcome.reason} ($held)") }
            live = null
            failPending(outcome.reason)
            if (outcome.fatal) {
                _reconnect.value = null
                _state.value = BusState.Failed(outcome.reason)
                return
            }
            // Welcomed and then held for a while: the trouble is new, start the waits over.
            val stable = attemptEnd.second?.let { System.currentTimeMillis() - it >= STABLE_MS } == true
            if (stable || outcome.forced) attempt = 0
            _state.value = BusState.Connecting
            if (outcome.forced) {
                _reconnect.value = null
                continue
            }
            val wait = backoff.delayMs(attempt)
            attempt++
            _reconnect.value = Reconnect(outcome.reason, attempt, System.currentTimeMillis() + wait)
            wake.tryReceive()
            withTimeoutOrNull(wait) { wake.receive() }
        }
    }

    /** One attempt: the outcome, and when it was welcomed (null if it never was). */
    private suspend fun connectOnce(pairing: Pairing): Pair<Outcome, Long?> {
        val done = CompletableDeferred<Outcome>()
        val attempt = Attempt(done)
        synchronized(lock) { active = attempt }
        val request = Request.Builder()
            .url("${pairing.httpUrl}/bus")
            .header("Authorization", "Bearer ${pairing.token}")
            .build()
        _state.value = BusState.Connecting
        attempt.socket = http.newWebSocket(request, attempt)
        val watchdog = scope.launch {
            delay(handshakeTimeoutMs)
            if (attempt.welcomedAt == null) attempt.finish(Outcome("the daemon didn't answer bus.hello"))
        }
        try {
            return done.await() to attempt.welcomedAt
        } finally {
            watchdog.cancel()
            attempt.kill()
            synchronized(lock) { if (active === attempt) active = null }
        }
    }

    /** The listener of one socket. Once [kill]ed or finished it ignores whatever the socket still says. */
    private inner class Attempt(private val done: CompletableDeferred<Outcome>) : WebSocketListener() {
        @Volatile var socket: WebSocket? = null
        @Volatile var welcomedAt: Long? = null
        @Volatile private var dead = false

        fun finish(outcome: Outcome) {
            done.complete(outcome)
        }

        fun kill() {
            dead = true
            socket?.cancel()
            if (live === socket) live = null
        }

        override fun onOpen(webSocket: WebSocket, response: Response) {
            if (dead) return
            webSocket.send(Outgoing.hello().toString())
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            if (dead) return
            val frame = Incoming.parse(text) ?: return
            when (frame) {
                is Incoming.Welcomed -> {
                    welcomedAt = System.currentTimeMillis()
                    live = webSocket
                    _reconnect.value = null
                    _state.value = BusState.Connected(frame.welcome, connections.incrementAndGet())
                }
                is Incoming.Error -> if (frame.id == null && frame.error.code == "unsupported_protocol") {
                    finish(Outcome("the daemon speaks another protocol: ${frame.error.message}", fatal = true))
                    return
                }
                else -> Unit
            }
            frame.replyTo?.let { pending[it]?.complete(frame) }
            // A frame that doesn't fit means subscribers fell behind: their views are wrong now.
            // A fresh connection resubscribes everything and brings fresh snapshots.
            if (!_incoming.tryEmit(frame)) finish(Outcome("couldn't keep up with the daemon"))
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            if (dead) return
            webSocket.close(code, null)
            finish(Outcome(if (reason.isBlank()) "the daemon closed the connection ($code)" else reason))
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            if (dead) return
            finish(Outcome("the daemon closed the connection ($code)"))
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            if (dead) return
            finish(
                when (response?.code) {
                    401 -> Outcome("the daemon refused the token; pair again", fatal = true)
                    403 -> Outcome("the daemon refused this client", fatal = true)
                    else -> Outcome(t.message ?: t.javaClass.simpleName)
                },
            )
        }
    }

    companion object {
        /** A connection held this long counts as a good one: the next drop starts the backoff over. */
        private const val STABLE_MS = 10_000L

        fun defaultHttp(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            // Keeps NATs and the tailnet path warm, and notices a dead link.
            .pingInterval(20, TimeUnit.SECONDS)
            .build()
    }
}
