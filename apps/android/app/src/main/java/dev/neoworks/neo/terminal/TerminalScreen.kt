// A chat's terminals, over the chat: the agent's (every command it ran in the chat and what it
// printed, as a terminal shows them) and shells on the chat's computer, opened in its folder or
// any running there, each a tab. A shell runs on when the page closes; its tab's × ends it.
package dev.neoworks.neo.terminal

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.DropdownMenu
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Bold
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.bold.Check
import com.adamglin.phosphoricons.regular.ArrowLeft
import com.adamglin.phosphoricons.regular.CaretDown
import com.adamglin.phosphoricons.regular.Plus
import com.adamglin.phosphoricons.regular.Robot
import com.adamglin.phosphoricons.regular.TerminalWindow
import com.adamglin.phosphoricons.regular.X
import dev.neoworks.neo.bus.BusClient
import dev.neoworks.neo.protocol.Incoming
import dev.neoworks.neo.protocol.Outgoing
import dev.neoworks.neo.protocol.ViewItem
import dev.neoworks.neo.ui.render.Lang
import dev.neoworks.neo.ui.render.highlight
import dev.neoworks.neo.ui.render.plainText
import dev.neoworks.neo.ui.render.syntaxColors
import dev.neoworks.ui.Icon
import dev.neoworks.ui.IconButton
import dev.neoworks.ui.LoadingSpinner
import dev.neoworks.ui.NeoTheme
import dev.neoworks.ui.Text
import dev.neoworks.ui.tokens.NeoTypography
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The tab that shows the agent's commands. */
const val AGENT_TAB = "agent"

data class TerminalsState(val shells: List<Shell> = emptyList(), val tab: String = AGENT_TAB, val error: String? = null)

class TerminalsViewModel(private val bus: BusClient, private val cwd: String?) : ViewModel() {
    private val _state = MutableStateFlow(TerminalsState())
    val state: StateFlow<TerminalsState> = _state.asStateFlow()

    init {
        // The shells already running in this folder, to follow again.
        viewModelScope.launch {
            val reply = runCatching { bus.request { Outgoing.terminalList(it) } }.getOrNull() as? Incoming.TerminalList
            val here = reply?.terminals.orEmpty().filter { cwd == null || it.cwd.trimEnd('/') == cwd.trimEnd('/') }
            _state.update { s -> s.copy(shells = s.shells + here.map { Shell(bus, it, viewModelScope) }) }
        }
    }

    fun pick(tab: String) = _state.update { it.copy(tab = tab) }

    /** A new shell in the chat's folder, shown at once; the screen sizes it. */
    fun open() {
        viewModelScope.launch {
            val reply = runCatching { bus.request { Outgoing.terminalOpen(it, cwd, 80, 24) } }
            val opened = reply.getOrNull() as? Incoming.TerminalOpened
            if (opened == null) {
                val why = (reply.getOrNull() as? Incoming.Error)?.error?.message ?: reply.exceptionOrNull()?.message
                _state.update { it.copy(error = why ?: "the desktop didn't open a shell") }
                return@launch
            }
            val shell = Shell(bus, opened.terminal, viewModelScope)
            _state.update { it.copy(shells = it.shells + shell, tab = shell.id, error = null) }
        }
    }

    /** Ends a shell on the desktop and drops its tab. */
    fun close(shell: Shell) {
        shell.close()
        _state.update { s ->
            val left = s.shells - shell
            s.copy(shells = left, tab = if (s.tab == shell.id) left.lastOrNull()?.id ?: AGENT_TAB else s.tab)
        }
    }

    // The shells run on; the page only stops following them.
    override fun onCleared() {
        _state.value.shells.forEach { it.detach() }
    }

    companion object {
        fun factory(bus: BusClient, cwd: String?): ViewModelProvider.Factory =
            viewModelFactory { initializer { TerminalsViewModel(bus, cwd) } }
    }
}

/** One command the agent ran and what it printed. */
data class AgentCommand(val ref: String, val command: String, val output: String, val state: String?)

/** The commands of a chat's items, in order: the shell commands among its steps. */
fun agentCommands(items: List<ViewItem>): List<AgentCommand> = items
    .filter { it.kind == "tool" && it.command != null }
    .map { AgentCommand(it.ref, it.command!!, it.component.plainText().trimEnd(), it.state) }

@Composable
fun TerminalScreen(viewModel: TerminalsViewModel, items: List<ViewItem>, title: String, subtitle: String?, onBack: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val colors = NeoTheme.colors
    Column(Modifier.fillMaxSize().background(colors.canvas).statusBarsPadding().imePadding()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(PhosphorIcons.Regular.ArrowLeft, "Back", onBack)
            Switcher(state, title, subtitle, viewModel, Modifier.weight(1f))
            IconButton(PhosphorIcons.Regular.Plus, "New shell", { viewModel.open() })
        }
        state.error?.let {
            Text(
                it,
                Modifier.fillMaxWidth().background(colors.dangerSoft).padding(horizontal = 16.dp, vertical = 8.dp),
                style = NeoTypography.Caption,
                color = colors.danger,
            )
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(colors.line))
        val shell = state.shells.firstOrNull { it.id == state.tab }
        if (shell == null) AgentLog(items, Modifier.weight(1f)) else TerminalView(shell, Modifier.weight(1f).fillMaxWidth())
    }
}

