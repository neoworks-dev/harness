// The app once paired: the sidebar over one page. The pages stack as [overview, one page]: a
// chat, the inbox or a new chat goes on top of the overview, replacing whatever was there, so
// back always leads to the overview and from there out. The app opens into the chat open last.
package dev.neoworks.neo.home

import android.net.Uri
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import dev.neoworks.neo.NeoApp
import dev.neoworks.neo.session.AgentScreen
import dev.neoworks.neo.session.SessionScreen
import dev.neoworks.neo.session.SessionViewModel
import dev.neoworks.neo.sessions.SessionsScreen
import dev.neoworks.neo.sessions.sidebar
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val OVERVIEW = "overview"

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
fun HomeScreen(app: NeoApp, open: String?, onOpened: () -> Unit, onPair: () -> Unit) {
    val nav = rememberNavController()
    val drawer = rememberDrawerState(DrawerValue.Closed)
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

    fun closeDrawer() = scope.launch { drawer.close() }
    val openDrawer: () -> Unit = { scope.launch { drawer.open() } }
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
            override fun pair() {
                closeDrawer()
                onPair()
            }
            override fun pickProject(cwd: String?) = app.places.pickProject(cwd)
            override fun togglePin(id: String) = app.places.togglePin(id)
        }
    }

    ModalNavigationDrawer(
        drawerState = drawer,
        scrimColor = Color.Black.copy(alpha = 0.32f),
        drawerContent = { Drawer(lists, connection, project, pinned, current, actions) },
    ) {
        NavHost(nav, startDestination = OVERVIEW) {
            composable(OVERVIEW) {
                SessionsScreen(viewModel = viewModel(), onOpen = openChat, onPair = onPair, onMenu = openDrawer)
            }
            composable("chat/{id}") { backStackEntry ->
                val id = backStackEntry.arguments?.getString("id") ?: return@composable
                SessionScreen(
                    viewModel = viewModel(key = id, factory = SessionViewModel.factory(app, id, withCommands = true)),
                    onMenu = openDrawer,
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
            composable("inbox") { InboxScreen(onMenu = openDrawer, onOpen = openChat) }
            composable("new") { NewChatScreen(onMenu = openDrawer, onCreated = openChat) }
        }
    }
}
