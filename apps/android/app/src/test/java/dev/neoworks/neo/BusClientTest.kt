package dev.neoworks.neo

import dev.neoworks.neo.bus.Backoff
import dev.neoworks.neo.bus.BusClient
import dev.neoworks.neo.bus.BusState
import dev.neoworks.neo.pairing.Pairing
import dev.neoworks.neo.protocol.Incoming
import dev.neoworks.neo.protocol.Outgoing
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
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
}
