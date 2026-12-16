// The app once paired: the sidebar over one page. The pages stack as [overview, one page]: a
// chat, the inbox or a new chat goes on top of the overview, replacing whatever was there, so
// back always leads to the overview and from there out. The app opens into the chat open last.
package dev.neoworks.neo.home

import android.net.Uri
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import dev.neoworks.neo.NeoApp
import dev.neoworks.neo.GithubItem
import dev.neoworks.neo.github.GithubItemScreen
import dev.neoworks.neo.github.GithubItemViewModel
import dev.neoworks.neo.github.GithubListViewModel
import dev.neoworks.neo.github.GithubScreen
import dev.neoworks.neo.github.Kind
import dev.neoworks.neo.session.AgentScreen
import dev.neoworks.neo.session.SessionScreen
import dev.neoworks.neo.session.SessionViewModel
import dev.neoworks.neo.sessions.projectName
import dev.neoworks.neo.terminal.TerminalScreen
import dev.neoworks.neo.terminal.TerminalsViewModel
import dev.neoworks.neo.sessions.SessionsScreen
import dev.neoworks.neo.sessions.sidebar
import dev.neoworks.neo.spend.SpendScreen
import dev.neoworks.neo.spend.SpendViewModel
import kotlinx.coroutines.delay
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import dev.neoworks.neo.machines.ComputersSheet
import dev.neoworks.neo.machines.LocalComputerOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Fill
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.fill.Folders
import com.adamglin.phosphoricons.regular.Folders
import com.adamglin.phosphoricons.fill.ChatsCircle
import com.adamglin.phosphoricons.fill.GithubLogo
import com.adamglin.phosphoricons.fill.Tray
import com.adamglin.phosphoricons.regular.ChatsCircle
import com.adamglin.phosphoricons.regular.GithubLogo
import com.adamglin.phosphoricons.regular.Tray
import dev.neoworks.neo.ui.LocalTabBarSpace
import dev.neoworks.neo.ui.TAB_BAR_HEIGHT
import dev.neoworks.neo.ui.Tab
import dev.neoworks.neo.ui.TabBar
import dev.neoworks.ui.NeoTheme

private const val OVERVIEW = "overview"

// The tab bar's tabs, by name.
private const val TAB_CHATS = "chats"
private const val TAB_INBOX = "inbox"
private const val TAB_GITHUB = "github"
private const val TAB_PROJECTS = "projects"

/** A page coming in: from a little to the right going forward, from a little to the left going back. */
private fun pageIn(forward: Boolean): EnterTransition =
    fadeIn(tween(220, delayMillis = 40)) +
        slideInHorizontally(spring(stiffness = Spring.StiffnessMediumLow)) { width -> (if (forward) width else -width) / 8 }

/** A page leaving: fading as it slides a little the other way. */
private fun pageOut(forward: Boolean): ExitTransition =
    fadeOut(tween(160)) +
        slideOutHorizontally(spring(stiffness = Spring.StiffnessMediumLow)) { width -> (if (forward) -width else width) / 8 }

/** A repository's GitHub page (by a chat's computer and folder), or with a kind and number one issue or pull request of it. */
private fun githubRoute(machine: String, cwd: String, kind: Kind? = null, number: Long? = null): String {
    val base = "github/${Uri.encode(machine)}/${Uri.encode(cwd)}"
    return if (kind == null || number == null) base else "$base/${kind.wire}/$number"
}

private fun NavHostController.show(route: String) {
    navigate(route) {
        popUpTo(OVERVIEW)
        launchSingleTop = true
    }
}

