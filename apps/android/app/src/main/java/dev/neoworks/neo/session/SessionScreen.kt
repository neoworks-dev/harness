package dev.neoworks.neo.session

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.DropdownMenu
import com.adamglin.phosphoricons.regular.DotsThreeVertical
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Bold
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.bold.ArrowDown
import com.adamglin.phosphoricons.bold.Check
import com.adamglin.phosphoricons.bold.Question
import com.adamglin.phosphoricons.bold.X
import com.adamglin.phosphoricons.regular.GitDiff
import com.adamglin.phosphoricons.regular.GithubLogo
import com.adamglin.phosphoricons.regular.TerminalWindow
import com.adamglin.phosphoricons.regular.List
import com.adamglin.phosphoricons.regular.SlidersHorizontal
import com.adamglin.phosphoricons.regular.Brain
import com.adamglin.phosphoricons.regular.CaretDown
import com.adamglin.phosphoricons.regular.CaretRight
import com.adamglin.phosphoricons.regular.SquaresFour
import com.adamglin.phosphoricons.regular.Terminal
import dev.neoworks.neo.NeoApp
import dev.neoworks.neo.bus.BusState
import dev.neoworks.neo.bus.Reconnect
import dev.neoworks.neo.protocol.ContextBreakdown
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.runtime.staticCompositionLocalOf
import com.adamglin.phosphoricons.regular.Copy
import com.adamglin.phosphoricons.regular.GitBranch
import com.adamglin.phosphoricons.regular.PencilSimple
import dev.neoworks.neo.home.Shared
import dev.neoworks.neo.protocol.SessionUsage
import dev.neoworks.neo.protocol.TextComponent
import dev.neoworks.neo.protocol.ViewItem
import dev.neoworks.neo.sessions.projectName
import dev.neoworks.neo.ui.render.LocalRenderEnv
import dev.neoworks.neo.ui.render.OverlayHost
import dev.neoworks.neo.home.LocalSidebarDocked
import dev.neoworks.ui.GlassBackdrop
import dev.neoworks.ui.glass
import dev.neoworks.neo.ui.render.RenderComponent
import dev.neoworks.neo.ui.render.RenderEnv
import dev.neoworks.neo.ui.render.plainText
import dev.neoworks.neo.ui.render.takesNote
import dev.neoworks.ui.ButtonSize
import dev.neoworks.ui.ButtonVariant
import dev.neoworks.ui.Icon
import dev.neoworks.ui.Button
import dev.neoworks.ui.IconButton
import dev.neoworks.ui.LoadingSpinner
import dev.neoworks.ui.NeoTheme
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import dev.neoworks.neo.ui.RoundButton
import dev.neoworks.neo.ui.sheetColor
import dev.neoworks.neo.ui.aboveTabs
import dev.neoworks.neo.protocol.ConfigOption
import dev.neoworks.ui.StatusBadge
import dev.neoworks.ui.StatusTone
import dev.neoworks.ui.Text
import dev.neoworks.ui.tokens.NeoRadius
import dev.neoworks.ui.tokens.NeoTypography
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** One session as a chat: the newest at the bottom, the composer under it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionScreen(
    viewModel: SessionViewModel,
    onOpenAgent: (SubagentRun) -> Unit = {},
    /** Opens the GitHub page of the folder the chat works in. */
    onOpenGithub: (cwd: String) -> Unit = {},
    /** Opens the chat's terminals; null where there are none to open. */
    onOpenTerminal: (() -> Unit)? = null,
    /** Opens another chat (a branch of this one). */
    onOpenChat: (String) -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // No notifications for the session the user is looking at.
    dev.neoworks.neo.notify.ForegroundSession(state.id)
    val context = LocalContext.current
    val app = context.applicationContext as NeoApp
    val assets = remember(state.id) { app.assetsOf(state.id) }
    // Issues and pull requests sent from GitHub's page, for the input.
    val drafts by app.drafts.flow.collectAsStateWithLifecycle()
    val draft = drafts[state.id]
    val imageUrl: suspend (String) -> String? = remember(assets) { { src -> assets?.imageUrl(src) } }
    val snackbar = remember { SnackbarHostState() }
    var showPanels by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showChanges by remember { mutableStateOf(false) }

    val info = state.info
    val view = state.view
    val running = info?.running == true
    val surfaces = remember(view?.surfaces) { view?.surfaces?.values?.toList().orEmpty() }
    val bottom = surfaces.filter { it.place == "bottom" }
    val panels = surfaces.filter { it.place != "bottom" }

    // The agent's effort, for the input's picker: asked when the chat opens, its agent changes or
    // the agent sheet closes (where it can be set too).
    var effort by remember(state.id) { mutableStateOf<ConfigOption?>(null) }
    LaunchedEffect(state.id, info?.harness, showSettings, state.connection is BusState.Connected) {
        if (showSettings || state.connection !is BusState.Connected) return@LaunchedEffect
        val harnesses = runCatching { viewModel.settings() }.getOrNull() ?: return@LaunchedEffect
        val current = harnesses.firstOrNull { it.current } ?: harnesses.firstOrNull()
        effort = current?.options?.firstOrNull { it.category == "thought_level" && it.values.isNotEmpty() }
    }

    LaunchedEffect(state.error) {
        state.error?.let {
            snackbar.showSnackbar(it)
            viewModel.dismissError()
        }
    }

    Box(Modifier.fillMaxSize().background(NeoTheme.colors.canvas)) {
        Column(Modifier.fillMaxSize().aboveTabs()) {
            TopBar(
                title = info?.title ?: "Session",
                subtitle = listOfNotNull(info?.cwd?.let(::projectName), info?.harness).joinToString(" · "),
                usage = info?.usage,
                loadContext = viewModel::context,
                running = running,
                offline = state.connection !is BusState.Connected,
                panels = panels.isNotEmpty(),
                onPanels = { showPanels = true },
                changed = (info?.added ?: 0) + (info?.removed ?: 0) > 0,
                onChanges = { showChanges = true },
                onGithub = info?.cwd?.let { cwd -> { onOpenGithub(cwd) } },
                onTerminal = onOpenTerminal,
                onSettings = { showSettings = true },
            )
            OfflineStrip(state.connection, state.reconnect, viewModel::reconnectNow)
            // The chat on its sheet, the input floating over its bottom; the list leaves the
            // input's height under its newest row.
            var floating by remember { mutableStateOf(0.dp) }
            val density = LocalDensity.current
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                    .background(sheetColor()),
            ) {
                if (view == null) {
                    LoadingSpinner(Modifier.align(Alignment.Center), color = NeoTheme.colors.muted)
                } else {
                    // A diff or image opened full screen from a row is held here, not by the row.
                    // A branch opens at once, what the user said there back in its input.
                    val scope = rememberCoroutineScope()
                    val branch: (String) -> Unit = remember(viewModel) {
                        { ref ->
                            scope.launch {
                                val made = viewModel.branch(ref) ?: return@launch
                                // On this chat's computer, which may not have listed it yet.
                                app.machines.of(state.id)?.let { app.machines.place(made.session.id, it.id) }
                                made.draft?.let { app.drafts.put(made.session.id, Shared(it)) }
                                onOpenChat(made.session.id)
                            }
                        }
                    }
                    CompositionLocalProvider(LocalBranch provides branch) {
                        OverlayHost { Chat(state, viewModel, imageUrl, bottom = floating) }
                    }
                    // The browser the agent drives, live, while it does.
                    LiveOverlay(viewModel, Modifier.align(Alignment.TopEnd).padding(12.dp))
                }
                Column(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .onSizeChanged { floating = with(density) { it.height.toDp() } },
                ) {
            if (bottom.isNotEmpty()) {
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 280.dp).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    bottom.forEach { SurfaceCard(it, viewModel, imageUrl) }
                }
            }
            if (state.subagents.isNotEmpty()) AgentsStrip(state.subagents, onOpenAgent)
            Composer(
                session = state.id,
                running = running,
                waiting = info?.waiting.orEmpty(),
                onSend = { text, steer, images -> viewModel.send(text, steer, images) },
                onStop = viewModel::cancel,
                commands = info?.harness?.let { state.commands[it] }.orEmpty(),
                transcribe = viewModel::transcribe,
                approvals = info?.approvals,
                onApprovals = { viewModel.send("/approvals $it") },
                effort = effort,
                onEffort = { level ->
                    viewModel.send("/effort $level")
                    effort = effort?.copy(current = level)
                },
                unqueue = viewModel::unqueue,
                scheduled = info?.scheduled.orEmpty(),
                onSchedule = viewModel::schedule,
                onCancelScheduled = viewModel::cancelScheduled,
                incoming = draft,
                onIncomingTaken = { app.drafts.taken(state.id) },
                replyText = { spokenReply(state.view?.items.orEmpty()) },
            )
                }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 96.dp))
    }

    if (showPanels) {
        ModalBottomSheet(onDismissRequest = { showPanels = false }, containerColor = NeoTheme.colors.canvas) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                panels.forEach { SurfaceCard(it, viewModel, imageUrl) }
            }
        }
    }
    if (showSettings) {
        ModalBottomSheet(onDismissRequest = { showSettings = false }, containerColor = NeoTheme.colors.canvas) {
            SettingsSheet(viewModel) { command ->
                viewModel.send(command)
                showSettings = false
            }
        }
    }
    if (showChanges) {
        ModalBottomSheet(onDismissRequest = { showChanges = false }, containerColor = NeoTheme.colors.canvas) {
            // Asked of the daemon, which reads the whole chat; again as edits change the totals.
            ChangesSheet(info?.let { (it.added ?: 0) to (it.removed ?: 0) }, viewModel::changes, viewModel::change)
        }
    }
}

