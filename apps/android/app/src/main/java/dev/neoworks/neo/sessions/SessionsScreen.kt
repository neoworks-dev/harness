package dev.neoworks.neo.sessions

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Bold
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.bold.Question
import com.adamglin.phosphoricons.regular.List
import com.adamglin.phosphoricons.regular.QrCode
import com.adamglin.phosphoricons.regular.Robot
import com.adamglin.phosphoricons.regular.WifiSlash
import dev.neoworks.neo.bus.BusState
import dev.neoworks.neo.machines.whereLabel
import dev.neoworks.ui.Button
import dev.neoworks.ui.ButtonSize
import dev.neoworks.ui.ButtonVariant
import dev.neoworks.ui.Icon
import dev.neoworks.neo.ui.HarnessIcon
import dev.neoworks.neo.home.LocalSidebarDocked
import dev.neoworks.neo.ui.hasHarnessIcon
import dev.neoworks.ui.IconButton
import dev.neoworks.ui.LoadingSpinner
import dev.neoworks.ui.NeoTheme
import dev.neoworks.ui.StatusBadge
import dev.neoworks.ui.StatusTone
import dev.neoworks.ui.Text
import dev.neoworks.ui.tokens.NeoRadius
import dev.neoworks.ui.tokens.NeoTypography
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.withStyle
import com.adamglin.phosphoricons.bold.X
import com.adamglin.phosphoricons.regular.MagnifyingGlass
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.ui.unit.Dp
import dev.neoworks.neo.ui.CARD_RADIUS
import dev.neoworks.neo.ui.PageTitle
import dev.neoworks.neo.ui.PageHeader
import dev.neoworks.neo.ui.PageSheet
import dev.neoworks.neo.ui.RoundButton
import dev.neoworks.neo.ui.cardColor
import com.adamglin.phosphoricons.regular.NotePencil
import com.adamglin.phosphoricons.regular.Desktop
import com.adamglin.phosphoricons.regular.ArrowLeft
import com.adamglin.phosphoricons.regular.GithubLogo
import com.adamglin.phosphoricons.Fill
import com.adamglin.phosphoricons.fill.PushPin
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import dev.neoworks.neo.NeoApp
import dev.neoworks.neo.ui.SectionTitle
import dev.neoworks.neo.ui.bottomSpace
import dev.neoworks.neo.ui.pressable

/** Sessions shown in Recent before "Show all". */
private const val RECENT = 12

