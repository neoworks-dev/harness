// The projects: every folder the chats work in, the last worked in first. One opens into its
// chats; the spend, which is counted by project, is a button up top.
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
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.regular.CaretRight
import com.adamglin.phosphoricons.regular.CurrencyDollar
import com.adamglin.phosphoricons.regular.Folder
import dev.neoworks.neo.sessions.Project
import dev.neoworks.neo.sessions.ago
import dev.neoworks.neo.ui.CARD_RADIUS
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
fun ProjectsScreen(projects: List<Project>, onOpen: (String) -> Unit, onSpend: () -> Unit) {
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
                    "Projects show up once there are chats.",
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
                items(projects, key = { it.cwd }) { project -> ProjectRow(project, now) { onOpen(project.cwd) } }
            }
        }
    }
}

@Composable
private fun ProjectRow(project: Project, now: Long, onClick: () -> Unit) {
    val colors = NeoTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .pressable(onClick)
            .clip(RoundedCornerShape(CARD_RADIUS))
            .background(cardColor())
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(colors.surface), contentAlignment = Alignment.Center) {
            if (project.busy > 0) {
                LoadingSpinner(size = 18.dp, thickness = 2f, color = colors.accent, label = "Working")
            } else {
                Icon(PhosphorIcons.Regular.Folder, null, size = 20.dp, tint = colors.muted)
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                project.name,
                style = NeoTypography.Body.copy(fontWeight = FontWeight.SemiBold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val chats = if (project.chats == 1) "1 chat" else "${project.chats} chats"
            val working = if (project.busy > 0) " · ${project.busy} working" else ""
            Text("$chats$working · ${ago(project.lastActivity, now)}", style = NeoTypography.Caption, color = colors.faint, maxLines = 1)
        }
        Icon(PhosphorIcons.Regular.CaretRight, null, size = 14.dp, tint = colors.faint)
    }
}