@Composable
private fun TopBar(
    title: String,
    subtitle: String,
    usage: SessionUsage?,
    loadContext: suspend () -> ContextBreakdown?,
    running: Boolean,
    offline: Boolean,
    panels: Boolean,
    onPanels: () -> Unit,
    changed: Boolean,
    onChanges: () -> Unit,
    /** Opens the chat's repository on GitHub; null while the chat's folder isn't known. */
    onGithub: (() -> Unit)?,
    /** Opens the chat's terminals (the agent's commands, shells on its computer). */
    onTerminal: (() -> Unit)?,
    onSettings: () -> Unit,
) {
    val colors = NeoTheme.colors
    Column(Modifier.fillMaxWidth().background(colors.canvas).statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f).padding(start = 8.dp)) {
                Text(
                    title,
                    style = NeoTypography.Body.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                // Where and on what, then what it used; the usage keeps its room, the rest shortens.
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (subtitle.isNotEmpty()) {
                        Text(
                            subtitle,
                            Modifier.weight(1f, fill = false),
                            style = NeoTypography.Caption,
                            color = colors.muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    UsageChip(usage, loadContext = loadContext)
                }
            }
            // Offline is the strip under the bar; then nothing here is live.
            if (running && !offline) {
                StatusBadge(tone = StatusTone.Green, modifier = Modifier.padding(vertical = 3.dp)) {
                    LoadingSpinner(size = 14.dp, thickness = 1.8f, color = colors.success, label = "Working")
                }
            }
            if (changed) RoundButton(PhosphorIcons.Regular.GitDiff, "Changed files", onChanges, size = 44.dp)
            RoundButton(PhosphorIcons.Regular.SlidersHorizontal, "Agent and model", onSettings, size = 44.dp)
            // The rarer pages behind one button: the title keeps its room with every button shown.
            if (panels || onGithub != null || onTerminal != null) {
                var more by remember { mutableStateOf(false) }
                Box {
                    RoundButton(PhosphorIcons.Regular.DotsThreeVertical, "More", { more = true }, size = 44.dp)
                    DropdownMenu(
                        expanded = more,
                        onDismissRequest = { more = false },
                        containerColor = colors.surface,
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, colors.line),
                    ) {
                        if (onTerminal != null) MoreRow(PhosphorIcons.Regular.TerminalWindow, "Terminal") { more = false; onTerminal() }
                        if (onGithub != null) MoreRow(PhosphorIcons.Regular.GithubLogo, "GitHub") { more = false; onGithub() }
                        if (panels) MoreRow(PhosphorIcons.Regular.SquaresFour, "Panels") { more = false; onPanels() }
                    }
                }
            }
        }
    }
}

