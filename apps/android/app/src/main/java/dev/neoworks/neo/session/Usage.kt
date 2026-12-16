// What the chat has used: how full the working agent's context is, as a ring and a percentage,
// and what the session cost so far. A tap shows the tokens behind it.
package dev.neoworks.neo.session

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.neoworks.neo.protocol.SessionUsage
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import dev.neoworks.neo.protocol.ContextBreakdown
import dev.neoworks.ui.NeoTheme
import dev.neoworks.ui.Text
import dev.neoworks.ui.tokens.NeoTypography
import java.util.Locale
import kotlin.math.roundToInt

/** How full the context is, 0..1; null when the agent didn't say. */
fun contextFraction(usage: SessionUsage): Float? {
    val used = usage.contextUsed ?: return null
    val size = usage.contextSize?.takeIf { it > 0 } ?: return null
    return (used.toFloat() / size).coerceIn(0f, 1f)
}

/** Dollars: cents under $10 ($0.18, $4.20), whole dollars above ($12). */
fun formatCost(cost: Double): String =
    if (cost < 10) String.format(Locale.US, "$%.2f", cost) else "$" + cost.roundToInt()

/** Tokens, short: 950, 12.3k, 1.2M. */
fun formatTokens(n: Long): String = when {
    n < 1_000 -> n.toString()
    n < 1_000_000 -> String.format(Locale.US, "%.1fk", n / 1_000.0).replace(".0k", "k")
    else -> String.format(Locale.US, "%.1fM", n / 1_000_000.0).replace(".0M", "M")
}

/** What a part of the context is called (session.context's kinds). */
fun contextPartName(kind: String): String = when (kind) {
    "system" -> "System, tools, instructions"
    "summary" -> "Summary of earlier"
    "user" -> "Your messages"
    "agent" -> "Replies"
    "thinking" -> "Thinking"
    "read" -> "Files read"
    "edit" -> "Edits"
    "execute" -> "Commands"
    "search" -> "Searches"
    "fetch" -> "Web"
    else -> "Other tools"
}

/** Where the context last started over, as the breakdown says under its title. */
fun contextSince(since: String): String = when (since) {
    "compaction" -> "Since the last compaction"
    "clear" -> "Since /clear"
    else -> "Since the chat started"
}

/**
 * The ring, the percentage and the cost, for the chat's top bar; nothing when nothing was used. A
 * tap shows the tokens, and with [loadContext] what fills the context.
 */
@Composable
fun UsageChip(usage: SessionUsage?, modifier: Modifier = Modifier, loadContext: (suspend () -> ContextBreakdown?)? = null) {
    if (usage == null) return
    val colors = NeoTheme.colors
    val fraction = contextFraction(usage)
    val cost = usage.cost
    if (fraction == null && cost == null) return
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        Row(
            Modifier.clip(RoundedCornerShape(6.dp)).clickable { open = true }.padding(horizontal = 2.dp, vertical = 1.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (fraction != null) {
                // The ring warns as the context fills: amber past 70%, red past 90%.
                val tone = when {
                    fraction >= 0.9f -> colors.danger
                    fraction >= 0.7f -> colors.warning
                    else -> colors.muted
                }
                val track = colors.line
                Canvas(Modifier.size(11.dp)) {
                    val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
                    drawArc(track, 0f, 360f, false, style = stroke)
                    drawArc(tone, -90f, 360f * fraction, false, style = stroke)
                }
                Text("${(fraction * 100).roundToInt()}%", style = NeoTypography.Caption, color = tone)
            }
            if (cost != null) {
                if (fraction != null) Text("·", style = NeoTypography.Caption, color = colors.faint)
                Text(formatCost(cost), style = NeoTypography.Caption, color = colors.muted, maxLines = 1)
            }
        }
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            containerColor = colors.surface,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, colors.line),
            shadowElevation = 0.dp,
            tonalElevation = 0.dp,
        ) {
            Column(Modifier.widthIn(min = 200.dp).padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val used = usage.contextUsed
                val size = usage.contextSize
                if (used != null && size != null && size > 0) {
                    UsageLine("Context", "${formatTokens(used)} of ${formatTokens(size)}")
                }
                usage.inputTokens?.let { UsageLine("Input", formatTokens(it)) }
                usage.outputTokens?.let { UsageLine("Output", formatTokens(it)) }
                cost?.let { UsageLine("Cost", formatCost(it)) }
                if (loadContext != null) {
                    var breakdown by remember { mutableStateOf<ContextBreakdown?>(null) }
                    LaunchedEffect(Unit) { breakdown = loadContext() }
                    breakdown?.takeIf { it.parts.isNotEmpty() }?.let { ContextParts(it) }
                }
            }
        }
    }
}

@Composable
private fun UsageLine(label: String, value: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(label, Modifier.weight(1f), style = NeoTypography.Caption, color = NeoTheme.colors.muted)
        Text(value, style = NeoTypography.Caption.copy(fontWeight = FontWeight.Medium))
    }
}

/** The colours of the context's parts, in the order the parts come (biggest first). */
@Composable
private fun partColors(): List<Color> {
    val c = NeoTheme.colors
    return listOf(c.accent, c.success, c.warning, c.danger, c.muted, c.accent.copy(alpha = 0.5f), c.success.copy(alpha = 0.5f), c.warning.copy(alpha = 0.5f), c.faint)
}

/** What fills the context: a bar of its parts, each part's line, then the biggest entries. */
@Composable
private fun ContextParts(breakdown: ContextBreakdown) {
    val colors = NeoTheme.colors
    val palette = partColors()
    val total = breakdown.parts.sumOf { it.tokens }.coerceAtLeast(1)
    Column(Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.fillMaxWidth().heightIn(min = 1.dp, max = 1.dp).background(colors.line))
        Text("What fills it", style = NeoTypography.Caption.copy(fontWeight = FontWeight.SemiBold))
        Text(contextSince(breakdown.since), style = NeoTypography.Caption, color = colors.faint)
        Row(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp))) {
            breakdown.parts.forEachIndexed { i, part ->
                val share = part.tokens.toFloat() / total
                if (share > 0f) Box(Modifier.weight(share).fillMaxHeight().background(palette[i % palette.size]))
            }
        }
        breakdown.parts.forEachIndexed { i, part ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(palette[i % palette.size]))
                Text(contextPartName(part.kind), Modifier.weight(1f), style = NeoTypography.Caption, color = colors.muted)
                Text(formatTokens(part.tokens), style = NeoTypography.Caption.copy(fontWeight = FontWeight.Medium))
            }
        }
        if (breakdown.largest.isNotEmpty()) {
            Text("Biggest", Modifier.padding(top = 4.dp), style = NeoTypography.Caption.copy(fontWeight = FontWeight.SemiBold))
            breakdown.largest.take(5).forEach { item ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        item.label.ifBlank { contextPartName(item.kind) },
                        Modifier.weight(1f).widthIn(max = 220.dp),
                        style = NeoTypography.Caption,
                        color = colors.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(formatTokens(item.tokens), style = NeoTypography.Caption)
                }
            }
        }
    }
}
