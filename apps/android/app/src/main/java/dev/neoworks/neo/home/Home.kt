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
import androidx.compose.runtime.rememberCoroutineScope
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
import dev.neoworks.neo.sessions.SessionsScreen
import dev.neoworks.neo.sessions.sidebar
import dev.neoworks.neo.spend.SpendScreen
import dev.neoworks.neo.spend.SpendViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val OVERVIEW = "overview"

/** A page coming in: from a little to the right going forward, from a little to the left going back. */
private fun pageIn(forward: Boolean): EnterTransition =
    fadeIn(tween(220, delayMillis = 40)) +
        slideInHorizontally(spring(stiffness = Spring.StiffnessMediumLow)) { width -> (if (forward) width else -width) / 8 }

/** A page leaving: fading as it slides a little the other way. */
private fun pageOut(forward: Boolean): ExitTransition =
    fadeOut(tween(160)) +
        slideOutHorizontally(spring(stiffness = Spring.StiffnessMediumLow)) { width -> (if (forward) -width else width) / 8 }

/** A repository's GitHub page (by the folder of a chat), or with a kind and number one issue or pull request of it. */
private fun githubRoute(cwd: String, kind: Kind? = null, number: Long? = null): String =
    if (kind == null || number == null) "github/${Uri.encode(cwd)}" else "github/${Uri.encode(cwd)}/${kind.wire}/$number"

private fun NavHostController.show(route: String) {
    navigate(route) {
        popUpTo(OVERVIEW)
        launchSingleTop = true
    }
}

/**
 * [open]: a chat to show now (from a notification), handled once, then [onOpened]. [onPair]
 * leaves for the pairing screen.
 */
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
    val drawer = rememberSwipeDrawerState()
    val scope = rememberCoroutineScope()
    val sessions by app.sessionStore.sessions.collectAsStateWithLifecycle()
    val loaded by app.sessionStore.loaded.collectAsStateWithLifecycle()
    val connection by app.bus.state.collectAsStateWithLifecycle()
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
    // The repository the drawer's GitHub row opens: the picked project's, else the open chat's.
    val githubCwd = project ?: current?.let { id -> sessions.firstOrNull { it.id == id }?.cwd }

    fun closeDrawer() = scope.launch { drawer.close() }
    val openDrawer: () -> Unit = { scope.launch { drawer.open() } }
    // Sent from GitHub's page: into the input of the chat it was opened over, else of a new chat
    // in the repository's folder.
    var sent by remember { mutableStateOf<Shared?>(null) }
    val sendToChat: (String, String) -> Unit = { cwd, text ->
        val chat = runCatching { nav.getBackStackEntry("chat/{id}") }.getOrNull()
        val id = chat?.arguments?.getString("id")
        if (chat != null && id != null) {
            app.drafts.put(id, Shared(text))
            nav.popBackStack(chat.destination.id, inclusive = false)
        } else {
            sent = Shared(text, cwd = cwd)
            nav.show("new")
        }
    }
    val openChat: (String) -> Unit = { id ->
        app.places.lastSession = id
        nav.show("chat/${Uri.encode(id)}")
        closeDrawer()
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
        nav.show(githubRoute(item.cwd))
        nav.navigate(githubRoute(item.cwd, item.kind, item.number))
        onGithubOpened()
    }
    // Pins and the last chat of sessions the daemon deleted go.
    LaunchedEffect(sessions, loaded) {
        if (loaded) app.places.forgetMissing(sessions.mapTo(HashSet()) { it.id })
    }

    val actions = remember(nav) {
        object : DrawerActions {
            override fun openChat(id: String) = openChat(id)
            override fun openInbox() {
                nav.show("inbox")
                closeDrawer()
            }
            override fun openOverview() {
                nav.popBackStack(OVERVIEW, inclusive = false)
                closeDrawer()
            }
            override fun newChat() {
                nav.show("new")
                closeDrawer()
            }
            override fun openGithub(cwd: String) {
                nav.show(githubRoute(cwd))
                closeDrawer()
            }
            override fun openSpend() {
                nav.show("spend")
                closeDrawer()
            }
            override fun pair() {
                closeDrawer()
                onPair()
            }
            override fun pickProject(cwd: String?) = app.places.pickProject(cwd)
            override fun togglePin(id: String) = app.places.togglePin(id)
        }
    }

    SwipeDrawer(
        state = drawer,
        drawerContent = { Drawer(lists, connection, project, pinned, current, githubCwd, actions) },
    ) {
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
                SessionsScreen(viewModel = viewModel(), onOpen = openChat, onPair = onPair, onMenu = openDrawer)
            }
            composable("chat/{id}") { backStackEntry ->
                val id = backStackEntry.arguments?.getString("id") ?: return@composable
                SessionScreen(
                    viewModel = viewModel(key = id, factory = SessionViewModel.factory(app, id, withCommands = true)),
                    onMenu = openDrawer,
                    // On top of its chat: back returns to it.
                    onOpenGithub = { cwd -> nav.navigate(githubRoute(cwd)) },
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
            composable("github/{cwd}") { backStackEntry ->
                val cwd = backStackEntry.arguments?.getString("cwd") ?: return@composable
                GithubScreen(
                    viewModel = viewModel(key = "gh:$cwd", factory = GithubListViewModel.factory(app, cwd)),
                    onBack = { nav.popBackStack() },
                    onOpen = { kind, number -> nav.navigate(githubRoute(cwd, kind, number)) },
                    onSend = { text -> sendToChat(cwd, text) },
                )
            }
            composable("github/{cwd}/{kind}/{number}") { backStackEntry ->
                val cwd = backStackEntry.arguments?.getString("cwd") ?: return@composable
                val kind = if (backStackEntry.arguments?.getString("kind") == "pr") Kind.Pr else Kind.Issue
                val number = backStackEntry.arguments?.getString("number")?.toLongOrNull() ?: return@composable
                GithubItemScreen(
                    viewModel = viewModel(key = "gh:$cwd:${kind.wire}:$number", factory = GithubItemViewModel.factory(app, cwd, kind, number)),
                    onBack = { nav.popBackStack() },
                    onSend = { text -> sendToChat(cwd, text) },
                )
            }
            composable("inbox") { InboxScreen(onMenu = openDrawer, onOpen = openChat) }
            composable("spend") { SpendScreen(viewModel = viewModel(), onMenu = openDrawer) }
            composable("new") {
                NewChatScreen(
                    onMenu = openDrawer,
                    onCreated = openChat,
                    share = share ?: sent,
                    onShareTaken = {
                        if (share != null) onShareTaken() else sent = null
                    },
                )
            }
        }
    }
}
