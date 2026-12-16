// The app's chrome, after the other letsmoe apps (otter, drift) and Claude's: round buttons on the
// canvas, each page on a lighter sheet under them, big bold titles, rows that give a little under
// the finger, and plain icon tabs below the sheet.
package dev.neoworks.neo.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import kotlinx.coroutines.launch
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.neoworks.ui.Icon
import dev.neoworks.ui.NeoTheme

/** A page's title: large and bold, like "For Moritz" or "Made for you". */
val PageTitle = TextStyle(fontSize = 32.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.8).sp)

/** A section's title on a page or a sheet's heading. */
val SectionTitle = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp)

/** The room the tab bar takes at the bottom of the screen, system navigation bar included. 0 without one. */
val LocalTabBarSpace = compositionLocalOf { 0.dp }

/** The tab bar's own height, above the system navigation bar. */
val TAB_BAR_HEIGHT: Dp = 72.dp

/**
 * What a page's sheet leaves under its last row: nothing over the tab bar (the sheet ends above
 * it), else the system navigation bar the sheet runs under.
 */
@Composable
fun bottomSpace(): Dp {
    if (LocalTabBarSpace.current > 0.dp) return 0.dp
    return WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
}

/**
 * Keeps a page with an input above what is under it: the keyboard while it is open, else the
 * tabs. The input inside then leaves out the system navigation bar, already below either.
 */
@Composable
fun Modifier.aboveTabs(): Modifier {
    val tabs = LocalTabBarSpace.current
    return windowInsetsPadding(WindowInsets.ime.union(WindowInsets(bottom = tabs)))
}

/** The corners of a card on a page: rounder than the design system's, like otter's and drift's. */
val CARD_RADIUS: Dp = 20.dp

/** The corners at the top of a page's sheet. */
private val SHEET_RADIUS = 28.dp

/** Whether the theme is the dark one, by its canvas. */
@Composable
fun isDark(): Boolean = NeoTheme.colors.canvas.luminance() < 0.5f

/** A page's sheet, lighter than the canvas: what the round buttons and the tabs sit on. */
@Composable
fun sheetColor(): Color = NeoTheme.colors.surface

/** A card on a sheet: set off from the sheet, which is already the lighter surface. */
@Composable
fun cardColor(): Color = NeoTheme.colors.sunken

/** A round button's fill on the canvas: white on light, a step up from the canvas on dark. */
@Composable
private fun roundFill(): Color = if (isDark()) NeoTheme.colors.sunken else NeoTheme.colors.surface

/**
 * A page's body: a sheet with rounded top corners, lighter than the canvas, ending above the tab
 * bar where there is one.
 */
@Composable
fun PageSheet(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    Box(
        modifier
            .fillMaxSize()
            .padding(bottom = LocalTabBarSpace.current)
            .clip(RoundedCornerShape(topStart = SHEET_RADIUS, topEnd = SHEET_RADIUS))
            .background(sheetColor()),
        content = content,
    )
}

/** The row of round buttons over a page's sheet: [start] on the left, [end] on the right. */
@Composable
fun PageHeader(start: @Composable RowScope.() -> Unit = {}, end: @Composable RowScope.() -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        start()
        Box(Modifier.weight(1f))
        end()
    }
}

/** A round button on the canvas, like Claude's menu and search: an icon on a white circle. */
@Composable
fun RoundButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    size: Dp = 48.dp,
    /** A toggle that is on: ink, like the main button. Null: not a toggle. */
    on: Boolean? = null,
) {
    val colors = NeoTheme.colors
    val fill by animateColorAsState(if (on == true) colors.fill else roundFill(), tween(160), label = "roundFill")
    val tint by animateColorAsState(
        when {
            !enabled -> colors.faint
            on == true -> colors.onFill
            else -> colors.text
        },
        tween(160),
        label = "roundTint",
    )
    Box(
        modifier
            .size(size)
            .then(if (enabled) Modifier.pressable(onClick, shape = CircleShape) else Modifier)
            .clip(CircleShape)
            .background(fill)
            .semantics {
                contentDescription = label
                role = if (on != null) Role.Switch else Role.Button
                if (on != null) selected = on
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, size = 22.dp, tint = tint)
    }
}

