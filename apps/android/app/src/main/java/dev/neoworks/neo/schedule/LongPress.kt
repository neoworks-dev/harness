// A long press on a button that already has a tap of its own (Send): the press is watched before
// the button sees it. Held past the system's long-press time without moving, [action] runs and
// the rest of the touch is taken, so the button doesn't also count it as a tap.
package dev.neoworks.neo.schedule

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput

@Composable
fun Modifier.onLongPress(enabled: Boolean = true, action: () -> Unit): Modifier {
    // The latest action runs, without the watching starting over (and losing a touch) whenever it changes.
    val latest by rememberUpdatedState(action)
    return if (!enabled) {
        this
    } else {
        pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                // Null when the time passed with the finger down and still: a long press.
                val tap = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                    var over = false
                    while (!over) {
                        val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id }
                        over = change == null ||
                            change.changedToUpIgnoreConsumed() ||
                            (change.position - down.position).getDistance() > viewConfiguration.touchSlop
                    }
                    true
                }
                if (tap == null) {
                    latest()
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        event.changes.forEach { it.consume() }
                    } while (event.changes.any { it.pressed })
                }
            }
        }
    }
}