@Composable
private fun MoreRow(icon: ImageVector, label: String, onClick: () -> Unit) {
    val colors = NeoTheme.colors
    Row(
        Modifier.widthIn(min = 200.dp).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, size = 16.dp, tint = colors.muted)
        Text(label, style = NeoTypography.BodySmall.copy(fontWeight = FontWeight.Medium))
    }
}

// ---- The list -------------------------------------------------------------------------------

@Composable
internal fun Chat(
    state: SessionState,
    viewModel: SessionViewModel,
    imageUrl: suspend (String) -> String?,
    /** What floats over the list's bottom (the input): the newest row and the Latest button stay above it. */
    bottom: Dp = 0.dp,
) {
    val view = state.view ?: return
    val listState = rememberLazyListState()
    // Newest first with reverseLayout: the newest row is at the bottom, and a growing one grows upward.
    val rows = remember(view.items) { chatRows(view.items).asReversed() }
    val total = rows.size
    var follow by remember { mutableStateOf(true) }
    val scope = rememberCoroutineScope()

    // Following means sitting at the bottom; only the user's own scrolling changes that.
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress to listState.canScrollBackward }.collect { (scrolling, away) ->
            if (scrolling) follow = !away
        }
    }
    LaunchedEffect(view.seq, total) {
        if (follow && listState.canScrollBackward) listState.scrollToItem(0)
    }
    LaunchedEffect(listState, total, view.before) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }.collect { last ->
            if (last >= total - 3) viewModel.loadOlder()
        }
    }

    // The chat is the backdrop the Latest button's glass blurs.
    GlassBackdrop(Modifier.fillMaxSize()) { backdrop ->
        LazyColumn(
            Modifier.fillMaxSize().then(backdrop),
            state = listState,
            reverseLayout = true,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 16.dp + bottom),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(rows, key = { it.key }, contentType = { if (it is ChatRow.Steps) "steps" else (it as ChatRow.Single).item.kind }) { row ->
                when (row) {
                    is ChatRow.Steps -> StepsRow(row, viewModel, imageUrl)
                    is ChatRow.Single -> ChatItem(row.item, viewModel, imageUrl)
                }
            }
            if (view.before > 0 || state.loadingOlder) {
                item(key = "older") {
                    Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) {
                        LoadingSpinner(size = 18.dp, color = NeoTheme.colors.muted)
                    }
                }
            }
        }
        // Under the Latest button, which keeps its taps.
        ChatScrollbar(listState, Modifier.align(Alignment.CenterEnd).padding(top = 8.dp, bottom = 8.dp + bottom)) { follow = false }
        AnimatedVisibility(!follow, Modifier.align(Alignment.BottomEnd).padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 16.dp + bottom)) {
            Box(
                Modifier
                    .size(44.dp)
                    .glass(CircleShape)
                    .clickable(onClickLabel = "Latest") {
                        follow = true
                        scope.launch { listState.animateScrollToItem(0) }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(PhosphorIcons.Bold.ArrowDown, "Latest", size = 18.dp, tint = NeoTheme.colors.text)
            }
        }
    }
}

