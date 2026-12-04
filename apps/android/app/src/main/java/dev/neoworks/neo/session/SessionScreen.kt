package dev.neoworks.neo.session

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.PriorityHigh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.neoworks.neo.NeoApp
import dev.neoworks.neo.protocol.ViewItem
import dev.neoworks.neo.sessions.shortPath
import dev.neoworks.neo.ui.Neo
import dev.neoworks.neo.ui.render.LocalRenderEnv
import dev.neoworks.neo.ui.render.RenderComponent
import dev.neoworks.neo.ui.render.RenderEnv
import dev.neoworks.neo.ui.render.asksUser
import dev.neoworks.neo.ui.render.plainText
import dev.neoworks.neo.ui.render.takesNote
import kotlinx.coroutines.launch

/** One session as a chat: items oldest to newest with the newest at the bottom, the input under them. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionScreen(viewModel: SessionViewModel, onBack: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // No notifications for the session the user is looking at.
    dev.neoworks.neo.notify.ForegroundSession(state.id)
    val context = LocalContext.current
    val pairing = remember { (context.applicationContext as? NeoApp)?.pairings?.load() }
    val assetUrl = remember(pairing) { { handle: String -> pairing?.assetUrl(handle) } }
    val snackbar = remember { SnackbarHostState() }
    var showPanels by remember { mutableStateOf(false) }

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

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(info?.title ?: state.id, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        info?.let {
                            Text(
                                shortPath(it.cwd),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                },
                actions = {
                    if (running) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    if (panels.isNotEmpty()) {
                        IconButton(onClick = { showPanels = true }) { Icon(Icons.Filled.Dashboard, "Panels") }
                    }
                    if (running) {
                        IconButton(onClick = viewModel::cancel) {
                            Icon(Icons.Filled.Stop, "Stop", tint = MaterialTheme.colorScheme.error)
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (view == null) {
                    CircularProgressIndicator(Modifier.align(Alignment.Center))
                } else {
                    Chat(state, viewModel, assetUrl)
                }
            }
            if (bottom.isNotEmpty()) {
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 300.dp).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    bottom.forEach { SurfaceCard(it, viewModel, assetUrl) }
                }
            }
            InputBar(running) { text, steer -> viewModel.send(text, steer) }
        }
    }

    if (showPanels) {
        ModalBottomSheet(onDismissRequest = { showPanels = false }) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                panels.forEach { SurfaceCard(it, viewModel, assetUrl) }
            }
        }
    }
}

// ---- The list -------------------------------------------------------------------------------

@Composable
private fun Chat(state: SessionState, viewModel: SessionViewModel, assetUrl: (String) -> String?) {
    val view = state.view ?: return
    val listState = rememberLazyListState()
    // Newest first with reverseLayout: the newest item is at the bottom, and a growing one grows upward.
    val rows = remember(view.items) { view.items.asReversed() }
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
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(rows, key = { it.ref }, contentType = { it.kind }) { item ->
                ChatItem(item, viewModel, assetUrl)
            }
            if (view.before > 0 || state.loadingOlder) {
                item(key = "older") {
                    Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    }
                }
            }
        }
        if (!follow) {
            SmallFloatingActionButton(
                onClick = {
                    follow = true
                    scope.launch { listState.animateScrollToItem(0) }
                },
                modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp),
            ) { Icon(Icons.Filled.KeyboardArrowDown, "Latest") }
        }
    }
}

/** What an item needs to draw: its ref for the buttons' actions, the note the user typed, the asset URLs. */
private class ItemEnv(val env: RenderEnv, val note: MutableState<String>)

@Composable
private fun rememberItemEnv(ref: String, viewModel: SessionViewModel, assetUrl: (String) -> String?): ItemEnv =
    remember(ref, viewModel, assetUrl) {
        val note = mutableStateOf("")
        val env = RenderEnv(
            ref = ref,
            press = { action, args ->
                viewModel.press(ref, action, args)
                note.value = ""
            },
            note = { note.value },
            assetUrl = assetUrl,
        )
        ItemEnv(env, note)
    }

@Composable
private fun ChatItem(item: ViewItem, viewModel: SessionViewModel, assetUrl: (String) -> String?) {
    val env = rememberItemEnv(item.ref, viewModel, assetUrl)
    CompositionLocalProvider(LocalRenderEnv provides env.env) {
        when {
            item.kind == "user" -> UserItem(item)
            item.kind == "thought" -> ThoughtItem(item)
            item.kind == "notice" -> NoticeItem(item)
            item.kind == "tool" && item.component.asksUser() -> AskItem(item, env.note)
            item.kind == "tool" -> ToolItem(item)
            else -> AgentItem(item)
        }
    }
}

@Composable
private fun UserItem(item: ViewItem) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        Surface(
            Modifier.widthIn(max = 340.dp),
            shape = RoundedCornerShape(16.dp, 16.dp, 4.dp, 16.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                item.label?.let {
                    Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f))
                }
                SelectionContainer { RenderComponent(item.component) }
            }
        }
    }
}

