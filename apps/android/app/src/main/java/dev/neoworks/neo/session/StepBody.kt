// An opened step as a contained block: a header and body for the call (the command, or the tool's
// input as key: value lines or indented JSON) and one for the result, in a frame, so it is plain
// where the call and where the answer start and end. Each body has a most height and scrolls inside;
// the expand button opens both whole over the screen (Overlays.kt).
package dev.neoworks.neo.session

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Bold
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.bold.X
import com.adamglin.phosphoricons.regular.ArrowsOut
import dev.neoworks.neo.protocol.Component
import dev.neoworks.neo.protocol.ViewItem
import dev.neoworks.neo.ui.render.Lang
import dev.neoworks.neo.ui.INNER_RADIUS
import dev.neoworks.neo.ui.OnCard
import dev.neoworks.neo.ui.PageHeader
import dev.neoworks.neo.ui.RoundButton
import dev.neoworks.neo.ui.SectionTitle
import dev.neoworks.neo.ui.sheetColor
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import dev.neoworks.neo.ui.cardFill
import dev.neoworks.neo.ui.render.LocalFlatCode
import dev.neoworks.neo.ui.render.LocalOverlays
import dev.neoworks.neo.ui.render.LocalRenderEnv
import dev.neoworks.neo.ui.render.RenderComponent
import dev.neoworks.neo.ui.render.RenderEnv
import dev.neoworks.neo.ui.render.highlight
import dev.neoworks.neo.ui.render.syntaxColors
import dev.neoworks.ui.ButtonSize
import dev.neoworks.ui.IconButton
import dev.neoworks.ui.NeoTheme
import dev.neoworks.ui.Text
import dev.neoworks.ui.tokens.NeoTypography

/** How tall an opened step's result gets before it scrolls: 60% of the screen, at most this. */
private const val MOST_DP = 400

/** The most height of a step's result body; its call gets half of it. */
@Composable
private fun mostHeight(): Dp = minOf(MOST_DP.dp, (LocalConfiguration.current.screenHeightDp * 0.6f).dp)

@Composable
private fun codeStyle() = NeoTypography.Caption.copy(
    fontFamily = NeoTheme.fontFamilies.mono,
    fontSize = 12.5.sp,
    lineHeight = 18.sp,
    color = NeoTheme.colors.text,
)

/** The step's content: its call over its result, each under a header. Diffs alone keep their own frame. */
@Composable
internal fun StepBody(item: ViewItem, env: RenderEnv, modifier: Modifier = Modifier) {
    val colors = NeoTheme.colors
    val result = remember(item.component) { prettifyResult(item.component) }
    val call = remember(item.command, item.input) { callOf(item) }
    val answered = remember(result) { hasContent(result) }
    var full by remember { mutableStateOf(false) }
    val overlays = LocalOverlays.current
    val title = stepTitle(item)
    val failed = item.state == "failed"
    val openFull = {
        if (overlays != null) overlays.open { StepFull(title, call, result, failed, env, overlays::close) } else full = true
    }
    CompositionLocalProvider(LocalRenderEnv provides env, LocalFlatCode provides true) {
        if (call == null && onlyDiffs(result)) {
            // A diff is its own block, with its own way to open it whole.
            Box(modifier.fillMaxWidth()) { RenderComponent(result) }
        } else if (call != null || answered) {
            val shape = RoundedCornerShape(INNER_RADIUS)
            val most = mostHeight()
            Column(modifier.fillMaxWidth().clip(shape).background(cardFill()).padding(vertical = 4.dp)) {
                if (call != null) {
                    PartHeader("Call", colors.faint) { Expand(openFull) }
                    Box(Modifier.heightIn(max = most / 2).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 10.dp)) {
                        CallBody(call)
                    }
                }
                if (answered) {
                    PartHeader("Result", if (failed) colors.danger else colors.faint) { if (call == null) Expand(openFull) }
                    Box(Modifier.heightIn(max = most).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 10.dp)) {
                        RenderComponent(result)
                    }
                }
            }
        }
    }
    if (full) StepFull(title, call, result, failed, env) { full = false }
}

@Composable
private fun Expand(onClick: () -> Unit) {
    IconButton(PhosphorIcons.Regular.ArrowsOut, "Show it all", onClick, size = ButtonSize.Small, iconSize = 14.dp)
}

/** The label of a part over its body, on a sunken band: where the part starts. */
@Composable
private fun PartHeader(label: String, tint: Color, trailing: @Composable () -> Unit = {}) {
    val colors = NeoTheme.colors
    Row(
        // Just the label: the part's body under it says where it ends.
        Modifier.fillMaxWidth().heightIn(min = 32.dp).padding(start = 14.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f), style = NeoTypography.Caption.copy(fontWeight = FontWeight.SemiBold), color = tint)
        trailing()
    }
}

/** What was asked: the command highlighted, or the input a line per key, or indented JSON. */
@Composable
private fun CallBody(call: CallView, modifier: Modifier = Modifier) {
    val colors = NeoTheme.colors
    val syntax = syntaxColors()
    val text = remember(call, syntax, colors.faint) {
        when (call) {
            is CallView.Command -> highlight(call.text, Lang.Shell, syntax)
            is CallView.Plain -> if (call.json) highlight(call.text, Lang.Json, syntax) else AnnotatedString(call.text)
            is CallView.Fields -> buildAnnotatedString {
                call.fields.forEachIndexed { i, field ->
                    if (i > 0) append('\n')
                    withStyle(SpanStyle(color = colors.faint, fontWeight = FontWeight.SemiBold)) { append(if (field.block) "${field.key}:\n" else "${field.key}: ") }
                    append(if (field.json) highlight(field.value, Lang.Json, syntax) else AnnotatedString(field.value))
                }
            }
        }
    }
    BasicText(text, modifier.fillMaxWidth(), style = codeStyle(), overflow = TextOverflow.Clip)
}

/** The call and the result whole, full screen, to select from and scroll. */
@Composable
private fun StepFull(title: String, call: CallView?, result: Component, failed: Boolean, env: RenderEnv, onClose: () -> Unit) {
    val colors = NeoTheme.colors
    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        // A page like the others: a round close button, the step's title, its call and result on the sheet.
        Column(Modifier.fillMaxSize().background(colors.canvas).statusBarsPadding()) {
            PageHeader(start = { RoundButton(PhosphorIcons.Bold.X, "Close", onClose) })
            Text(
                title,
                Modifier.padding(start = 20.dp, end = 20.dp, top = 2.dp, bottom = 14.dp),
                style = SectionTitle,
                color = if (failed) colors.danger else colors.text,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            CompositionLocalProvider(LocalRenderEnv provides env, LocalFlatCode provides true) {
                SelectionContainer(
                    Modifier.weight(1f).clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(sheetColor()),
                ) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(top = 12.dp, bottom = 16.dp)) {
                        if (call != null) {
                            PartHeader("Call", colors.faint)
                            Box(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
                                Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(INNER_RADIUS)).background(cardFill()).padding(14.dp)) { CallBody(call) }
                            }
                        }
                        if (hasContent(result)) {
                            PartHeader("Result", if (failed) colors.danger else colors.faint)
                            Box(Modifier.padding(horizontal = 16.dp)) {
                                Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(INNER_RADIUS)).background(cardFill()).padding(14.dp)) {
                                    OnCard { RenderComponent(result) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
