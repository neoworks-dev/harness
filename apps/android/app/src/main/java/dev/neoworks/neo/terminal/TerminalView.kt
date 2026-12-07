// The terminal drawn: the emulator's visible lines (or, scrolled up, its scrollback) in cells of a
// monospace font, its colours on Catppuccin Mocha's, the cursor; typing goes to the shell through
// a hidden field (the soft keyboard) and hardware keys, a row of the keys a phone lacks over it.
package dev.neoworks.neo.terminal

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jediterm.core.input.KeyEvent
import com.jediterm.terminal.TerminalColor
import com.jediterm.terminal.TextStyle as TermStyle
import com.jediterm.terminal.emulator.ColorPaletteImpl
import dev.neoworks.ui.NeoTheme
import dev.neoworks.ui.Text
import dev.neoworks.ui.tokens.NeoTypography

/** Catppuccin Mocha: the screen, its text, and the 16 ANSI colours. */
val TERM_BACKGROUND = Color(0xFF1E1E2E)
val TERM_FOREGROUND = Color(0xFFCDD6F4)
private val ANSI = listOf(
    0xFF45475A, 0xFFF38BA8, 0xFFA6E3A1, 0xFFF9E2AF, 0xFF89B4FA, 0xFFF5C2E7, 0xFF94E2D5, 0xFFBAC2DE,
    0xFF585B70, 0xFFF38BA8, 0xFFA6E3A1, 0xFFF9E2AF, 0xFF89B4FA, 0xFFF5C2E7, 0xFF94E2D5, 0xFFA6ADC8,
).map { Color(it) }

/** A terminal colour as drawn: the 16 from the theme, the 256 and true colours as they are. */
fun termColor(color: TerminalColor?, foreground: Boolean): Color {
    if (color == null) return if (foreground) TERM_FOREGROUND else TERM_BACKGROUND
    if (color.isIndexed) {
        val index = color.colorIndex
        if (index in 0..15) return ANSI[index]
        val c = ColorPaletteImpl.XTERM_PALETTE.getForeground(color)
        return Color(c.red, c.green, c.blue)
    }
    val c = color.toColor()
    return Color(c.red, c.green, c.blue)
}

/** A stretch of a line in one style. */
data class Run(val x: Int, val text: String, val fg: Color, val bg: Color?, val bold: Boolean, val underline: Boolean)

/** The [rows] lines from [top] (negative: scrollback) as runs, read under the buffer's lock. */
fun snapshot(engine: Engine, top: Int, rows: Int): List<List<Run>> {
    val buffer = engine.buffer
    buffer.lock()
    try {
        return (0 until rows).map { row ->
            val line = buffer.getLine(top + row)
            var x = 0
            line.entries.map { entry ->
                val style = entry.style
                val text = entry.text.toString()
                var fg = termColor(style.foreground, true)
                var bg: Color? = style.background?.let { termColor(it, false) }
                if (style.hasOption(TermStyle.Option.INVERSE)) {
                    val swapped = bg ?: TERM_BACKGROUND
                    bg = fg
                    fg = swapped
                }
                if (style.hasOption(TermStyle.Option.DIM)) fg = fg.copy(alpha = 0.6f)
                Run(x, text, fg, bg, style.hasOption(TermStyle.Option.BOLD), style.hasOption(TermStyle.Option.UNDERLINED))
                    .also { x += entry.length }
            }
        }
    } finally {
        buffer.unlock()
    }
}

/** What a key the phone lacks sends; Ctrl takes the next letter. */
private enum class Extra(val label: String) { Esc("esc"), Tab("tab"), Ctrl("ctrl"), Up("↑"), Down("↓"), Left("←"), Right("→"), Pipe("|"), Tilde("~"), Slash("/"), Dash("-") }

/** A letter with Ctrl held, as the terminal gets it (Ctrl-C is 0x03); anything else as it is. */
fun withCtrl(c: Char): String = if (c.lowercaseChar() in 'a'..'z') (c.lowercaseChar().code - 'a'.code + 1).toChar().toString() else c.toString()

