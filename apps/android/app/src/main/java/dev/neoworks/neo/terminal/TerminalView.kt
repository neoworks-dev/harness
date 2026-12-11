// The terminal drawn: the emulator's visible lines (or, scrolled up, its scrollback) in cells of a
// monospace font, its colours the app's theme (termPalette), the cursor; typing goes to the shell through
// a hidden field (the soft keyboard) and hardware keys, a row of the keys a phone lacks over it.
package dev.neoworks.neo.terminal

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.graphics.luminance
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

/** A terminal's colours: its screen, its text, and the 16 ANSI colours. */
data class TermPalette(val background: Color, val foreground: Color, val ansi: List<Color>)

/** The 16 of Catppuccin Latte, readable on a light screen; the chat's code is highlighted in it too. */
private val LATTE = listOf(
    0xFF5C5F77, 0xFFD20F39, 0xFF40A02B, 0xFFDF8E1D, 0xFF1E66F5, 0xFFEA76CB, 0xFF179299, 0xFFACB0BE,
    0xFF6C6F85, 0xFFD20F39, 0xFF40A02B, 0xFFDF8E1D, 0xFF1E66F5, 0xFFEA76CB, 0xFF179299, 0xFFBCC0CC,
).map { Color(it) }

/** The 16 of Catppuccin Mocha, for a dark screen. */
private val MOCHA = listOf(
    0xFF45475A, 0xFFF38BA8, 0xFFA6E3A1, 0xFFF9E2AF, 0xFF89B4FA, 0xFFF5C2E7, 0xFF94E2D5, 0xFFBAC2DE,
    0xFF585B70, 0xFFF38BA8, 0xFFA6E3A1, 0xFFF9E2AF, 0xFF89B4FA, 0xFFF5C2E7, 0xFF94E2D5, 0xFFA6ADC8,
).map { Color(it) }

/** The app's theme as a terminal: its surface and ink, and Latte or Mocha as it is light or dark. */
@Composable
fun termPalette(): TermPalette {
    val colors = NeoTheme.colors
    val dark = colors.canvas.luminance() < 0.5f
    return remember(colors) { TermPalette(colors.surface, colors.text, if (dark) MOCHA else LATTE) }
}

/** A terminal colour as drawn: the 16 from the palette, the 256 and true colours as they are. */
fun termColor(color: TerminalColor?, foreground: Boolean, palette: TermPalette): Color {
    if (color == null) return if (foreground) palette.foreground else palette.background
    if (color.isIndexed) {
        val index = color.colorIndex
        if (index in 0..15) return palette.ansi[index]
        val c = ColorPaletteImpl.XTERM_PALETTE.getForeground(color)
        return Color(c.red, c.green, c.blue)
    }
    val c = color.toColor()
    return Color(c.red, c.green, c.blue)
}

/** A stretch of a line in one style. */
data class Run(val x: Int, val text: String, val fg: Color, val bg: Color?, val bold: Boolean, val underline: Boolean)

/** The [rows] lines from [top] (negative: scrollback) as runs, read under the buffer's lock. */
fun snapshot(engine: Engine, top: Int, rows: Int, palette: TermPalette): List<List<Run>> {
    val buffer = engine.buffer
    buffer.lock()
    try {
        return (0 until rows).map { row ->
            val line = buffer.getLine(top + row)
            var x = 0
            line.entries.map { entry ->
                val style = entry.style
                val text = entry.text.toString()
                var fg = termColor(style.foreground, true, palette)
                var bg: Color? = style.background?.let { termColor(it, false, palette) }
                if (style.hasOption(TermStyle.Option.INVERSE)) {
                    val swapped = bg ?: palette.background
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
    val colors = NeoTheme.colors
    val palette = termPalette()
    val textStyle = remember(font, palette) { TextStyle(fontFamily = font, fontSize = 12.sp, color = palette.foreground) }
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

    Column(modifier.background(palette.background)) {
        BoxWithConstraints(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp)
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
            val lines = remember(version, back, rows, palette) { snapshot(engine, -back, rows, palette) }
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
                    drawRect(colors.accent.copy(alpha = 0.6f), Offset(engine.cursorX * w, (engine.cursorY - 1).coerceAtLeast(0) * h), Size(w, h))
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
                // A password field: the keyboard sends each key as it is pressed. A text field lets it
                // compose a word, and the field emptied under it sends the word again with every letter.
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.None,
                ),
            )
            if (exited != null) {
                Text(
                    "Ended${exited?.takeIf { it >= 0 }?.let { " ($it)" } ?: ""}",
                    Modifier.align(Alignment.BottomEnd).padding(8.dp),
                    style = NeoTypography.Caption,
                    color = colors.faint,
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
    val colors = NeoTheme.colors
    Box(Modifier.fillMaxWidth().height(1.dp).background(colors.line))
    Row(
        Modifier.fillMaxWidth().background(colors.canvas).horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Extra.entries.forEach { extra ->
            val on = extra == Extra.Ctrl && ctrl
            Box(
                Modifier
                    .heightIn(min = 36.dp)
                    .widthIn(min = 40.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (on) colors.fill else colors.surface)
                    .border(1.dp, if (on) colors.fill else colors.line, RoundedCornerShape(10.dp))
                    .clickable { onKey(extra) }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(extra.label, style = NeoTypography.Caption.copy(fontFamily = NeoTheme.fontFamilies.mono), color = if (on) colors.onFill else colors.text)
            }
        }
    }
}