/**
 * One tab of [TabBar]: [route] names it, [activeIcon] shows while it is the one open. A [glyph]
 * draws it instead, moving as the tab opens.
 */
class Tab(
    val label: String,
    val route: String,
    val icon: ImageVector,
    val activeIcon: ImageVector,
    val glyph: TabGlyph? = null,
)

/** The tabs under the sheet: plain icons on the canvas, the open one on a soft pill. */
@Composable
fun TabBar(tabs: List<Tab>, active: String?, onSelect: (Tab) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .background(NeoTheme.colors.canvas)
            .navigationBarsPadding()
            .height(TAB_BAR_HEIGHT)
            .padding(horizontal = 24.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        tabs.forEach { tab -> TabButton(tab, tab.route == active) { onSelect(tab) } }
    }
}

@Composable
private fun TabButton(tab: Tab, active: Boolean, onClick: () -> Unit) {
    val colors = NeoTheme.colors
    val pillAlpha by animateFloatAsState(if (active) 1f else 0f, tween(160), label = "tabPill")
    // The pill grows out from the icon, a little springy, and shrinks back into it.
    val pillScale by animateFloatAsState(
        if (active) 1f else 0.4f,
        spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium),
        label = "tabPillScale",
    )
    val tint by animateColorAsState(if (active) colors.text else colors.muted, tween(180), label = "tabTint")
    // The icon pops as its tab opens, and a drawn one plays its move.
    val pop = remember { Animatable(1f) }
    val move = remember { Animatable(1f) }
    val fill by animateFloatAsState(if (active) 1f else 0f, tween(260, delayMillis = if (active) 80 else 0), label = "tabFill")
    val shown = remember { booleanArrayOf(false) }
    LaunchedEffect(active) {
        // Not for the tab already open when the bar first shows: only on switching to it.
        val first = !shown[0]
        shown[0] = true
        if (active && !first) {
            launch {
                move.snapTo(0f)
                move.animateTo(1f, tween(620, easing = LinearEasing))
            }
            pop.snapTo(0.85f)
            pop.animateTo(1f, spring(dampingRatio = 0.4f, stiffness = Spring.StiffnessMedium))
        }
    }
    Box(
        Modifier
            .width(72.dp)
            .height(48.dp)
            .pressable(onClick, shape = CircleShape)
            .clip(CircleShape)
            .semantics {
                contentDescription = tab.label
                role = Role.Tab
                selected = active
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .matchParentSize()
                .graphicsLayer {
                    scaleX = pillScale
                    scaleY = pillScale
                    alpha = pillAlpha
                    shape = CircleShape
                    clip = true
                }
                .background(colors.hover),
        )
        val glyph = tab.glyph
        if (glyph != null) {
            Box(Modifier.graphicsLayer { scaleX = pop.value; scaleY = pop.value }) {
                TabGlyphIcon(glyph, fill, move.value, tint)
            }
        } else {
            // A logo isn't redrawn: it wiggles instead.
            val turn = Modifier.graphicsLayer {
                scaleX = pop.value
                scaleY = pop.value
                rotationZ = -14f * swing(move.value)
            }
            Crossfade(active, turn, animationSpec = tween(180), label = "tabIcon") { on ->
                Icon(if (on) tab.activeIcon else tab.icon, null, size = 26.dp, tint = tint)
            }
        }
    }
}

private const val PRESSED_SCALE = 0.96f

/**
 * A click target that shrinks a little while pressed; [onLongClick] adds a long press with a
 * haptic tick. The ripple stays inside [shape]: give the one the target is drawn in.
 */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.pressable(
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    shape: Shape = RectangleShape,
): Modifier = composed {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val haptics = LocalHapticFeedback.current
    val scale by animateFloatAsState(
        if (pressed) PRESSED_SCALE else 1f,
        spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium),
        label = "press",
    )
    graphicsLayer {
        scaleX = scale
        scaleY = scale
        this.shape = shape
        clip = shape != RectangleShape
    }.combinedClickable(
        interactionSource = interaction,
        indication = LocalIndication.current,
        onClick = onClick,
        onLongClick = onLongClick?.let { long ->
            {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                long()
            }
        },
    )
}