@Composable
fun TerminalView(shell: Shell, modifier: Modifier = Modifier) {
    val engine = shell.engine
    val version by engine.version.collectAsStateWithLifecycle()
    val exited by shell.exited.collectAsStateWithLifecycle()
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val font = NeoTheme.fontFamilies.mono
    val textStyle = remember(font) { TextStyle(fontFamily = font, fontSize = 13.sp, color = TERM_FOREGROUND) }
    val cell = remember(textStyle) { measurer.measure("M", textStyle).size }
    // Lines scrolled up into the scrollback; 0 follows the bottom.
    var back by remember { mutableIntStateOf(0) }
    var ctrl by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current

    fun type(text: String) {
        back = 0
        if (ctrl && text.length == 1) {
            ctrl = false
            shell.input(withCtrl(text[0]))
        } else {
            ctrl = false
            shell.input(text)
        }
    }
    fun key(code: Int) {
        back = 0
        engine.keyCode(code)?.let { shell.input(it) }
    }

    Column(modifier.background(TERM_BACKGROUND)) {
        BoxWithConstraints(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 4.dp)
                .pointerInput(Unit) {
                    detectTapGestures {
                        focus.requestFocus()
                        keyboard?.show()
                    }
                }
                .pointerInput(Unit) {
                    var carry = 0f
                    detectVerticalDragGestures { _, dy ->
                        carry += dy
                        val lines = (carry / cell.height).toInt()
                        if (lines != 0) {
                            carry -= lines * cell.height
                            back = (back + lines).coerceIn(0, engine.buffer.historyLinesCount)
                        }
                    }
                },
        ) {
            val cols = with(density) { (maxWidth.toPx() / cell.width).toInt() }.coerceAtLeast(2)
            val rows = with(density) { (maxHeight.toPx() / cell.height).toInt() }.coerceAtLeast(2)
            LaunchedEffect(cols, rows) { shell.resize(cols, rows) }
            val lines = remember(version, back, rows) { snapshot(engine, -back, rows) }
            Canvas(Modifier.fillMaxSize()) {
                val w = cell.width.toFloat()
                val h = cell.height.toFloat()
                lines.forEachIndexed { row, runs ->
                    for (run in runs) {
                        val at = Offset(run.x * w, row * h)
                        run.bg?.let { drawRect(it, at, Size(run.text.length * w, h)) }
                        if (run.text.isBlank()) continue
                        val style = SpanStyle(
                            color = run.fg,
                            fontWeight = if (run.bold) FontWeight.Bold else null,
                            textDecoration = if (run.underline) TextDecoration.Underline else null,
                        )
                        drawText(measurer, AnnotatedString(run.text, style), at, style = textStyle, softWrap = false)
                    }
                }
                if (back == 0 && engine.cursorVisible && exited == null) {
                    drawRect(TERM_FOREGROUND.copy(alpha = 0.55f), Offset(engine.cursorX * w, (engine.cursorY - 1).coerceAtLeast(0) * h), Size(w, h))
                }
            }
            // The soft keyboard's input, out of sight: what is typed is sent and the field emptied.
            var field by remember { mutableStateOf(TextFieldValue(SENTINEL, TextRange(SENTINEL.length))) }
            BasicTextField(
                value = field,
                onValueChange = { next ->
                    val typed = next.text
                    when {
                        typed.length > SENTINEL.length && typed.startsWith(SENTINEL) -> {
                            val added = typed.substring(SENTINEL.length)
                            type(added.replace("\n", "\r"))
                        }
                        typed.length < SENTINEL.length -> repeat(SENTINEL.length - typed.length) { type("\u007f") }
                    }
                    field = TextFieldValue(SENTINEL, TextRange(SENTINEL.length))
                },
                modifier = Modifier
                    .size(1.dp)
                    .focusRequester(focus)
                    .onPreviewKeyEvent { e ->
                        if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (e.key) {
                            Key.Enter, Key.NumPadEnter -> type("\r")
                            Key.Tab -> type("\t")
                            Key.Escape -> type("\u001b")
                            Key.DirectionUp -> key(KeyEvent.VK_UP)
                            Key.DirectionDown -> key(KeyEvent.VK_DOWN)
                            Key.DirectionLeft -> key(KeyEvent.VK_LEFT)
                            Key.DirectionRight -> key(KeyEvent.VK_RIGHT)
                            Key.MoveHome -> key(KeyEvent.VK_HOME)
                            Key.MoveEnd -> key(KeyEvent.VK_END)
                            Key.PageUp -> key(KeyEvent.VK_PAGE_UP)
                            Key.PageDown -> key(KeyEvent.VK_PAGE_DOWN)
                            else -> {
                                // Ctrl with a letter on a hardware keyboard; other keys type as text.
                                val c = e.nativeKeyEvent.getUnicodeChar(0)
                                if (!e.isCtrlPressed || c == 0) return@onPreviewKeyEvent false
                                shell.input(withCtrl(c.toChar()))
                            }
                        }
                        true
                    },
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Ascii,
                    imeAction = ImeAction.None,
                ),
            )
            if (exited != null) {
                Text(
                    "Ended${exited?.takeIf { it >= 0 }?.let { " ($it)" } ?: ""}",
                    Modifier.align(Alignment.BottomEnd).padding(8.dp),
                    style = NeoTypography.Caption,
                    color = TERM_FOREGROUND.copy(alpha = 0.6f),
                )
            }
        }
        ExtraKeys(ctrl) { extra ->
            when (extra) {
                Extra.Esc -> type("\u001b")
                Extra.Tab -> type("\t")
                Extra.Ctrl -> ctrl = !ctrl
                Extra.Up -> key(KeyEvent.VK_UP)
                Extra.Down -> key(KeyEvent.VK_DOWN)
                Extra.Left -> key(KeyEvent.VK_LEFT)
                Extra.Right -> key(KeyEvent.VK_RIGHT)
                Extra.Pipe -> type("|")
                Extra.Tilde -> type("~")
                Extra.Slash -> type("/")
                Extra.Dash -> type("-")
            }
        }
    }
}

/** What the hidden field holds, so a backspace has something to delete. */
private const val SENTINEL = "  "

@Composable
private fun ExtraKeys(ctrl: Boolean, onKey: (Extra) -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(Color(0xFF181825)).horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Extra.entries.forEach { extra ->
            val on = extra == Extra.Ctrl && ctrl
            Box(
                Modifier
                    .heightIn(min = 36.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (on) Color(0xFF89B4FA) else Color(0xFF313244))
                    .clickable { onKey(extra) }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(extra.label, style = NeoTypography.Caption, color = if (on) TERM_BACKGROUND else TERM_FOREGROUND)
            }
        }
    }
}
