// The chat's two sheets. Settings: the agent, its model, effort and mode, as the desktop's
// pickers offer them (session.settings); picking sends /harness, /model, /effort or /mode as input,
// which is how the daemon takes them. Changes: the files the chat changed, each opening into its diffs.
package dev.neoworks.neo.session

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.neoworks.neo.protocol.HarnessSettings
import dev.neoworks.neo.sessions.shortPath
import dev.neoworks.neo.ui.render.LocalRenderEnv
import dev.neoworks.neo.ui.render.RenderComponent
import dev.neoworks.neo.ui.render.RenderEnv
import dev.neoworks.ui.LoadingSpinner
import dev.neoworks.ui.NeoTheme
import dev.neoworks.ui.Text
import dev.neoworks.ui.tokens.NeoTypography

/** The files the loaded chat changed; one opens into its diffs. */
@Composable
fun ChangesSheet(files: List<FileChange>, totals: Pair<Int, Int>?) {
    val colors = NeoTheme.colors
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    val env = remember { RenderEnv(ref = "", press = { _, _ -> }) }
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Changes", Modifier.weight(1f), style = NeoTypography.Title.copy(fontWeight = FontWeight.Medium))
            totals?.let { (added, removed) -> Stat(added, removed) }
        }
        if (files.isEmpty()) {
            Text("No edits in the loaded part of this chat.", Modifier.padding(4.dp), style = NeoTypography.BodySmall, color = colors.muted)
        }
        files.forEach { file ->
            val shape = RoundedCornerShape(14.dp)
            Column(Modifier.fillMaxWidth().clip(shape).background(colors.surface).border(1.dp, colors.line, shape)) {
                Row(
                    Modifier.fillMaxWidth().clickable { open = if (open == file.path) null else file.path }.padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            file.path.substringAfterLast('/'),
                            style = NeoTypography.BodySmall.copy(fontFamily = NeoTheme.fontFamilies.mono, fontWeight = FontWeight.Medium),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(shortPath(file.path.substringBeforeLast('/', "")), style = NeoTypography.Caption, color = colors.faint, maxLines = 1)
                    }
                    Stat(file.added, file.removed)
                }
                if (open == file.path) {
                    Column(Modifier.padding(start = 10.dp, end = 10.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        CompositionLocalProvider(LocalRenderEnv provides env) { file.diffs.forEach { RenderComponent(it) } }
                    }
                }
            }
        }
    }
}

@Composable
private fun Stat(added: Int, removed: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("+$added", style = NeoTypography.Caption.copy(fontWeight = FontWeight.Medium), color = NeoTheme.colors.success)
        Text("−$removed", style = NeoTypography.Caption.copy(fontWeight = FontWeight.Medium), color = NeoTheme.colors.danger)
    }
}
