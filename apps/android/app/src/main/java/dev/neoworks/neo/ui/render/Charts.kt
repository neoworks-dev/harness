// neoui's charts and shapes drawn natively: bars (side by side, stacked or horizontal), lines and
// areas over labels, a pie or donut, a sparkline, and Shapes in a box of 0 to 1 on both sides.
// Phone first: a chart is the column's width and short; a legend follows when there are several series.
package dev.neoworks.neo.ui.render

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.neoworks.neo.protocol.UiNode
import dev.neoworks.neo.ui.toneColor
import dev.neoworks.ui.NeoTheme
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

private class Series(val name: String, val values: List<Double>)

private fun UiNode.series(): List<Series> = nodes("series").map { Series(it.str("name").orEmpty(), it.numbers("values")) }

/** One color per series or slice, in order, from the theme's own. */
@Composable
private fun palette(): List<Color> {
    val c = NeoTheme.colors
    return listOf(c.accent, c.lake, c.larch, c.warning, c.pine, c.rock, c.success, c.danger)
}

private fun List<Color>.at(i: Int) = this[i % size]

/** A number short enough for an axis: 1.2k, 3.4M, else up to two places. */
internal fun shortNumber(v: Double): String {
    val a = abs(v)
    return when {
        a >= 1e9 -> trimmed(v / 1e9) + "B"
        a >= 1e6 -> trimmed(v / 1e6) + "M"
        a >= 1e4 -> trimmed(v / 1e3) + "k"
        else -> trimmed(v)
    }
}

private fun trimmed(v: Double): String =
    if (v == floor(v)) v.toLong().toString() else "%.2f".format(v).trimEnd('0').trimEnd('.')

/** A round number at or above [v]: 1, 2, 2.5 or 5 times a power of ten. */
internal fun niceCeil(v: Double): Double {
    if (v <= 0) return 0.0
    val p = 10.0.pow(floor(log10(v)))
    val f = v / p
    return p * when {
        f <= 1 -> 1.0
        f <= 2 -> 2.0
        f <= 2.5 -> 2.5
        f <= 5 -> 5.0
        else -> 10.0
    }
}

/** The value range a chart's axis spans: from zero (or below) to a round top. */
private fun range(values: List<Double>): Pair<Double, Double> {
    val hi = niceCeil(max(values.maxOrNull() ?: 0.0, 0.0)).takeIf { it > 0 } ?: 1.0
    val lo = -niceCeil(-min(values.minOrNull() ?: 0.0, 0.0))
    return lo to hi
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Legend(names: List<String>, colors: List<Color>) {
    if (names.size < 2) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        names.forEachIndexed { i, name -> Swatch(name, colors.at(i)) }
    }
}

