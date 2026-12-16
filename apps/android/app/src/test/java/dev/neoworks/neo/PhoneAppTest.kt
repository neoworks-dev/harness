package dev.neoworks.neo

import dev.neoworks.neo.bus.Backoff
import dev.neoworks.neo.bus.BusClient
import dev.neoworks.neo.bus.BusState
import dev.neoworks.neo.pairing.Pairing
import dev.neoworks.neo.phone.PhoneApp
import dev.neoworks.neo.phone.PhoneSkill
import dev.neoworks.neo.phone.PhoneTools
import dev.neoworks.neo.phone.ToolOutcome
import dev.neoworks.neo.phone.ToolSpec
import dev.neoworks.neo.phone.objectSchema
import dev.neoworks.neo.phone.property
import dev.neoworks.neo.protocol.Incoming
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The phone registering as an app on the bus, and answering the tool calls the daemon sends back. */
class PhoneAppTest {
    private lateinit var server: MockWebServer
    private val buses = mutableListOf<BusClient>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Before
    fun start() {
        server = MockWebServer().also { it.start() }
    }

    @After
    fun stop() {
        buses.forEach { it.disconnect() }
        scope.cancel()
        server.shutdown()
    }

    private val pairing get() = Pairing.of("ws://${server.hostName}:${server.port}", "t".repeat(32))!!
    private val welcome = """{"topic":"bus.welcome","payload":{"protocol":1,"daemonVersion":"test","pid":1,"startedAt":1}}"""

    /** A daemon end that welcomes, acks presence, and keeps every frame it got. */
    private class FakeDaemon(val welcome: String) : WebSocketListener() {
        val frames = CopyOnWriteArrayList<JsonObject>()
        @Volatile var socket: WebSocket? = null

        override fun onOpen(webSocket: WebSocket, response: okhttp3.Response) {
            socket = webSocket
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val frame = Json.parseToJsonElement(text).jsonObject
            frames += frame
            val id = frame["id"]?.jsonPrimitive?.content
            when (frame.getValue("topic").jsonPrimitive.content) {
                "bus.hello" -> webSocket.send(welcome)
                "app.presence" -> webSocket.send("""{"topic":"bus.ack","id":"$id"}""")
            }
        }

        fun framesOf(topic: String) = frames.filter { it.getValue("topic").jsonPrimitive.content == topic }
    }

    private val notify = ToolSpec("notify", "Puts up a notification", objectSchema(mapOf("title" to property("string", "The news")), listOf("title")))
    private val skills = listOf(PhoneSkill("answering", "Answering on a phone", "Be short."))

    private class FakeTools(override val specs: List<ToolSpec>, val run: suspend (String, JsonObject) -> ToolOutcome) : PhoneTools {
        override suspend fun run(tool: String, args: JsonObject) = run.invoke(tool, args)
    }

    private fun within(ms: Long = 5_000, block: suspend () -> Unit) = runBlocking { withTimeout(ms) { block() } }

    private suspend fun until(what: String, check: () -> Boolean) {
        repeat(400) {
            if (check()) return
            delay(10)
        }
        throw AssertionError("never happened: $what")
    }

    private fun app(daemon: FakeDaemon, tools: PhoneTools): BusClient {
        server.enqueue(MockResponse().withWebSocketUpgrade(daemon))
        val bus = BusClient(backoff = Backoff(baseMs = 20, maxMs = 80, jitter = 0.0)).also { buses += it }
        PhoneApp(bus, scope, tools) { skills }.start()
        bus.connect(pairing)
        return bus
    }

    @Test
    fun itRegistersAsTheOpenPhoneAppWithItsToolsAndSkills() = within {
        val daemon = FakeDaemon(welcome)
        app(daemon, FakeTools(listOf(notify)) { _, _ -> ToolOutcome("") })
        until("presence") { daemon.framesOf("app.presence").isNotEmpty() }
        val payload = daemon.framesOf("app.presence").single().getValue("payload").jsonObject
        assertEquals("phone", payload.getValue("app").jsonPrimitive.content)
        assertEquals("app", payload.getValue("kind").jsonPrimitive.content)
        assertTrue(payload.getValue("open").jsonPrimitive.boolean)
        // It says what it is: the agent reads this when it first hears of the phone.
        assertTrue(payload.getValue("description").jsonPrimitive.content.isNotBlank())
        val tool = payload.getValue("tools").jsonArray.single().jsonObject
        assertEquals("notify", tool.getValue("name").jsonPrimitive.content)
        assertEquals("object", tool.getValue("inputSchema").jsonObject.getValue("type").jsonPrimitive.content)
        val skill = payload.getValue("skills").jsonArray.single().jsonObject
        assertEquals("answering", skill.getValue("name").jsonPrimitive.content)
        assertEquals("Be short.", skill.getValue("text").jsonPrimitive.content)
    }

