// The inbox: every question open across the chats (permission requests and choices), answered
// right here. A delegating chat carries copies of its subagents' questions, so only top-level
// chats are followed. Each one's view is subscribed while the inbox is shown (ViewLeases share
// it with an open chat).
package dev.neoworks.neo.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.regular.CaretRight
import com.adamglin.phosphoricons.regular.CheckCircle
import com.adamglin.phosphoricons.regular.List
import dev.neoworks.neo.NeoApp
import dev.neoworks.neo.sessions.groupSessions
import dev.neoworks.neo.sessions.projectName
import dev.neoworks.neo.session.AskItem
import dev.neoworks.neo.session.SessionViewModel
import dev.neoworks.neo.session.rememberItemEnv
import dev.neoworks.neo.ui.render.LocalRenderEnv
import dev.neoworks.neo.ui.render.asksUser
import dev.neoworks.ui.Icon
import dev.neoworks.ui.IconButton
import dev.neoworks.ui.LoadingSpinner
import dev.neoworks.ui.NeoTheme
import dev.neoworks.ui.Text
import dev.neoworks.ui.tokens.NeoTypography

@Composable
fun InboxScreen(onMenu: () -> Unit, onOpen: (String) -> Unit) {
    val app = LocalContext.current.applicationContext as NeoApp
    val sessions by app.sessionStore.sessions.collectAsStateWithLifecycle()
    val asking = remember(sessions) { groupSessions(sessions).needsAnswer.map { it.info } }
    val colors = NeoTheme.colors

    Column(Modifier.fillMaxSize().background(colors.canvas).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 4.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!LocalSidebarDocked.current) IconButton(PhosphorIcons.Regular.List, "Chats", onMenu)
            Text("Inbox", Modifier.weight(1f).padding(start = 4.dp), style = NeoTypography.Title.copy(fontWeight = FontWeight.Medium))
        }
        if (asking.isEmpty()) {
            Column(
                Modifier.fillMaxSize().padding(bottom = 80.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
            ) {
                Icon(PhosphorIcons.Regular.CheckCircle, null, size = 36.dp, tint = colors.success)
                Text("Nothing waits for you.", style = NeoTypography.BodySmall, color = colors.muted)
            }
            return
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            items(asking, key = { it.id }) { session ->
                Questions(app, session.id, session.title ?: "Untitled session", projectName(session.cwd), onOpen)
            }
        }
    }
}

/** One chat's open questions under its title; the title opens the chat. */
@Composable
private fun Questions(app: NeoApp, id: String, title: String, project: String, onOpen: (String) -> Unit) {
    val viewModel: SessionViewModel = viewModel(key = "inbox:$id", factory = SessionViewModel.factory(app, id))
    val state by viewModel.state.collectAsStateWithLifecycle()
    val imageUrl: suspend (String) -> String? = remember(app, id) { { src -> app.assetsOf(id)?.imageUrl(src) } }
    val colors = NeoTheme.colors
    val asks = remember(state.view?.items) {
        state.view?.items.orEmpty().filter { it.kind == "tool" && it.component.asksUser() }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth().clickable { onOpen(id) }.padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = NeoTypography.BodySmall.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(project, style = NeoTypography.Caption, color = colors.faint)
            }
            Icon(PhosphorIcons.Regular.CaretRight, "Open the chat", size = 14.dp, tint = colors.faint)
        }
        when {
            state.view == null -> LoadingSpinner(Modifier.padding(8.dp), size = 18.dp, color = colors.muted)
            // The question is outside the loaded tail, or a subagent's: the chat has it.
            asks.isEmpty() -> Text(
                "Open the chat to answer.",
                Modifier.padding(horizontal = 4.dp),
                style = NeoTypography.Caption,
                color = colors.muted,
            )
            else -> asks.forEach { item ->
                val env = rememberItemEnv(item.ref, viewModel, imageUrl)
                CompositionLocalProvider(LocalRenderEnv provides env.env) { AskItem(item, env.note) }
            }
        }
    }
}
