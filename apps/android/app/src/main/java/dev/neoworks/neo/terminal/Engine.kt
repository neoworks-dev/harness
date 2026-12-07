// A terminal emulator for a shell on the desktop: JediTerm's (its Apache 2.0 option) parsing what
// the shell prints into a screen and its scrollback, on a thread of its own. Bytes from the daemon
// go in with feed; what the terminal answers (cursor reports) and keys encoded for it go out
// through [send]. The screen reads the buffer under its lock, when [version] moves.
package dev.neoworks.neo.terminal

import com.jediterm.core.util.TermSize
import com.jediterm.terminal.ArrayTerminalDataStream
import com.jediterm.terminal.CursorShape
import com.jediterm.terminal.RequestOrigin
import com.jediterm.terminal.TerminalDataStream
import com.jediterm.terminal.TerminalDisplay
import com.jediterm.terminal.TerminalOutputStream
import com.jediterm.terminal.emulator.JediEmulator
import com.jediterm.terminal.emulator.mouse.MouseFormat
import com.jediterm.terminal.emulator.mouse.MouseMode
import com.jediterm.terminal.model.JediTerminal
import com.jediterm.terminal.model.StyleState
import com.jediterm.terminal.model.TerminalSelection
import com.jediterm.terminal.model.TerminalTextBuffer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.util.concurrent.LinkedBlockingQueue
import kotlin.concurrent.thread

/** Lines of scrollback kept on the phone (the daemon keeps its own tail). */
private const val HISTORY_LINES = 3000

class Engine(cols: Int, rows: Int, private val send: (String) -> Unit) {
    private val styleState = StyleState()
    val buffer = TerminalTextBuffer(cols, rows, styleState, HISTORY_LINES)

    @Volatile var cursorX = 0
        private set
    @Volatile var cursorY = 0
        private set
    @Volatile var cursorVisible = true
        private set
    private val _title = MutableStateFlow("")
    val title: StateFlow<String> = _title.asStateFlow()

    private val _version = MutableStateFlow(0L)
    /** Moves whenever the screen changed: what draws it reads the buffer again. */
    val version: StateFlow<Long> = _version.asStateFlow()

    private val display = object : TerminalDisplay {
        override fun setCursor(x: Int, y: Int) {
            cursorX = x
            cursorY = y
            changed()
        }
        override fun setCursorShape(cursorShape: CursorShape?) = Unit
        override fun beep() = Unit
        override fun scrollArea(scrollRegionTop: Int, scrollRegionSize: Int, dy: Int) = changed()
        override fun setCursorVisible(isCursorVisible: Boolean) {
            cursorVisible = isCursorVisible
            changed()
        }
        override fun useAlternateScreenBuffer(useAlternateScreenBuffer: Boolean) = changed()
        override fun getWindowTitle(): String = _title.value
        override fun setWindowTitle(windowTitle: String) {
            _title.value = windowTitle
        }
        override fun getSelection(): TerminalSelection? = null
        override fun terminalMouseModeSet(mouseMode: MouseMode) = Unit
        override fun setMouseFormat(mouseFormat: MouseFormat) = Unit
        override fun ambiguousCharsAreDoubleWidth(): Boolean = false
    }

    val terminal = JediTerminal(display, buffer, styleState)

    /** What the shell printed, decoded, waiting for the emulator; an empty array ends it. */
    private val chunks = LinkedBlockingQueue<CharArray>()

    private val stream = object : ArrayTerminalDataStream(CharArray(4096), 0, 0) {
        private fun fill() {
            val chunk = chunks.take()
            if (chunk.isEmpty()) throw TerminalDataStream.EOF()
            if (myBuf.size < chunk.size) myBuf = CharArray(chunk.size)
            chunk.copyInto(myBuf)
            myOffset = 0
            myLength = chunk.size
        }

        override fun getChar(): Char {
            if (myLength == 0) fill()
            return super.getChar()
        }

        override fun readNonControlCharacters(maxChars: Int): String {
            if (myLength == 0) fill()
            return super.readNonControlCharacters(maxChars)
        }
    }

    private val emulator = JediEmulator(stream, terminal)

    // Bytes split mid-character between two outputs are kept for the next.
    private val decoder = Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPLACE)
        .onUnmappableCharacter(CodingErrorAction.REPLACE)
    private var pending = ByteArray(0)

    init {
        terminal.setTerminalOutput(object : TerminalOutputStream {
            override fun sendBytes(response: ByteArray, userInput: Boolean) = send(String(response, Charsets.UTF_8))
            override fun sendString(string: String, userInput: Boolean) = send(string)
        })
        buffer.addModelListener { changed() }
        thread(name = "terminal-emulator", isDaemon = true) {
            try {
                while (emulator.hasNext()) emulator.next()
            } catch (_: Exception) {
                // Closed, or the stream ended.
            }
        }
    }

    private fun changed() {
        _version.value = _version.value + 1
    }

    /** What the shell printed. */
    @Synchronized
    fun feed(bytes: ByteArray) {
        val input = ByteBuffer.wrap(pending + bytes)
        val out = CharBuffer.allocate(input.remaining() + 1)
        decoder.decode(input, out, false)
        pending = ByteArray(input.remaining()).also { input.get(it) }
        out.flip()
        if (out.hasRemaining()) chunks.put(CharArray(out.remaining()).also { out.get(it) })
    }

    /** The screen's new size in cells. */
    fun resize(cols: Int, rows: Int) {
        if (cols == buffer.width && rows == buffer.height) return
        terminal.resize(TermSize(cols, rows), RequestOrigin.User)
        changed()
    }

    /** The bytes a key sends as the terminal is set now (arrows differ in application mode). */
    fun keyCode(key: Int, modifiers: Int = 0): String? = terminal.getCodeForKey(key, modifiers)?.let { String(it, Charsets.UTF_8) }

    /** Ends the emulator's thread. */
    fun close() {
        chunks.put(CharArray(0))
    }
}
