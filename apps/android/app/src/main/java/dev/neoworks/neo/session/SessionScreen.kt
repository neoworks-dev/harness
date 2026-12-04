package dev.neoworks.neo.session

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import com.adamglin.phosphoricons.regular.List
import com.adamglin.phosphoricons.regular.SlidersHorizontal
import com.adamglin.phosphoricons.regular.Brain
import com.adamglin.phosphoricons.regular.CaretDown
import com.adamglin.phosphoricons.regular.CaretRight
import com.adamglin.phosphoricons.regular.SquaresFour
import com.adamglin.phosphoricons.regular.Terminal
import dev.neoworks.neo.NeoApp
import dev.neoworks.neo.bus.BusState
import dev.neoworks.neo.protocol.ViewItem
import dev.neoworks.neo.sessions.projectName
import dev.neoworks.neo.ui.render.LocalRenderEnv
import dev.neoworks.neo.ui.render.RenderComponent
import dev.neoworks.neo.ui.render.RenderEnv
import dev.neoworks.neo.ui.render.plainText
import dev.neoworks.neo.ui.render.takesNote
import dev.neoworks.ui.ButtonSize
import dev.neoworks.ui.ButtonVariant
import dev.neoworks.ui.Icon
import dev.neoworks.ui.IconButton
import dev.neoworks.ui.LoadingSpinner
import dev.neoworks.ui.NeoTheme
import dev.neoworks.ui.StatusBadge
import dev.neoworks.ui.StatusTone
import dev.neoworks.ui.Text
import dev.neoworks.ui.tokens.NeoRadius
import dev.neoworks.ui.tokens.NeoTypography
import kotlinx.coroutines.launch

