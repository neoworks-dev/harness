// A chat's terminals, over the chat: the agent's (every command it ran in the chat and what it
// printed, as a terminal shows them) and shells on the chat's computer, opened in its folder or
// any running there, each a tab. A shell runs on when the page closes; its tab's × ends it.
package dev.neoworks.neo.terminal

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.regular.ArrowLeft
import com.adamglin.phosphoricons.regular.Plus
import com.adamglin.phosphoricons.regular.X
import dev.neoworks.neo.bus.BusClient
import dev.neoworks.neo.protocol.Incoming
import dev.neoworks.neo.protocol.Outgoing
import dev.neoworks.neo.protocol.ViewItem
import dev.neoworks.neo.ui.render.plainText
import dev.neoworks.ui.Icon
import dev.neoworks.ui.IconButton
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
fun TerminalScreen(viewModel: TerminalsViewModel, items: List<ViewItem>, title: String, onBack: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val colors = NeoTheme.colors
    Column(Modifier.fillMaxSize().background(TERM_BACKGROUND).statusBarsPadding().imePadding()) {
        Row(
            Modifier.fillMaxWidth().background(colors.canvas).padding(start = 4.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(PhosphorIcons.Regular.ArrowLeft, "Back", onBack)
            Text(title, Modifier.weight(1f), style = NeoTypography.Body, maxLines = 1)
            IconButton(PhosphorIcons.Regular.Plus, "New shell", { viewModel.open() })
        }
        Row(
            Modifier.fillMaxWidth().background(colors.canvas).horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            TabChip("Agent", state.tab == AGENT_TAB, onClick = { viewModel.pick(AGENT_TAB) })
            state.shells.forEachIndexed { i, shell ->
                TabChip(shellName(shell, i), state.tab == shell.id, onClick = { viewModel.pick(shell.id) }, onClose = { viewModel.close(shell) })
            }
        }
        state.error?.let { Text(it, Modifier.padding(12.dp), style = NeoTypography.Caption, color = colors.danger) }
        val shell = state.shells.firstOrNull { it.id == state.tab }
        if (shell == null) AgentLog(items) else TerminalView(shell, Modifier.weight(1f).fillMaxWidth())
    }
}

/** A shell's tab: its program's name and where it is, numbered when there are several. */
private fun shellName(shell: Shell, index: Int): String {
    val program = shell.info.shell.substringAfterLast('/').ifEmpty { "shell" }
    return "$program ${index + 1}"
}

@Composable
private fun TabChip(label: String, selected: Boolean, onClick: () -> Unit, onClose: (() -> Unit)? = null) {
    val colors = NeoTheme.colors
    Row(
        Modifier
            .heightIn(min = 36.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) colors.fill else colors.surface)
            .clickable(onClick = onClick)
            .padding(start = 12.dp, end = if (onClose != null) 4.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = NeoTypography.Caption, color = if (selected) colors.onFill else colors.text)
        if (onClose != null) {
            Box(Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onClose).padding(8.dp)) {
                Icon(PhosphorIcons.Regular.X, "End shell", size = 12.dp, tint = if (selected) colors.onFill else colors.muted)
            }
        }
    }
}

/** The agent's commands as a terminal would have shown them, newest at the bottom, selectable. */
@Composable
private fun AgentLog(items: List<ViewItem>) {
    val commands = remember(items) { agentCommands(items) }
    val list = rememberLazyListState()
    LaunchedEffect(commands.size) { if (commands.isNotEmpty()) list.scrollToItem(commands.size - 1) }
    val mono = TextStyle(fontFamily = NeoTheme.fontFamilies.mono, fontSize = 13.sp, color = TERM_FOREGROUND)
    if (commands.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("No commands in this chat yet.", style = NeoTypography.Caption, color = TERM_FOREGROUND.copy(alpha = 0.6f))
        }
        return
    }
    SelectionContainer {
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 10.dp), state = list) {
            items(commands, key = { it.ref }) { c ->
                val text = buildAnnotatedString {
                    withStyle(SpanStyle(color = ANSI_GREEN)) { append("$ ") }
                    withStyle(SpanStyle(color = TERM_FOREGROUND)) { append(c.command) }
                    when (c.state) {
                        "running", "pending" -> withStyle(SpanStyle(color = TERM_FOREGROUND.copy(alpha = 0.5f))) { append("\n…") }
                        else -> if (c.output.isNotEmpty()) {
                            withStyle(SpanStyle(color = if (c.state == "failed") ANSI_RED else TERM_FOREGROUND.copy(alpha = 0.85f))) {
                                append("\n")
                                append(c.output)
                            }
                        }
                    }
                }
                BasicText(text, Modifier.fillMaxWidth().padding(vertical = 6.dp), style = mono)
            }
        }
    }
}

private val ANSI_GREEN = androidx.compose.ui.graphics.Color(0xFFA6E3A1)
private val ANSI_RED = androidx.compose.ui.graphics.Color(0xFFF38BA8)
