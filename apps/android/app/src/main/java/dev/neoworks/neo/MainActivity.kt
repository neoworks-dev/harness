package dev.neoworks.neo

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import dev.neoworks.neo.pairing.PairingScreen
import dev.neoworks.neo.pairing.Pairing
import dev.neoworks.neo.session.SessionScreen
import dev.neoworks.neo.session.SessionViewModel
import dev.neoworks.neo.sessions.SessionsScreen
import dev.neoworks.neo.ui.NeoTheme

/**
 * Intents into the app: a notification opens a session with [EXTRA_SESSION] set to its id; a
 * `neo://pair?…` link (ACTION_VIEW, data) pairs. Both may arrive in onCreate or onNewIntent.
 */
const val EXTRA_SESSION = "dev.neoworks.neo.SESSION"

/** Where an intent sends the navigation; handled once, then cleared. */
internal sealed interface NavCommand {
    /** Back to the session list (after pairing). */
    class Sessions : NavCommand

    class Session(val id: String) : NavCommand
}

class MainActivity : ComponentActivity() {
    private var command by mutableStateOf<NavCommand?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as NeoApp
        // A recreated activity (rotation) gets the same intent again: it was handled the first time.
        if (savedInstanceState == null) handle(intent)
        setContent {
            NeoTheme {
                NeoNavigation(app, command, onHandled = { command = null })
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        if (intent == null) return
        val app = application as NeoApp
        if (intent.action == Intent.ACTION_VIEW) {
            val pairing = intent.dataString?.let { Pairing.parse(it) }
            if (pairing != null) {
                app.pair(pairing)
                command = NavCommand.Sessions()
            }
        }
        intent.getStringExtra(EXTRA_SESSION)?.let { command = NavCommand.Session(it) }
    }
}

private fun NavHostController.openSessions() {
    if (currentDestination?.route == "sessions") return
    if (!popBackStack("sessions", inclusive = false)) {
        navigate("sessions") { popUpTo(graph.id) { inclusive = true } }
    }
}

/** Routes: pairing (no pairing yet, or re-pair), sessions, session/{id}. */
@Composable
private fun NeoNavigation(app: NeoApp, command: NavCommand?, onHandled: () -> Unit) {
    val nav = rememberNavController()
    val start = remember { if (app.pairings.load() == null) "pairing" else "sessions" }

    LaunchedEffect(command) {
        when (command) {
            is NavCommand.Sessions -> nav.openSessions()
            is NavCommand.Session -> if (app.pairings.load() != null) {
                val open = nav.currentBackStackEntry?.arguments?.getString("id")
                if (open != command.id) {
                    nav.openSessions()
                    nav.navigate("session/${Uri.encode(command.id)}") { launchSingleTop = true }
                }
            }
            null -> return@LaunchedEffect
        }
        onHandled()
    }

    NavHost(navController = nav, startDestination = start) {
        composable("pairing") {
            PairingScreen(
                onPaired = { pairing ->
                    app.pair(pairing)
                    nav.navigate("sessions") { popUpTo(nav.graph.id) { inclusive = true } }
                },
            )
        }
        composable("sessions") {
            SessionsScreen(
                viewModel = viewModel(),
                onOpen = { id -> nav.navigate("session/${Uri.encode(id)}") },
                onPair = { nav.navigate("pairing") { launchSingleTop = true } },
            )
        }
        composable("session/{id}") { entry ->
            val id = entry.arguments?.getString("id") ?: return@composable
            SessionScreen(
                viewModel = viewModel(key = id, factory = SessionViewModel.factory(app, id)),
                onBack = { nav.popBackStack() },
            )
        }
    }
}
