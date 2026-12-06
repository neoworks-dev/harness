// What an app shows live while the agent drives it (Kit's tab; live.* on the bus), for the user only:
// the agent never hears of it. A small picture floats over the chat while it runs and opens full
// screen; there Take over turns the user's taps into clicks, drags into scrolling and typing into
// keys in the tab, until Hand back (or closing) gives it back to the agent.
package dev.neoworks.neo.session

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Bold
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.bold.X
import com.adamglin.phosphoricons.regular.Globe
import com.adamglin.phosphoricons.regular.Keyboard
import dev.neoworks.neo.protocol.LiveFrame
import dev.neoworks.ui.Button
import dev.neoworks.ui.ButtonSize
import dev.neoworks.ui.ButtonVariant
import dev.neoworks.ui.Icon
import dev.neoworks.ui.IconButton
import dev.neoworks.ui.NeoTheme
import dev.neoworks.ui.Text
import dev.neoworks.ui.tokens.NeoTypography
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A live frame with its picture decoded. */
class LiveShot(val frame: LiveFrame, val image: ImageBitmap)

/** Decodes a frame's JPEG; null when it doesn't decode. */
fun decodeLive(frame: LiveFrame): LiveShot? = runCatching {
    val bytes = Base64.decode(frame.data, Base64.NO_WRAP)
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { LiveShot(frame, it.asImageBitmap()) }
}.getOrNull()

// ---- Where a touch lands in the page, and what it sends ----------------------------------------

/** How a frame of [frameW]×[frameH] CSS pixels sits fitted in a box of [boxW]×[boxH]: scale and offset. */
data class Fit(val scale: Float, val left: Float, val top: Float) {
    /** The CSS point under [x],[y] in the box, or null outside the picture. */
    fun toPage(x: Float, y: Float, frameW: Int, frameH: Int): Offset? {
        val px = (x - left) / scale
        val py = (y - top) / scale
        if (px < 0 || py < 0 || px > frameW || py > frameH) return null
        return Offset(px, py)
    }

    companion object {
        fun of(boxW: Float, boxH: Float, frameW: Int, frameH: Int): Fit {
            val scale = minOf(boxW / frameW, boxH / frameH)
            return Fit(scale, (boxW - frameW * scale) / 2, (boxH - frameH * scale) / 2)
        }
    }
}

object LiveEvents {
    fun click(at: Offset): JsonArray = buildJsonArray {
        add(pointer("down", at))
        add(pointer("up", at))
    }

    fun scroll(at: Offset, dx: Float, dy: Float): JsonArray = buildJsonArray {
        add(
            buildJsonObject {
                put("type", "wheel")
                put("x", at.x)
                put("y", at.y)
                put("dx", dx)
                put("dy", dy)
            },
        )
    }

    /** What changed from [before] to [after] in the typing field, as keys: backspaces, then text. */
    fun typed(before: String, after: String): JsonArray {
        val common = before.commonPrefixWith(after).length
        val deleted = before.length - common
        val added = after.substring(common)
        return buildJsonArray {
            repeat(deleted) {
                add(key("down", BACKSPACE))
                add(key("up", BACKSPACE))
            }
            if (added.isNotEmpty()) {
                add(
                    buildJsonObject {
                        put("type", "text")
                        put("text", added)
                    },
                )
            }
        }
    }

    fun enter(): JsonArray = buildJsonArray {
        add(key("down", ENTER))
        add(key("up", ENTER))
    }

    private fun pointer(action: String, at: Offset): JsonObject = buildJsonObject {
        put("type", "pointer")
        put("action", action)
        put("x", at.x)
        put("y", at.y)
    }

    // Below: WebDriver's code points for Backspace (U+E003) and Enter (U+E007), as live.input names keys.
    private fun key(action: String, key: String): JsonObject = buildJsonObject {
        put("type", "key")
        put("action", action)
        put("key", key)
    }

    private const val BACKSPACE = ""
    private const val ENTER = ""
}

// ---- The views -------------------------------------------------------------------------------

/** The live picture over the chat, while there is one; opens full screen. */
@Composable
fun LiveOverlay(viewModel: SessionViewModel, modifier: Modifier = Modifier) {
    val shot by viewModel.live.collectAsStateWithLifecycle()
    var full by remember { mutableStateOf(false) }
    // The last picture stays while it fades out.
    var shown by remember { mutableStateOf<LiveShot?>(null) }
    LaunchedEffect(shot) { shot?.let { shown = it } }
    val current = shown
    AnimatedVisibility(shot != null, modifier, enter = fadeIn(), exit = fadeOut()) {
        if (current != null) LivePip(current) { full = true }
    }
    if (full) {
        val live = shot
        if (live == null) {
            full = false
        } else {
            LiveFull(
                live,
                onControl = viewModel::liveControl,
                onInput = viewModel::liveInput,
                onClose = {
                    // Not left holding it: the agent would wait for nobody.
                    if (live.frame.controlled) viewModel.liveControl(false)
                    full = false
                },
            )
        }
    }
}

