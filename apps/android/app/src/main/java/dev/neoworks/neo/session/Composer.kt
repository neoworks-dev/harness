// The message input: a field that grows with what is typed, pictures to attach, and one main
// button that is Send, or Stop while a turn runs and nothing is typed. While a turn runs, a
// message either waits for the turn to end (queue) or goes into it now (steer).
package dev.neoworks.neo.session

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.core.content.ContextCompat
import com.adamglin.phosphoricons.fill.Microphone
import com.adamglin.phosphoricons.fill.Headphones
import com.adamglin.phosphoricons.regular.Headphones
import com.adamglin.phosphoricons.regular.Microphone
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.delay
import dev.neoworks.neo.protocol.SlashCommand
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.content.MediaType
import androidx.compose.foundation.content.consume
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.content.hasMediaType
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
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
import com.adamglin.phosphoricons.regular.ShieldCheck
import com.adamglin.phosphoricons.regular.Eye
import com.adamglin.phosphoricons.regular.PencilSimple
import com.adamglin.phosphoricons.regular.FastForward
import com.adamglin.phosphoricons.regular.CaretUp
import com.adamglin.phosphoricons.bold.Check
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.DropdownMenu
import androidx.compose.ui.graphics.vector.ImageVector
import dev.neoworks.neo.NeoApp
import dev.neoworks.neo.protocol.ScheduledPrompt
import dev.neoworks.neo.protocol.WaitingInput
import dev.neoworks.neo.schedule.ScheduleSheet
import dev.neoworks.neo.schedule.ScheduledRow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import com.adamglin.phosphoricons.regular.Plus
import com.adamglin.phosphoricons.regular.Waveform
import com.adamglin.phosphoricons.bold.Waveform
import dev.neoworks.neo.ui.pressable
import dev.neoworks.neo.protocol.ConfigOption
import com.adamglin.phosphoricons.regular.Brain
import dev.neoworks.ui.ButtonSize
import dev.neoworks.ui.neoShadow
import dev.neoworks.ui.ButtonVariant
import dev.neoworks.ui.Icon
import dev.neoworks.ui.IconButton
import dev.neoworks.ui.LoadingSpinner
import dev.neoworks.ui.NeoTheme
import dev.neoworks.ui.Text
import dev.neoworks.ui.tokens.NeoTypography
import kotlinx.coroutines.launch
import androidx.compose.runtime.LaunchedEffect
import dev.neoworks.neo.home.Shared

/** How long after a turn ends the reply is read: its last message may still be arriving. */
private const val REPLY_SETTLE_MS = 600L

/** A picture picked on the phone: shown from [local] at once, sent as [path] once it is on the desktop. */
private class Attachment(val local: Uri) {
    var path by mutableStateOf<String?>(null)
    var failed by mutableStateOf(false)
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun Composer(
    session: String,
    /** The computer a chat not made yet will be on (a new chat); else the session's. */
    machine: String? = null,
    running: Boolean,
    waiting: List<WaitingInput>,
    onSend: (text: String, steer: Boolean, images: List<String>) -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
    /** The session's harness's own slash commands, for the / menu. */
    commands: List<SlashCommand> = emptyList(),
    /** Writes out a recording (base64, format); null when it failed. */
    transcribe: suspend (String, String) -> String? = { _, _ -> null },
    /** The approvals mode (ask, review, edits, auto); null hides the picker. */
    approvals: String? = null,
    onApprovals: (String) -> Unit = {},
    /** The agent's effort and the levels it takes; null hides the picker. */
    effort: ConfigOption? = null,
    onEffort: (String) -> Unit = {},
    /** Takes the user's queued messages back out of the queue, oldest first. */
    unqueue: (suspend () -> List<String>)? = null,
    /** Shared from another app: its text goes in the field and its pictures are attached, once. */
    incoming: Shared? = null,
    onIncomingTaken: () -> Unit = {},
    /** What the agent's latest reply says, as speech (see [spokenReply]); read when a turn ends in hands-free mode. */
    replyText: () -> String = { "" },
    /** What waits to be sent to this chat later, the next due first. */
    scheduled: List<ScheduledPrompt> = emptyList(),
    /** Sends the text later: at the time (Unix ms), or null when this turn ends. Null hides it: a long press on Send does nothing. */
    onSchedule: ((text: String, at: Long?) -> Unit)? = null,
    onCancelScheduled: (String) -> Unit = {},
) {
    val colors = NeoTheme.colors
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val app = context.applicationContext as NeoApp
    // The computer the chat is on; a new chat's, the one it will be made on.
    val assets = remember(session, machine) { machine?.let { app.machines.byId(it)?.assets } ?: app.assetsOf(session) }
    val scope = rememberCoroutineScope()
    val field = rememberSaveable(session, saver = TextFieldState.Saver) { TextFieldState() }
    val text = field.text.toString()
    var steer by rememberSaveable(session) { mutableStateOf(false) }
    val attachments = remember(session) { mutableStateListOf<Attachment>() }
    val suggestions = remember(text, commands) { slashSuggestions(text, commands).take(6) }

    val recorder = remember { Recorder(context) }
    var recording by remember { mutableStateOf(false) }
    var transcribing by remember { mutableStateOf(false) }
    DisposableEffect(recorder) { onDispose { recorder.stopQuietly() } }
    fun startRecording() {
        if (runCatching { recorder.start() }.isSuccess) {
            recording = true
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        }
    }
    fun stopRecording() {
        recording = false
        val audio = recorder.stop() ?: return
        transcribing = true
        scope.launch {
            val heard = transcribe(audio, "ogg")
            transcribing = false
            if (!heard.isNullOrBlank()) {
                val now = field.text.toString()
                field.setTextAndPlaceCursorAtEnd(if (now.isBlank()) heard.trim() else now.trimEnd() + " " + heard.trim())
            }
        }
    }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startRecording()
    }

