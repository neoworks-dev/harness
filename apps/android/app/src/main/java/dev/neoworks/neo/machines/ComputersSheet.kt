// The paired computers, from the sidebar: each with where its connection stands, renamed or
// forgotten from its row, and another one added (the pairing screen's QR code).
package dev.neoworks.neo.machines

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.regular.PencilSimple
import com.adamglin.phosphoricons.regular.Plus
import com.adamglin.phosphoricons.regular.Trash
import dev.neoworks.neo.bus.BusState
import dev.neoworks.ui.Icon
import dev.neoworks.ui.IconButton
import dev.neoworks.ui.NeoTheme
import dev.neoworks.ui.Text
import dev.neoworks.ui.tokens.NeoTypography

/**
 * The name of the computer a session is on, for the rows that list chats; null with one computer
 * (nothing to tell apart) or outside the app's home.
 */
val LocalComputerOf = staticCompositionLocalOf<(String) -> String?> { { null } }

/**
 * A chat's project as its row says it: with the computer's name when there are several. A chat
 * without a project ([project] null) names only the computer, or nothing.
 */
@Composable
fun whereLabel(session: String, project: String?): String? {
    val computer = LocalComputerOf.current(session)
    return listOfNotNull(computer, project).joinToString(" · ").ifEmpty { null }
}

/** A computer's connection in a few words, for its row. */
fun connectionLine(state: BusState, sessions: Int): String = when (state) {
    is BusState.Connected -> if (sessions == 1) "Connected · 1 chat" else "Connected · $sessions chats"
    is BusState.Connecting -> "Connecting…"
    is BusState.Disconnected -> "Disconnected"
    is BusState.Failed -> "Can't connect: ${state.reason}"
}

@Composable
fun ComputersSheet(machines: Machines, onAdd: () -> Unit) {
    val colors = NeoTheme.colors
    val list by machines.list.collectAsStateWithLifecycle()
    var renaming by remember { mutableStateOf<String?>(null) }
    var forgetting by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        Text(
            "Computers",
            Modifier.padding(start = 20.dp, end = 20.dp, bottom = 8.dp),
            style = NeoTypography.Body.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
        )
        list.forEach { machine ->
            val state by machine.bus.state.collectAsStateWithLifecycle()
            val sessions by machine.store.sessions.collectAsStateWithLifecycle()
            if (renaming == machine.id) {
                NameField(machine.name, onDone = { name ->
                    machines.rename(machine.id, name)
                    renaming = null
                })
            } else {
                Row(
                    Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(dotColor(state)))
                    Column(Modifier.weight(1f)) {
                        Text(machine.name, style = NeoTypography.Body.copy(fontWeight = FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val line = if (forgetting == machine.id) "Tap the bin again to forget it" else connectionLine(state, sessions.count { it.parent == null })
                        Text(line, style = NeoTypography.Caption, color = if (forgetting == machine.id) colors.danger else colors.muted, maxLines = 2)
                    }
                    IconButton(PhosphorIcons.Regular.PencilSimple, "Rename", { renaming = machine.id })
                    // Twice to forget: its chats leave the phone's lists (they stay on the computer).
                    IconButton(PhosphorIcons.Regular.Trash, "Forget", {
                        if (forgetting == machine.id) {
                            machines.forget(machine.id)
                            forgetting = null
                        } else {
                            forgetting = machine.id
                        }
                    })
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onAdd).padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(PhosphorIcons.Regular.Plus, null, size = 18.dp, tint = colors.accent)
            Text("Add a computer", style = NeoTypography.Body, color = colors.accent)
        }
    }
}

@Composable
private fun dotColor(state: BusState): Color {
    val colors = NeoTheme.colors
    return when (state) {
        is BusState.Connected -> colors.success
        is BusState.Connecting -> colors.warning
        is BusState.Disconnected -> colors.faint
        is BusState.Failed -> colors.danger
    }
}

@Composable
private fun NameField(initial: String, onDone: (String) -> Unit) {
    val colors = NeoTheme.colors
    var value by remember { mutableStateOf(initial) }
    val style = NeoTypography.Body.copy(color = colors.text)
    BasicTextField(
        value = value,
        onValueChange = { value = it },
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(colors.surface)
            .border(1.dp, colors.accent, RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        textStyle = style,
        cursorBrush = SolidColor(colors.accent),
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onDone(value) }),
    )
}
