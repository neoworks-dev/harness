// The projects: every folder the chats work in, the last worked in first (chats with no project
// are not here, only under Chats). One opens into its chats; the spend, which is counted by
// project, is a button up top.
package dev.neoworks.neo.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import dev.neoworks.neo.ui.sheetColor
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.regular.CurrencyDollar
import dev.neoworks.neo.sessions.Project
import dev.neoworks.neo.sessions.ago
import dev.neoworks.neo.ui.CARD_RADIUS
import dev.neoworks.neo.ui.isDark
import dev.neoworks.neo.ui.PageHeader
import dev.neoworks.neo.ui.PageSheet
import dev.neoworks.neo.ui.PageTitle
import dev.neoworks.neo.ui.RoundButton
import dev.neoworks.neo.ui.bottomSpace
import dev.neoworks.neo.ui.cardColor
import dev.neoworks.neo.ui.pressable
import dev.neoworks.ui.Icon
import dev.neoworks.ui.LoadingSpinner
import dev.neoworks.ui.NeoTheme
import dev.neoworks.ui.Text
import dev.neoworks.ui.tokens.NeoTypography
import kotlinx.coroutines.delay

@Composable
fun ProjectsScreen(projects: List<Project>, iconOf: suspend (String) -> String?, onOpen: (String) -> Unit, onSpend: () -> Unit) {
    val colors = NeoTheme.colors
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(30_000)
            value = System.currentTimeMillis()
        }
    }
    Column(Modifier.fillMaxSize().background(colors.canvas).statusBarsPadding()) {
        PageHeader(
            start = { Text("Projects", Modifier.padding(start = 8.dp), style = PageTitle) },
            end = { RoundButton(PhosphorIcons.Regular.CurrencyDollar, "Spend", onSpend) },
        )
        PageSheet {
            if (projects.isEmpty()) {
                Text(
                    "Folders you chat in show up here. Chats with no folder are under Chats.",
                    Modifier.align(Alignment.Center).padding(24.dp),
                    style = NeoTypography.BodySmall,
                    color = colors.muted,
                )
                return@PageSheet
            }
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = bottomSpace() + 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(projects, key = { it.cwd }) { project -> ProjectRow(project, now, iconOf) { onOpen(project.cwd) } }
            }
        }
    }
}

@Composable
private fun ProjectRow(project: Project, now: Long, iconOf: suspend (String) -> String?, onClick: () -> Unit) {
    val colors = NeoTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .pressable(onClick, shape = RoundedCornerShape(CARD_RADIUS))
            .clip(RoundedCornerShape(CARD_RADIUS))
            .background(cardColor())
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        ProjectTile(project, iconOf)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        project.name,
                        Modifier.weight(1f, fill = false),
                        style = NeoTypography.Body.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    folderOf(project.cwd)?.let {
                        Text(it, style = NeoTypography.Caption, color = colors.faint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Text(ago(project.lastActivity, now), style = NeoTypography.Caption, color = colors.faint, maxLines = 1)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    project.latest ?: "No titled chats",
                    Modifier.weight(1f),
                    style = NeoTypography.BodySmall,
                    color = colors.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (project.busy > 0) {
                    Text("${project.busy} working", style = NeoTypography.Caption.copy(fontWeight = FontWeight.Medium), color = colors.success, maxLines = 1)
                } else {
                    Text(if (project.chats == 1) "1 chat" else "${project.chats} chats", style = NeoTypography.Caption, color = colors.faint, maxLines = 1)
                }
            }
        }
    }
}

/**
 * A project's own mark: its favicon, app icon or logo as the desktop finds it in the folder, else
 * its initials on a plain tile; a spinner at its corner while it works.
 */
@Composable
internal fun ProjectTile(project: Project, iconOf: suspend (String) -> String?, size: Dp = 46.dp) {
    val colors = NeoTheme.colors
    val icon by produceState<String?>(null, project.cwd) { value = iconOf(project.cwd) }
    var broken by remember(icon) { mutableStateOf(false) }
    val shown = icon?.takeUnless { broken }
    Box(Modifier.size(size)) {
        Box(
            Modifier.fillMaxSize().clip(RoundedCornerShape(size * 0.3f)).background(if (shown != null) sheetColor() else colors.hover),
            contentAlignment = Alignment.Center,
        ) {
            if (shown != null) {
                AsyncImage(
                    model = shown,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize().padding(size * 0.17f),
                    contentScale = ContentScale.Fit,
                    onState = { if (it is AsyncImagePainter.State.Error) broken = true },
                )
            } else {
                Text(initials(project.name), style = NeoTypography.Body.copy(fontWeight = FontWeight.Bold), color = colors.muted)
            }
        }
        if (project.busy > 0) {
            Box(
                Modifier.align(Alignment.BottomEnd).offset(4.dp, 4.dp).size(20.dp).clip(CircleShape).background(cardColor()),
                contentAlignment = Alignment.Center,
            ) {
                LoadingSpinner(size = 14.dp, thickness = 1.8f, color = colors.success, label = "Working")
            }
        }
    }
}

/** Up to two letters for a name: the first of its first two words, else its first letter. */
internal fun initials(name: String): String {
    val words = name.split(Regex("[-_. ]+|(?<=[a-z])(?=[A-Z])")).filter { it.isNotEmpty() }
    return when {
        words.isEmpty() -> "?"
        words.size == 1 -> words[0].take(1).uppercase()
        else -> (words[0].take(1) + words[1].take(1)).uppercase()
    }
}

/** The folder a project sits in, by its last name ("neoworks"); none for the home folder or the root. */
internal fun folderOf(cwd: String): String? {
    val parts = cwd.trimEnd('/').split('/').filter { it.isNotEmpty() }
    if (parts.size < 2) return null
    val parent = parts[parts.size - 2]
    // /home/<user> itself, the parent of a project right in home.
    if (parts.size == 3 && parts[0] == "home") return "~"
    return parent
}