/** What an item needs to draw: its ref for the buttons' actions, the note the user typed, the images. */
internal class ItemEnv(val env: RenderEnv, val note: MutableState<String>)

@Composable
internal fun rememberItemEnv(ref: String, viewModel: SessionViewModel, imageUrl: suspend (String) -> String?): ItemEnv =
    remember(ref, viewModel, imageUrl) {
        val note = mutableStateOf("")
        val env = RenderEnv(
            ref = ref,
            press = { action, args ->
                viewModel.press(ref, action, args)
                note.value = ""
            },
            note = { note.value },
            imageUrl = imageUrl,
            wholeDiff = { path -> viewModel.wholeDiff(ref, path) },
        )
        ItemEnv(env, note)
    }

@Composable
private fun ChatItem(item: ViewItem, viewModel: SessionViewModel, imageUrl: suspend (String) -> String?) {
    val env = rememberItemEnv(item.ref, viewModel, imageUrl)
    CompositionLocalProvider(LocalRenderEnv provides env.env) {
        when (item.kind) {
            "user" -> UserItem(item)
            "notice" -> NoticeItem(item)
            "tool" -> AskItem(item, env.note)
            // A thought is written out like a reply, in the same colour.
            else -> AgentItem(item)
        }
    }
}

@Composable
private fun UserItem(item: ViewItem) {
    val colors = NeoTheme.colors
    // The send button's fill, so what the user said stands apart from the replies at a glance; a
    // little room above, as it starts a new turn.
    Column(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalAlignment = Alignment.End) {
        Box(
            Modifier
                .widthIn(max = 320.dp)
                .clip(RoundedCornerShape(20.dp, 20.dp, 6.dp, 20.dp))
                .background(colors.fill)
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            CompositionLocalProvider(LocalContentColor provides colors.onFill) {
                SelectionContainer { RenderComponent(item.component) }
            }
        }
        // Where it was typed, when it wasn't here; and writing it again in a branch.
        val branch = LocalBranch.current
        Row(verticalAlignment = Alignment.CenterVertically) {
            item.label?.takeIf { it != "phone" }?.let {
                Text(it, Modifier.padding(end = 2.dp), style = NeoTypography.Caption, color = colors.faint)
            }
            SmallAction(PhosphorIcons.Regular.PencilSimple, "Edit in a branch") { branch(item.ref) }
        }
    }
}

