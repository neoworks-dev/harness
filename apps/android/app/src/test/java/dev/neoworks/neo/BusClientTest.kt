package dev.neoworks.neo

import dev.neoworks.neo.bus.Backoff
import dev.neoworks.neo.bus.BusClient
import dev.neoworks.neo.bus.BusState
import dev.neoworks.neo.pairing.Pairing
import dev.neoworks.neo.protocol.Incoming
import dev.neoworks.neo.protocol.Outgoing
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.zip.Deflater
import kotlin.concurrent.thread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class BusClientTest {
    private lateinit var server: MockWebServer
    private val clients = mutableListOf<BusClient>()

    @Before
    fun start() {
        server = MockWebServer().also { it.start() }
    }

    @After
    fun stop() {
        clients.forEach { it.disconnect() }
        server.shutdown()
    }

    private val pairing get() = Pairing.of("ws://${server.hostName}:${server.port}", "t".repeat(32))!!

    private fun client(backoff: Backoff = Backoff(baseMs = 20, maxMs = 80, jitter = 0.0)) =
        BusClient(backoff = backoff).also { clients += it }

    private val welcome = """{"topic":"bus.welcome","payload":{"protocol":1,"daemonVersion":"test","pid":1,"startedAt":1}}"""

    /** A daemon end: answers bus.hello with bus.welcome, hands every other frame to [onFrame]. */
    private fun daemon(received: MutableList<String> = CopyOnWriteArrayList(), onFrame: (WebSocket, String, String?) -> Unit = { _, _, _ -> }) =
        object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                val frame = Json.parseToJsonElement(text).jsonObject
                val topic = frame.getValue("topic").jsonPrimitive.content
                received += topic
                if (topic == "bus.hello") webSocket.send(welcome) else onFrame(webSocket, topic, frame["id"]?.jsonPrimitive?.content)
            }
        }

    private fun accept(listener: WebSocketListener) = server.enqueue(MockResponse().withWebSocketUpgrade(listener))

    private fun within(ms: Long = 5_000, block: suspend () -> Unit) = runBlocking { withTimeout(ms) { block() } }

    private suspend fun BusClient.awaitConnected(connection: Long = 1) =
        state.first { it is BusState.Connected && it.connection >= connection }

    @Test
    fun helloIsAnsweredByWelcomeAndTheStateTurnsConnected() = within {
        val received = CopyOnWriteArrayList<String>()
        accept(daemon(received))
        val bus = client()
        bus.connect(pairing)
        val state = bus.awaitConnected() as BusState.Connected
        assertEquals("test", state.welcome.daemonVersion)
        assertEquals(listOf("bus.hello"), received.toList())
    }

    @Test
    fun theTokenGoesAsABearerHeader() = within {
        accept(daemon())
        val bus = client()
        bus.connect(pairing)
        bus.awaitConnected()
        assertEquals("Bearer ${"t".repeat(32)}", server.takeRequest().getHeader("Authorization"))
    }

    @Test
    fun aRequestGetsTheFrameWithItsId() = within {
        accept(
            daemon { ws, topic, id ->
                if (topic == "session.list") {
                    ws.send("""{"topic":"session.list_result","id":"$id","payload":{"sessions":[{"id":"s1","cwd":"/x","createdAt":1,"lastActivity":2,"lastSeq":3,"state":"idle"}]}}""")
                }
            },
        )
        val bus = client()
        bus.connect(pairing)
        bus.awaitConnected()
        val reply = bus.request { Outgoing.sessionList(it) }
        assertEquals(listOf("s1"), (reply as Incoming.SessionList).sessions.map { it.id })
    }

    @Test
    fun aRequestFailsAtOnceWhenTheConnectionDropsUnanswered() = within {
        accept(daemon { ws, topic, _ -> if (topic == "session.list") ws.close(1001, "going away") })
        accept(daemon())
        val bus = client()
        bus.connect(pairing)
        bus.awaitConnected()
        try {
            bus.request(timeoutMs = 4_000) { Outgoing.sessionList(it) }
            fail("expected the request to fail")
        } catch (e: IllegalStateException) {
            // Failed with the connection, not by timing out.
        }
    }

    @Test
    fun aDropIsFollowedByANewConnectionWithANewWelcome() = within {
        accept(daemon { ws, topic, _ -> if (topic == "session.cancel") ws.close(1001, "restart") })
        accept(daemon())
        val bus = client()
        bus.connect(pairing)
        bus.awaitConnected(1)
        // The daemon end ends the socket on this frame; the client opens another.
        bus.send(Outgoing.sessionCancel("x", "s"))
        val again = bus.awaitConnected(2) as BusState.Connected
        assertEquals(2, again.connection)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun aDaemonThatIsDownIsRetriedUntilItIsUp() = within {
        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(MockResponse().setResponseCode(503))
        accept(daemon())
        val bus = client()
        bus.connect(pairing)
        bus.awaitConnected()
        assertEquals(3, server.requestCount)
        assertEquals(null, bus.reconnect.value)
    }

    @Test
    fun aRefusedTokenIsFinal() = within {
        server.enqueue(MockResponse().setResponseCode(401))
        val bus = client()
        bus.connect(pairing)
        val failed = bus.state.first { it is BusState.Failed }
        assertTrue(failed is BusState.Failed)
        delay(400)
        assertEquals(1, server.requestCount)
        assertTrue(bus.state.value is BusState.Failed)
    }

    @Test
    fun anotherProtocolIsFinal() = within {
        accept(
            object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    webSocket.send("""{"topic":"bus.error","payload":{"code":"unsupported_protocol","message":"want 2"}}""")
                    webSocket.close(1002, null)
                }
            },
        )
        val bus = client()
        bus.connect(pairing)
        bus.state.first { it is BusState.Failed }
        delay(400)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun disconnectStopsReconnecting() = within {
        accept(daemon())
        val bus = client()
        bus.connect(pairing)
        bus.awaitConnected()
        bus.disconnect()
        assertEquals(BusState.Disconnected, bus.state.value)
        delay(400)
        assertEquals(BusState.Disconnected, bus.state.value)
        assertEquals(1, server.requestCount)
        assertEquals(false, bus.send(Outgoing.sessionList("x")))
    }

    @Test
    fun reconnectNowEndsTheWaitForTheNextAttempt() = within(8_000) {
        server.enqueue(MockResponse().setResponseCode(503))
        accept(daemon())
        val bus = client(Backoff(baseMs = 60_000, maxMs = 60_000, jitter = 0.0))
        bus.connect(pairing)
        val waiting = bus.reconnect.first { it != null }!!
        assertEquals(1, waiting.attempt)
        bus.reconnectNow()
        bus.awaitConnected()
    }

    @Test
    fun aForcedReconnectReplacesALiveConnection() = within {
        accept(daemon())
        accept(daemon())
        val bus = client(Backoff(baseMs = 60_000, maxMs = 60_000, jitter = 0.0))
        bus.connect(pairing)
        bus.awaitConnected(1)
        bus.reconnectNow(force = true)
        bus.awaitConnected(2)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun connectingAgainReplacesTheConnection() = within {
        accept(daemon())
        accept(daemon())
        val bus = client()
        bus.connect(pairing)
        bus.awaitConnected(1)
        bus.connect(pairing)
        bus.awaitConnected(2)
        assertEquals(2, server.requestCount)
    }

    /**
     * Bun compresses a message of up to some 16 KB as one finished deflate stream. OkHttp 4 spun
     * forever inflating it, so the phone read nothing more, not even a pong, and dropped the
     * connection every 40 seconds.
     */
    @Test
    fun aCompressedFrameEndingInAFinalBlockIsRead() = within {
        val daemon = ServerSocket(0)
        val serving = thread { runCatching { daemon.accept().use { serveCompressed(it) } } }
        try {
            val bus = client()
            val topics = CopyOnWriteArrayList<String>()
            val collecting = CoroutineScope(Dispatchers.IO).launch { bus.incoming.collect { (it as? Incoming.Other)?.let { other -> topics += other.topic } } }
            bus.connect(Pairing.of("ws://127.0.0.1:${daemon.localPort}", "t".repeat(32))!!)
            bus.awaitConnected()
            while ("after" !in topics) delay(10)
            assertTrue("compressed" in topics)
            collecting.cancel()
        } finally {
            daemon.close()
            serving.join(1_000)
        }
    }

    /** A daemon end over a raw socket: the upgrade, a welcome, one frame compressed the way Bun does, one after it. */
    private fun serveCompressed(socket: Socket) {
        val input = socket.getInputStream().bufferedReader(Charsets.ISO_8859_1)
        val key = generateSequence { input.readLine() }.takeWhile { it.isNotEmpty() }
            .first { it.startsWith("Sec-WebSocket-Key:", ignoreCase = true) }.substringAfter(":").trim()
        val accept = Base64.getEncoder().encodeToString(
            MessageDigest.getInstance("SHA-1").digest("${key}258EAFA5-E914-47DA-95CA-C5AB0DC85B11".toByteArray()),
        )
        val out = socket.getOutputStream()
        out.write(
            ("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n" +
                "Sec-WebSocket-Accept: $accept\r\n" +
                "Sec-WebSocket-Extensions: permessage-deflate; client_no_context_takeover; server_no_context_takeover\r\n\r\n")
                .toByteArray(),
        )
        fun frame(payload: ByteArray, compressed: Boolean) {
            out.write(if (compressed) 0xC1 else 0x81)
            when {
                payload.size < 126 -> out.write(payload.size)
                else -> { out.write(126); out.write(payload.size shr 8); out.write(payload.size and 0xFF) }
            }
            out.write(payload)
        }
        frame(welcome.toByteArray(), compressed = false)
        val text = """{"topic":"compressed","payload":{"pad":"${"neo ".repeat(500)}"}}""".toByteArray()
        val deflater = Deflater(Deflater.DEFAULT_COMPRESSION, true).apply { setInput(text); finish() }
        val deflated = ByteArray(text.size + 64).let { it.copyOf(deflater.deflate(it)) }
        frame(deflated, compressed = true)
        frame("""{"topic":"after","payload":{}}""".toByteArray(), compressed = false)
        out.flush()
        Thread.sleep(3_000) // open long enough for the client to read both
    }
}
