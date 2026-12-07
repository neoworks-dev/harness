// One shell on the desktop followed from the phone: attached over the bus of the computer it runs
// on, its scrollback and output fed to an emulator, what is typed sent back. It attaches again
// after the connection comes back; the shell itself runs on whether the phone follows or not.
package dev.neoworks.neo.terminal

import android.util.Base64
import dev.neoworks.neo.bus.BusClient
import dev.neoworks.neo.bus.BusState
import dev.neoworks.neo.protocol.Incoming
import dev.neoworks.neo.protocol.Outgoing
import dev.neoworks.neo.protocol.TerminalInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class Shell(private val bus: BusClient, val info: TerminalInfo, scope: CoroutineScope) {
    val id: String get() = info.terminal
    val engine = Engine(info.cols, info.rows) { typed -> input(typed) }

    private val _exited = MutableStateFlow<Int?>(null)
    /** Its shell's exit code once it ended (-1 for a signal). */
    val exited: StateFlow<Int?> = _exited.asStateFlow()

    private val jobs = ArrayList<Job>()

    init {
        jobs += scope.launch {
            bus.incoming.collect { frame ->
                when (frame) {
                    is Incoming.TerminalOutput -> if (frame.terminal == id) engine.feed(decode(frame.data))
                    is Incoming.TerminalExited -> if (frame.terminal == id) _exited.value = frame.code ?: -1
                    else -> Unit
                }
            }
        }
        // Each connection follows it anew: what it printed meanwhile comes as the scrollback.
        jobs += scope.launch {
            var first = true
            bus.state.collectLatest { state ->
                if (state !is BusState.Connected) return@collectLatest
                val reply = runCatching { bus.request { Outgoing.terminalAttach(it, id) } }.getOrNull()
                val attached = reply as? Incoming.TerminalAttached
                if (attached == null) {
                    // Gone while the phone was away.
                    if (reply is Incoming.Error) _exited.value = _exited.value ?: -1
                    return@collectLatest
                }
                // A reconnect starts the screen over from the scrollback, not on top of it.
                if (!first) engine.feed("\u001bc".toByteArray())
                first = false
                engine.feed(decode(attached.scrollback))
            }
        }
    }

    /** What was typed: text, control characters, escape sequences. */
    fun input(text: String) {
        if (text.isEmpty() || _exited.value != null) return
        bus.send(Outgoing.terminalInput(bus.nextId(), id, text))
    }

    /** The screen's new size in cells: the emulator's and the shell's. */
    fun resize(cols: Int, rows: Int) {
        if (cols < 2 || rows < 2) return
        if (cols == engine.buffer.width && rows == engine.buffer.height) return
        engine.resize(cols, rows)
        bus.send(Outgoing.terminalResize(bus.nextId(), id, cols, rows))
    }

    /** Stops following it; it keeps running on the desktop. */
    fun detach() {
        jobs.forEach { it.cancel() }
        bus.send(Outgoing.terminalDetach(bus.nextId(), id))
        engine.close()
    }

    /** Ends it on the desktop. */
    fun close() {
        bus.send(Outgoing.terminalClose(bus.nextId(), id))
        detach()
    }

    private fun decode(base64: String): ByteArray = runCatching { Base64.decode(base64, Base64.DEFAULT) }.getOrDefault(ByteArray(0))
}
