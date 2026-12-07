// What the composer shows for prompts sent later: the sheet a long press on Send opens, and the
// row above the field with what waits for this chat, each with its cancel.
package dev.neoworks.neo.schedule

import android.app.TimePickerDialog
import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Bold
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.bold.X
import com.adamglin.phosphoricons.regular.Clock
import com.adamglin.phosphoricons.regular.Queue
import com.adamglin.phosphoricons.regular.Sun
import com.adamglin.phosphoricons.regular.Timer
import dev.neoworks.neo.protocol.ScheduledPrompt
import dev.neoworks.ui.ButtonSize
import dev.neoworks.ui.Icon
import dev.neoworks.ui.IconButton
import dev.neoworks.ui.NeoTheme
import dev.neoworks.ui.Text
import dev.neoworks.ui.tokens.NeoTypography
import kotlinx.coroutines.delay

/**
 * The times to send [text] at: the end of the turn (only while one runs), in half an hour,
 * tomorrow morning, or a time of day to pick. [onPick] gets the time in Unix ms, null for the
 * turn's end.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScheduleSheet(text: String, running: Boolean, onPick: (at: Long?) -> Unit, onDismiss: () -> Unit) {
    val colors = NeoTheme.colors
    val context = LocalContext.current
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = colors.canvas) {
        Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Send later", Modifier.padding(start = 8.dp), style = NeoTypography.Title.copy(fontWeight = FontWeight.Medium))
            Text(
                text,
                Modifier.padding(start = 8.dp, end = 8.dp, top = 2.dp, bottom = 10.dp),
                style = NeoTypography.BodySmall,
                color = colors.muted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (running) Option(PhosphorIcons.Regular.Queue, "When this turn ends") { onPick(null) }
            Option(PhosphorIcons.Regular.Timer, "In $SOON_MINUTES min") { onPick(inMinutes(SOON_MINUTES, System.currentTimeMillis())) }
            Option(PhosphorIcons.Regular.Sun, "Tomorrow $MORNING_HOUR:00") { onPick(tomorrowAt(MORNING_HOUR, System.currentTimeMillis())) }
            Option(PhosphorIcons.Regular.Clock, "Pick a time") {
                val now = java.util.Calendar.getInstance()
                // The next time the clock shows it: today if it is still ahead, else tomorrow.
                TimePickerDialog(
                    context,
                    { _, hour, minute -> onPick(nextClock(hour, minute, System.currentTimeMillis())) },
                    now.get(java.util.Calendar.HOUR_OF_DAY),
                    now.get(java.util.Calendar.MINUTE),
                    DateFormat.is24HourFormat(context),
                ).show()
            }
        }
    }
}

@Composable
private fun Option(icon: ImageVector, label: String, onClick: () -> Unit) {
    val colors = NeoTheme.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(icon, null, size = 20.dp, tint = colors.muted)
        Text(label, style = NeoTypography.Body)
    }
}

/**
 * The prompts waiting to be sent to this chat, at the top of the composer: what each says, when
 * it goes, and a button to cancel it.
 */
@Composable
fun ScheduledRow(prompts: List<ScheduledPrompt>, onCancel: (String) -> Unit) {
    if (prompts.isEmpty()) return
    val colors = NeoTheme.colors
    // The times are told against the clock, which moves while the chat is open.
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(15_000)
            value = System.currentTimeMillis()
        }
    }
    Column(Modifier.fillMaxWidth().background(colors.sunken.copy(alpha = 0.5f)).padding(start = 18.dp, end = 6.dp, top = 4.dp, bottom = 4.dp)) {
        prompts.forEach { prompt ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(PhosphorIcons.Regular.Clock, null, size = 13.dp, tint = colors.faint)
                Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
                    Text(whenLabel(prompt, now), style = NeoTypography.Caption, color = colors.faint)
                    Text(prompt.text, style = NeoTypography.BodySmall, color = colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(PhosphorIcons.Bold.X, "Cancel the scheduled message", { onCancel(prompt.id) }, size = ButtonSize.Small, iconSize = 14.dp)
            }
        }
    }
}
