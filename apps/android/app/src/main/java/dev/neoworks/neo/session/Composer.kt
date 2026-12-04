// The message input: a field that grows with what is typed, pictures to attach, and one main
// button that is Send, or Stop while a turn runs and nothing is typed. While a turn runs, a
// message either waits for the turn to end (queue) or goes into it now (steer).
package dev.neoworks.neo.session

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Bold
import com.adamglin.phosphoricons.Fill
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.bold.ArrowUp
import com.adamglin.phosphoricons.bold.X
import com.adamglin.phosphoricons.fill.Stop
import com.adamglin.phosphoricons.regular.ImageSquare
import com.adamglin.phosphoricons.regular.Lightning
import com.adamglin.phosphoricons.regular.Queue
import dev.neoworks.neo.NeoApp
import dev.neoworks.neo.protocol.WaitingInput
import dev.neoworks.ui.ButtonSize
import dev.neoworks.ui.ButtonVariant
import dev.neoworks.ui.Icon
import dev.neoworks.ui.IconButton
import dev.neoworks.ui.LoadingSpinner
import dev.neoworks.ui.NeoTheme
import dev.neoworks.ui.Text
import dev.neoworks.ui.tokens.NeoTypography
import kotlinx.coroutines.launch

/** A picture picked on the phone: shown from [local] at once, sent as [path] once it is on the desktop. */
private class Attachment(val local: Uri) {
    var path by mutableStateOf<String?>(null)
    var failed by mutableStateOf(false)
}

@Composable
fun Composer(
    session: String,
    running: Boolean,
    waiting: List<WaitingInput>,
    onSend: (text: String, steer: Boolean, images: List<String>) -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = NeoTheme.colors
    val context = LocalContext.current
    val assets = remember { (context.applicationContext as NeoApp).assets }
    val scope = rememberCoroutineScope()
    var text by rememberSaveable(session) { mutableStateOf("") }
    var steer by rememberSaveable(session) { mutableStateOf(false) }
    val attachments = remember(session) { mutableStateListOf<Attachment>() }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(4)) { uris ->
        for (uri in uris) {
            val attachment = Attachment(uri)
            attachments += attachment
            scope.launch {
                runCatching {
                    val resolver = context.contentResolver
                    val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: error("unreadable")
                    assets.upload(bytes, uri.lastPathSegment, resolver.getType(uri)).path
                }.onSuccess { attachment.path = it }.onFailure { attachment.failed = true }
            }
        }
    }

    val uploading = attachments.any { it.path == null && !it.failed }
    val ready = (text.isNotBlank() || attachments.any { it.path != null }) && !uploading
    fun send() {
        onSend(text.trim(), running && steer, attachments.mapNotNull { it.path })
        text = ""
        attachments.clear()
        steer = false
    }

    Column(
        modifier.fillMaxWidth().background(colors.canvas).navigationBarsPadding().padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (waiting.isNotEmpty()) Waiting(waiting)
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(colors.surface)
                .border(1.dp, colors.line, RoundedCornerShape(24.dp)),
        ) {
            if (attachments.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, top = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    attachments.forEach { attachment -> Thumbnail(attachment) { attachments.remove(attachment) } }
                }
            }
            BasicTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.fillMaxWidth().heightIn(min = 24.dp).padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 4.dp),
                textStyle = NeoTypography.Body.copy(fontFamily = NeoTheme.fontFamilies.sans, color = colors.text),
                cursorBrush = SolidColor(colors.accent),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                maxLines = 8,
                decorationBox = { field ->
                    Box {
                        if (text.isEmpty()) {
                            Text(
                                when {
                                    !running -> "Message"
                                    steer -> "Tell the running turn…"
                                    else -> "Message for after this turn…"
                                },
                                style = NeoTypography.Body,
                                color = colors.faint,
                            )
                        }
                        field()
                    }
                },
            )
            Row(
                Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                IconButton(
                    PhosphorIcons.Regular.ImageSquare,
                    "Attach pictures",
                    { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    size = ButtonSize.Small,
                )
                AnimatedVisibility(running) { ModeToggle(steer) { steer = it } }
                Spacer(Modifier.weight(1f))
                when {
                    running && !ready && text.isBlank() && attachments.isEmpty() ->
                        IconButton(PhosphorIcons.Fill.Stop, "Stop the turn", onStop, variant = ButtonVariant.Danger, size = ButtonSize.Small, iconSize = 16.dp)
                    uploading -> Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                        LoadingSpinner(size = 18.dp, color = colors.muted)
                    }
                    else -> IconButton(
                        PhosphorIcons.Bold.ArrowUp,
                        if (running && !steer) "Queue" else "Send",
                        ::send,
                        variant = ButtonVariant.Primary,
                        size = ButtonSize.Small,
                        iconSize = 18.dp,
                        enabled = ready,
                    )
                }
            }
        }
    }
}

/** Queue (wait for the turn) or Steer (into the turn now), as two small segments. */
@Composable
private fun ModeToggle(steer: Boolean, onChange: (Boolean) -> Unit) {
    val colors = NeoTheme.colors
    Row(
        Modifier.clip(CircleShape).background(colors.sunken).padding(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Segment("Queue", PhosphorIcons.Regular.Queue, !steer) { onChange(false) }
        Segment("Steer", PhosphorIcons.Regular.Lightning, steer) { onChange(true) }
    }
}

@Composable
private fun Segment(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, selected: Boolean, onClick: () -> Unit) {
    val colors = NeoTheme.colors
    Row(
        Modifier
            .clip(CircleShape)
            .background(if (selected) colors.surface else colors.sunken)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val tint = if (selected) colors.text else colors.muted
        Icon(icon, null, size = 14.dp, tint = tint)
        Text(label, style = NeoTypography.Caption, color = tint)
    }
}

@Composable
private fun Thumbnail(attachment: Attachment, onRemove: () -> Unit) {
    val colors = NeoTheme.colors
    Box(Modifier.size(64.dp)) {
        AsyncImage(
            model = attachment.local,
            contentDescription = null,
            modifier = Modifier.size(64.dp).clip(RoundedCornerShape(12.dp)).background(colors.sunken),
            contentScale = ContentScale.Crop,
        )
        if (attachment.path == null) {
            Box(
                Modifier.size(64.dp).clip(RoundedCornerShape(12.dp)).background(colors.canvas.copy(alpha = 0.6f)),
                contentAlignment = Alignment.Center,
            ) {
                if (attachment.failed) Text("Failed", style = NeoTypography.Caption, color = colors.danger)
                else LoadingSpinner(size = 18.dp, color = colors.muted)
            }
        }
        Box(
            Modifier.align(Alignment.TopEnd).padding(3.dp).size(20.dp).clip(CircleShape).background(colors.fill).clickable(onClick = onRemove),
            contentAlignment = Alignment.Center,
        ) { Icon(PhosphorIcons.Bold.X, "Remove", size = 11.dp, tint = colors.onFill) }
    }
}

/** Messages queued behind the running turn, oldest first. */
@Composable
private fun Waiting(waiting: List<WaitingInput>) {
    val colors = NeoTheme.colors
    Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        waiting.forEach { input ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(PhosphorIcons.Regular.Queue, "Queued", size = 14.dp, tint = colors.faint)
                Text(
                    input.text.ifBlank { "Pictures" },
                    Modifier.weight(1f),
                    style = NeoTypography.Caption,
                    color = colors.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
