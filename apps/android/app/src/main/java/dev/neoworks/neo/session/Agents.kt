// Subagents: the agents a chat's agent delegated to, or its harness's own (Claude Code's Agent
// tool). The chat shows a delegation as one step; its work is in the subagent's own view
// (view.subscribe {session, agent}). Above the composer a strip lists them, running ones first;
// one opens into its transcript, with Stop while it runs. One that runs as a session of its own
// (child) opens as that chat.
package dev.neoworks.neo.session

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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Bold
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.bold.Check
import com.adamglin.phosphoricons.bold.X
import com.adamglin.phosphoricons.regular.ArrowLeft
import com.adamglin.phosphoricons.regular.Robot
import dev.neoworks.neo.NeoApp
import dev.neoworks.ui.Button
import dev.neoworks.ui.ButtonSize
import dev.neoworks.ui.ButtonVariant
import dev.neoworks.ui.Icon
import dev.neoworks.ui.IconButton
import dev.neoworks.ui.LoadingSpinner
import dev.neoworks.ui.NeoTheme
import dev.neoworks.ui.Text
import dev.neoworks.ui.tokens.NeoTypography
import kotlinx.coroutines.delay

/** Finished subagents the strip keeps showing after the running ones. */
private const val FINISHED_SHOWN = 4

/** What a subagent is called: its agent definition's name, else its harness. */
fun SubagentRun.title(): String = subagent.name ?: subagent.agent.substringBefore('/')

/** The strip of subagents above the composer. */
@Composable
fun AgentsStrip(runs: List<SubagentRun>, onOpen: (SubagentRun) -> Unit) {
    val shown = remember(runs) { runs.filter { it.running } + runs.filter { !it.running }.take(FINISHED_SHOWN) }
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(1000)
            value = System.currentTimeMillis()
        }
    }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, top = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        shown.forEach { run -> AgentChip(run, now) { onOpen(run) } }
    }
}

@Composable
private fun AgentChip(run: SubagentRun, now: Long, onClick: () -> Unit) {
    val colors = NeoTheme.colors
    Row(
        Modifier
            .widthIn(max = 240.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(colors.surface)
            .border(1.dp, if (run.running) colors.accent.copy(alpha = 0.4f) else colors.line, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RunState(run)
        Column(Modifier.weight(1f, fill = false)) {
            Text(
                run.title(),
                style = NeoTypography.Caption.copy(fontWeight = FontWeight.SemiBold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            run.subagent.task?.lineSequence()?.firstOrNull { it.isNotBlank() }?.let {
                Text(it, style = NeoTypography.Caption.copy(fontSize = 12.sp), color = NeoTheme.colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Text(elapsed(run, now), style = NeoTypography.Caption.copy(fontSize = 12.sp), color = colors.faint)
    }
}

@Composable
private fun RunState(run: SubagentRun) {
    val colors = NeoTheme.colors
    when {
        run.running -> LoadingSpinner(size = 14.dp, thickness = 1.8f, color = colors.accent, label = "Running")
        run.error != null || run.stopReason == "error" -> Dot(PhosphorIcons.Bold.X, colors.danger, colors.dangerSoft)
        run.stopReason == "cancelled" -> Dot(PhosphorIcons.Bold.X, colors.muted, colors.sunken)
        else -> Dot(PhosphorIcons.Bold.Check, colors.success, colors.successSoft)
    }
}

@Composable
private fun Dot(icon: androidx.compose.ui.graphics.vector.ImageVector, tint: androidx.compose.ui.graphics.Color, background: androidx.compose.ui.graphics.Color) {
    Box(Modifier.size(16.dp).clip(CircleShape).background(background), contentAlignment = Alignment.Center) {
        Icon(icon, null, size = 9.dp, tint = tint)
    }
}

/** How long it ran (or has run): 42s, 3m, 1h. */
fun elapsed(run: SubagentRun, now: Long): String {
    val seconds = (((run.endedAt ?: now) - run.startedAt) / 1000).coerceAtLeast(0)
    return when {
        seconds < 60 -> "${seconds}s"
        seconds < 3600 -> "${seconds / 60}m"
        else -> "${seconds / 3600}h"
    }
}

/**
 * One subagent's work: its messages, thoughts and tool calls (the per-agent view), read-only,
 * with Stop while it runs. [subagentId] is subagent_started's id, what neo.cancel_agent takes.
 */
@Composable
fun AgentScreen(viewModel: SessionViewModel, parent: SessionViewModel, subagentId: String, onBack: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val parentState by parent.state.collectAsStateWithLifecycle()
    val run = parentState.subagents.firstOrNull { it.subagent.id == subagentId }
    val app = LocalContext.current.applicationContext as NeoApp
    val imageUrl: suspend (String) -> String? = remember(app, state.id) { { src -> app.assetsOf(state.id)?.imageUrl(src) } }
    val colors = NeoTheme.colors
    Column(Modifier.fillMaxSize().background(colors.canvas)) {
        Column(Modifier.fillMaxWidth().statusBarsPadding()) {
            Row(
                Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 4.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                IconButton(PhosphorIcons.Regular.ArrowLeft, "Back", onBack)
                Icon(PhosphorIcons.Regular.Robot, null, size = 18.dp, tint = colors.muted)
                Column(Modifier.weight(1f)) {
                    Text(
                        run?.title() ?: state.agent.orEmpty(),
                        style = NeoTypography.Body.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val sub = listOfNotNull(run?.subagent?.model, parentState.info?.title).joinToString(" · ")
                    if (sub.isNotEmpty()) Text(sub, style = NeoTypography.Caption, color = colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (run?.running == true) {
                    Button(onClick = { parent.stopSubagent(subagentId) }, variant = ButtonVariant.Danger, size = ButtonSize.Small) { Text("Stop") }
                }
            }
            run?.subagent?.task?.takeIf { it.isNotBlank() }?.let { task ->
                Text(
                    task,
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 10.dp)
                        .clip(RoundedCornerShape(12.dp)).background(colors.sunken).padding(12.dp),
                    style = NeoTypography.Caption,
                    color = colors.muted,
                    maxLines = 6,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(colors.line))
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (state.view == null) {
                LoadingSpinner(Modifier.align(Alignment.Center), color = colors.muted)
            } else {
                Chat(state, viewModel, imageUrl)
            }
        }
    }
}
