package dev.neoworks.neo

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import dev.neoworks.neo.session.SessionScreen
import dev.neoworks.neo.session.SessionViewModel
import dev.neoworks.neo.sessions.SessionsScreen
import dev.neoworks.neo.pairing.PairingScreen
import dev.neoworks.neo.ui.NeoTheme

/**
 * Intents into the app: a notification opens a session with [EXTRA_SESSION] set to its id; a
 * `neo://pair?…` link (ACTION_VIEW, data) pairs. Both may arrive in onCreate or onNewIntent.
 */
const val EXTRA_SESSION = "dev.neoworks.neo.SESSION"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as NeoApp
        setContent {
            NeoTheme {
                NeoNavigation(app)
            }
        }
    }
}

/** Routes: pairing (no pairing yet, or re-pair), sessions, session/{id}. */
@Composable
private fun NeoNavigation(app: NeoApp) {
    val nav = rememberNavController()
    val start = remember { if (app.pairings.load() == null) "pairing" else "sessions" }
    NavHost(navController = nav, startDestination = start) {
        composable("pairing") {
            PairingScreen(
                onPaired = { pairing ->
                    app.pairings.save(pairing)
                    app.bus.connect(pairing)
                    nav.navigate("sessions") { popUpTo("pairing") { inclusive = true } }
                },
            )
        }
        composable("sessions") {
            SessionsScreen(
                viewModel = viewModel(),
                onOpen = { id -> nav.navigate("session/$id") },
                onPair = { nav.navigate("pairing") },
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