@Composable
private fun AgentItem(item: ViewItem) {
    Column(Modifier.fillMaxWidth()) {
        item.label?.let {
            Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        SelectionContainer { RenderComponent(item.component) }
    }
}

@Composable
private fun NoticeItem(item: ViewItem) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Box(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant) {
                    RenderComponent(item.component)
                }
            }
        }
    }
}

/** A thought is a single muted line until it is opened. */
@Composable
private fun ThoughtItem(item: ViewItem) {
    var expanded by rememberSaveable(item.ref) { mutableStateOf(false) }
    val preview = remember(item.component) {
        item.component.plainText().lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
    }
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { expanded = !expanded }.padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                if (expanded) (item.label ?: "Thought") else preview.ifEmpty { item.label ?: "Thinking…" },
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                fontStyle = FontStyle.Italic,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(
                if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                if (expanded) "Collapse" else "Expand",
                Modifier.size(18.dp),
                MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (expanded) {
            Box(Modifier.padding(start = 8.dp, top = 4.dp)) {
                CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant) {
                    RenderComponent(item.component)
                }
            }
        }
    }
}

/** A tool call is its label (and command) with its state until it is opened. */
@Composable
private fun ToolItem(item: ViewItem) {
    var expanded by rememberSaveable(item.ref) { mutableStateOf(false) }
    Surface(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column {
            Row(
                Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                StateIcon(item.state)
                Column(Modifier.weight(1f)) {
                    val title = item.label ?: item.command ?: "Tool"
                    Text(
                        title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = if (item.label == null) FontFamily.Monospace else null,
                        maxLines = if (expanded) Int.MAX_VALUE else 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (item.label != null && item.command != null) {
                        Text(
                            item.command,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = if (expanded) Int.MAX_VALUE else 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Icon(
                    if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    if (expanded) "Collapse" else "Expand",
                    Modifier.size(18.dp),
                    MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (expanded) {
                Box(Modifier.padding(start = 10.dp, end = 10.dp, bottom = 10.dp)) { RenderComponent(item.component) }
            }
        }
    }
}

@Composable
private fun StateIcon(state: String?) {
    val size = Modifier.size(16.dp)
    when (state) {
        "running" -> CircularProgressIndicator(size, strokeWidth = 2.dp)
        "done" -> Icon(Icons.Filled.Check, "Done", size, Neo.colors.success)
        "failed" -> Icon(Icons.Filled.Close, "Failed", size, MaterialTheme.colorScheme.error)
        else -> Icon(Icons.Outlined.Circle, "Pending", size, MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** A permission request or a choice: what the user is needed for, always open, with the room for a note. */
@Composable
private fun AskItem(item: ViewItem, note: MutableState<String>) {
    Surface(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 3.dp,
        border = androidx.compose.foundation.BorderStroke(2.dp, MaterialTheme.colorScheme.primary),
    ) {
        Column {
            Row(
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.primaryContainer).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Filled.PriorityHigh, null, Modifier.size(18.dp), MaterialTheme.colorScheme.onPrimaryContainer)
                Text(
                    item.label ?: "Needs your answer",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item.command?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
                }
                RenderComponent(item.component)
                if (item.component.takesNote()) {
                    OutlinedTextField(
                        note.value,
                        { note.value = it },
                        Modifier.fillMaxWidth(),
                        label = { Text("Note for the agent (optional)") },
                        maxLines = 4,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    )
                }
            }
        }
    }
}

/** A surface of the session: a neoui program that stays, with the close button every client gives it. */
@Composable
private fun SurfaceCard(item: ViewItem, viewModel: SessionViewModel, assetUrl: (String) -> String?) {
    val env = rememberItemEnv(item.ref, viewModel, assetUrl)
    Surface(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(Modifier.padding(start = 12.dp, top = 4.dp, end = 4.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    item.label ?: item.ref.removePrefix("s-"),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                IconButton(onClick = { viewModel.press(item.ref, "neo.surface.close", null) }) {
                    Icon(Icons.Filled.Close, "Close")
                }
            }
            Box(Modifier.padding(end = 8.dp)) {
                CompositionLocalProvider(LocalRenderEnv provides env.env) { RenderComponent(item.component) }
            }
        }
    }
}

// ---- Input ----------------------------------------------------------------------------------

/** The message field. While a turn runs, Send queues the message for after it and the bolt steers the running turn. */
@Composable
private fun InputBar(running: Boolean, onSend: (text: String, steer: Boolean) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    val ready = text.isNotBlank()
    fun send(steer: Boolean) {
        onSend(text, steer)
        text = ""
    }
    Surface(tonalElevation = 3.dp) {
        Row(
            Modifier.fillMaxWidth().padding(8.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            OutlinedTextField(
                text,
                { text = it },
                Modifier.weight(1f),
                placeholder = { Text(if (running) "Queue a message, or steer" else "Message") },
                shape = RoundedCornerShape(24.dp),
                maxLines = 5,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            )
            if (running) {
                FilledTonalIconButton(onClick = { send(true) }, enabled = ready) { Icon(Icons.Filled.Bolt, "Steer the running turn") }
            }
            FilledIconButton(onClick = { send(false) }, enabled = ready) {
                Icon(Icons.AutoMirrored.Filled.Send, if (running) "Queue" else "Send")
            }
        }
    }
}
