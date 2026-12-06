// What opens over a screen from something inside a list: a diff full screen, an image zoomed.
// Held by the screen, not by the row that opened it, so it stays open when the row leaves the
// list's window (the chat following new replies scrolls it away) or the row is drawn again.
package dev.neoworks.neo.ui.render

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf

class Overlays {
    var shown by mutableStateOf<(@Composable () -> Unit)?>(null)

    fun open(content: @Composable () -> Unit) {
        shown = content
    }

    fun close() {
        shown = null
    }
}

val LocalOverlays = staticCompositionLocalOf<Overlays?> { null }

/** Holds the overlays of [content]: what it opens is drawn here, over it. */
@Composable
fun OverlayHost(content: @Composable () -> Unit) {
    val overlays = remember { Overlays() }
    CompositionLocalProvider(LocalOverlays provides overlays) {
        content()
        overlays.shown?.invoke()
    }
}