    // Hands-free: the reply is read aloud when the turn ends, then the phone listens and sends what
    // is said after a pause. Off with the chat (or the app) leaving the screen.
    val latestSend by rememberUpdatedState(onSend)
    val latestTranscribe by rememberUpdatedState(transcribe)
    val handsFree = remember(session) {
        HandsFree(context, scope, recorder, { audio, format -> latestTranscribe(audio, format) }, send = { latestSend(it, false, emptyList()) })
    }
    DisposableEffect(handsFree) { onDispose { handsFree.release() } }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { handsFree.disable() }
    val latestReply by rememberUpdatedState(replyText)
    var wasRunning by remember(session) { mutableStateOf(running) }
    LaunchedEffect(running) {
        val was = wasRunning
        wasRunning = running
        if (running && !was) handsFree.turnStarted()
        if (!running && was && handsFree.on) {
            // The last of the reply is still arriving as the session's state changes.
            delay(REPLY_SETTLE_MS)
            handsFree.turnEnded(latestReply())
        }
    }
    val askHandsFree = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) handsFree.enable(listen = !running)
    }
    fun toggleHandsFree() {
        when {
            handsFree.on -> handsFree.disable()
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED ->
                handsFree.enable(listen = !running)
            else -> askHandsFree.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
    fun toggleMic() {
        when {
            handsFree.on -> handsFree.tapMic()
            recording -> stopRecording()
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED -> startRecording()
            else -> askMic.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    // Picked or pasted (the clipboard, a keyboard's image): read at once, while the grant holds.
    fun attach(uris: List<Uri>) {
        for (uri in uris) {
            val attachment = Attachment(uri)
            attachments += attachment
            scope.launch {
                runCatching {
                    val resolver = context.contentResolver
                    val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: error("unreadable")
                    (assets ?: error("not connected")).upload(bytes, uri.lastPathSegment, resolver.getType(uri)).path
                }.onSuccess { attachment.path = it }.onFailure { attachment.failed = true }
            }
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(4)) { attach(it) }
    LaunchedEffect(incoming) {
        val shared = incoming ?: return@LaunchedEffect
        if (shared.text.isNotEmpty()) {
            val before = field.text.toString()
            field.setTextAndPlaceCursorAtEnd(if (before.isBlank()) shared.text else "$before\n${shared.text}")
        }
        attach(shared.images)
        onIncomingTaken()
    }

    val uploading = attachments.any { it.path == null && !it.failed }
    val ready = (text.isNotBlank() || attachments.any { it.path != null }) && !uploading
    fun send() {
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onSend(text.trim(), running && steer, attachments.mapNotNull { it.path })
        field.clearText()
        attachments.clear()
        steer = false
    }

    // Held on Send: what is typed goes later, at a time picked in a sheet. Not with pictures: the
    // daemon keeps only the text.
    var scheduling by remember { mutableStateOf(false) }
    val canSchedule = onSchedule != null && ready && attachments.isEmpty()
    fun scheduleAt(at: Long?) {
        scheduling = false
        onSchedule?.invoke(text.trim(), at)
        field.clearText()
        steer = false
    }

    Column(
        // No fill of its own: it floats over the chat's bottom.
        modifier.fillMaxWidth().navigationBarsPadding().padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (scheduling) ScheduleSheet(text.trim(), running, onPick = ::scheduleAt, onDismiss = { scheduling = false })
        if (suggestions.isNotEmpty()) SlashMenu(suggestions) { field.setTextAndPlaceCursorAtEnd("/${it.name} ") }
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(28.dp))
                .background(colors.surface)
                .border(1.dp, colors.line, RoundedCornerShape(28.dp)),
        ) {
            if (waiting.isNotEmpty()) {
                // Edit takes the user's queued messages back into the field, after what is typed.
                val edit: (() -> Unit)? = unqueue?.takeIf { waiting.any { it.agent == null } }?.let { take ->
                    {
                        scope.launch {
                            val texts = take().filter { it.isNotBlank() }
                            if (texts.isEmpty()) return@launch
                            val typed = field.text.toString().trim()
                            field.setTextAndPlaceCursorAtEnd((listOf(typed).filter { it.isNotEmpty() } + texts).joinToString("\n\n"))
                        }
                    }
                }
                Waiting(waiting, edit)
            }
            ScheduledRow(scheduled, onCancelScheduled)
            if (attachments.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, top = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    attachments.forEach { attachment -> Thumbnail(attachment) { attachments.remove(attachment) } }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(8.dp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                PillButton(
                    PhosphorIcons.Regular.Plus,
                    "Attach pictures",
                    { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    fill = colors.sunken,
                    tint = colors.text,
                )
            BasicTextField(
                state = field,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = PILL_BUTTON)
                    .contentReceiver { content ->
                        if (!content.hasMediaType(MediaType.Image)) return@contentReceiver content
                        val uris = mutableListOf<Uri>()
                        val rest = content.consume { item -> item.uri?.let { uris += it } != null }
                        attach(uris)
                        rest
                    }
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                textStyle = NeoTypography.Body.copy(fontFamily = NeoTheme.fontFamilies.sans, color = colors.text),
                cursorBrush = SolidColor(colors.accent),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 8),
                decorator = { inner ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (text.isEmpty()) {
                            Text(
                                when {
                                    handsFree.phase == HandsFreePhase.Listening -> "Listening… tap the mic to send"
                                    handsFree.phase == HandsFreePhase.Speaking -> "Reading the reply… tap the mic to answer"
                                    handsFree.phase == HandsFreePhase.Sending -> "Writing out what you said…"
                                    handsFree.on -> if (running) "Hands-free: waiting for the reply" else "Hands-free: tap the mic"
                                    recording -> "Listening… tap the mic to stop"
                                    transcribing -> "Writing out what you said…"
                                    !running -> "Ask neo"
                                    steer -> "Tell the running turn…"
                                    else -> "For after this turn…"
                                },
                                style = NeoTypography.Body,
                                color = colors.faint,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        inner()
                    }
                },
            )
                val listening = recording || handsFree.phase == HandsFreePhase.Listening
                if (transcribing || handsFree.phase == HandsFreePhase.Sending) {
                    Box(Modifier.size(PILL_BUTTON), contentAlignment = Alignment.Center) { LoadingSpinner(size = 18.dp, color = colors.muted) }
                } else {
                    PillButton(
                        if (listening) PhosphorIcons.Fill.Microphone else PhosphorIcons.Regular.Microphone,
                        if (listening) "Stop recording" else "Speak",
                        ::toggleMic,
                        fill = if (listening) colors.dangerSoft else colors.sunken,
                        tint = if (listening) colors.danger else colors.text,
                    )
                }
                // One round ink button, as Claude's: Send with something to send, Stop while a turn
                // runs, else hands-free.
                when {
                    uploading -> Box(Modifier.size(PILL_BUTTON), contentAlignment = Alignment.Center) {
                        LoadingSpinner(size = 18.dp, color = colors.muted)
                    }
                    ready -> PillButton(
                        PhosphorIcons.Bold.ArrowUp,
                        if (running && !steer) "Queue" else "Send",
                        ::send,
                        fill = colors.fill,
                        tint = colors.onFill,
                        onLongClick = if (canSchedule) ({ scheduling = true }) else null,
                    )
                    running -> PillButton(PhosphorIcons.Fill.Stop, "Stop the turn", onStop, fill = colors.fill, tint = colors.onFill)
                    else -> PillButton(
                        if (handsFree.on) PhosphorIcons.Bold.Waveform else PhosphorIcons.Regular.Waveform,
                        if (handsFree.on) "Turn hands-free off" else "Hands-free: read replies aloud and listen",
                        ::toggleHandsFree,
                        fill = if (handsFree.on) colors.success else colors.fill,
                        tint = colors.onFill,
                    )
                }
            }
            // The options, always in sight under the field: the approvals mode, Queue or Steer while a
            // turn runs, and a way out of hands-free while it is on (the ink button is Stop then).
            if (effort != null || approvals != null || running || handsFree.on) Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 8.dp, end = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (effort != null) EffortPicker(effort, onEffort)
                if (approvals != null) ApprovalsPicker(approvals, onApprovals, compact = false)
                if (running) ModeToggle(steer) { steer = it }
                if (handsFree.on) {
                    IconButton(PhosphorIcons.Fill.Headphones, "Turn hands-free off", ::toggleHandsFree, variant = ButtonVariant.Surface, size = ButtonSize.Small)
                }
            }
        }
    }
}

/** The size of the round buttons in the input, and so the height of its single line. */
private val PILL_BUTTON = 40.dp

/** A round button in the input's pill. */
@Composable
private fun PillButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    fill: Color,
    tint: Color,
    onLongClick: (() -> Unit)? = null,
) {
    Box(
        Modifier
            .size(PILL_BUTTON)
            .pressable(onClick, onLongClick)
            .clip(CircleShape)
            .background(fill)
            .semantics {
                contentDescription = label
                role = Role.Button
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, size = 20.dp, tint = tint)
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
        // Only the picked one is named: the row keeps room for the rest of the bar.
        Icon(icon, if (selected) null else label, size = 14.dp, tint = tint)
        if (selected) Text(label, style = NeoTypography.Caption, color = tint)
    }
}

private class Approval(val value: String, val label: String, val description: String, val icon: ImageVector)

private val APPROVALS = listOf(
    Approval("ask", "Ask", "Edits are previewed first; commands ask", PhosphorIcons.Regular.ShieldCheck),
    Approval("review", "Review", "Each edit is written, then kept or reverted", PhosphorIcons.Regular.Eye),
    Approval("edits", "Edits", "Edits go ahead, reviewed after the turn; commands ask", PhosphorIcons.Regular.PencilSimple),
    Approval("auto", "Auto", "Nothing asks", PhosphorIcons.Regular.FastForward),
)

/** What the agents ask before they act, as a chip that opens the four modes. */
@Composable
private fun EffortPicker(option: ConfigOption, onPick: (String) -> Unit) {
    val colors = NeoTheme.colors
    var open by remember { mutableStateOf(false) }
    val current = option.values.firstOrNull { it.value == option.current }
    Box {
        Row(
            Modifier
                .clip(CircleShape)
                .background(colors.sunken)
                .clickable { open = true }
                .padding(start = 10.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(PhosphorIcons.Regular.Brain, null, size = 14.dp, tint = colors.text)
            Text(current?.name ?: option.current ?: "Effort", style = NeoTypography.Caption.copy(fontWeight = FontWeight.Medium))
            Icon(PhosphorIcons.Regular.CaretUp, null, size = 10.dp, tint = colors.faint)
        }
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            containerColor = colors.surface,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, colors.line),
        ) {
            Text("Effort", Modifier.padding(horizontal = 14.dp, vertical = 6.dp), style = NeoTypography.Caption, color = colors.muted)
            option.values.forEach { value ->
                val picked = value.value == option.current
                Row(
                    Modifier
                        .widthIn(min = 200.dp, max = 300.dp)
                        .clickable {
                            open = false
                            if (!picked) onPick(value.value)
                        }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(value.name, style = NeoTypography.BodySmall.copy(fontWeight = FontWeight.Medium))
                        value.description?.let { Text(it, style = NeoTypography.Caption, color = colors.muted) }
                    }
                    if (picked) Icon(PhosphorIcons.Bold.Check, "Current", size = 14.dp, tint = colors.accent)
                }
            }
        }
    }
}

