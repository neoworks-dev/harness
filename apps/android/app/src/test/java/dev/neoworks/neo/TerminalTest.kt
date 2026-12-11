package dev.neoworks.neo

import dev.neoworks.neo.protocol.Incoming
import dev.neoworks.neo.protocol.StackComponent
import dev.neoworks.neo.protocol.TerminalInfo
import dev.neoworks.neo.protocol.ViewItem
import dev.neoworks.neo.terminal.Engine
import androidx.compose.ui.graphics.Color
import dev.neoworks.neo.terminal.TermPalette
import dev.neoworks.neo.terminal.agentCommands
import dev.neoworks.neo.terminal.snapshot
import dev.neoworks.neo.terminal.withCtrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalTest {
    /** Feeds [text] and waits for the emulator's thread to draw it. */
    private fun Engine.show(text: String) {
        val before = version.value
        feed(text.toByteArray())
        val until = System.currentTimeMillis() + 2000
        while (version.value == before && System.currentTimeMillis() < until) Thread.sleep(5)
        Thread.sleep(30)
    }

    private val palette = TermPalette(Color.White, Color.Black, List(16) { Color(it, it, it) })

    private fun Engine.row(y: Int): String = snapshot(this, 0, buffer.height, palette)[y].joinToString("") { it.text }.trimEnd()

    @Test
    fun whatTheShellPrintsLandsOnTheScreenWithItsColours() {
        val engine = Engine(40, 5) {}
        engine.show("hello\r\n\u001b[31mred\u001b[0m plain")
        assertEquals("hello", engine.row(0))
        assertEquals("red plain", engine.row(1))
        val red = snapshot(engine, 0, 5, palette)[1].first { it.text.startsWith("red") }
        assertEquals(palette.ansi[1], red.fg)
        val plain = snapshot(engine, 0, 5, palette)[1].first { it.text.contains("plain") }
        assertEquals(palette.foreground, plain.fg)
        engine.close()
    }

    @Test
    fun aCharacterSplitBetweenTwoOutputsIsWholeOnScreen() {
        val engine = Engine(20, 3) {}
        val bytes = "ä!".toByteArray()
        engine.feed(bytes.copyOfRange(0, 1))
        engine.feed(bytes.copyOfRange(1, bytes.size))
        val until = System.currentTimeMillis() + 2000
        while (!engine.row(0).contains("ä") && System.currentTimeMillis() < until) Thread.sleep(5)
        assertEquals("ä!", engine.row(0))
        engine.close()
    }

    @Test
    fun theTerminalAnswersCursorReportsThroughTheShell() {
        val sent = StringBuilder()
        val engine = Engine(20, 3) { synchronized(sent) { sent.append(it) } }
        engine.show("ab\u001b[6n")
        val until = System.currentTimeMillis() + 2000
        while (synchronized(sent) { sent.isEmpty() } && System.currentTimeMillis() < until) Thread.sleep(5)
        assertEquals("\u001b[1;3R", synchronized(sent) { sent.toString() })
        engine.close()
    }

    @Test
    fun ctrlTakesTheNextLetter() {
        assertEquals("\u0003", withCtrl('c'))
        assertEquals("\u0003", withCtrl('C'))
        assertEquals("1", withCtrl('1'))
    }

    @Test
    fun theAgentsCommandsAreItsStepsThatRanOne() {
        fun item(ref: String, command: String?) = ViewItem(ref = ref, kind = "tool", state = "done", command = command, component = StackComponent())
        val commands = agentCommands(listOf(item("a", "ls"), item("b", null), item("c", "bun test")))
        assertEquals(listOf("ls", "bun test"), commands.map { it.command })
    }

    @Test
    fun theShellFramesAreRead() {
        val opened = Incoming.parse("""{"topic":"terminal.info","id":"1","payload":{"terminal":"t_1","cwd":"/w","shell":"/bin/zsh","cols":80,"rows":24,"createdAt":5}}""")
        assertEquals(Incoming.TerminalOpened("1", TerminalInfo("t_1", "/w", "/bin/zsh", 80, 24, 5)), opened)
        assertEquals("1", opened?.replyTo)
        val output = Incoming.parse("""{"topic":"terminal.output","payload":{"terminal":"t_1","data":"aGk="}}""")
        assertEquals(Incoming.TerminalOutput("t_1", "aGk="), output)
        val exited = Incoming.parse("""{"topic":"terminal.exited","payload":{"terminal":"t_1"}}""")
        assertEquals(Incoming.TerminalExited("t_1", null), exited)
        assertTrue(Incoming.parse("""{"topic":"terminal.attached","id":"2","payload":{"terminal":{"terminal":"t_1"},"scrollback":""}}""") is Incoming.TerminalAttached)
    }
}
