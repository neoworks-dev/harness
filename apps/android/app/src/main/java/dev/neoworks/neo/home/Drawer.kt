// The sidebar: swiped in from the left edge (or the menu button). On top the way to everything
// (new chat, inbox, all chats), then the project picker, then Pinned, Active and the picked
// project's chats. A long press pins or unpins a chat.
package dev.neoworks.neo.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import com.adamglin.phosphoricons.regular.Copy
import com.adamglin.phosphoricons.regular.PushPin
import androidx.compose.runtime.Composable
import com.adamglin.phosphoricons.regular.PushPinSlash
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Bold
import com.adamglin.phosphoricons.Fill
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.bold.Question
import com.adamglin.phosphoricons.fill.PushPin
import com.adamglin.phosphoricons.regular.CaretDown
import com.adamglin.phosphoricons.regular.CaretUp
import com.adamglin.phosphoricons.regular.ChatsCircle
import com.adamglin.phosphoricons.regular.CurrencyDollar
import com.adamglin.phosphoricons.regular.Folder
import com.adamglin.phosphoricons.regular.GithubLogo
import com.adamglin.phosphoricons.regular.NotePencil
import com.adamglin.phosphoricons.regular.Desktop
import dev.neoworks.neo.machines.whereLabel
import dev.neoworks.neo.ui.PageTitle
import dev.neoworks.neo.ui.pressable
import com.adamglin.phosphoricons.regular.Tray
import dev.neoworks.neo.bus.BusState
import dev.neoworks.neo.sessions.Project
import dev.neoworks.neo.sessions.SessionRow
import dev.neoworks.neo.sessions.SidebarLists
import dev.neoworks.neo.sessions.ago
import dev.neoworks.neo.sessions.isHome
import dev.neoworks.neo.sessions.projectLabel
import dev.neoworks.neo.sessions.projectName
import dev.neoworks.ui.Icon
import dev.neoworks.ui.IconButton
import dev.neoworks.ui.LoadingSpinner
import dev.neoworks.ui.NeoTheme
import dev.neoworks.ui.Text
import dev.neoworks.ui.tokens.NeoTypography
import kotlinx.coroutines.delay

/** Where the drawer can send the user. */
interface DrawerActions {
    fun openChat(id: String)
    fun openInbox()
    fun openOverview()
    /** The GitHub page of the repository in [cwd]. */
    fun openGithub(cwd: String)
    /** What the agents cost. */
    fun openSpend()
    fun newChat()
    /** The paired computers: their state, rename, forget, add one. */
    fun computers()
    fun pickProject(cwd: String?)
    fun togglePin(id: String)
}

@Composable
fun Drawer(
    lists: SidebarLists,
    connection: BusState,
    project: String?,
    pinned: Set<String>,
    current: String?,
    /** The folder whose GitHub the drawer opens: the picked project's, else the open chat's; null for none. */
    githubCwd: String?,
    actions: DrawerActions,
) {
    val colors = NeoTheme.colors
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(30_000)
            value = System.currentTimeMillis()
        }
    }
    var picking by rememberSaveable { mutableStateOf(false) }
    // On a phone the tab bar leads to the pages; docked beside a wide screen, the sidebar does.
    val docked = LocalSidebarDocked.current
    Column(Modifier.fillMaxHeight().width(320.dp).background(colors.canvas).statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 16.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("neo", Modifier.weight(1f), style = PageTitle)
            ConnectionDot(connection)
            IconButton(PhosphorIcons.Regular.Desktop, "Computers", actions::computers)
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f), contentPadding = PaddingValues(start = 10.dp, end = 10.dp, bottom = 24.dp)) {
            item(key = "new") { NavRow(PhosphorIcons.Regular.NotePencil, "New chat", onClick = actions::newChat) }
            if (docked) {
                item(key = "inbox") {
                    NavRow(PhosphorIcons.Regular.Tray, "Inbox", badge = lists.asking.takeIf { it > 0 }, onClick = actions::openInbox)
                }
                item(key = "all") { NavRow(PhosphorIcons.Regular.ChatsCircle, "All chats", onClick = actions::openOverview) }
                if (githubCwd != null) {
                    item(key = "github") {
                        NavRow(PhosphorIcons.Regular.GithubLogo, "GitHub · ${projectName(githubCwd)}", onClick = { actions.openGithub(githubCwd) })
                    }
                }
                item(key = "spend") { NavRow(PhosphorIcons.Regular.CurrencyDollar, "Spend", onClick = actions::openSpend) }
            }

            // Only once there are folders to pick: until then the chats are all there is.
            if (project != null || lists.projects.isNotEmpty()) {
                item(key = "project") {
                    ProjectPicker(project, lists.projects, picking, onToggle = { picking = !picking }) {
                        actions.pickProject(it)
                        picking = false
                    }
                }
            }
            rows("pinned", "Pinned", lists.pinned, pinned, current, now, showProject = true, actions)
            rows("active", "Active", lists.active, pinned, current, now, showProject = true, actions)
            rows("chats", if (project == null) "Chats" else projectName(project), lists.chats, pinned, current, now, showProject = project == null, actions)
            if (lists.pinned.isEmpty() && lists.chats.isNotEmpty()) {
                item(key = "hint") {
                    Text(
                        "Long-press a chat to pin it.",
                        Modifier.padding(start = 12.dp, top = 12.dp),
                        style = NeoTypography.Caption,
                        color = colors.faint,
                    )
                }
            }
        }
    }
}

