// Code and diffs, syntax highlighted (Highlight.kt). A command wraps so all of it reads; other
// code scrolls sideways. A diff shows its first lines in the chat and opens full screen: every
// line, with line numbers, wrapped or not.
package dev.neoworks.neo.ui.render

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import dev.neoworks.neo.ui.PageHeader
import dev.neoworks.neo.ui.RoundButton
import dev.neoworks.neo.ui.SectionTitle
import dev.neoworks.neo.ui.sheetColor
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Bold
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.bold.X
import com.adamglin.phosphoricons.regular.ArrowsOut
import com.adamglin.phosphoricons.regular.Copy
import com.adamglin.phosphoricons.regular.FileText
import dev.neoworks.ui.LoadingSpinner
import androidx.compose.runtime.LaunchedEffect
import com.adamglin.phosphoricons.regular.TextAlignLeft
import dev.neoworks.neo.protocol.DiffLine
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import dev.neoworks.neo.sessions.shortPath
import dev.neoworks.ui.ButtonSize
import dev.neoworks.ui.ButtonVariant
import dev.neoworks.ui.IconButton
import dev.neoworks.ui.NeoTheme
import dev.neoworks.ui.Text
import dev.neoworks.ui.tokens.NeoTypography

private const val CODE_LINES = 400
/** Lines of a diff shown in the chat; the viewer has all of them. */
private const val PREVIEW_LINES = 14

@Composable
private fun monoStyle() = NeoTypography.Caption.copy(
    fontFamily = NeoTheme.fontFamilies.mono,
    fontSize = 12.5.sp,
    lineHeight = 18.sp,
    color = NeoTheme.colors.text,
)

/**
 * Set where code and diffs are the content itself, not a quote in a message (what a step ran or
 * wrote): they are drawn flat, full width, without a box around them.
 */
val LocalFlatCode = compositionLocalOf { false }

/** Code on a sunk box with its language and a copy button. A shell command wraps; code scrolls sideways. */
@Composable
fun CodeBox(code: String, language: String?, modifier: Modifier = Modifier) {
    val colors = NeoTheme.colors
    val copy = rememberCopier()
    val syntax = syntaxColors()
    val lang = langOf(language)
    val shown = remember(code) { tailLines(code, CODE_LINES) }
    val text = remember(shown.first, lang, syntax) { highlight(shown.first, lang, syntax) }
    val wrap = lang == Lang.Shell
    if (LocalFlatCode.current) {
        Column(modifier.fillMaxWidth()) {
            if (shown.second > 0) {
                Text("… ${shown.second} earlier lines", style = NeoTypography.Caption, color = colors.faint)
            }
            if (wrap) {
                BasicText(text, style = monoStyle())
            } else {
                BasicText(text, Modifier.horizontalScroll(rememberScrollState()), style = monoStyle(), softWrap = false)
            }
        }
        return
    }
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(dev.neoworks.neo.ui.INNER_RADIUS)).background(dev.neoworks.neo.ui.cardFill())) {
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 2.dp, top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(language.orEmpty(), Modifier.weight(1f), style = NeoTypography.Caption, color = colors.faint)
            IconButton(PhosphorIcons.Regular.Copy, "Copy", { copy(code) }, size = ButtonSize.Small, iconSize = 14.dp)
        }
        if (shown.second > 0) {
            Text("… ${shown.second} earlier lines", Modifier.padding(horizontal = 12.dp), style = NeoTypography.Caption, color = colors.faint)
        }
        val body = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp)
        if (wrap) {
            BasicText(text, body, style = monoStyle())
        } else {
            BasicText(text, Modifier.horizontalScroll(rememberScrollState()).then(body), style = monoStyle(), softWrap = false)
        }
    }
}

/** A diff line drawn: its number, mark and highlighted text. */
internal class Shown(val line: DiffLine, val text: AnnotatedString)

@Composable
internal fun rememberShown(path: String?, lines: List<DiffLine>): List<Shown> {
    val syntax = syntaxColors()
    return remember(path, lines, syntax) {
        val lang = langOf(path)
        lines.map { Shown(it, if (it.kind == "hunk") AnnotatedString(it.text) else highlight(it.text, lang, syntax)) }
    }
}