/** One session as a chat: the newest at the bottom, the composer under it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionScreen(viewModel: SessionViewModel, onMenu: () -> Unit, onOpenAgent: (SubagentRun) -> Unit = {}) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // No notifications for the session the user is looking at.
    dev.neoworks.neo.notify.ForegroundSession(state.id)
    val context = LocalContext.current
    val assets = remember { (context.applicationContext as NeoApp).assets }
    val imageUrl: suspend (String) -> String? = remember(assets) { { src -> assets.imageUrl(src) } }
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

    LaunchedEffect(state.error) {
        state.error?.let {
            snackbar.showSnackbar(it)
            viewModel.dismissError()
        }
    }

    Box(Modifier.fillMaxSize().background(NeoTheme.colors.canvas)) {
        Column(Modifier.fillMaxSize().imePadding()) {
            TopBar(
                title = info?.title ?: "Session",
                subtitle = listOfNotNull(info?.cwd?.let(::projectName), info?.harness).joinToString(" · "),
                running = running,
                offline = state.connection !is BusState.Connected,
                panels = panels.isNotEmpty(),
                onMenu = onMenu,
                onPanels = { showPanels = true },
                changed = (info?.added ?: 0) + (info?.removed ?: 0) > 0,
                onChanges = { showChanges = true },
                onSettings = { showSettings = true },
            )
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (view == null) {
                    LoadingSpinner(Modifier.align(Alignment.Center), color = NeoTheme.colors.muted)
                } else {
                    Chat(state, viewModel, imageUrl)
                }
            }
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
            )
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
        val files = remember(view?.items) { changedFiles(view?.items.orEmpty()) }
        ModalBottomSheet(onDismissRequest = { showChanges = false }, containerColor = NeoTheme.colors.canvas) {
            ChangesSheet(files, info?.let { (it.added ?: 0) to (it.removed ?: 0) })
        }
    }
}

@Composable
private fun TopBar(
    title: String,
    subtitle: String,
    running: Boolean,
    offline: Boolean,
    panels: Boolean,
    onMenu: () -> Unit,
    onPanels: () -> Unit,
    changed: Boolean,
    onChanges: () -> Unit,
    onSettings: () -> Unit,
) {
    val colors = NeoTheme.colors
    Column(Modifier.fillMaxWidth().background(colors.canvas).statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp, top = 4.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            IconButton(PhosphorIcons.Regular.List, "Chats", onMenu)
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    style = NeoTypography.Body.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle.isNotEmpty()) {
                    Text(subtitle, style = NeoTypography.Caption, color = colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            when {
                offline -> StatusBadge(tone = StatusTone.Red) { Text("Offline") }
                running -> StatusBadge(tone = StatusTone.Green) {
                    LoadingSpinner(size = 10.dp, thickness = 1.5f, color = colors.success)
                    Text("Working")
                }
            }
            if (panels) IconButton(PhosphorIcons.Regular.SquaresFour, "Panels", onPanels)
            if (changed) IconButton(PhosphorIcons.Regular.GitDiff, "Changed files", onChanges)
            IconButton(PhosphorIcons.Regular.SlidersHorizontal, "Agent and model", onSettings)
        }
        Box(Modifier.fillMaxWidth().heightIn(min = 1.dp, max = 1.dp).background(colors.line))
    }
}

// ---- The list -------------------------------------------------------------------------------

@Composable
internal fun Chat(state: SessionState, viewModel: SessionViewModel, imageUrl: suspend (String) -> String?) {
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

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize(),
            state = listState,
            reverseLayout = true,
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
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
        AnimatedVisibility(!follow, Modifier.align(Alignment.BottomEnd).padding(16.dp)) {
            IconButton(
                PhosphorIcons.Bold.ArrowDown,
                "Latest",
                {
                    follow = true
                    scope.launch { listState.animateScrollToItem(0) }
                },
                variant = ButtonVariant.Surface,
            )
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
            else -> AgentItem(item)
        }
    }
}

@Composable
private fun UserItem(item: ViewItem) {
    val colors = NeoTheme.colors
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
        Box(
            Modifier
                .widthIn(max = 320.dp)
                .clip(RoundedCornerShape(20.dp, 20.dp, 6.dp, 20.dp))
                .background(colors.sunken)
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            SelectionContainer { RenderComponent(item.component) }
        }
        // Where it was typed, when it wasn't here.
        item.label?.takeIf { it != "phone" }?.let {
            Text(it, Modifier.padding(top = 4.dp, end = 6.dp), style = NeoTypography.Caption, color = colors.faint)
        }
    }
}

@Composable
private fun AgentItem(item: ViewItem) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 2.dp)) {
        item.label?.let {
            Text(it, Modifier.padding(bottom = 4.dp), style = NeoTypography.Caption, color = NeoTheme.colors.muted)
        }
        SelectionContainer { RenderComponent(item.component) }
    }
}

@Composable
private fun NoticeItem(item: ViewItem) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Box(Modifier.clip(RoundedCornerShape(10.dp)).background(NeoTheme.colors.sunken).padding(horizontal = 12.dp, vertical = 6.dp)) {
            CompositionLocalProvider(LocalContentColor provides NeoTheme.colors.muted) { RenderComponent(item.component) }
        }
    }
}

// ---- Steps: tool calls and thoughts ---------------------------------------------------------

/** A run of tool calls and thoughts as one line, what it does now; opened, each step on its own. */
@Composable
private fun StepsRow(row: ChatRow.Steps, viewModel: SessionViewModel, imageUrl: suspend (String) -> String?) {
    val colors = NeoTheme.colors
    var open by rememberSaveable(row.key) { mutableStateOf(false) }
    val headline = row.headline
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(NeoRadius.Card))
            .background(colors.surface)
            .border(1.dp, colors.line, RoundedCornerShape(NeoRadius.Card))
            .animateContentSize(),
    ) {
        Row(
            Modifier.fillMaxWidth().clickable { open = !open }.padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            when {
                row.running -> LoadingSpinner(size = 16.dp, thickness = 2f, color = colors.accent)
                row.failed > 0 -> StateDot(PhosphorIcons.Bold.X, colors.danger, colors.dangerSoft)
                else -> StateDot(PhosphorIcons.Bold.Check, colors.success, colors.successSoft)
            }
            Column(Modifier.weight(1f)) {
                Text(
                    stepTitle(headline),
                    style = NeoTypography.BodySmall.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val detail = stepDetail(headline)
                if (detail != null) {
                    Text(
                        detail,
                        style = NeoTypography.Caption.copy(fontFamily = NeoTheme.fontFamilies.mono),
                        color = colors.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (row.items.size > 1) {
                Text(
                    "${row.items.size} steps",
                    style = NeoTypography.Caption,
                    color = colors.faint,
                )
            }
            Icon(if (open) PhosphorIcons.Regular.CaretDown else PhosphorIcons.Regular.CaretRight, null, size = 14.dp, tint = colors.faint)
        }
        if (open) {
            Box(Modifier.fillMaxWidth().heightIn(min = 1.dp, max = 1.dp).background(colors.line))
            Column(Modifier.padding(vertical = 4.dp)) {
                row.items.forEach { StepLine(it, viewModel, imageUrl) }
            }
        }
    }
}

/** What a step did in words: a command's description, else its title with paths cut to their ends. */
private fun stepTitle(item: ViewItem): String = when {
    item.kind == "thought" -> "Thinking"
    item.description != null -> item.description
    else -> shortenPaths(item.label ?: item.command ?: "Tool")
}

/** The command under a step's title, or the first line of a thought. */
private fun stepDetail(item: ViewItem): String? = when {
    item.kind == "thought" -> item.component.plainText().lineSequence().firstOrNull { it.isNotBlank() }
    item.command != null && (item.description != null || item.label != null) -> item.command
    else -> null
}

@Composable
private fun StateDot(icon: ImageVector, tint: androidx.compose.ui.graphics.Color, background: androidx.compose.ui.graphics.Color) {
    Box(Modifier.size(18.dp).clip(CircleShape).background(background), contentAlignment = Alignment.Center) {
        Icon(icon, null, size = 10.dp, tint = tint)
    }
}

/** One step inside an opened run: its line, and what it did when opened. */
@Composable
private fun StepLine(item: ViewItem, viewModel: SessionViewModel, imageUrl: suspend (String) -> String?) {
    val colors = NeoTheme.colors
    var open by rememberSaveable(item.ref) { mutableStateOf(false) }
    val env = rememberItemEnv(item.ref, viewModel, imageUrl)
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().clickable { open = !open }.padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val icon = if (item.kind == "thought") PhosphorIcons.Regular.Brain else PhosphorIcons.Regular.Terminal
            val tint = when (item.state) {
                "failed" -> colors.danger
                "running", "pending" -> colors.accent
                else -> colors.faint
            }
            Icon(icon, null, size = 15.dp, tint = tint)
            Column(Modifier.weight(1f)) {
                Text(stepTitle(item), style = NeoTypography.Caption, maxLines = if (open) 4 else 1, overflow = TextOverflow.Ellipsis)
                stepDetail(item)?.let {
                    Text(
                        it,
                        style = NeoTypography.Caption.copy(fontFamily = NeoTheme.fontFamilies.mono),
                        color = colors.muted,
                        maxLines = if (open) 12 else 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (open) {
            Box(Modifier.padding(start = 39.dp, end = 14.dp, bottom = 10.dp)) {
                CompositionLocalProvider(LocalRenderEnv provides env.env) {
                    if (item.kind == "thought") {
                        CompositionLocalProvider(LocalContentColor provides colors.muted) { RenderComponent(item.component) }
                    } else {
                        RenderComponent(item.component)
                    }
                }
            }
        }
    }
}

// ---- Questions ------------------------------------------------------------------------------

/** A permission request or a choice: always open, set apart, with room for a note. */
@Composable
internal fun AskItem(item: ViewItem, note: MutableState<String>) {
    val colors = NeoTheme.colors
    val shape = RoundedCornerShape(NeoRadius.Card)
    Column(
        Modifier.fillMaxWidth().clip(shape).background(colors.surface).border(1.5.dp, colors.warning.copy(alpha = 0.5f), shape),
    ) {
        Row(
            Modifier.fillMaxWidth().background(colors.warningSoft).padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(PhosphorIcons.Bold.Question, null, size = 16.dp, tint = colors.warning)
            Text(
                item.label ?: "Needs your answer",
                Modifier.weight(1f),
                style = NeoTypography.BodySmall.copy(fontWeight = FontWeight.SemiBold),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item.command?.let {
                Text(
                    it,
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(colors.sunken).padding(10.dp),
                    style = NeoTypography.Caption.copy(fontFamily = NeoTheme.fontFamilies.mono),
                )
            }
            RenderComponent(item.component)
            if (item.component.takesNote()) NoteField(note)
        }
    }
}

@Composable
private fun NoteField(note: MutableState<String>) {
    val colors = NeoTheme.colors
    BasicTextField(
        value = note.value,
        onValueChange = { note.value = it },
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.sunken)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        textStyle = NeoTypography.BodySmall.copy(fontFamily = NeoTheme.fontFamilies.sans, color = colors.text),
        cursorBrush = SolidColor(colors.accent),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        maxLines = 4,
        decorationBox = { field ->
            Box {
                if (note.value.isEmpty()) Text("Note for the agent (optional)", style = NeoTypography.BodySmall, color = colors.faint)
                field()
            }
        },
    )
}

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
