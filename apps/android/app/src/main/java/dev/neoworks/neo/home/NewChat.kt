// A new chat from the phone: an empty chat with the usual composer. Where it works (a project, a
// folder; none for a plain chat) and who answers (an agent) are two pills over it, each opening a
// sheet. Sending makes the session (session.create, without a folder when no project is picked:
// the computer starts it in its home directory), switches its agent with /harness when another one
// was picked (commands are inputs like any other), sends the message and opens the chat.
package dev.neoworks.neo.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import dev.neoworks.neo.ui.PageHeader
import dev.neoworks.neo.ui.PageTitle
import dev.neoworks.neo.ui.SectionTitle
import dev.neoworks.neo.ui.aboveTabs
import dev.neoworks.neo.ui.sheetColor
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Bold
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.bold.Check
import com.adamglin.phosphoricons.regular.CaretDown
import com.adamglin.phosphoricons.regular.Folder
import com.adamglin.phosphoricons.regular.List
import com.adamglin.phosphoricons.regular.Desktop
import dev.neoworks.neo.bus.BusState
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import dev.neoworks.neo.NeoApp
import dev.neoworks.neo.protocol.HarnessInfo
import dev.neoworks.neo.protocol.Incoming
import dev.neoworks.neo.protocol.Outgoing
import dev.neoworks.neo.session.Composer
import dev.neoworks.neo.sessions.isHome
import dev.neoworks.neo.sessions.projectName
import dev.neoworks.neo.sessions.sidebar
import dev.neoworks.ui.Icon
import dev.neoworks.neo.ui.HarnessIcon
import dev.neoworks.ui.IconButton
import dev.neoworks.ui.LoadingSpinner
import dev.neoworks.ui.NeoTheme
import dev.neoworks.ui.Text
import dev.neoworks.ui.tokens.NeoTypography
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun NewChatScreen(
    onCreated: (String) -> Unit,
    /** Shared from another app: put in the input once. */
    share: Shared? = null,
    onShareTaken: () -> Unit = {},
) {
    val app = LocalContext.current.applicationContext as NeoApp
    val colors = NeoTheme.colors
    val sessions by app.sessionStore.sessions.collectAsStateWithLifecycle()
    val picked by app.places.project.collectAsStateWithLifecycle()
    val projects = remember(sessions) { sidebar(sessions, emptySet(), null).projects }
    // The project the chat works in: a share's, else the one picked in the sidebar, else none.
    var cwd by rememberSaveable { mutableStateOf(share?.cwd ?: picked ?: "") }
    var harness by rememberSaveable { mutableStateOf<String?>(null) }
    // The computer the chat is made on: the share's, else the one the project is on, else any.
    val machines by app.machines.list.collectAsStateWithLifecycle()
    fun machineOfCwd(c: String): String? =
        sessions.firstOrNull { it.cwd.trimEnd('/') == c.trim().trimEnd('/') }?.let { app.machines.of(it.id)?.id }
    var machineId by rememberSaveable { mutableStateOf(share?.machine ?: machineOfCwd(cwd) ?: app.machines.any?.id) }
    val machine = machines.firstOrNull { it.id == machineId } ?: machines.firstOrNull()
    var harnesses by remember { mutableStateOf<List<HarnessInfo>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var sheet by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    // What the computer can run chats on (picking another computer asks it).
    LaunchedEffect(machine?.id) {
        val bus = machine?.bus ?: return@LaunchedEffect
        val reply = runCatching { bus.request { Outgoing.harnessesList(it) } }.getOrNull()
        harnesses = (reply as? Incoming.Harnesses)?.harnesses.orEmpty().filter { it.installed }
    }
    // A share that says where (an issue from GitHub's page) picks it, on an open screen too.
    LaunchedEffect(share?.cwd) { share?.cwd?.let { cwd = it } }

    // None for a plain chat (or a path typed half way): the computer starts it in its home directory.
    val project = cwd.trim().takeIf { it.startsWith("/") && !isHome(it) }
    fun start(text: String, images: List<String>) {
        busy = true
        error = null
        scope.launch {
            runCatching {
                val on = machine ?: error("no computer is paired")
                val bus = on.bus
                val created = bus.request { Outgoing.sessionCreate(it, project) } as Incoming.SessionCreated
                val id = created.session.id
                // Its screen opens before the computer's list has it.
                app.machines.place(id, on.id)
                val agent = harness
                if (agent != null && agent != created.session.harness) {
                    bus.request { Outgoing.sessionInput(it, id, "/harness $agent") }
                }
                app.notifier.prompted(id)
                bus.request { Outgoing.sessionInput(it, id, text, images = images) }
                id
            }.onSuccess(onCreated).onFailure {
                error = it.message ?: "the desktop didn't start the chat"
                busy = false
            }
        }
    }

    val agentTitle = harnesses.firstOrNull { it.name == harness }?.title ?: "Default agent"

    Column(Modifier.fillMaxSize().background(colors.canvas).aboveTabs()) {
        Box(Modifier.statusBarsPadding()) {
            PageHeader(start = { Text("New chat", Modifier.padding(start = 8.dp), style = SectionTitle) })
        }
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                .background(sheetColor()),
        ) {
        Column(
            Modifier.weight(1f).fillMaxWidth().padding(horizontal = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (busy) {
                LoadingSpinner(color = colors.muted)
            } else {
                Text("What can I help with?", style = PageTitle.copy(textAlign = TextAlign.Center))
                // Wraps when the computer, project and agent don't fit on one line.
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill(PhosphorIcons.Regular.Folder, project?.let(::projectName) ?: "No project") { sheet = "project" }
                    if (machines.size > 1) Pill(PhosphorIcons.Regular.Desktop, machine?.name ?: "Computer") { sheet = "computer" }
                    if (harnesses.isNotEmpty()) Pill(null, agentTitle, harness) { sheet = "agent" }
                }
                error?.let { Text(it, style = NeoTypography.Caption.copy(textAlign = TextAlign.Center), color = colors.danger) }
            }
        }
        Composer(
            session = "new",
            machine = machine?.id,
            running = false,
            waiting = emptyList(),
            onSend = { text, _, images -> start(text, images) },
            onStop = {},
            transcribe = { audio, format ->
                val bus = machine?.bus
                (runCatching { bus?.request { Outgoing.speechTranscribe(it, audio, format) } }.getOrNull() as? Incoming.SpeechText)?.text
            },
            incoming = share,
            onIncomingTaken = onShareTaken,
        )
        }
    }

    when (sheet) {
        "project" -> ModalBottomSheet(onDismissRequest = { sheet = null }, containerColor = colors.canvas) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
                SheetTitle("Project")
                Choice("No project", "Just a chat, not tied to a folder", project == null) {
                    cwd = ""
                    sheet = null
                }
                projects.forEach { p ->
                    val on = machineOfCwd(p.cwd)
                    val where = if (machines.size > 1) listOfNotNull(machines.firstOrNull { it.id == on }?.name, p.cwd).joinToString(" · ") else p.cwd
                    Choice(p.name, where, cwd.trim().trimEnd('/') == p.cwd) {
                        on?.let { machineId = it }
                        cwd = p.cwd
                        sheet = null
                    }
                }
                PathField(cwd, { cwd = it }) { sheet = null }
            }
        }
        "computer" -> ModalBottomSheet(onDismissRequest = { sheet = null }, containerColor = colors.canvas) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
                SheetTitle("Computer")
                machines.forEach { m ->
                    val state by m.bus.state.collectAsStateWithLifecycle()
                    Choice(m.name, if (state is BusState.Connected) "Connected" else "Not connected", m.id == machine?.id) {
                        machineId = m.id
                        harness = null
                        sheet = null
                    }
                }
            }
        }
        "agent" -> ModalBottomSheet(onDismissRequest = { sheet = null }, containerColor = colors.canvas) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
                SheetTitle("Agent")
                Choice("Default agent", "The one the desktop starts chats with", harness == null) {
                    harness = null
                    sheet = null
                }
                harnesses.forEach { h ->
                    Choice(h.title, null, harness == h.name, h.name) {
                        harness = h.name
                        sheet = null
                    }
                }
            }
        }
    }
}