    @Test
    fun aToolCallRunsTheToolAndTheResultGoesBackWithTheCallsId() = within {
        val daemon = FakeDaemon(welcome)
        val ran = CopyOnWriteArrayList<Pair<String, JsonObject>>()
        app(
            daemon,
            FakeTools(listOf(notify)) { tool, args ->
                ran += tool to args
                ToolOutcome("shown", structured = JsonObject(mapOf("shown" to JsonPrimitive(true))))
            },
        )
        until("presence") { daemon.framesOf("app.presence").isNotEmpty() }
        daemon.socket!!.send("""{"topic":"app.tool_call","id":"t1","payload":{"app":"phone","tool":"notify","args":{"title":"Done"}}}""")
        until("result") { daemon.framesOf("app.tool_result").isNotEmpty() }
        val result = daemon.framesOf("app.tool_result").single()
        assertEquals("t1", result.getValue("id").jsonPrimitive.content)
        val payload = result.getValue("payload").jsonObject
        assertEquals("shown", payload.getValue("text").jsonPrimitive.content)
        assertNull(payload["error"])
        assertEquals(true, payload.getValue("structured").jsonObject.getValue("shown").jsonPrimitive.boolean)
        assertEquals("notify", ran.single().first)
        assertEquals("Done", ran.single().second.getValue("title").jsonPrimitive.content)
    }

    @Test
    fun aToolThatThrowsIsAnErrorResultNotALostCall() = within {
        val daemon = FakeDaemon(welcome)
        app(daemon, FakeTools(listOf(notify)) { _, _ -> error("no room") })
        until("presence") { daemon.framesOf("app.presence").isNotEmpty() }
        daemon.socket!!.send("""{"topic":"app.tool_call","id":"t2","payload":{"app":"phone","tool":"notify"}}""")
        until("result") { daemon.framesOf("app.tool_result").isNotEmpty() }
        val payload = daemon.framesOf("app.tool_result").single().getValue("payload").jsonObject
        assertTrue(payload.getValue("error").jsonPrimitive.boolean)
        assertTrue(payload.getValue("text").jsonPrimitive.content.contains("no room"))
    }

    @Test
    fun aCallForAnotherAppIsRefused() = within {
        val daemon = FakeDaemon(welcome)
        val ran = CopyOnWriteArrayList<String>()
        app(daemon, FakeTools(listOf(notify)) { tool, _ -> ran += tool; ToolOutcome("") })
        until("presence") { daemon.framesOf("app.presence").isNotEmpty() }
        daemon.socket!!.send("""{"topic":"app.tool_call","id":"t3","payload":{"app":"terminal","tool":"notify","args":{}}}""")
        until("result") { daemon.framesOf("app.tool_result").isNotEmpty() }
        assertTrue(ran.isEmpty())
        assertTrue(daemon.framesOf("app.tool_result").single().getValue("payload").jsonObject.getValue("error").jsonPrimitive.boolean)
    }

    @Test
    fun aSlowToolDoesNotHoldUpTheNextCall() = within {
        val daemon = FakeDaemon(welcome)
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        app(
            daemon,
            FakeTools(listOf(notify)) { _, args ->
                if (args["title"]?.jsonPrimitive?.content == "slow") gate.await()
                ToolOutcome(args.getValue("title").jsonPrimitive.content)
            },
        )
        until("presence") { daemon.framesOf("app.presence").isNotEmpty() }
        daemon.socket!!.send("""{"topic":"app.tool_call","id":"t4","payload":{"app":"phone","tool":"notify","args":{"title":"slow"}}}""")
        daemon.socket!!.send("""{"topic":"app.tool_call","id":"t5","payload":{"app":"phone","tool":"notify","args":{"title":"quick"}}}""")
        until("the quick one") { daemon.framesOf("app.tool_result").any { it.getValue("id").jsonPrimitive.content == "t5" } }
        assertEquals(1, daemon.framesOf("app.tool_result").size)
        gate.complete(Unit)
        until("the slow one") { daemon.framesOf("app.tool_result").size == 2 }
    }

    @Test
    fun itRegistersAgainOnEveryNewConnection() = within {
        val first = FakeDaemon(welcome)
        val second = FakeDaemon(welcome)
        val bus = app(first, FakeTools(listOf(notify)) { _, _ -> ToolOutcome("") })
        server.enqueue(MockResponse().withWebSocketUpgrade(second))
        bus.state.first { it is BusState.Connected }
        until("first presence") { first.framesOf("app.presence").isNotEmpty() }
        first.socket!!.close(1001, "restart")
        until("second presence") { second.framesOf("app.presence").isNotEmpty() }
        assertEquals(1, first.framesOf("app.presence").size)
    }

    @Test
    fun aToolCallFrameIsParsedAndIsNoReplyToARequest() {
        val call = Incoming.parse("""{"topic":"app.tool_call","id":"t9","payload":{"app":"phone","tool":"pick_photo","args":{"prompt":"the plant"}}}""")
        call as Incoming.ToolCall
        assertEquals("t9", call.id)
        assertEquals("pick_photo", call.tool)
        assertEquals("the plant", call.args.getValue("prompt").jsonPrimitive.content)
        // The daemon's ids are its own: a call must not complete a request of the phone's.
        assertNull(call.replyTo)
        val bare = Incoming.parse("""{"topic":"app.tool_call","id":"t10","payload":{"app":"phone","tool":"notify"}}""") as Incoming.ToolCall
        assertEquals(JsonObject(emptyMap()), bare.args)
    }
}