@Composable
private fun LivePip(shot: LiveShot, onOpen: () -> Unit) {
    val colors = NeoTheme.colors
    val shape = RoundedCornerShape(12.dp)
    val ratio = shot.frame.width.toFloat() / shot.frame.height
    Column(
        Modifier
            .width(168.dp)
            .clip(shape)
            .background(colors.surface)
            .border(if (shot.frame.controlled) 2.dp else 1.dp, if (shot.frame.controlled) colors.accent else colors.line, shape)
            .clickable(onClickLabel = "Watch the browser", onClick = onOpen),
    ) {
        Image(shot.image, shot.frame.title, Modifier.fillMaxWidth().aspectRatio(ratio.coerceIn(0.5f, 3f)), contentScale = ContentScale.Crop)
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Box(Modifier.size(6.dp).background(if (shot.frame.controlled) colors.accent else colors.danger, CircleShape))
            Text(
                if (shot.frame.controlled) "You have it" else shot.frame.title?.takeIf { it.isNotBlank() } ?: "Browser",
                style = NeoTypography.Caption,
                color = colors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun LiveFull(shot: LiveShot, onControl: (Boolean) -> Unit, onInput: (JsonArray) -> Unit, onClose: () -> Unit) {
    val colors = NeoTheme.colors
    val held = shot.frame.controlled
    var typing by remember { mutableStateOf(false) }
    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(colors.canvas).systemBarsPadding().imePadding()) {
            Row(
                Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                IconButton(PhosphorIcons.Bold.X, "Close", onClose)
                Column(Modifier.weight(1f)) {
                    Text(
                        shot.frame.title?.takeIf { it.isNotBlank() } ?: "Browser",
                        style = NeoTypography.BodySmall.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    shot.frame.url?.let {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Icon(PhosphorIcons.Regular.Globe, null, size = 11.dp, tint = colors.faint)
                            Text(it, style = NeoTypography.Caption, color = colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                if (held) {
                    IconButton(
                        PhosphorIcons.Regular.Keyboard,
                        if (typing) "Hide the keyboard" else "Type",
                        { typing = !typing },
                        variant = if (typing) ButtonVariant.Surface else ButtonVariant.Ghost,
                    )
                }
                Button(
                    onClick = { onControl(!held) },
                    variant = if (held) ButtonVariant.Surface else ButtonVariant.Primary,
                    size = ButtonSize.Small,
                ) { Text(if (held) "Hand back" else "Take over") }
            }
            LivePage(shot, held, onInput, Modifier.weight(1f).fillMaxWidth())
            if (held && typing) TypingField(onInput)
        }
    }
}

/** The picture, fitted; while held, a tap clicks there and a drag scrolls. */
@Composable
private fun LivePage(shot: LiveShot, held: Boolean, onInput: (JsonArray) -> Unit, modifier: Modifier) {
    val frame = shot.frame
    val send by rememberUpdatedState(onInput)
    BoxWithConstraints(modifier.background(Color.Black)) {
        val density = LocalDensity.current
        val fit = with(density) { Fit.of(maxWidth.toPx(), maxHeight.toPx(), frame.width, frame.height) }
        val input = if (!held) {
            Modifier
        } else {
            Modifier
                .pointerInput(fit, frame.width, frame.height) {
                    detectTapGestures { at -> fit.toPage(at.x, at.y, frame.width, frame.height)?.let { send(LiveEvents.click(it)) } }
                }
                .pointerInput(fit, frame.width, frame.height) {
                    var anchor: Offset? = null
                    detectDragGestures(
                        onDragStart = { at -> anchor = fit.toPage(at.x, at.y, frame.width, frame.height) },
                        onDragEnd = { anchor = null },
                    ) { change, drag ->
                        change.consume()
                        // The page follows the finger: moving it up scrolls down.
                        anchor?.let { send(LiveEvents.scroll(it, -drag.x / fit.scale, -drag.y / fit.scale)) }
                    }
                }
        }
        Image(shot.image, frame.title, Modifier.fillMaxSize().then(input), contentScale = ContentScale.Fit)
    }
}

/** A field whose typing goes to the page as keys; Enter sends Enter. */
@Composable
private fun TypingField(onInput: (JsonArray) -> Unit) {
    val colors = NeoTheme.colors
    var text by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    BasicTextField(
        value = text,
        onValueChange = { next ->
            val events = LiveEvents.typed(text, next)
            if (events.isNotEmpty()) onInput(events)
            text = next
        },
        modifier = Modifier
            .fillMaxWidth()
            .padding(12.dp)
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(colors.sunken)
            .padding(horizontal = 14.dp, vertical = 14.dp)
            .focusRequester(focus),
        textStyle = NeoTypography.BodySmall.copy(color = colors.text),
        singleLine = true,
        cursorBrush = SolidColor(colors.accent),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Send),
        keyboardActions = KeyboardActions(onSend = {
            onInput(LiveEvents.enter())
            text = ""
        }),
        decorationBox = { field ->
            Box {
                if (text.isEmpty()) Text("Type into the page", style = NeoTypography.BodySmall, color = colors.faint)
                field()
            }
        },
    )
}
