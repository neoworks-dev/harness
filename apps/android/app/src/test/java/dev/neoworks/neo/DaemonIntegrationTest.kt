package dev.neoworks.neo

import dev.neoworks.neo.bus.BusClient
import dev.neoworks.neo.bus.BusState
import dev.neoworks.neo.pairing.Pairing
import dev.neoworks.neo.protocol.Incoming
import dev.neoworks.neo.protocol.Outgoing
import dev.neoworks.neo.session.SessionViewModel
import dev.neoworks.neo.sessions.SessionStore
import dev.neoworks.neo.sessions.SessionSync
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/**
 * Against a real daemon, when NEO_DAEMON_INFO names its daemon.json (skipped otherwise):
 *
 *   T=$(mktemp -d); NEO_SOCKET=$T/bus.sock NEO_DATA_DIR=$T/data NEO_AGENT=echo NEO_SERVICES=none \
 *     NEO_TITLES=off NEO_GUESTS=none bun run daemon     # from the repo root
 *   NEO_DAEMON_INFO=$T/daemon.json ./gradlew :app:testDebugUnitTest --tests '*DaemonIntegrationTest'
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DaemonIntegrationTest {
    private val info = System.getenv("NEO_DAEMON_INFO")?.let(::File)

    @Before
    fun setUp() {
        assumeTrue("NEO_DAEMON_INFO not set", info?.exists() == true)
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun pairing(): Pairing {
        val json = Json.parseToJsonElement(info!!.readText()).jsonObject
        val url = json.getValue("url").jsonPrimitive.content.replaceFirst("http://", "ws://")
        return Pairing.of(url, json.getValue("token").jsonPrimitive.content)!!
    }

    @Test
    fun sessionsListViewAndReconnectAgainstARealDaemon() {
        runBlocking { withTimeout(30_000) {
            val bus = BusClient()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val store = SessionStore()
            SessionSync(bus, store, scope)
            try {
                bus.connect(pairing())
                bus.state.first { it is BusState.Connected }
                store.loaded.first { it }

                val created = bus.request {
                    buildJsonObject {
                        put("topic", "session.create")
                        put("id", it)
                        put("payload", buildJsonObject { put("cwd", "/tmp"); put("title", "integration") })
                    }
                }
                val id = (created as Incoming.Other).payload!!.jsonObject.getValue("id").jsonPrimitive.content

                // (A session nobody has written in yet isn't announced; session.changed follows the first event.)
                val model = SessionViewModel(bus, id, store)
                model.state.first { it.view != null && !it.stale }

                bus.request { Outgoing.sessionInput(it, id, "hello there") }
                model.state.first { s -> s.view?.items?.any { "hello there" in it.toString() } == true }
                store.sessions.first { list -> list.any { it.id == id } }
                model.state.first { it.info?.id == id }

                // The connection is dropped and reopened: subscriptions are gone server-side; the
                // model resubscribes and ends up with a fresh snapshot holding everything.
                val first = (bus.state.value as BusState.Connected).connection
                bus.reconnectNow(force = true)
                bus.state.first { it is BusState.Connected && it.connection > first }
                val again = model.state.first { !it.stale && it.view != null && it.connection is BusState.Connected }
                assertEquals(id, again.id)
                assertTrue(again.view!!.items.any { "hello there" in it.toString() })

                // And it is live again: a new input patches the view.
                bus.request { Outgoing.sessionInput(it, id, "second one") }
                model.state.first { s -> s.view?.items?.any { "second one" in it.toString() } == true }
            } finally {
                bus.disconnect()
            }
        } }
    }
}