/**
 * [open]: a chat to show now (from a notification), handled once, then [onOpened]. [onPair]
 * leaves for the pairing screen, to add a computer.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    app: NeoApp,
    open: String?,
    onOpened: () -> Unit,
    onPair: () -> Unit,
    /** Shared from another app: a new chat opens starting with it. */
    share: Shared? = null,
    onShareTaken: () -> Unit = {},
    /** An issue or pull request to open, from a GitHub notification. */
    github: GithubItem? = null,
    onGithubOpened: () -> Unit = {},
) {
    val nav = rememberNavController()
    val sessions by app.sessionStore.sessions.collectAsStateWithLifecycle()
    val loaded by app.sessionStore.loaded.collectAsStateWithLifecycle()
    val connection by app.machines.connection.collectAsStateWithLifecycle()
    val pinned by app.places.pinned.collectAsStateWithLifecycle()
    val project by app.places.project.collectAsStateWithLifecycle()
    // A minute's tick, so a chat that ended a while ago leaves Active without a session changing.
    var minute by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000)
            minute = System.currentTimeMillis()
        }
    }
    val lists = remember(sessions, pinned, project, minute) { sidebar(sessions, pinned, project, minute) }
    val entry by nav.currentBackStackEntryAsState()
    val current = entry?.arguments?.getString("id")
    // The repository the GitHub tab opens: the picked project's, else the open chat's, else that
    // of the chat open last.
    val githubCwd = project
        ?: (current ?: app.places.lastSession)?.let { id -> sessions.firstOrNull { it.id == id }?.cwd }
    // The computer a folder is on: the open chat's when it works there, else that of the newest
    // chat in it, else any.
    fun machineFor(cwd: String): String? {
        val here = current?.let { app.machines.of(it) }?.takeIf { it.store.get(current)?.cwd == cwd }
        val newest = sessions.firstOrNull { it.cwd.trimEnd('/') == cwd.trimEnd('/') }?.let { app.machines.of(it.id) }
        return (here ?: newest ?: app.machines.any)?.id
    }

    // Sent from GitHub's page: into the input of the chat it was opened over, else of a new chat
    // in the repository's folder.
    var sent by remember { mutableStateOf<Shared?>(null) }
    var showComputers by remember { mutableStateOf(false) }
    // (The sidebar's actions are made once: they ask the latest.)
    val latestMachineFor = rememberUpdatedState<(String) -> String?> { cwd -> machineFor(cwd) }
    val sendToChat: (String, String, String) -> Unit = { machine, cwd, text ->
        val chat = runCatching { nav.getBackStackEntry("chat/{id}") }.getOrNull()
        val id = chat?.arguments?.getString("id")
        if (chat != null && id != null) {
            app.drafts.put(id, Shared(text))
            nav.popBackStack(chat.destination.id, inclusive = false)
        } else {
            sent = Shared(text, cwd = cwd, machine = machine)
            nav.show("new")
        }
    }
    val openChat: (String) -> Unit = { id ->
        app.places.lastSession = id
        nav.show("chat/${Uri.encode(id)}")
    }

    // Open into the chat open last, once.
    LaunchedEffect(Unit) {
        val last = app.places.lastSession
        if (open == null && last != null) nav.show("chat/${Uri.encode(last)}")
    }
    LaunchedEffect(open) {
        if (open != null) {
            openChat(open)
            onOpened()
        }
    }
    LaunchedEffect(share) {
        if (share != null) nav.show("new")
    }
    LaunchedEffect(github) {
        val item = github ?: return@LaunchedEffect
        // Over its list, so back goes to the repository's issues and pull requests.
        nav.show(githubRoute(item.machine, item.cwd))
        nav.navigate(githubRoute(item.machine, item.cwd, item.kind, item.number))
        onGithubOpened()
    }
    // Pins and the last chat of sessions the daemon deleted go.
    LaunchedEffect(sessions, loaded) {
        if (loaded) app.places.forgetMissing(sessions.mapTo(HashSet()) { it.id })
    }

    val actions = remember(nav) {
        object : DrawerActions {
            override fun openChat(id: String) = openChat(id)
            override fun openInbox() = nav.show("inbox")
            override fun openOverview() {
                nav.popBackStack(OVERVIEW, inclusive = false)
            }
            override fun newChat() = nav.show("new")
            override fun openGithub(cwd: String) {
                latestMachineFor.value(cwd)?.let { nav.show(githubRoute(it, cwd)) }
            }
            override fun openSpend() = nav.show("spend")
            override fun computers() {
                showComputers = true
            }
            override fun pickProject(cwd: String?) = app.places.pickProject(cwd)
            override fun togglePin(id: String) = app.places.togglePin(id)
        }
    }

    // With several computers, a chat's row says which it is on.
    val machineList by app.machines.list.collectAsStateWithLifecycle()
    val computerOf: (String) -> String? = remember(machineList) {
        { id -> if (machineList.size > 1) app.machines.of(id)?.name else null }
    }
    // The tab a page belongs to, by its route: a chat and a new chat are under Chats. Pages opened
    // over another (an issue, an agent, a terminal) have none, and the tabs hide.
    val tab = when (entry?.destination?.route) {
        OVERVIEW, "chat/{id}", "new" -> TAB_CHATS
        "projects", "project", "spend" -> TAB_PROJECTS
        "inbox" -> TAB_INBOX
        "github/{machine}/{cwd}" -> TAB_GITHUB
        else -> null
    }
    val tabs = remember(githubCwd) {
        listOfNotNull(
            Tab("Chats", TAB_CHATS, PhosphorIcons.Regular.ChatsCircle, PhosphorIcons.Fill.ChatsCircle),
            Tab("Projects", TAB_PROJECTS, PhosphorIcons.Regular.Folders, PhosphorIcons.Fill.Folders),
            Tab("Inbox", TAB_INBOX, PhosphorIcons.Regular.Tray, PhosphorIcons.Fill.Tray),
            githubCwd?.let { Tab("GitHub", TAB_GITHUB, PhosphorIcons.Regular.GithubLogo, PhosphorIcons.Fill.GithubLogo) },
        )
    }
    val onTab: (Tab) -> Unit = { item ->
        when (item.route) {
            TAB_CHATS -> actions.openOverview()
            TAB_PROJECTS -> nav.show("projects")
            TAB_INBOX -> actions.openInbox()
            TAB_GITHUB -> githubCwd?.let(actions::openGithub)
        }
    }
    // A project's page: picked, so the GitHub tab and a new chat follow it.
    val openProject: (String) -> Unit = { cwd ->
        app.places.pickProject(cwd)
        nav.navigate("project")
    }

    CompositionLocalProvider(LocalComputerOf provides computerOf) {
    DockedSidebar(sidebar = { Drawer(lists, connection, project, pinned, current, githubCwd, actions) }) {
        // Docked beside a wide screen, the sidebar leads to the pages and there are no tabs. The
        // tab pages' sheets end above the bar whichever page is showing, so none jumps as it goes.
        val docked = LocalSidebarDocked.current
        val showTabs = tab != null && !docked
        val tabSpace = if (docked) 0.dp else TAB_BAR_HEIGHT + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        Box(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalTabBarSpace provides tabSpace) {
        // Pages come in from the side a little as they fade in, and the one below eases back.
        NavHost(
            nav,
            startDestination = OVERVIEW,
            enterTransition = { pageIn(forward = true) },
            exitTransition = { pageOut(forward = true) },
            popEnterTransition = { pageIn(forward = false) },
            popExitTransition = { pageOut(forward = false) },
        ) {
            composable(OVERVIEW) {
                SessionsScreen(viewModel = viewModel(), onOpen = openChat, onPair = onPair, onComputers = actions::computers, onNewChat = actions::newChat)
            }
            composable("chat/{id}") { backStackEntry ->
                val id = backStackEntry.arguments?.getString("id") ?: return@composable
                SessionScreen(
                    viewModel = viewModel(key = id, factory = SessionViewModel.factory(app, id, withCommands = true)),
                    // On top of its chat: back returns to it.
                    onOpenGithub = { cwd -> app.machines.of(id)?.let { nav.navigate(githubRoute(it.id, cwd)) } },
                    onOpenTerminal = { nav.navigate("terminal/${Uri.encode(id)}") },
                    onOpenChat = openChat,
                    onOpenAgent = { run ->
                        val child = run.subagent.child
                        if (child != null) {
                            openChat(child)
                        } else {
                            // On top of its chat: back returns to it, and the chat's model (its
                            // subagents, Stop) stays alive for the agent's screen.
                            nav.navigate("agent/${Uri.encode(id)}/${Uri.encode(run.subagent.id)}/${Uri.encode(run.subagent.agent)}")
                        }
                    },
                )
            }
            composable("agent/{id}/{sub}/{agent}") { backStackEntry ->
                val id = backStackEntry.arguments?.getString("id") ?: return@composable
                val sub = backStackEntry.arguments?.getString("sub") ?: return@composable
                val agent = backStackEntry.arguments?.getString("agent") ?: return@composable
                val chatEntry = remember(backStackEntry) { nav.previousBackStackEntry }
                if (chatEntry == null) return@composable
                AgentScreen(
                    viewModel = viewModel(key = "$id#$agent", factory = SessionViewModel.factory(app, id, agent = agent)),
                    parent = viewModel(viewModelStoreOwner = chatEntry, key = id, factory = SessionViewModel.factory(app, id, withCommands = true)),
                    subagentId = sub,
                    onBack = { nav.popBackStack() },
                )
            }
            // Over its chat: the agent's commands come from the chat's view, shells from its computer.
            composable("terminal/{id}") { backStackEntry ->
                val id = backStackEntry.arguments?.getString("id") ?: return@composable
                val chatEntry = remember(backStackEntry) { nav.previousBackStackEntry } ?: return@composable
                val chat: SessionViewModel = viewModel(viewModelStoreOwner = chatEntry, key = id, factory = SessionViewModel.factory(app, id, withCommands = true))
                val chatState by chat.state.collectAsStateWithLifecycle()
                val bus = app.busOf(id) ?: return@composable
                val cwd = chatState.info?.cwd
                TerminalScreen(
                    viewModel = viewModel(key = "term:$id", factory = TerminalsViewModel.factory(bus, cwd)),
                    items = chatState.view?.items.orEmpty(),
                    title = cwd?.let { projectName(it) } ?: "Terminal",
                    subtitle = cwd,
                    onBack = { nav.popBackStack() },
                )
            }
            composable("github/{machine}/{cwd}") { backStackEntry ->
                val machine = backStackEntry.arguments?.getString("machine")?.let { app.machines.byId(it) } ?: return@composable
                val cwd = backStackEntry.arguments?.getString("cwd") ?: return@composable
                GithubScreen(
                    viewModel = viewModel(key = "gh:${machine.id}:$cwd", factory = GithubListViewModel.factory(machine, cwd)),
                    onBack = { nav.popBackStack() },
                    onOpen = { kind, number -> nav.navigate(githubRoute(machine.id, cwd, kind, number)) },
                    onSend = { text -> sendToChat(machine.id, cwd, text) },
                )
            }
            composable("github/{machine}/{cwd}/{kind}/{number}") { backStackEntry ->
                val machine = backStackEntry.arguments?.getString("machine")?.let { app.machines.byId(it) } ?: return@composable
                val cwd = backStackEntry.arguments?.getString("cwd") ?: return@composable
                val kind = if (backStackEntry.arguments?.getString("kind") == "pr") Kind.Pr else Kind.Issue
                val number = backStackEntry.arguments?.getString("number")?.toLongOrNull() ?: return@composable
                GithubItemScreen(
                    viewModel = viewModel(
                        key = "gh:${machine.id}:$cwd:${kind.wire}:$number",
                        factory = GithubItemViewModel.factory(machine, cwd, kind, number),
                    ),
                    onBack = { nav.popBackStack() },
                    onSend = { text -> sendToChat(machine.id, cwd, text) },
                )
            }
            composable("inbox") { InboxScreen(onOpen = openChat) }
            composable("projects") {
                ProjectsScreen(lists.projects, onOpen = openProject, onSpend = { nav.navigate("spend") })
            }
            composable("project") {
                val cwd = project ?: return@composable
                SessionsScreen(
                    viewModel = viewModel(),
                    onOpen = openChat,
                    onPair = onPair,
                    onNewChat = actions::newChat,
                    project = cwd,
                    onBack = { nav.popBackStack() },
                    onGithub = { actions.openGithub(cwd) },
                )
            }
            composable("spend") { SpendScreen(viewModel = viewModel(), onBack = { nav.popBackStack() }) }
            composable("new") {
                NewChatScreen(
                    onCreated = openChat,
                    share = share ?: sent,
                    onShareTaken = {
                        if (share != null) onShareTaken() else sent = null
                    },
                )
            }
        }
        }
        AnimatedVisibility(
            showTabs,
            Modifier.align(Alignment.BottomCenter),
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            TabBar(tabs, active = tab, onSelect = onTab)
        }
        }
    }
    }

    if (showComputers) {
        ModalBottomSheet(onDismissRequest = { showComputers = false }, containerColor = NeoTheme.colors.canvas) {
            ComputersSheet(app.machines, onAdd = {
                showComputers = false
                onPair()
            })
        }
    }
}
