// A new chat from the phone: a project (one the chats already work in, or a path), an agent and
// the first message. session.create makes it; /harness switches its agent when another one was
// picked (commands are inputs like any other), then the message goes in and the chat opens.
package dev.neoworks.neo.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.regular.List
import dev.neoworks.neo.NeoApp
import dev.neoworks.neo.protocol.HarnessInfo
import dev.neoworks.neo.protocol.Incoming
import dev.neoworks.neo.protocol.Outgoing
import dev.neoworks.neo.sessions.sidebar
import dev.neoworks.ui.Button
import dev.neoworks.ui.ButtonVariant
import dev.neoworks.ui.IconButton
import dev.neoworks.ui.LoadingSpinner
import dev.neoworks.ui.NeoTheme
import dev.neoworks.ui.Text
import dev.neoworks.ui.tokens.NeoTypography
import kotlinx.coroutines.launch

@Composable
fun NewChatScreen(onMenu: () -> Unit, onCreated: (String) -> Unit) {
    val app = LocalContext.current.applicationContext as NeoApp
    val colors = NeoTheme.colors
    val sessions by app.sessionStore.sessions.collectAsStateWithLifecycle()
    val picked by app.places.project.collectAsStateWithLifecycle()
    val projects = remember(sessions) { sidebar(sessions, emptySet(), null).projects }
    var cwd by rememberSaveable { mutableStateOf(picked ?: projects.firstOrNull()?.cwd ?: "") }
    var harness by rememberSaveable { mutableStateOf<String?>(null) }
    var harnesses by remember { mutableStateOf<List<HarnessInfo>>(emptyList()) }
    var message by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        val reply = runCatching { app.bus.request { Outgoing.harnessesList(it) } }.getOrNull()
        harnesses = (reply as? Incoming.Harnesses)?.harnesses.orEmpty().filter { it.installed }
    }

    fun start() {
        busy = true
        error = null
        scope.launch {
            runCatching {
                val created = app.bus.request { Outgoing.sessionCreate(it, cwd.trim()) } as Incoming.SessionCreated
                val id = created.session.id
                val agent = harness
                if (agent != null && agent != created.session.harness) {
                    app.bus.request { Outgoing.sessionInput(it, id, "/harness $agent") }
                }
                if (message.isNotBlank()) app.bus.request { Outgoing.sessionInput(it, id, message.trim()) }
                id
            }.onSuccess(onCreated).onFailure {
                error = it.message ?: "the desktop didn't start the chat"
                busy = false
            }
        }
    }

    Column(Modifier.fillMaxSize().background(colors.canvas).statusBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 4.dp, bottom = 8.dp)) {
            IconButton(PhosphorIcons.Regular.List, "Chats", onMenu)
            Text("New chat", Modifier.padding(start = 4.dp, top = 6.dp), style = NeoTypography.Title.copy(fontWeight = FontWeight.Medium))
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Section("Project") {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    projects.take(12).forEach { p -> Chip(p.name, cwd.trimEnd('/') == p.cwd) { cwd = p.cwd } }
                }
                Field(cwd, { cwd = it }, "/path/on/your/desktop", mono = true)
            }
            if (harnesses.isNotEmpty()) {
                Section("Agent") {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Chip("Default", harness == null) { harness = null }
                        harnesses.forEach { h -> Chip(h.title, harness == h.name) { harness = h.name } }
                    }
                }
            }
            Section("Message") {
                Field(message, { message = it }, "What should it do?", minHeight = 120)
            }
            error?.let { Text(it, style = NeoTypography.Caption, color = colors.danger) }
        }
        Box(Modifier.fillMaxWidth().padding(16.dp)) {
            Button(
                onClick = ::start,
                modifier = Modifier.fillMaxWidth(),
                variant = ButtonVariant.Primary,
                enabled = cwd.startsWith("/") && !busy,
            ) {
                if (busy) LoadingSpinner(size = 16.dp, color = colors.onAccent) else Text("Start chat")
            }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title.uppercase(), style = NeoTypography.Label, color = NeoTheme.colors.muted)
        content()
    }
}

@Composable
private fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    val colors = NeoTheme.colors
    Box(
        Modifier
            .clip(CircleShape)
            .background(if (selected) colors.fill else colors.surface)
            .border(1.dp, if (selected) colors.fill else colors.line, CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Text(
            label,
            style = NeoTypography.Caption.copy(fontWeight = FontWeight.Medium),
            color = if (selected) colors.onFill else colors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun Field(value: String, onChange: (String) -> Unit, placeholder: String, mono: Boolean = false, minHeight: Int = 0) {
    val colors = NeoTheme.colors
    val font = if (mono) NeoTheme.fontFamilies.mono else NeoTheme.fontFamilies.sans
    val style: TextStyle = NeoTypography.BodySmall.copy(fontFamily = font, color = colors.text)
    BasicTextField(
        value = value,
        onValueChange = onChange,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = minHeight.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(colors.surface)
            .border(1.dp, colors.line, RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        textStyle = style,
        cursorBrush = SolidColor(colors.accent),
        keyboardOptions = KeyboardOptions(capitalization = if (mono) KeyboardCapitalization.None else KeyboardCapitalization.Sentences),
        decorationBox = { field ->
            Box {
                if (value.isEmpty()) Text(placeholder, style = style.copy(color = colors.faint))
                field()
            }
        },
    )
}