/** Branches the open chat at a view item (see SessionViewModel.branch); nothing outside a chat. */
private val LocalBranch = staticCompositionLocalOf<(String) -> Unit> { {} }

@Composable
private fun AgentItem(item: ViewItem) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 2.dp)) {
        item.label?.let {
            Text(it, Modifier.padding(bottom = 4.dp), style = NeoTypography.Caption, color = NeoTheme.colors.muted)
        }
        SelectionContainer { RenderComponent(item.component) }
        // A reply's own actions, quiet under it: copy it, or try another way from here.
        if (item.kind == "agent") ReplyActions(item)
    }
}

@Composable
private fun ReplyActions(item: ViewItem) {
    val clipboard = LocalClipboardManager.current
    val branch = LocalBranch.current
    Row(Modifier.padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        SmallAction(PhosphorIcons.Regular.Copy, "Copy") { clipboard.setText(AnnotatedString(item.component.plainText())) }
        SmallAction(PhosphorIcons.Regular.GitBranch, "Branch from here") { branch(item.ref) }
    }
}

/** A faint icon a finger can hit: 36dp, the icon 15dp. */
@Composable
private fun SmallAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    Box(
        Modifier.size(36.dp).clip(CircleShape).clickable(onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, size = 15.dp, tint = NeoTheme.colors.faint)
    }
}

