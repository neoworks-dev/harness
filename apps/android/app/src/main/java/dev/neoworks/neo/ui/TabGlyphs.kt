// The tab icons that move as their tab opens, after Claude's: the two chat bubbles part and come
// back together, the front folder tips open, a letter drops into the tray; and each fills in.
// Drawn on a 24-unit grid, like the Phosphor icons beside them.
package dev.neoworks.neo.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/** A tab icon of its own drawing, in place of a Phosphor pair. */
enum class TabGlyph { Chats, Projects, Inbox }

/**
 * [glyph] at [fill] (0 an outline, 1 solid) and [progress] through its opening move (0 at rest
 * before, 1 at rest after).
 */
@Composable
fun TabGlyphIcon(glyph: TabGlyph, fill: Float, progress: Float, tint: Color, size: Dp = 26.dp) {
    // Offscreen, so the gaps cut between shapes show what is behind the icon.
    Canvas(Modifier.size(size).graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
        val unit = this.size.minDimension / 24f
        val ink = Ink(tint, fill, line = 1.7.dp.toPx() / unit, gap = 2.6.dp.toPx() / unit)
        scale(unit, pivot = Offset.Zero) {
            when (glyph) {
                TabGlyph.Chats -> chats(ink, progress)
                TabGlyph.Projects -> projects(ink, progress)
                TabGlyph.Inbox -> inbox(ink, progress)
            }
        }
    }
}

private class Ink(val tint: Color, val fill: Float, line: Float, gap: Float) {
    val stroke = Stroke(line, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val gap = Stroke(gap, cap = StrokeCap.Round, join = StrokeJoin.Round)
}

/** Out and back with a little swing past rest: 0 at [p] 0, about 1 early on, near 0 again at 1. */
internal fun swing(p: Float): Float {
    if (p <= 0f || p >= 1f) return 0f
    return (exp(-4f * p) * sin(2.5f * PI.toFloat() * p)) / 0.5f
}

private fun DrawScope.solid(path: Path, ink: Ink) {
    if (ink.fill > 0f) drawPath(path, ink.tint, alpha = ink.fill)
    drawPath(path, ink.tint, style = ink.stroke)
}

/** Clears [path] and a ring around it, so a shape drawn there next stands apart from the one under it. */
private fun DrawScope.cut(path: Path, ink: Ink) {
    drawPath(path, Color.Black, blendMode = BlendMode.DstOut)
    drawPath(path, Color.Black, style = ink.gap, blendMode = BlendMode.DstOut)
}

private fun roundRect(l: Float, t: Float, r: Float, b: Float, radius: Float) =
    Path().apply { addRoundRect(RoundRect(l, t, r, b, CornerRadius(radius))) }

private fun bubble(l: Float, t: Float, r: Float, b: Float, tailLeft: Boolean): Path {
    val tail = Path().apply {
        if (tailLeft) {
            moveTo(l + 1.5f, b - 2f); lineTo(l + 0.8f, b + 3f); lineTo(l + 6f, b - 0.5f)
        } else {
            moveTo(r - 1.5f, b - 2f); lineTo(r - 0.8f, b + 3f); lineTo(r - 6f, b - 0.5f)
        }
        close()
    }
    return Path.combine(PathOperation.Union, roundRect(l, t, r, b, 3.5f), tail)
}

/** Two bubbles that step apart, then settle back against each other. */
private fun DrawScope.chats(ink: Ink, progress: Float) {
    val d = 1.5f * swing(progress)
    val back = bubble(8f, 2.5f, 21.5f, 12.5f, tailLeft = false)
    val front = bubble(2.5f, 9f, 16f, 18.5f, tailLeft = true)
    translate(d, -d) { solid(back, ink) }
    translate(-d, d) {
        cut(front, ink)
        solid(front, ink)
    }
}

private fun folder(l: Float, t: Float, r: Float, b: Float): Path =
    Path.combine(PathOperation.Union, roundRect(l, t + 2.5f, r, b, 2.2f), roundRect(l, t, l + (r - l) * 0.42f, t + 4.5f, 1.8f))

/** Two folders: the back one lifts while the front one tips open from its bottom corner. */
private fun DrawScope.projects(ink: Ink, progress: Float) {
    val s = swing(progress)
    val back = folder(7.5f, 2.5f, 21.5f, 14.5f)
    val front = folder(2.5f, 8f, 16.5f, 21f)
    translate(0.6f * s, -1.4f * s) { solid(back, ink) }
    rotate(-9f * s, pivot = Offset(2.5f, 21f)) {
        cut(front, ink)
        solid(front, ink)
    }
}

/** A tray a letter drops into: it dips as the letter lands, and the letter slips under the lip. */
private fun DrawScope.inbox(ink: Ink, progress: Float) {
    val lipY = 14f
    val landing = 0.55f
    val dip = if (progress > landing) 1.2f * swing((progress - landing) / (1f - landing)) else 0f
    translate(0f, dip) {
        val tray = roundRect(3.5f, 4f, 20.5f, 20f, 3f)
        val lip = Path().apply {
            moveTo(3.5f, lipY); lineTo(8f, lipY); lineTo(9.5f, 16.5f); lineTo(14.5f, 16.5f); lineTo(16f, lipY); lineTo(20.5f, lipY)
        }
        solid(tray, ink)
        // Solid, the lip is a gap in the tray; an outline, a line across it.
        if (ink.fill > 0f) drawPath(lip, Color.Black, alpha = ink.fill, style = ink.stroke, blendMode = BlendMode.DstOut)
        if (ink.fill < 1f) drawPath(lip, ink.tint, alpha = 1f - ink.fill, style = ink.stroke)
        val fall = (progress / 0.7f).coerceIn(0f, 1f)
        if (progress > 0f && progress < 0.7f) {
            val y = -6f + 20.5f * fall * fall
            val letter = roundRect(8.5f, y, 15.5f, y + 5.5f, 1.2f)
            clipRect(left = 0f, top = -8f, right = 24f, bottom = lipY) {
                cut(letter, ink)
                solid(letter, ink)
            }
        }
    }
}
