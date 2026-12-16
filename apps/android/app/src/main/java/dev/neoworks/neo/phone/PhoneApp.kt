// The phone as an app on the bus, the way the terminal is one: on every connection it sends
// app.presence with an about line, its skills and its tools, and then answers the daemon's
// app.tool_call frames. The daemon can't reach a phone with an MCP server, so everything an
// agent gets from the phone travels over this one connection.
//
// What the agent learns from it: `<app connected="phone" about=… skills=…/>` when it first hears
// of the phone, and that a chat typed here (session.input's app is "phone") is the phone's.
package dev.neoworks.neo.phone

import dev.neoworks.neo.bus.BusClient
import dev.neoworks.neo.bus.BusState
import dev.neoworks.neo.protocol.CLIENT_NAME
import dev.neoworks.neo.protocol.Incoming
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * What the agent is told the phone is for, in the `about` of its line. It says where the user is
 * and what a good reply looks like here, so a chat from the phone is a conversation first.
 */
const val PHONE_ABOUT =
    "Neo on the user's phone: where they talk to you on a small screen, often away from their " +
        "computer. Most chats are general conversation, not code: keep replies short, and " +
        "tell them when you are done with something long."

/** A skill the phone brings: [description] says when to load it, [text] is what it says. */
data class PhoneSkill(val name: String, val description: String, val text: String)

/** One tool the phone runs for the agent: [inputSchema] is JSON Schema, checked by the daemon first. */
data class ToolSpec(val name: String, val description: String, val inputSchema: JsonObject)

/**
 * What a tool answered. [text] is what the agent reads; [structured] is the same as an object
 * (the daemon passes it on). An [error] is a tool that couldn't do it, not a user who said no.
 */
data class ToolOutcome(val text: String, val error: Boolean = false, val structured: JsonObject? = null)

/** The tools the phone offers, and what runs them. */
interface PhoneTools {
    val specs: List<ToolSpec>

    /** Runs the tool named [tool]; may wait for the user. Unknown tools are an error outcome. */
    suspend fun run(tool: String, args: JsonObject): ToolOutcome
}

/** The app.presence frame: the phone is open, with [skills] and [tools]. */
fun presenceFrame(id: String, skills: List<PhoneSkill>, tools: List<ToolSpec>): JsonObject = buildJsonObject {
    put("topic", "app.presence")
    put("id", id)
    put(
        "payload",
        buildJsonObject {
            put("app", CLIENT_NAME)
            put("kind", "app")
            put("title", "Neo")
            put("open", true)
            put("description", PHONE_ABOUT)
            put(
                "tools",
                JsonArray(
                    tools.map {
                        buildJsonObject {
                            put("name", it.name)
                            put("description", it.description)
                            put("inputSchema", it.inputSchema)
                        }
                    },
                ),
            )
            put(
                "skills",
                JsonArray(
                    skills.map {
                        buildJsonObject {
                            put("name", it.name)
                            put("description", it.description)
                            put("text", it.text)
                        }
                    },
                ),
            )
        },
    )
}

/** The app.tool_result frame answering the call with [id]. */
fun toolResultFrame(id: String, outcome: ToolOutcome): JsonObject = buildJsonObject {
    put("topic", "app.tool_result")
    put("id", id)
    put(
        "payload",
        buildJsonObject {
            if (outcome.error) put("error", true)
            put("text", outcome.text)
            if (outcome.structured != null) put("structured", outcome.structured)
        },
    )
}

/** An object schema with [properties] (name to JSON Schema), those in [required] needed. */
fun objectSchema(properties: Map<String, JsonObject>, required: List<String> = emptyList()): JsonObject = buildJsonObject {
    put("type", "object")
    put("properties", JsonObject(properties))
    if (required.isNotEmpty()) put("required", JsonArray(required.map { JsonPrimitive(it) }))
}

/** A property of a given JSON Schema type, with what it is for. */
fun property(type: String, description: String): JsonObject = buildJsonObject {
    put("type", type)
    put("description", description)
}

/** The registration and the tool calls of one computer's connection. */
class PhoneApp(
    private val bus: BusClient,
    private val scope: CoroutineScope,
    private val tools: PhoneTools,
    private val skills: () -> List<PhoneSkill>,
) {
    /** Registers on every connection (the daemon forgets an app with its connection) and answers calls. */
    fun start() {
        scope.launch {
            bus.state.filterIsInstance<BusState.Connected>().collectLatest { register() }
        }
        scope.launch {
            bus.incoming.filterIsInstance<Incoming.ToolCall>().collect { call ->
                // A tool may wait for the user for minutes; the others go on meanwhile.
                scope.launch { answer(call) }
            }
        }
    }

    private suspend fun register() {
        val brought = skills()
        // A refusal or a dropped link is tried again with the next connection.
        runCatching { bus.request { id -> presenceFrame(id, brought, tools.specs) } }
    }

    private suspend fun answer(call: Incoming.ToolCall) {
        val outcome = if (call.app != CLIENT_NAME) {
            ToolOutcome("This isn't ${call.app}'s tool.", error = true)
        } else {
            try {
                tools.run(call.tool, call.args)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                ToolOutcome("${call.tool} failed: ${e.message ?: e.javaClass.simpleName}", error = true)
            }
        }
        // Gone with the connection when it dropped meanwhile: the daemon failed the call itself.
        bus.send(toolResultFrame(call.id, outcome))
    }
}
