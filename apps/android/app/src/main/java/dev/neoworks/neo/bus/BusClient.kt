// One WebSocket to the daemon's remote listener (NEO_REMOTE=tailscale): bus.hello on open,
// connected once bus.welcome comes back. Frames come out as Incoming on [incoming]; [request]
// sends one with a fresh id and waits for the frame that answers it.
//
// Shell only: no reconnecting yet. On a drop the state goes to Disconnected and subscriptions
// are gone (the daemon forgets them with the connection); whoever reconnects subscribes again.
package dev.neoworks.neo.bus

import dev.neoworks.neo.pairing.Pairing
import dev.neoworks.neo.protocol.ErrorInfo
import dev.neoworks.neo.protocol.Incoming
import dev.neoworks.neo.protocol.Outgoing
import dev.neoworks.neo.protocol.Welcome
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

sealed interface BusState {
    data object Disconnected : BusState
    data object Connecting : BusState
    data class Connected(val welcome: Welcome) : BusState
    /** The last attempt failed: unreachable, wrong token (401), unsupported protocol. */
    data class Failed(val reason: String) : BusState
}

class BusException(val error: ErrorInfo) : Exception("${error.code}: ${error.message}")

class BusClient(
    private val http: OkHttpClient = defaultHttp(),
) {
    private val _state = MutableStateFlow<BusState>(BusState.Disconnected)
    val state: StateFlow<BusState> = _state.asStateFlow()

    private val _incoming = MutableSharedFlow<Incoming>(extraBufferCapacity = 256)
    /** Every frame from the daemon, replies included. */
    val incoming: SharedFlow<Incoming> = _incoming.asSharedFlow()

    private val pending = ConcurrentHashMap<String, CompletableDeferred<Incoming>>()
    private val ids = AtomicLong()
    @Volatile private var socket: WebSocket? = null

    /** Opens the connection, closing any open one first. Watch [state] for the outcome. */
    fun connect(pairing: Pairing) {
        socket?.close(1000, null)
        _state.value = BusState.Connecting
        val request = Request.Builder()
            .url("${pairing.httpUrl}/bus")
            .header("Authorization", "Bearer ${pairing.token}")
            .build()
        socket = http.newWebSocket(request, Listener())
    }

    fun disconnect() {
        socket?.close(1000, null)
        socket = null
        _state.value = BusState.Disconnected
        failPending("disconnected")
    }

    /** A fresh request id. */
    fun nextId(): String = "a${ids.incrementAndGet()}"

    /** Sends a frame that expects no reply. False when not connected. */
    fun send(frame: JsonObject): Boolean = socket?.send(frame.toString()) ?: false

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

    private fun failPending(reason: String) {
        for (reply in pending.values) reply.completeExceptionally(IllegalStateException(reason))
        pending.clear()
    }

    private inner class Listener : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            webSocket.send(Outgoing.hello().toString())
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            if (webSocket !== socket) return
            val frame = Incoming.parse(text) ?: return
            when (frame) {
                is Incoming.Welcomed -> _state.value = BusState.Connected(frame.welcome)
                is Incoming.Error -> if (frame.id == null && frame.error.code == "unsupported_protocol") {
                    _state.value = BusState.Failed("the daemon speaks another protocol: ${frame.error.message}")
                }
                else -> Unit
            }
            frame.replyTo?.let { pending[it]?.complete(frame) }
            _incoming.tryEmit(frame)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            if (webSocket !== socket) return
            socket = null
            if (_state.value !is BusState.Failed) _state.value = BusState.Disconnected
            failPending("closed")
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            if (webSocket !== socket) return
            socket = null
            _state.value = BusState.Failed(
                when (response?.code) {
                    401 -> "the daemon refused the token; pair again"
                    403 -> "the daemon refused this client"
                    else -> t.message ?: t.javaClass.simpleName
                },
            )
            failPending("failed")
        }
    }

    companion object {
        fun defaultHttp(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            // Keeps NATs and the tailnet path warm, and notices a dead link.
            .pingInterval(20, TimeUnit.SECONDS)
            .build()
    }
}
