// A scrollbar for the chat: a thumb at the right edge that shows where the screen is in the chat and
// can be dragged to get somewhere fast. It shows while the chat scrolls and fades a moment after.
// The chat is a reversed list (row 0, the newest, at the bottom) of rows of any height, so the
// position is counted in rows: good enough to see where one is and to jump there.
package dev.neoworks.neo.session

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dev.neoworks.ui.NeoTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Where the thumb sits, as the fraction of the free track above it (0 at the top: the oldest row
 * loaded), for a reversed list whose bottom row on screen is [first] of [total], [visible] on screen.
 */
internal fun thumbAt(first: Float, visible: Float, total: Int): Float {
    val span = total - visible
    if (span <= 0f) return 1f
    return 1f - (first / span).coerceIn(0f, 1f)
}

/** The row to put at the bottom of the screen when the thumb is dragged to [at] (as [thumbAt] counts). */
internal fun rowAt(at: Float, visible: Float, total: Int): Int {
    val span = total - visible
    if (span <= 0f) return 0
    return Math.round((1f - at.coerceIn(0f, 1f)) * span).coerceIn(0, total - 1)
}

private val THUMB = 56.dp

/** Where the thumb is and how big, in pixels, and the rows it stands for. */
private class Geometry(val top: Float, val thumb: Float, val free: Float, val visible: Float, val total: Int)

@Composable
internal fun ChatScrollbar(listState: LazyListState, modifier: Modifier = Modifier, onDrag: () -> Unit = {}) {
    val colors = NeoTheme.colors
    val scope = rememberCoroutineScope()
    var dragging by remember { mutableStateOf(false) }
    var shown by remember { mutableStateOf(false) }
    val scrolling = listState.isScrollInProgress
    LaunchedEffect(scrolling, dragging) {
        if (scrolling || dragging) {
            shown = true
        } else {
            delay(1_200)
            shown = false
        }
    }
    val alpha by animateFloatAsState(if (shown) 1f else 0f, tween(if (shown) 120 else 400), label = "scrollbar")
    val info = listState.layoutInfo
    val total = info.totalItemsCount
    val items = info.visibleItemsInfo
    // Nothing to scroll: no bar.
    if (total == 0 || items.size >= total) return
    // In fractions of rows, so a tall row moves the thumb smoothly instead of all at once: how far
    // into the bottom row the screen is, and how many rows of the usual height fill the screen.
    val bottom = items.first()
    val first = listState.firstVisibleItemIndex + listState.firstVisibleItemScrollOffset / bottom.size.coerceAtLeast(1).toFloat()
    val usual = items.sumOf { it.size }.toFloat() / items.size
    val visible = (info.viewportEndOffset - info.viewportStartOffset) / usual.coerceAtLeast(1f)

    BoxWithConstraints(modifier.fillMaxHeight().width(28.dp).alpha(alpha)) {
        val density = LocalDensity.current
        val track = with(density) { maxHeight.toPx() }
        // One size, like Android's fast-scroll thumb: a size that followed the rows on screen jumped.
        val thumb = with(density) { THUMB.toPx() }.coerceAtMost(track)
        val free = (track - thumb).coerceAtLeast(1f)
        val target = thumbAt(first, visible, total) * free
        // Eased while the list scrolls; under the finger it follows at once.
        val top by animateFloatAsState(
            target,
            if (dragging) snap() else spring(stiffness = Spring.StiffnessMediumLow),
            label = "thumb",
        )
        // Read through state: rows load and get measured during a drag, which mustn't restart it.
        val now by rememberUpdatedState(Geometry(top, thumb, free, visible, total))
        // While it shows, the whole strip takes the drag (a finger is wider than the thumb) and the
        // thumb follows; hidden, it lets touches through to what is under it.
        val drag = if (!shown) {
            Modifier
        } else {
            Modifier.pointerInput(Unit) {
                var grip = 0f
                detectVerticalDragGestures(
                    onDragStart = { at ->
                        dragging = true
                        onDrag()
                        grip = (at.y - now.top).coerceIn(0f, now.thumb)
                    },
                    onDragEnd = { dragging = false },
                    onDragCancel = { dragging = false },
                ) { change, _ ->
                    change.consume()
                    val g = now
                    val row = rowAt((change.position.y - grip) / g.free, g.visible, g.total)
                    scope.launch { listState.scrollToItem(row) }
                }
            }
        }
        Box(Modifier.fillMaxHeight().width(28.dp).then(drag)) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .offset { IntOffset(0, top.toInt()) }
                    .padding(end = 3.dp)
                    .width(if (dragging) 8.dp else 5.dp)
                    .height(with(density) { thumb.toDp() })
                    .clip(RoundedCornerShape(4.dp))
                    .background(if (dragging) colors.muted else colors.lineStrong),
            )
        }
    }
}