/** What to say while the desktop is out of reach: a line, and the line under it. Null when connected. */
internal fun offlineText(connection: BusState, reconnect: Reconnect?, now: Long): Pair<String, String?>? = when (connection) {
    is BusState.Connected -> null
    is BusState.Failed -> "Not connected" to connection.reason
    BusState.Disconnected -> "Disconnected" to null
    BusState.Connecting -> if (reconnect == null) {
        "Connecting to your desktop…" to null
    } else {
        val seconds = ((reconnect.at - now + 999) / 1000).coerceAtLeast(0)
        "Can't reach your desktop. Is Tailscale on?" to
            if (seconds > 0) "Trying again in ${seconds}s" else "Trying again…"
    }
}

/** Under the top bar while not connected; shown after a moment, so a quick reconnect doesn't flash it. */
@Composable
private fun OfflineStrip(connection: BusState, reconnect: Reconnect?, onRetry: () -> Unit) {
    val colors = NeoTheme.colors
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var shown by remember { mutableStateOf(false) }
    val down = connection !is BusState.Connected
    LaunchedEffect(down) {
        shown = false
        if (!down) return@LaunchedEffect
        delay(1_500)
        shown = true
        while (true) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }
    val text = offlineText(connection, reconnect, now)
    if (!shown || text == null) return
    val (line, detail) = text
    Row(
        Modifier.fillMaxWidth().background(colors.sunken).padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(if (connection is BusState.Failed) colors.danger else colors.warning))
        Column(Modifier.weight(1f)) {
            Text(line, style = NeoTypography.BodySmall, color = colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            detail?.let { Text(it, style = NeoTypography.Caption, color = colors.muted, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
        if (connection !is BusState.Disconnected) {
            Button(onClick = onRetry, variant = ButtonVariant.Ghost, size = ButtonSize.Small) { Text("Retry") }
        }
    }
}

@Composable
private fun NoticeItem(item: ViewItem) {
    // Apps coming and going are one muted line, the rest (their tools) a tap away; an error shows whole.
    val component = item.component
    val quiet = (component as? TextComponent)?.tone != "danger"
    var open by rememberSaveable(item.ref) { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Box(
            Modifier.clip(RoundedCornerShape(10.dp)).background(NeoTheme.colors.sunken)
                .clickable(enabled = quiet) { open = !open }
                .padding(horizontal = 12.dp, vertical = 6.dp),
        ) {
            if (quiet && !open) {
                Text(
                    noticeLine(component.plainText()),
                    style = NeoTypography.Caption,
                    color = NeoTheme.colors.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                CompositionLocalProvider(LocalContentColor provides NeoTheme.colors.muted) { RenderComponent(component) }
            }
        }
    }
}

/** A notice in one line: `kit connected (v1): bidi, helper · now in pad` is `kit connected · now in pad`. */
internal fun noticeLine(text: String): String =
    text.split(" · ").joinToString(" · ") { part -> part.substringBefore(" (v").substringBefore(": ") }

/** A surface of the session: a neoui program that stays, with the close button every client gives it. */
@Composable
private fun SurfaceCard(item: ViewItem, viewModel: SessionViewModel, imageUrl: suspend (String) -> String?) {
    val env = rememberItemEnv(item.ref, viewModel, imageUrl)
    val colors = NeoTheme.colors
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(NeoRadius.Card)).background(colors.surface)
            .border(1.dp, colors.line, RoundedCornerShape(NeoRadius.Card))
            .padding(start = 14.dp, top = 4.dp, end = 4.dp, bottom = 14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                item.label ?: item.ref.removePrefix("s-"),
                Modifier.weight(1f),
                style = NeoTypography.BodySmall.copy(fontWeight = FontWeight.SemiBold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            IconButton(PhosphorIcons.Bold.X, "Close", { viewModel.press(item.ref, "neo.surface.close", null) }, size = ButtonSize.Small, iconSize = 14.dp)
        }
        Box(Modifier.padding(end = 10.dp)) {
            CompositionLocalProvider(LocalRenderEnv provides env.env) { RenderComponent(item.component) }
        }
    }
}