@Composable
private fun Pill(icon: ImageVector?, label: String, harness: String? = null, onClick: () -> Unit) {
    val colors = NeoTheme.colors
    Row(
        Modifier
            .widthIn(max = 220.dp)
            .clip(CircleShape)
            .background(colors.surface)
            .border(1.dp, colors.line, CircleShape)
            .clickable(onClick = onClick)
            .padding(start = 12.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        icon?.let { Icon(it, null, size = 15.dp, tint = colors.muted) }
        HarnessIcon(harness, size = 15.dp, tint = colors.muted)
        Text(
            label,
            Modifier.weight(1f, fill = false),
            style = NeoTypography.Caption.copy(fontWeight = FontWeight.Medium),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Icon(PhosphorIcons.Regular.CaretDown, null, size = 12.dp, tint = colors.faint)
    }
}

@Composable
private fun SheetTitle(title: String) {
    Text(
        title,
        Modifier.padding(start = 20.dp, end = 20.dp, bottom = 8.dp),
        style = NeoTypography.Body.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
    )
}

@Composable
private fun Choice(title: String, detail: String?, selected: Boolean, harness: String? = null, onClick: () -> Unit) {
    val colors = NeoTheme.colors
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        HarnessIcon(harness, size = 20.dp, tint = colors.text)
        Column(Modifier.weight(1f)) {
            Text(title, style = NeoTypography.Body.copy(fontWeight = FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
            detail?.let {
                Text(it, style = NeoTypography.Caption, color = colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (selected) Icon(PhosphorIcons.Bold.Check, "Picked", size = 16.dp, tint = colors.accent)
    }
}

/** Any directory on the desktop, for a project no chat has worked in yet. */
@Composable
private fun PathField(value: String, onChange: (String) -> Unit, onDone: () -> Unit) {
    val colors = NeoTheme.colors
    val style = NeoTypography.BodySmall.copy(fontFamily = NeoTheme.fontFamilies.mono, color = colors.text)
    BasicTextField(
        value = value,
        onValueChange = onChange,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 12.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(colors.surface)
            .border(1.dp, colors.line, RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        textStyle = style,
        cursorBrush = SolidColor(colors.accent),
        singleLine = true,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        decorationBox = { field ->
            Box {
                if (value.isEmpty()) Text("/path/on/your/desktop", style = style.copy(color = colors.faint))
                field()
            }
        },
    )
}
