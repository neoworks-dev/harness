package dev.neoworks.neo.ui.render

import android.content.ClipData
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import dev.neoworks.neo.protocol.DiffLine
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement

/** What a rendered item needs from the screen around it. */
class RenderEnv(
    /** The ref of the item being drawn: the `ref` of every ui.action it sends. */
    val ref: String,
    /** A button's action: `ui.action {session, ref, action, args}` through the view model. */
    val press: (action: String, args: JsonElement?) -> Unit,
    /** The note the user typed for the agent, empty for none. */
    val note: () -> String = { "" },
    /** An image's src as a URL the app can load (assets/Assets.kt), null when it can't be had. */
    val imageUrl: suspend (String) -> String? = { null },
    /**
     * The whole file of this item's diff at a path, as context lines (the daemon's view.diff);
     * null where the screen can't ask, and then a diff offers no whole-file view.
     */
    val wholeDiff: (suspend (path: String) -> List<DiffLine>?)? = null,
)

val LocalRenderEnv = compositionLocalOf { RenderEnv("", { _, _ -> }) }

/** Only web and mail links are opened; anything else (file:, intent:…) is not the daemon's to start. */
fun isOpenable(url: String): Boolean =
    url.startsWith("http://") || url.startsWith("https://") || url.startsWith("mailto:")

private fun open(handler: UriHandler, url: String) {
    if (isOpenable(url)) runCatching { handler.openUri(url) }
}

@Composable
fun rememberUrlOpener(): (String) -> Unit {
    val handler = LocalUriHandler.current
    return remember(handler) { { url: String -> open(handler, url) } }
}

/** Puts text on the clipboard. */
@Composable
fun rememberCopier(): (String) -> Unit {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    return remember(clipboard, scope) {
        { text: String ->
            scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("neo", text))) }
        }
    }
}