@Composable
private fun ApprovalsPicker(current: String, onPick: (String) -> Unit, compact: Boolean = false) {
    val colors = NeoTheme.colors
    var open by remember { mutableStateOf(false) }
    val mode = APPROVALS.firstOrNull { it.value == current } ?: APPROVALS.first()
    Box {
        Row(
            Modifier
                .clip(CircleShape)
                .background(if (mode.value == "auto") colors.warningSoft else colors.sunken)
                .clickable { open = true }
                .padding(start = 10.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            val tint = if (mode.value == "auto") colors.warning else colors.text
            Icon(mode.icon, if (compact) mode.label else null, size = 14.dp, tint = tint)
            if (!compact) Text(mode.label, style = NeoTypography.Caption.copy(fontWeight = FontWeight.Medium), color = tint)
            Icon(PhosphorIcons.Regular.CaretUp, null, size = 10.dp, tint = colors.faint)
        }
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            containerColor = colors.surface,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, colors.line),
        ) {
            APPROVALS.forEach { option ->
                Row(
                    Modifier
                        .widthIn(min = 240.dp, max = 300.dp)
                        .clickable {
                            open = false
                            if (option.value != current) onPick(option.value)
                        }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(option.icon, null, size = 16.dp, tint = if (option.value == current) colors.accent else colors.muted)
                    Column(Modifier.weight(1f)) {
                        Text(option.label, style = NeoTypography.BodySmall.copy(fontWeight = FontWeight.Medium))
                        Text(option.description, style = NeoTypography.Caption, color = colors.muted)
                    }
                    if (option.value == current) Icon(PhosphorIcons.Bold.Check, "Current", size = 14.dp, tint = colors.accent)
                }
            }
        }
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

/** The / menu above the field: a command's name, its arguments and what it does. */
@Composable
private fun SlashMenu(commands: List<SlashCommand>, onPick: (SlashCommand) -> Unit) {
    val colors = NeoTheme.colors
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(colors.surface).border(1.dp, colors.line, RoundedCornerShape(18.dp)).padding(vertical = 4.dp),
    ) {
        commands.forEach { command ->
            Row(
                Modifier.fillMaxWidth().clickable { onPick(command) }.padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("/${command.name}", style = NeoTypography.BodySmall.copy(fontFamily = NeoTheme.fontFamilies.mono, fontWeight = FontWeight.Medium))
                command.hint?.let { Text(it, style = NeoTypography.Caption.copy(fontFamily = NeoTheme.fontFamilies.mono), color = colors.faint, maxLines = 1) }
                Text(
                    command.description.orEmpty(),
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

/** Messages queued behind the running turn, oldest first, at the top of the composer; [onEdit] takes them back. */
@Composable
private fun Waiting(waiting: List<WaitingInput>, onEdit: (() -> Unit)?) {
    val colors = NeoTheme.colors
    Column(Modifier.fillMaxWidth().background(colors.sunken.copy(alpha = 0.5f))) {
        Row(
            Modifier.fillMaxWidth().padding(start = 18.dp, end = 6.dp, top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(PhosphorIcons.Regular.Queue, null, size = 13.dp, tint = colors.faint)
            Text(
                if (waiting.size == 1) "Queued for after this turn" else "${waiting.size} queued for after this turn",
                Modifier.weight(1f).padding(start = 6.dp),
                style = NeoTypography.Caption,
                color = colors.faint,
            )
            if (onEdit != null) {
                Row(
                    Modifier.clip(CircleShape).clickable(onClick = onEdit).padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(PhosphorIcons.Regular.PencilSimple, null, size = 13.dp, tint = colors.accent)
                    Text("Edit", style = NeoTypography.Caption.copy(fontWeight = FontWeight.Medium), color = colors.accent)
                }
            }
        }
        Column(
            Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 2.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            waiting.forEach { input ->
                Text(
                    (input.agent?.let { "$it: " } ?: "") + input.text.ifBlank { "Pictures" },
                    style = NeoTypography.BodySmall,
                    color = colors.muted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Box(Modifier.fillMaxWidth().heightIn(min = 1.dp, max = 1.dp).background(colors.line))
    }
}
