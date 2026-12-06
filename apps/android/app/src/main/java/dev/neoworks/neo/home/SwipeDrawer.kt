// The sidebar's drawer, ours rather than Material's: it follows the finger from anywhere (on the
// page to open it, on the drawer or the scrim to close it), settles where the fling points with a
// spring, and lets the page underneath drift a little with it. Material's settled on a fixed tween
// and only took a drag that started off the open sheet.
//
// The drag is read after the page's own scrollers had their turn: a code block or table that can
// scroll sideways takes the swipe, the drawer gets it where nothing else wants it.
package dev.neoworks.neo.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import dev.neoworks.ui.NeoTheme
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** A fling faster than this (px/s) decides the side by its direction alone. */
private const val FLING = 800f

/** How far the page drifts with the drawer, as a share of the drawer's travel. */
private const val DRIFT = 0.25f

/** Where a let-go drawer settles: open or not, from how far open it is (0..1) and the fling's speed (px/s, + opens). */
internal fun settlesOpen(fraction: Float, velocity: Float): Boolean = when {
    velocity > FLING -> true
    velocity < -FLING -> false
    else -> fraction > 0.5f
}

@Stable
class SwipeDrawerState {
    internal val offset = Animatable(0f)
    internal var width by mutableFloatStateOf(1f)

    /** 0 closed .. 1 open, following the finger. */
    val fraction: Float get() = (offset.value / width).coerceIn(0f, 1f)

    /** Open, or on the way there. */
    val isOpen: Boolean get() = offset.targetValue > 0f

    suspend fun open(velocity: Float = 0f) = settle(true, velocity)

    suspend fun close(velocity: Float = 0f) = settle(false, velocity)

    internal suspend fun settle(open: Boolean, velocity: Float) {
        offset.animateTo(
            if (open) width else 0f,
            spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMediumLow),
            initialVelocity = velocity,
        )
    }
}

@Composable
fun rememberSwipeDrawerState(): SwipeDrawerState = remember { SwipeDrawerState() }

@Composable
fun SwipeDrawer(
    state: SwipeDrawerState,
    drawerContent: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth >= DOCKED_WIDTH) {
            // A tablet or an unfolded phone: the sidebar stays beside the page, as on the desktop.
            LaunchedEffect(Unit) { state.offset.snapTo(0f) }
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxHeight().width(DOCKED_SIDEBAR)) { drawerContent() }
                Box(Modifier.fillMaxHeight().width(1.dp).background(NeoTheme.colors.line))
                Box(Modifier.fillMaxHeight().weight(1f)) {
                    CompositionLocalProvider(LocalSidebarDocked provides true) { content() }
                }
            }
        } else {
            SlidingDrawer(state, drawerContent, content)
        }
    }
}

/** At least this wide, the sidebar is docked beside the page instead of sliding over it. */
private val DOCKED_WIDTH = 840.dp
private val DOCKED_SIDEBAR = 320.dp

/** The sidebar is always beside the page: no button to open it. */
val LocalSidebarDocked = compositionLocalOf { false }

@Composable
private fun SlidingDrawer(
    state: SwipeDrawerState,
    drawerContent: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    BackHandler(enabled = state.isOpen) { scope.launch { state.close() } }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .pointerInput(state) {
                val tracker = VelocityTracker()
                detectHorizontalDragGestures(
                    onDragStart = { tracker.resetTracking() },
                    onDragEnd = {
                        val velocity = tracker.calculateVelocity().x
                        scope.launch { state.settle(settlesOpen(state.fraction, velocity), velocity) }
                    },
                    onDragCancel = { scope.launch { state.settle(state.fraction > 0.5f, 0f) } },
                ) { change, amount ->
                    tracker.addPosition(change.uptimeMillis, change.position)
                    val was = state.offset.value
                    val next = (was + amount).coerceIn(0f, state.width)
                    if (next == was) return@detectHorizontalDragGestures
                    change.consume()
                    // The keyboard goes as the drawer starts to come over what it typed into.
                    if (was == 0f) focus.clearFocus()
                    scope.launch { state.offset.snapTo(next) }
                }
            },
    ) {
        val density = LocalDensity.current
        // As wide as the sidebar wants, but always leaving some page to tap back to.
        val drawerWidth = minOf(320.dp, maxWidth * 0.86f)
        state.width = with(density) { drawerWidth.toPx() }
        val fraction = state.fraction

        Box(Modifier.fillMaxSize().graphicsLayer { translationX = state.offset.value * DRIFT }) { content() }

        if (fraction > 0f) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.4f * fraction))
                    .pointerInput(state) { detectTapGestures { scope.launch { state.close() } } },
            )
        }
        Box(
            Modifier
                .fillMaxHeight()
                .width(drawerWidth)
                .graphicsLayer {
                    translationX = state.offset.value - state.width
                    shadowElevation = 16.dp.toPx() * fraction
                },
        ) { drawerContent() }
    }
}