@Composable
private fun ConnectionDot(connection: BusState) {
    val colors = NeoTheme.colors
    val color = when (connection) {
        is BusState.Connected -> colors.success
        is BusState.Connecting -> colors.warning
        is BusState.Disconnected -> colors.faint
        is BusState.Failed -> colors.danger
    }
    Box(Modifier.padding(end = 4.dp).size(8.dp).clip(CircleShape).background(color))
}

@Composable
private fun NavRow(icon: ImageVector, label: String, badge: Int? = null, onClick: () -> Unit) {
    val colors = NeoTheme.colors
    Row(
        Modifier.fillMaxWidth().pressable(onClick, shape = RoundedCornerShape(14.dp)).clip(RoundedCornerShape(14.dp)).padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, null, size = 20.dp, tint = colors.muted)
        Text(label, Modifier.weight(1f), style = NeoTypography.Body.copy(fontWeight = FontWeight.SemiBold))
        if (badge != null) {
            Box(
                Modifier.clip(CircleShape).background(colors.warning).padding(horizontal = 8.dp, vertical = 1.dp),
                contentAlignment = Alignment.Center,
            ) { Text("$badge", style = NeoTypography.Caption.copy(fontWeight = FontWeight.SemiBold), color = colors.surface) }
        }
    }
}