/**
 * The sessions: the pinned first, then what needs an answer, what is working, then the rest by
 * activity. A long press pins or unpins one. With a [project], only its chats, under its name.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionsScreen(
    viewModel: SessionsViewModel,
    onOpen: (String) -> Unit,
    onPair: () -> Unit,
    onNewChat: () -> Unit,
    /** The paired computers; null hides the button. */
    onComputers: (() -> Unit)? = null,
    /** A project's folder: its chats only, with a way back and to its GitHub. */
    project: String? = null,
    onBack: () -> Unit = {},
    onGithub: (() -> Unit)? = null,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // Paired by now: questions and finished turns need the permission (Android 13+).
    dev.neoworks.neo.notify.RequestNotificationPermission()
    val places = (LocalContext.current.applicationContext as NeoApp).places
    val pinnedIds by places.pinned.collectAsStateWithLifecycle()
    val shown = remember(state.sessions, project) {
        if (project == null) state.sessions else state.sessions.filter { it.cwd.trimEnd('/') == project.trimEnd('/') }
    }
    val pinnedRows = remember(shown, pinnedIds) {
        groupSessions(shown.filter { it.id in pinnedIds }).let { it.needsAnswer + it.working + it.yourTurn + it.recent }
    }
    val groups = remember(shown, pinnedIds) { groupSessions(shown.filter { it.id !in pinnedIds }) }
    val onPin: (String) -> Unit = places::togglePin
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(30_000)
            value = System.currentTimeMillis()
        }
    }
    var showAll by rememberSaveable { mutableStateOf(false) }
    // refresh() has no completion signal: the indicator stays a moment, the list updates when the reply comes.
    var refreshing by remember { mutableStateOf(false) }
    LaunchedEffect(refreshing) {
        if (refreshing) {
            delay(800)
            refreshing = false
        }
    }

    val query by viewModel.query.collectAsStateWithLifecycle()
    val results by viewModel.results.collectAsStateWithLifecycle()

    // The bottom is the list's: it runs under the tab bar, leaving room for it after its last row.
    val bottom = bottomSpace() + 24.dp
    Column(
        Modifier
            .fillMaxSize()
            .background(NeoTheme.colors.canvas)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            .imePadding(),
    ) {
        PageHeader(
            start = {
                if (project != null) RoundButton(PhosphorIcons.Regular.ArrowLeft, "Back", onBack)
                Text(
                    project?.let(::projectName) ?: "Chats",
                    Modifier.weight(1f, fill = false).padding(start = if (project != null) 4.dp else 8.dp),
                    style = PageTitle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            end = {
                if (onGithub != null) RoundButton(PhosphorIcons.Regular.GithubLogo, "GitHub", onGithub)
                if (onComputers != null) RoundButton(PhosphorIcons.Regular.Desktop, "Computers", onComputers)
                RoundButton(PhosphorIcons.Regular.NotePencil, if (project != null) "New chat here" else "New chat", onNewChat)
            },
        )
        PageSheet { Column(Modifier.fillMaxSize()) {
        Header(state.connection)
        // Search reaches every chat: on a project's page, its list is short enough to look through.
        if (project == null) SearchField(query, viewModel::search)
        if (project == null && query.isNotBlank()) {
            SearchResultsList(query, results, onOpen, bottom, Modifier.weight(1f).fillMaxWidth())
            return@Column
        }
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = {
                refreshing = true
                viewModel.refresh()
            },
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottom)) {
                if (state.connection !is BusState.Connected) {
                    item(key = "banner") { ConnectionCard(state.connection, onPair) }
                }
                if (shown.isEmpty()) {
                    item(key = "empty") { EmptyState(state.connection, state.loading) }
                }
                section("pin", "Pinned", pinnedRows, now, onOpen, onPin, pinned = true)
                section("ask", "Needs you", groups.needsAnswer, now, onOpen, onPin)
                section("work", "Working", groups.working, now, onOpen, onPin)
                section("turn", "Your turn", groups.yourTurn, now, onOpen, onPin)
                val recent = if (showAll) groups.recent else groups.recent.take(RECENT)
                section("recent", "Recent", recent, now, onOpen, onPin)
                if (pinnedRows.isEmpty() && shown.size > 3) {
                    item(key = "hint") {
                        Text(
                            "Long-press a chat to pin it.",
                            Modifier.fillMaxWidth().padding(top = 16.dp),
                            style = NeoTypography.Caption.copy(textAlign = TextAlign.Center),
                            color = NeoTheme.colors.faint,
                        )
                    }
                }
                if (!showAll && groups.recent.size > RECENT) {
                    item(key = "more") {
                        Box(Modifier.fillMaxWidth().padding(top = 12.dp), contentAlignment = Alignment.Center) {
                            Button(onClick = { showAll = true }, variant = ButtonVariant.Ghost, size = ButtonSize.Small) {
                                Text("Show ${groups.recent.size - RECENT} more")
                            }
                        }
                    }
                }
            }
        }
        } }
    }
}

/** Search every chat's conversation; while it holds text, its results replace the list. */
@Composable
private fun SearchField(query: String, onQuery: (String) -> Unit) {
    val colors = NeoTheme.colors
    val style = NeoTypography.BodySmall.copy(color = colors.text)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, bottom = 8.dp)
            .heightIn(min = 48.dp)
            .clip(CircleShape)
            .background(colors.sunken)
            .padding(start = 16.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(PhosphorIcons.Regular.MagnifyingGlass, null, size = 16.dp, tint = colors.faint)
        BasicTextField(
            value = query,
            onValueChange = onQuery,
            modifier = Modifier.weight(1f),
            textStyle = style,
            singleLine = true,
            cursorBrush = SolidColor(colors.accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            decorationBox = { field ->
                Box {
                    if (query.isEmpty()) Text("Search all chats", style = style.copy(color = colors.faint))
                    field()
                }
            },
        )
        if (query.isNotEmpty()) IconButton(PhosphorIcons.Bold.X, "Clear the search", { onQuery("") }, size = ButtonSize.Small, iconSize = 14.dp)
    }
}