@Composable
private fun Swatch(name: String, color: Color, trailing: String? = null) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(10.dp).background(color, RoundedCornerShape(3.dp)))
        Text(name, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        trailing?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

/**
 * The frame every vertical chart shares: gridlines with their values on the left, the labels below
 * (every few, when they would crowd), and [plot] drawing into the area between.
 */
@Composable
private fun ChartFrame(
    labels: List<String>,
    lo: Double,
    hi: Double,
    centered: Boolean,
    modifier: Modifier,
    plot: DrawScope.(left: Float, top: Float, width: Float, height: Float, y: (Double) -> Float) -> Unit,
) {
    val measurer = rememberTextMeasurer()
    val axisStyle = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val grid = MaterialTheme.colorScheme.outlineVariant
    Canvas(modifier.fillMaxWidth().height(180.dp)) {
        val ticks = listOf(lo, (lo + hi) / 2, hi).let { if (lo < 0) (it + 0.0).distinct().sorted() else it }
        val tickTexts = ticks.map { measurer.measure(shortNumber(it), axisStyle) }
        val left = (tickTexts.maxOf { it.size.width } + 6.dp.toPx())
        val labelHeight = measurer.measure("0", axisStyle).size.height.toFloat()
        val top = labelHeight / 2
        val height = size.height - top - labelHeight - 4.dp.toPx()
        val width = size.width - left
        val y: (Double) -> Float = { v -> top + height * (1 - ((v - lo) / (hi - lo)).toFloat()) }
        ticks.forEachIndexed { i, t ->
            val ty = y(t)
            drawLine(grid, Offset(left, ty), Offset(size.width, ty), strokeWidth = if (t == 0.0) 1.5.dp.toPx() else 1.dp.toPx())
            drawText(tickTexts[i], topLeft = Offset(left - 6.dp.toPx() - tickTexts[i].size.width, ty - tickTexts[i].size.height / 2))
        }
        if (labels.isNotEmpty()) {
            val slot = width / if (centered) labels.size else max(labels.size - 1, 1)
            val widest = labels.maxOf { measurer.measure(it, axisStyle).size.width }.toFloat()
            val every = max(1, ceil((widest + 8.dp.toPx()) / slot).toInt())
            labels.forEachIndexed { i, label ->
                if (i % every != 0) return@forEachIndexed
                val text = measurer.measure(label, axisStyle, maxLines = 1)
                val cx = left + if (centered) slot * (i + 0.5f) else slot * i
                val x = (cx - text.size.width / 2).coerceIn(left, size.width - text.size.width)
                drawText(text, topLeft = Offset(x, top + height + 4.dp.toPx()))
            }
        }
        plot(left, top, width, height, y)
    }
}

// ---- Bars -----------------------------------------------------------------------------------

@Composable
internal fun BarChartView(node: UiNode, modifier: Modifier) {
    val labels = remember(node) { node.strings("labels") }
    val series = remember(node) { node.series() }
    val stacked = node.bool("stacked") == true
    val colors = palette()
    if (labels.isEmpty() || series.isEmpty()) return
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (node.bool("horizontal") == true) {
            HorizontalBars(labels, series, stacked, colors)
        } else {
            val totals = if (stacked) {
                labels.indices.flatMap { i ->
                    listOf(series.sumOf { s -> s.values.getOrElse(i) { 0.0 }.coerceAtLeast(0.0) }, series.sumOf { s -> s.values.getOrElse(i) { 0.0 }.coerceAtMost(0.0) })
                }
            } else {
                series.flatMap { it.values }
            }
            val (lo, hi) = remember(node) { range(totals) }
            ChartFrame(labels, lo, hi, centered = true, Modifier) { left, _, width, _, y ->
                val slot = width / labels.size
                val group = slot * 0.7f
                val bar = if (stacked) group else group / series.size
                val radius = CornerRadius(2.dp.toPx())
                labels.indices.forEach { i ->
                    var up = 0.0
                    var down = 0.0
                    series.forEachIndexed { s, ser ->
                        val v = ser.values.getOrElse(i) { 0.0 }
                        val x = left + slot * i + (slot - group) / 2 + if (stacked) 0f else bar * s
                        val (from, to) = if (!stacked) 0.0 to v else if (v >= 0) (up to up + v).also { up += v } else (down to down + v).also { down += v }
                        val y1 = y(max(from, to))
                        val y2 = y(min(from, to))
                        drawRoundRect(colors.at(s), Offset(x + 1f, y1), Size(bar - 2f, max(y2 - y1, 1f)), radius)
                    }
                }
            }
        }
        Legend(series.map { it.name }, colors)
    }
}

@Composable
private fun HorizontalBars(labels: List<String>, series: List<Series>, stacked: Boolean, colors: List<Color>) {
    val hi = if (stacked) {
        labels.indices.maxOf { i -> series.sumOf { it.values.getOrElse(i) { 0.0 }.coerceAtLeast(0.0) } }
    } else {
        series.maxOf { it.values.maxOrNull() ?: 0.0 }
    }.takeIf { it > 0 } ?: 1.0
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        labels.forEachIndexed { i, label ->
            val values = series.map { it.values.getOrElse(i) { 0.0 }.coerceAtLeast(0.0) }
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        if (stacked) shortNumber(values.sum()) else values.joinToString(" · ") { shortNumber(it) },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (stacked) {
                    Canvas(Modifier.fillMaxWidth().height(10.dp)) {
                        drawRoundRect(track, cornerRadius = CornerRadius(3.dp.toPx()))
                        var x = 0f
                        values.forEachIndexed { s, v ->
                            val w = size.width * (v / hi).toFloat()
                            drawRect(colors.at(s), Offset(x, 0f), Size(w, size.height))
                            x += w
                        }
                    }
                } else {
                    values.forEachIndexed { s, v ->
                        Canvas(Modifier.fillMaxWidth().height(8.dp)) {
                            drawRoundRect(track, cornerRadius = CornerRadius(3.dp.toPx()))
                            drawRoundRect(colors.at(s), size = Size(size.width * (v / hi).toFloat(), size.height), cornerRadius = CornerRadius(3.dp.toPx()))
                        }
                    }
                }
            }
        }
    }
}

// ---- Lines and areas ------------------------------------------------------------------------

@Composable
internal fun LineChartView(node: UiNode, area: Boolean, modifier: Modifier) {
    val labels = remember(node) { node.strings("labels") }
    val series = remember(node) { node.series() }
    val colors = palette()
    if (series.isEmpty()) return
    val (lo, hi) = remember(node) { range(series.flatMap { it.values }) }
    val count = max(labels.size, series.maxOf { it.values.size })
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ChartFrame(labels, lo, hi, centered = false, Modifier) { left, _, width, _, y ->
            val step = width / max(count - 1, 1)
            series.forEachIndexed { s, ser ->
                if (ser.values.isEmpty()) return@forEachIndexed
                val color = colors.at(s)
                val points = ser.values.mapIndexed { i, v -> Offset(left + step * i, y(v)) }
                val line = Path().apply {
                    moveTo(points[0].x, points[0].y)
                    points.drop(1).forEach { lineTo(it.x, it.y) }
                }
                if (area) {
                    val fill = Path().apply {
                        addPath(line)
                        lineTo(points.last().x, y(max(lo, 0.0)))
                        lineTo(points[0].x, y(max(lo, 0.0)))
                        close()
                    }
                    drawPath(fill, color.copy(alpha = 0.22f))
                }
                drawPath(line, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                if (points.size == 1) drawCircle(color, 3.dp.toPx(), points[0])
            }
        }
        Legend(series.map { it.name }, colors)
    }
}