/** The picked project (or all), opening into the list of projects. */
@Composable
private fun ProjectPicker(project: String?, projects: List<Project>, open: Boolean, onToggle: () -> Unit, onPick: (String?) -> Unit) {
    val colors = NeoTheme.colors
    Column(
        Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 4.dp).clip(RoundedCornerShape(20.dp)).background(colors.sunken),
    ) {
        Row(
            Modifier.fillMaxWidth().pressable(onToggle).padding(horizontal = 12.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(PhosphorIcons.Regular.Folder, null, size = 20.dp, tint = colors.accent)
            Column(Modifier.weight(1f)) {
                Text("Project", style = NeoTypography.Caption, color = colors.faint)
                Text(
                    project?.let(::projectName) ?: "All chats",
                    style = NeoTypography.BodySmall.copy(fontWeight = FontWeight.Medium),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(if (open) PhosphorIcons.Regular.CaretUp else PhosphorIcons.Regular.CaretDown, null, size = 14.dp, tint = colors.faint)
        }
        AnimatedVisibility(open) {
            Column(Modifier.padding(bottom = 6.dp)) {
                ProjectOption("All chats", null, project == null, busy = 0) { onPick(null) }
                projects.forEach { p ->
                    ProjectOption(p.name, "${p.chats}", project?.trimEnd('/') == p.cwd, p.busy) { onPick(p.cwd) }
                }
            }
        }
    }
}

@Composable
private fun ProjectOption(name: String, count: String?, selected: Boolean, busy: Int, onClick: () -> Unit) {
    val colors = NeoTheme.colors
    Row(
        Modifier.fillMaxWidth().combinedClickable(onClick = onClick).padding(start = 44.dp, end = 14.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            name,
            Modifier.weight(1f),
            style = NeoTypography.BodySmall.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal),
            color = if (selected) colors.accent else colors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (busy > 0) Box(Modifier.size(6.dp).clip(CircleShape).background(colors.accent))
        if (count != null) Text(count, style = NeoTypography.Caption, color = colors.faint)
    }
}

private fun LazyListScope.rows(
    key: String,
    title: String,
    rows: List<SessionRow>,
    pinned: Set<String>,
    current: String?,
    now: Long,
    showProject: Boolean,
    actions: DrawerActions,
) {
    if (rows.isEmpty()) return
    item(key = "h:$key") {
        Text(
            title,
            Modifier.padding(start = 12.dp, top = 22.dp, bottom = 6.dp),
            style = NeoTypography.Body.copy(fontWeight = FontWeight.Bold),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    items(rows, key = { "$key:${it.info.id}" }) { row ->
        ChatRow(row, row.info.id in pinned, row.info.id == current, now, showProject, actions)
    }
}

/**
 * A chat in the sidebar; long-pressed, a small menu: pin or unpin, its repository on GitHub, its
 * id. (No swipe: a sideways drag on the sidebar moves the sidebar.)
 */
@Composable
private fun ChatRow(row: SessionRow, pinned: Boolean, selected: Boolean, now: Long, showProject: Boolean, actions: DrawerActions) {
    val clipboard = LocalClipboardManager.current
    var menu by remember { mutableStateOf(false) }
    Box {
        ChatRowContent(row, pinned, selected, now, showProject, actions, onMenu = { menu = true })
        DropdownMenu(
            expanded = menu,
            onDismissRequest = { menu = false },
            containerColor = NeoTheme.colors.surface,
            shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, NeoTheme.colors.line),
            shadowElevation = 0.dp,
            tonalElevation = 0.dp,
        ) {
            MenuItem(if (pinned) "Unpin" else "Pin", if (pinned) PhosphorIcons.Regular.PushPinSlash else PhosphorIcons.Regular.PushPin) {
                menu = false
                actions.togglePin(row.info.id)
            }
            // A chat without a project has no repository.
            if (!isHome(row.info.cwd)) {
                MenuItem("Open in GitHub", PhosphorIcons.Regular.GithubLogo) {
                    menu = false
                    actions.openGithub(row.info.cwd)
                }
            }
            MenuItem("Copy session id", PhosphorIcons.Regular.Copy) {
                menu = false
                clipboard.setText(AnnotatedString(row.info.id))
            }
        }
    }
}

@Composable
private fun MenuItem(label: String, icon: ImageVector, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(label, style = NeoTypography.Body) },
        leadingIcon = { Icon(icon, null, size = 18.dp, tint = NeoTheme.colors.muted) },
        onClick = onClick,
        modifier = Modifier.heightIn(min = 48.dp),
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChatRowContent(
    row: SessionRow,
    pinned: Boolean,
    selected: Boolean,
    now: Long,
    showProject: Boolean,
    actions: DrawerActions,
    onMenu: () -> Unit,
) {
    val colors = NeoTheme.colors
    val session = row.info
    val unseen = session.unseen == true
    Row(
        Modifier
            .fillMaxWidth()
            // A finger's height: the list is long and its rows sit close.
            .heightIn(min = 48.dp)
            .pressable(onClick = { actions.openChat(session.id) }, onLongClick = onMenu, shape = RoundedCornerShape(14.dp))
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) colors.sunken else colors.canvas)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) {
            when {
                row.asking > 0 -> Box(
                    Modifier.size(16.dp).clip(CircleShape).background(colors.warningSoft),
                    contentAlignment = Alignment.Center,
                ) { Icon(PhosphorIcons.Bold.Question, "Needs your answer", size = 10.dp, tint = colors.warning) }
                row.working -> LoadingSpinner(size = 14.dp, thickness = 1.8f, color = colors.accent, label = "Working")
                unseen -> Box(Modifier.size(8.dp).clip(CircleShape).background(colors.accent))
                pinned -> Icon(PhosphorIcons.Fill.PushPin, "Pinned", size = 12.dp, tint = colors.faint)
                else -> Box(Modifier.size(6.dp).clip(CircleShape).background(colors.line))
            }
        }
        Column(Modifier.weight(1f)) {
            Text(
                session.title ?: "Untitled chat",
                style = NeoTypography.BodySmall.copy(
                    fontSize = 14.sp,
                    fontWeight = if (unseen || row.asking > 0 || selected) FontWeight.SemiBold else FontWeight.Normal,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val where = if (showProject) whereLabel(session.id, projectLabel(session.cwd)) else null
            if (where != null) {
                Text(
                    where,
                    style = NeoTypography.Caption.copy(fontSize = 12.sp),
                    color = colors.faint,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(2.dp))
        Text(ago(session.lastActivity, now), style = NeoTypography.Caption.copy(fontSize = 12.sp), color = colors.faint)
    }
}