/** A shell's tab: its program's name and where it is, numbered when there are several. */
private fun shellName(shell: Shell, index: Int): String {
    val program = shell.info.shell.substringAfterLast('/').ifEmpty { "shell" }
    return "$program ${index + 1}"
}

/** The header's title: the terminal shown, and under it the chat's project; a tap lists them all. */
@Composable
private fun Switcher(state: TerminalsState, project: String, folder: String?, viewModel: TerminalsViewModel, modifier: Modifier = Modifier) {
    val colors = NeoTheme.colors
    var open by remember { mutableStateOf(false) }
    val index = state.shells.indexOfFirst { it.id == state.tab }
    val current = if (index < 0) "Agent" else shellName(state.shells[index], index)
    Box(modifier) {
        Column(
            Modifier
                .clip(RoundedCornerShape(10.dp))
                .clickable { open = true }
                .padding(horizontal = 8.dp, vertical = 4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(current, style = NeoTypography.Body.copy(fontWeight = FontWeight.SemiBold), maxLines = 1)
                if (state.shells.isNotEmpty()) {
                    Text("${state.shells.size + 1}", style = NeoTypography.Caption, color = colors.faint)
                }
                Icon(PhosphorIcons.Regular.CaretDown, "Terminals", size = 12.dp, tint = colors.faint)
            }
            Text(folder ?: project, style = NeoTypography.Caption, color = colors.faint, maxLines = 1, overflow = TextOverflow.StartEllipsis)
        }
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            containerColor = colors.surface,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, colors.line),
            shadowElevation = 0.dp,
            tonalElevation = 0.dp,
        ) {
            fun pick(tab: String) {
                open = false
                viewModel.pick(tab)
            }
            MenuRow(PhosphorIcons.Regular.Robot, "Agent", "The commands it ran in this chat", state.tab == AGENT_TAB, onClick = { pick(AGENT_TAB) })
            state.shells.forEachIndexed { i, shell ->
                MenuRow(
                    PhosphorIcons.Regular.TerminalWindow,
                    shellName(shell, i),
                    shell.info.cwd,
                    state.tab == shell.id,
                    onClick = { pick(shell.id) },
                    onClose = { viewModel.close(shell) },
                )
            }
            Box(Modifier.padding(vertical = 4.dp).fillMaxWidth().height(1.dp).background(colors.line))
            MenuRow(PhosphorIcons.Regular.Plus, "New shell", folder, false, onClick = {
                open = false
                viewModel.open()
            })
        }
    }
}

@Composable
private fun MenuRow(
    icon: ImageVector,
    title: String,
    subtitle: String?,
    selected: Boolean,
    onClick: () -> Unit,
    onClose: (() -> Unit)? = null,
) {
    val colors = NeoTheme.colors
    Row(
        Modifier
            .widthIn(min = 260.dp, max = 320.dp)
            .clickable(onClick = onClick)
            .padding(start = 14.dp, end = if (onClose != null) 4.dp else 14.dp, top = 8.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, size = 16.dp, tint = if (selected) colors.accent else colors.muted)
        Column(Modifier.weight(1f)) {
            Text(title, style = NeoTypography.BodySmall.copy(fontWeight = FontWeight.Medium), maxLines = 1)
            subtitle?.let { Text(it, style = NeoTypography.Caption, color = colors.muted, maxLines = 1, overflow = TextOverflow.StartEllipsis) }
        }
        if (selected) Icon(PhosphorIcons.Bold.Check, "Shown", size = 14.dp, tint = colors.accent)
        if (onClose != null) IconButton(PhosphorIcons.Regular.X, "End shell", onClose)
    }
}

/** The agent's commands, newest at the bottom: each highlighted as in the chat, what it printed under it. */
@Composable
private fun AgentLog(items: List<ViewItem>, modifier: Modifier = Modifier) {
    val colors = NeoTheme.colors
    val commands = remember(items) { agentCommands(items) }
    val list = rememberLazyListState()
    LaunchedEffect(commands.size) { if (commands.isNotEmpty()) list.scrollToItem(commands.size - 1) }
    val mono = NeoTypography.Caption.copy(fontFamily = NeoTheme.fontFamilies.mono, fontSize = 12.sp, lineHeight = 17.sp, color = colors.text)
    val syntax = syntaxColors()
    Box(modifier.fillMaxWidth().background(colors.surface)) {
        if (commands.isEmpty()) {
            Text("No commands in this chat yet.", Modifier.align(Alignment.Center), style = NeoTypography.Caption, color = colors.faint)
            return@Box
        }
        SelectionContainer {
            LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(vertical = 4.dp)) {
                items(commands, key = { it.ref }) { c ->
                    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        val command = remember(c.command, syntax) {
                            buildAnnotatedString {
                                withStyle(SpanStyle(color = colors.faint)) { append("$ ") }
                                append(highlight(c.command, Lang.Shell, syntax))
                            }
                        }
                        BasicText(command, style = mono)
                        when (c.state) {
                            "running", "pending" -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                LoadingSpinner(size = 12.dp, color = colors.faint)
                                Text("running", style = NeoTypography.Caption, color = colors.faint)
                            }
                            else -> if (c.output.isNotEmpty()) {
                                BasicText(c.output, style = mono.copy(color = if (c.state == "failed") colors.danger else colors.muted))
                            }
                        }
                    }
                    Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(1.dp).background(colors.line))
                }
            }
        }
    }
}