@Composable
internal fun SparklineView(node: UiNode, modifier: Modifier) {
    val values = remember(node) { node.numbers("values") }
    val color = NeoTheme.colors.accent
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        node.str("label")?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Canvas(Modifier.width(96.dp).height(24.dp)) {
            if (values.size < 2) return@Canvas
            val lo = values.min()
            val span = (values.max() - lo).takeIf { it > 0 } ?: 1.0
            val pad = 2.dp.toPx()
            val step = size.width / (values.size - 1)
            val path = Path()
            values.forEachIndexed { i, v ->
                val p = Offset(step * i, pad + (size.height - 2 * pad) * (1 - ((v - lo) / span).toFloat()))
                if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
            }
            drawPath(path, color, style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        values.lastOrNull()?.let { Text(shortNumber(it), style = MaterialTheme.typography.labelMedium) }
    }
}

// ---- Pie ------------------------------------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PieChartView(node: UiNode, modifier: Modifier) {
    val slices = remember(node) { node.nodes("slices").map { it.str("label").orEmpty() to (it.num("value") ?: 0.0).coerceAtLeast(0.0) } }
    val total = slices.sumOf { it.second }
    if (total <= 0) return
    val colors = palette()
    val donut = node.bool("donut") == true
    val gap = MaterialTheme.colorScheme.surfaceContainerHigh
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Canvas(Modifier.size(120.dp)) {
            val ring = size.minDimension * 0.18f
            var start = -90f
            slices.forEachIndexed { i, (_, v) ->
                val sweep = (v / total * 360).toFloat()
                if (donut) {
                    drawArc(colors.at(i), start, sweep, false, Offset(ring / 2, ring / 2), Size(size.width - ring, size.height - ring), style = Stroke(ring))
                } else {
                    drawArc(colors.at(i), start, sweep, true)
                    if (slices.size > 1) drawArc(gap, start, sweep, true, style = Stroke(1.5.dp.toPx()))
                }
                start += sweep
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            slices.forEachIndexed { i, (label, v) ->
                Swatch(label, colors.at(i), "${(v / total * 100).roundToInt()}%")
            }
        }
    }
}

// ---- Shapes ---------------------------------------------------------------------------------

/** Shapes side by side share one box of 0 to 1 on both sides, as wide as the column; the first one's aspect sets its height. */
@Composable
internal fun ShapesView(shapes: List<UiNode>, modifier: Modifier = Modifier) {
    val aspect = (shapes.firstNotNullOfOrNull { it.num("aspect") } ?: 2.0).toFloat().coerceIn(0.2f, 10f)
    val tones = shapes.map { toneColor(it.str("tone")) ?: NeoTheme.colors.text }
    Canvas(modifier.fillMaxWidth().aspectRatio(aspect)) {
        shapes.forEachIndexed { i, shape ->
            val p = shape.numbers("points")
            val color = tones[i]
            val fill = shape.bool("fill") == true
            val stroke = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            fun at(x: Double, y: Double) = Offset((x * size.width).toFloat(), (y * size.height).toFloat())
            when (shape.str("kind")) {
                "rect" -> if (p.size >= 4) {
                    val tl = at(p[0], p[1])
                    val sz = Size((p[2] * size.width).toFloat(), (p[3] * size.height).toFloat())
                    if (fill) drawRect(color, tl, sz) else drawRect(color, tl, sz, style = stroke)
                }
                "line", "path" -> if (p.size >= 4) {
                    val path = Path()
                    p.chunked(2).filter { it.size == 2 }.forEachIndexed { j, (x, y) ->
                        val o = at(x, y)
                        if (j == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y)
                    }
                    if (shape.str("kind") == "path") {
                        path.close()
                        if (fill) drawPath(path, color) else drawPath(path, color, style = stroke)
                    } else {
                        drawPath(path, color, style = stroke)
                    }
                }
                "arc" -> if (p.size >= 5) {
                    val c = at(p[0], p[1])
                    val r = (p[2] * size.minDimension).toFloat()
                    val start = (p[3] * 360 - 90).toFloat()
                    val sweep = ((p[4] - p[3]) * 360).toFloat()
                    val tl = Offset(c.x - r, c.y - r)
                    val sz = Size(r * 2, r * 2)
                    if (fill) drawArc(color, start, sweep, true, tl, sz) else drawArc(color, start, sweep, false, tl, sz, style = stroke)
                }
            }
        }
    }
}
