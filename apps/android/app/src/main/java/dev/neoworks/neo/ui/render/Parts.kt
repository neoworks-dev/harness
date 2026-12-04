// Pieces the component, block and neoui renderers share: code and diff boxes, grid tables, key
// values, progress, images, the fallback line.
package dev.neoworks.neo.ui.render

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.regular.Copy
import com.adamglin.phosphoricons.regular.FileText
import com.adamglin.phosphoricons.regular.ImageBroken
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.SubcomposeAsyncImage
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import dev.neoworks.neo.protocol.DiffLine
import dev.neoworks.neo.protocol.KvItem
import dev.neoworks.neo.ui.Neo
import dev.neoworks.neo.ui.toneColor

/** A muted one-line stand-in for something this app cannot draw. Never throws, never empty. */
@Composable
fun Fallback(kind: String, name: String?, modifier: Modifier = Modifier) {
    Text(
        "[$kind: ${name ?: "unknown"}]",
        modifier,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

private const val CODE_LINES = 400

/** Monospace code on a sunk box, scrolling sideways, with a copy button. */
@Composable
fun CodeBox(code: String, language: String?, modifier: Modifier = Modifier) {
    val copy = rememberCopier()
    val shown = remember(code) { tailLines(code, CODE_LINES) }
    Surface(
        modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
    ) {
        Column {
            Row(Modifier.fillMaxWidth().padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    language.orEmpty(),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                IconButton(onClick = { copy(code) }, Modifier.size(32.dp)) {
                    Icon(PhosphorIcons.Regular.Copy, "Copy", Modifier.size(16.dp), MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (shown.second > 0) {
                Text(
                    "… ${shown.second} earlier lines",
                    Modifier.padding(horizontal = 10.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                shown.first,
                Modifier.horizontalScroll(rememberScrollState()).padding(start = 10.dp, end = 10.dp, bottom = 10.dp),
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                softWrap = false,
            )
        }
    }
}

private const val DIFF_LINES = 300

/** A diff: added lines on a success wash, removed ones on a danger wash, the file path over it. */
@Composable
fun DiffBox(path: String?, lines: List<DiffLine>, modifier: Modifier = Modifier) {
    val add = Neo.colors.success.copy(alpha = 0.18f)
    val remove = MaterialTheme.colorScheme.error.copy(alpha = 0.18f)
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val mono = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
    Surface(
        modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
    ) {
        Column(Modifier.padding(vertical = 6.dp)) {
            if (path != null) {
                Text(
                    path,
                    Modifier.padding(horizontal = 10.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Column(Modifier.horizontalScroll(rememberScrollState()).width(IntrinsicSize.Max)) {
                lines.take(DIFF_LINES).forEach { line ->
                    val (mark, background, color) = when (line.kind) {
                        "add" -> Triple("+", add, Color.Unspecified)
                        "remove" -> Triple("-", remove, Color.Unspecified)
                        "hunk" -> Triple("", Color.Transparent, muted)
                        else -> Triple(" ", Color.Transparent, Color.Unspecified)
                    }
                    Text(
                        mark + line.text,
                        Modifier.fillMaxWidth().background(background).padding(horizontal = 10.dp),
                        style = mono,
                        color = color,
                        softWrap = false,
                    )
                }
            }
            if (lines.size > DIFF_LINES) {
                Text(
                    "… ${lines.size - DIFF_LINES} more lines",
                    Modifier.padding(horizontal = 10.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = muted,
                )
            }
        }
    }
}

/** A column width that fits [chars] characters of text, within what a phone can scroll to. */
fun columnWidth(chars: Int): Dp = (chars * 8 + 28).coerceIn(72, 260).dp

/**
 * A table that scrolls sideways: the columns keep one width down all rows ([widths]), the rows grow
 * with their tallest cell. [header] is the header cell of a column, null for a table without one.
 */
@Composable
fun GridTable(
    widths: List<Dp>,
    rows: Int,
    modifier: Modifier = Modifier,
    header: (@Composable (col: Int) -> Unit)? = null,
    cell: @Composable (row: Int, col: Int) -> Unit,
) {
    val line = MaterialTheme.colorScheme.outlineVariant
    Surface(
        modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, line),
        color = Color.Transparent,
    ) {
        Column(Modifier.horizontalScroll(rememberScrollState())) {
            if (header != null) {
                Row(Modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh).heightIntrinsic()) {
                    widths.forEachIndexed { c, w ->
                        Box(Modifier.width(w).fillMaxHeight().padding(horizontal = 8.dp, vertical = 6.dp)) { header(c) }
                    }
                }
            }
            repeat(rows) { r ->
                if (header != null || r > 0) HorizontalDivider(color = line)
                Row(Modifier.heightIntrinsic()) {
                    widths.forEachIndexed { c, w ->
                        Box(Modifier.width(w).fillMaxHeight().padding(horizontal = 8.dp, vertical = 6.dp)) { cell(r, c) }
                    }
                }
            }
        }
    }
}

private fun Modifier.heightIntrinsic(): Modifier = this.then(Modifier.height(IntrinsicSize.Min))

fun textAlign(align: String?): TextAlign = when (align) {
    "center" -> TextAlign.Center
    "right" -> TextAlign.End
    else -> TextAlign.Start
}

/** Key / value pairs: the key muted at the left, the value in its tone at the right. */
@Composable
fun KvList(items: List<KvItem>, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items.forEach { item ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    item.key,
                    Modifier.weight(0.4f),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    item.value,
                    Modifier.weight(0.6f),
                    style = MaterialTheme.typography.bodyMedium,
                    color = toneColor(item.tone) ?: LocalContentColor.current,
                )
            }
        }
    }
}

@Composable
fun ProgressBar(value: Double, label: String?, modifier: Modifier = Modifier) {
    val fraction = if (value.isNaN()) 0f else value.toFloat().coerceIn(0f, 1f)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row {
            Text(label.orEmpty(), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
            Text("${(fraction * 100).toInt()}%", style = MaterialTheme.typography.labelMedium)
        }
        LinearProgressIndicator(progress = { fraction }, Modifier.fillMaxWidth())
    }
}

/** An image from an `asset://` handle (the daemon's /assets) or an http(s) URL; the rest cannot be loaded. */
@Composable
fun ImageBox(
    src: String,
    alt: String?,
    caption: String?,
    modifier: Modifier = Modifier,
    width: Int? = null,
    height: Int? = null,
) {
    val env = LocalRenderEnv.current
    // Loading: a desktop path is copied into the asset store first (assets/Assets.kt).
    val url by produceState<ImageUrl>(ImageUrl.Loading, src) { value = env.imageUrl(src)?.let { ImageUrl.Ready(it) } ?: ImageUrl.Missing }
    var zoomed by remember { mutableStateOf(false) }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val sized = if (width != null && height != null && width > 0 && height > 0) {
            Modifier.fillMaxWidth().aspectRatio(width.toFloat() / height)
        } else {
            Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 360.dp)
        }
        val shape = RoundedCornerShape(12.dp)
        when (val state = url) {
            is ImageUrl.Ready -> SubcomposeAsyncImage(
                model = state.url,
                contentDescription = alt,
                modifier = sized.clip(shape).clickable { zoomed = true },
                contentScale = ContentScale.Fit,
                alignment = Alignment.CenterStart,
                loading = { ImagePlaceholder(null) },
                error = { ImagePlaceholder(alt ?: src.substringAfterLast('/')) },
            )
            ImageUrl.Loading -> Box(sized.clip(shape)) { ImagePlaceholder(null) }
            ImageUrl.Missing -> Box(Modifier.fillMaxWidth().height(72.dp).clip(shape)) {
                ImagePlaceholder(alt ?: src.substringAfterLast('/'))
            }
        }
        if (zoomed) {
            (url as? ImageUrl.Ready)?.let { ZoomedImage(it.url, alt) { zoomed = false } }
        }
        if (caption != null) {
            Text(
                caption,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private sealed interface ImageUrl {
    data object Loading : ImageUrl
    data object Missing : ImageUrl
    data class Ready(val url: String) : ImageUrl
}

/** The sunk box an image sits in while it loads, or with its name when it can't be had. */
@Composable
private fun ImagePlaceholder(name: String?) {
    Box(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) {
        if (name == null) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(PhosphorIcons.Regular.ImageBroken, null, Modifier.size(18.dp), MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    name,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** The image on its own, filling the screen; a tap or back closes it. */
@Composable
private fun ZoomedImage(url: String, alt: String?, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
            AsyncImage(model = url, contentDescription = alt, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        }
    }
}

/** A file the agent mentions: its name over its path. */
@Composable
fun FileRow(path: String, name: String?, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(PhosphorIcons.Regular.FileText, null, Modifier.size(20.dp), MaterialTheme.colorScheme.onSurfaceVariant)
        Column {
            Text(name ?: path.substringAfterLast('/'), style = MaterialTheme.typography.bodyMedium)
            if (name != null || path.contains('/')) {
                Text(
                    path,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