@Composable
private fun SearchResultsList(query: String, results: SearchResults?, onOpen: (String) -> Unit, bottom: Dp, modifier: Modifier) {
    val colors = NeoTheme.colors
    val current = results?.takeIf { it.query == query }
    val groups = current?.groups
    when {
        current == null -> Box(modifier, contentAlignment = Alignment.TopCenter) {
            LoadingSpinner(Modifier.padding(top = 32.dp), size = 18.dp, color = colors.muted)
        }
        groups == null -> Box(modifier.padding(24.dp), contentAlignment = Alignment.TopCenter) {
            Text("Couldn't search: the desktop isn't reachable.", style = NeoTypography.BodySmall, color = colors.muted)
        }
        groups.isEmpty() -> Box(modifier.padding(24.dp), contentAlignment = Alignment.TopCenter) {
            Text("Nothing found.", style = NeoTypography.BodySmall, color = colors.muted)
        }
        else -> LazyColumn(modifier, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottom)) {
            items(groups, key = { it.session }) { group -> SearchGroupView(group, onOpen) }
        }
    }
}

@Composable
private fun SearchGroupView(group: SearchGroup, onOpen: (String) -> Unit) {
    val colors = NeoTheme.colors
    Column(
        Modifier
            .fillMaxWidth()
            .pressable({ onOpen(group.session) }, shape = RoundedCornerShape(NeoRadius.Card))
            .clip(RoundedCornerShape(NeoRadius.Card))
            .padding(vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            group.info?.title?.takeIf { it.isNotBlank() } ?: "New chat",
            style = NeoTypography.BodySmall.copy(fontWeight = FontWeight.SemiBold),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        group.info?.let { projectLabel(it.cwd) }?.let {
            Text(it, style = NeoTypography.Caption, color = colors.faint, maxLines = 1)
        }
        group.hits.forEach { hit ->
            val who = when (hit.kind) {
                "user" -> "You"
                "tool" -> "Ran"
                else -> "Agent"
            }
            val text = buildAnnotatedString {
                withStyle(SpanStyle(color = colors.faint)) { append("$who  ") }
                for ((run, matched) in snippetRuns(hit.snippet.replace('\n', ' '))) {
                    if (matched) withStyle(SpanStyle(color = colors.text, fontWeight = FontWeight.SemiBold)) { append(run) } else append(run)
                }
            }
            BasicText(text, style = NeoTypography.Caption.copy(color = colors.muted), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun Header(connection: BusState) {
    Box(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 12.dp)) {
        ConnectionLine(connection)
    }
}

/** A dot and a word for the connection, under the title. */
@Composable
private fun ConnectionLine(connection: BusState) {
    val colors = NeoTheme.colors
    val (color, text) = when (connection) {
        is BusState.Connected -> colors.success to "Connected to your desktop"
        is BusState.Connecting -> colors.warning to "Connecting…"
        is BusState.Disconnected -> colors.faint to "Not connected"
        is BusState.Failed -> colors.danger to "Can't connect"
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(color))
        Text(text, style = NeoTypography.Caption, color = colors.muted)
    }
}

/** Unless connected: what is wrong and the way out. */
@Composable
private fun ConnectionCard(connection: BusState, onPair: () -> Unit) {
    val failed = connection is BusState.Failed
    val colors = NeoTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 16.dp)
            .clip(RoundedCornerShape(CARD_RADIUS))
            .background(if (failed) colors.dangerSoft else cardColor())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (connection is BusState.Connecting) {
            LoadingSpinner(size = 18.dp, color = colors.muted)
        } else {
            Icon(PhosphorIcons.Regular.WifiSlash, null, size = 20.dp, tint = if (failed) colors.danger else colors.muted)
        }
        Text(
            when (connection) {
                is BusState.Failed -> connection.reason
                is BusState.Connecting -> "Reaching your desktop…"
                else -> "Not connected to your desktop."
            },
            Modifier.weight(1f),
            style = NeoTypography.BodySmall,
        )
        if (connection !is BusState.Connecting) {
            Button(onClick = onPair, size = ButtonSize.Small, variant = if (failed) ButtonVariant.Primary else ButtonVariant.Surface) {
                Text(if (failed) "Pair again" else "Pair")
            }
        }
    }
}

@Composable
private fun EmptyState(connection: BusState, loading: Boolean) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 64.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (connection is BusState.Connected && loading) {
            LoadingSpinner(color = NeoTheme.colors.muted)
        } else {
            Icon(PhosphorIcons.Regular.Robot, null, size = 32.dp, tint = NeoTheme.colors.faint)
            Text(
                if (connection is BusState.Connected) "No chats yet. Start one with the pencil above." else "Chats show up once connected.",
                style = NeoTypography.BodySmall,
                color = NeoTheme.colors.muted,
            )
        }
    }
}

