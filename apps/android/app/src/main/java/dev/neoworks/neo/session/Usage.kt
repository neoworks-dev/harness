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

/** The ring, the percentage and the cost, for the chat's top bar; nothing when nothing was used. */
@Composable
fun UsageChip(usage: SessionUsage?, modifier: Modifier = Modifier) {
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
                Text(formatCost(cost), style = NeoTypography.Caption, color = colors.muted)
            }
        }
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            containerColor = colors.surface,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, colors.line),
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