/** A diff: the file over its first lines, added ones on a green wash, removed on a red one; opens full screen. */
@Composable
fun DiffBox(path: String?, lines: List<DiffLine>, modifier: Modifier = Modifier) {
    val colors = NeoTheme.colors
    var full by rememberSaveable { mutableStateOf(false) }
    val overlays = LocalOverlays.current
    val fetch = LocalRenderEnv.current.wholeDiff
    // Over the screen, held by it: new replies scrolling this row away don't close what is read.
    val openFull = {
        if (overlays != null) overlays.open { DiffViewer(path, lines, fetch, overlays::close) } else full = true
    }
    val shown = rememberShown(path, lines)
    val shape = RoundedCornerShape(dev.neoworks.neo.ui.INNER_RADIUS)
    val flat = LocalFlatCode.current
    // Flat, a tap on the lines opens the viewer, as the header's button does on the framed one.
    val frame = if (flat) Modifier.clickable { openFull() } else Modifier.clip(shape).background(dev.neoworks.neo.ui.cardFill())
    Column(modifier.fillMaxWidth().then(frame)) {
        // Flat, the step's line already names the file: the lines are the content.
        if (!flat) {
            DiffHeader(path, lines, Modifier.clickable { openFull() }) {
                IconButton(PhosphorIcons.Regular.ArrowsOut, "Open full screen", { openFull() }, size = ButtonSize.Small, iconSize = 14.dp)
            }
            Box(Modifier.fillMaxWidth().heightIn(min = 1.dp, max = 1.dp).background(colors.line))
        }
        val digits = digitsOf(lines)
        // As wide as the chat at the least, however short the lines: the rows' colour runs to the
        // edge, wider lines scroll. A long press selects code to copy.
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val least = maxWidth
            SelectionContainer {
                Column(Modifier.horizontalScroll(rememberScrollState()).widthIn(min = least).width(IntrinsicSize.Max).padding(vertical = 4.dp)) {
                    shown.take(PREVIEW_LINES).forEach { DiffRow(it, digits, wrap = false) }
                }
            }
        }
        if (lines.size > PREVIEW_LINES) {
            Text(
                "Show all ${lines.size} lines",
                Modifier.fillMaxWidth().clickable { openFull() }.padding(horizontal = 12.dp, vertical = 10.dp),
                style = NeoTypography.Caption.copy(fontWeight = FontWeight.Medium),
                color = colors.accent,
            )
        }
    }
    if (full) DiffViewer(path, lines, fetch) { full = false }
}