/** A titled group of chats, each a card of its own. */
private fun LazyListScope.section(
    key: String,
    title: String,
    rows: List<SessionRow>,
    now: Long,
    onOpen: (String) -> Unit,
    onPin: (String) -> Unit,
    pinned: Boolean = false,
) {
    if (rows.isEmpty()) return
    item(key = "h:$key") {
        Text(title, Modifier.padding(start = 4.dp, top = 24.dp, bottom = 10.dp), style = SectionTitle)
    }
    items(rows, key = { row -> "$key:${row.info.id}" }) { row -> SessionRowView(row, now, pinned, onOpen, onPin) }
}

@Composable
private fun SessionRowView(row: SessionRow, now: Long, pinned: Boolean, onOpen: (String) -> Unit, onPin: (String) -> Unit) {
    val session = row.info
    val colors = NeoTheme.colors
    val unseen = session.unseen == true
    Row(
        Modifier
            .padding(bottom = 8.dp)
            .fillMaxWidth()
            .pressable({ onOpen(session.id) }, onLongClick = { onPin(session.id) }, shape = RoundedCornerShape(CARD_RADIUS))
            .clip(RoundedCornerShape(CARD_RADIUS))
            .background(cardColor())
            .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.padding(top = 2.dp).size(24.dp), contentAlignment = Alignment.Center) {
            when {
                row.asking > 0 -> Box(
                    Modifier.size(22.dp).clip(CircleShape).background(colors.warningSoft),
                    contentAlignment = Alignment.Center,
                ) { Icon(PhosphorIcons.Bold.Question, "Needs your answer", size = 13.dp, tint = colors.warning) }
                row.working -> LoadingSpinner(size = 18.dp, thickness = 2f, color = colors.accent, label = "Working")
                unseen -> Box(Modifier.size(9.dp).clip(CircleShape).background(colors.accent))
                pinned -> Icon(PhosphorIcons.Fill.PushPin, "Pinned", size = 14.dp, tint = colors.muted)
                else -> Box(Modifier.size(7.dp).clip(CircleShape).background(colors.line))
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    session.title ?: "Untitled chat",
                    Modifier.weight(1f),
                    style = NeoTypography.Body.copy(
                        fontSize = 16.sp,
                        lineHeight = 22.sp,
                        fontWeight = if (unseen || row.asking > 0) FontWeight.SemiBold else FontWeight.Medium,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.width(8.dp))
                Text(ago(session.lastActivity, now), style = NeoTypography.Caption, color = colors.faint)
            }
            session.preview?.takeIf { it.isNotBlank() }?.let {
                Text(
                    it,
                    style = NeoTypography.BodySmall.copy(fontSize = 14.sp, lineHeight = 20.sp),
                    color = colors.muted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(
                Modifier.padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (row.asking > 0) {
                    StatusBadge(tone = StatusTone.Amber) { Text(if (row.asking == 1) "1 question" else "${row.asking} questions") }
                }
                // The harness as its mark where it has one, by name where it has none.
                val marked = hasHarnessIcon(session.harness)
                if (marked) HarnessIcon(session.harness, size = 12.dp, mono = true, tint = colors.faint)
                Text(
                    listOfNotNull(whereLabel(session.id, projectLabel(session.cwd)), session.harness.takeUnless { marked }).joinToString(" · "),
                    Modifier.weight(1f, fill = false),
                    style = NeoTypography.Caption,
                    color = colors.faint,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (row.subagents.isNotEmpty()) {
                    val running = row.runningSubagents
                    StatusBadge(tone = if (running > 0) StatusTone.Blue else StatusTone.Neutral) {
                        Text(if (running > 0) "$running of ${row.subagents.size} agents" else "${row.subagents.size} agents")
                    }
                }
                DiffStat(session.added ?: 0, session.removed ?: 0)
            }
        }
    }
}

@Composable
private fun DiffStat(added: Int, removed: Int) {
    if (added == 0 && removed == 0) return
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (added > 0) Text("+$added", style = NeoTypography.Caption, color = NeoTheme.colors.success)
        if (removed > 0) Text("−$removed", style = NeoTypography.Caption, color = NeoTheme.colors.danger)
    }
}