@Composable
private fun DiffHeader(path: String?, lines: List<DiffLine>, modifier: Modifier = Modifier, actions: @Composable () -> Unit) {
    val colors = NeoTheme.colors
    val added = remember(lines) { lines.count { it.kind == "add" } }
    val removed = remember(lines) { lines.count { it.kind == "remove" } }
    Row(
        modifier.fillMaxWidth().padding(start = 12.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                path?.substringAfterLast('/') ?: "Changes",
                style = NeoTypography.BodySmall.copy(fontFamily = NeoTheme.fontFamilies.mono, fontWeight = FontWeight.Medium),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val dir = path?.substringBeforeLast('/', "")
            if (!dir.isNullOrEmpty()) {
                Text(shortPath(dir), style = NeoTypography.Caption, color = colors.faint, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (added > 0) Text("+$added", style = NeoTypography.Caption.copy(fontWeight = FontWeight.Medium), color = colors.success)
        if (removed > 0) Text("−$removed", style = NeoTypography.Caption.copy(fontWeight = FontWeight.Medium), color = colors.danger)
        actions()
    }
}

internal fun digitsOf(lines: List<DiffLine>): Int =
    (lines.maxOfOrNull { maxOf(it.new ?: 0, it.old ?: 0) } ?: 0).toString().length.coerceAtLeast(2)

/**
 * How wide [DiffRow] draws the longest of [lines] unwrapped, gutter and all: rows given this width
 * line up and scroll sideways together.
 */
@Composable
internal fun diffWidth(lines: List<DiffLine>, digits: Int): Dp {
    val measurer = rememberTextMeasurer()
    val style = monoStyle()
    val density = LocalDensity.current
    val char = remember(style) { with(density) { measurer.measure("0000000000", style).size.width.toDp() / 10 } }
    val longest = remember(lines) { lines.maxOfOrNull { it.text.replace("\t", "    ").length } ?: 0 }
    return char * longest + (digits * 8 + 14 + 14 + 12).dp
}

@Composable
internal fun DiffRow(shown: Shown, digits: Int, wrap: Boolean, modifier: Modifier = Modifier) {
    val colors = NeoTheme.colors
    val line = shown.line
    val style = monoStyle()
    if (line.kind == "hunk") {
        BasicText(
            line.text,
            modifier.fillMaxWidth().background(colors.infoSoft.copy(alpha = 0.5f)).padding(horizontal = 12.dp, vertical = 3.dp),
            style = style.copy(color = colors.muted),
            softWrap = wrap,
        )
        return
    }
    val (mark, wash, markColor) = when (line.kind) {
        "add" -> Triple("+", colors.success.copy(alpha = 0.14f), colors.success)
        "remove" -> Triple("−", colors.danger.copy(alpha = 0.14f), colors.danger)
        else -> Triple(" ", Color.Transparent, colors.faint)
    }
    Row(modifier.fillMaxWidth().background(wash)) {
        // Selected code copies as code: the number and the mark stay out of it.
        DisableSelection {
            BasicText(
                (if (line.kind == "remove") line.old else line.new ?: line.old)?.toString().orEmpty(),
                Modifier.width((digits * 8 + 14).dp).padding(start = 6.dp, end = 4.dp),
                style = style.copy(color = colors.faint, textAlign = TextAlign.End),
                softWrap = false,
            )
            BasicText(mark, Modifier.width(14.dp), style = style.copy(color = markColor))
        }
        BasicText(shown.text, if (wrap) Modifier.weight(1f).padding(end = 12.dp) else Modifier.padding(end = 12.dp), style = style, softWrap = wrap)
    }
}

/**
 * A diff full screen: every line, numbered, scrolling both ways or wrapped. Where the screen can
 * fetch it (RenderEnv.wholeDiff) it opens on the whole file with the changes marked, and a button
 * switches to the hunks alone (when there are [hunks] to switch to).
 */
@Composable
fun DiffViewer(
    path: String?,
    hunks: List<DiffLine>,
    /** The whole file around the change, from the item that showed it; null where it can't be had. */
    fetch: (suspend (String) -> List<DiffLine>?)?,
    onClose: () -> Unit,
) {
    val colors = NeoTheme.colors
    var wrap by rememberSaveable { mutableStateOf(false) }
    var whole by rememberSaveable { mutableStateOf(fetch != null && path != null) }
    var failed by remember { mutableStateOf(false) }
    // The file's lines, fetched when first asked for and kept while the viewer is open.
    var file by remember { mutableStateOf<List<DiffLine>?>(null) }
    LaunchedEffect(whole) {
        if (whole && file == null && fetch != null && path != null) {
            val got = fetch(path)
            if (got == null || got.isEmpty()) {
                failed = true
                whole = false
            } else {
                file = got
            }
        }
    }
    // The daemon sends the change with every line of the file around it, in one hunk: drawn as it
    // is, without the hunk's header.
    val merged = remember(file) { file?.filter { it.kind != "hunk" } }
    val loading = whole && merged == null
    val lines = if (whole) merged ?: hunks else hunks
    val shown = rememberShown(path, lines)
    val digits = digitsOf(lines)
    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        // A page like the others: round buttons on the canvas, the file's name and counts under
        // them, the lines on the sheet.
        Column(Modifier.fillMaxSize().background(colors.canvas).statusBarsPadding()) {
            PageHeader(
                start = { RoundButton(PhosphorIcons.Bold.X, "Close", onClose) },
                end = {
                    if (loading) LoadingSpinner(Modifier.padding(end = 4.dp), size = 18.dp, color = colors.muted)
                    if (fetch != null && path != null && hunks.isNotEmpty()) {
                        RoundButton(
                            PhosphorIcons.Regular.FileText,
                            if (whole) "Show only the changes" else "Show the whole file",
                            {
                                failed = false
                                whole = !whole
                            },
                            on = whole,
                        )
                    }
                    RoundButton(PhosphorIcons.Regular.TextAlignLeft, if (wrap) "Don't wrap lines" else "Wrap lines", { wrap = !wrap }, on = wrap)
                },
            )
            // The counts are the change's whichever way it is shown (the whole file holds all of it).
            ViewerTitle(path, merged ?: hunks)
            if (failed) {
                Text(
                    "The whole file isn't available for this diff.",
                    Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 8.dp),
                    style = NeoTypography.Caption,
                    color = colors.muted,
                )
            }
            val list = Modifier.fillMaxSize().navigationBarsPadding().padding(vertical = 8.dp)
            Box(Modifier.fillMaxSize().clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(sheetColor())) {
                // A long press selects code to copy; the line numbers and marks stay out of it.
                SelectionContainer(list) {
                    if (wrap) {
                        LazyColumn(Modifier.fillMaxSize()) { itemsIndexed(shown) { _, it -> DiffRow(it, digits, wrap = true) } }
                    } else {
                        // One sideways scroll for all lines: the widest line sets the width.
                        val widest = remember(lines) { lines.maxOfOrNull { it.text.length } ?: 0 }
                        Box(Modifier.fillMaxSize().horizontalScroll(rememberScrollState())) {
                            LazyColumn(Modifier.widthIn(min = ((widest + digits + 4) * 7.6f + 40).dp).width(((widest + digits + 4) * 7.6f + 40).dp)) {
                                itemsIndexed(shown) { _, it -> DiffRow(it, digits, wrap = false) }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A viewer's title over its sheet: the file's name in bold, its folder and the change's counts under it. */
@Composable
internal fun ViewerTitle(path: String?, lines: List<DiffLine>) {
    val colors = NeoTheme.colors
    val added = remember(lines) { lines.count { it.kind == "add" } }
    val removed = remember(lines) { lines.count { it.kind == "remove" } }
    Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 2.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            path?.substringAfterLast('/') ?: "Changes",
            style = SectionTitle,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val dir = path?.substringBeforeLast('/', "")
            if (!dir.isNullOrEmpty()) {
                Text(
                    shortPath(dir),
                    Modifier.weight(1f, fill = false),
                    style = NeoTypography.Caption.copy(fontFamily = NeoTheme.fontFamilies.mono),
                    color = colors.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (added > 0) Text("+$added", style = NeoTypography.Caption.copy(fontWeight = FontWeight.SemiBold), color = colors.success)
            if (removed > 0) Text("−$removed", style = NeoTypography.Caption.copy(fontWeight = FontWeight.SemiBold), color = colors.danger)
        }
    }
}
