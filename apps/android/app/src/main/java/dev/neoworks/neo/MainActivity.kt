package dev.neoworks.neo

import android.content.Intent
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
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import dev.neoworks.neo.home.HomeScreen
import dev.neoworks.neo.pairing.Pairing
import dev.neoworks.neo.pairing.PairingScreen
import dev.neoworks.neo.phone.PhoneRequestHost
import dev.neoworks.neo.ui.AppTheme
import dev.neoworks.neo.home.Shared
import dev.neoworks.neo.home.sharedOf
import dev.neoworks.neo.github.Kind

/**
 * Intents into the app: a notification opens a session with [EXTRA_SESSION] set to its id; a
 * `neo://pair?…` link (ACTION_VIEW, data) pairs. Both may arrive in onCreate or onNewIntent.
 */
const val EXTRA_SESSION = "dev.neoworks.neo.SESSION"

/** A GitHub notification opens its issue or pull request: the folder, `issue` or `pr`, and the number. */
const val EXTRA_GITHUB_CWD = "dev.neoworks.neo.GITHUB_CWD"
/** The computer the folder is on (its address). */
const val EXTRA_GITHUB_MACHINE = "dev.neoworks.neo.GITHUB_MACHINE"
const val EXTRA_GITHUB_KIND = "dev.neoworks.neo.GITHUB_KIND"
const val EXTRA_GITHUB_NUMBER = "dev.neoworks.neo.GITHUB_NUMBER"

/** Where an intent sends the navigation; handled once, then cleared. */
internal sealed interface NavCommand {
    /** Home after pairing. */
    class Home : NavCommand

    class Session(val id: String) : NavCommand

    /** Something shared into the app: a new chat starting with it. */
    class Share(val shared: Shared) : NavCommand

    /** An issue or pull request, from a GitHub notification. */
    class Github(val item: GithubItem) : NavCommand
}

/** An issue or pull request to open in the GitHub view. */
data class GithubItem(val machine: String, val cwd: String, val kind: Kind, val number: Long)

class MainActivity : ComponentActivity() {
    private var command by mutableStateOf<NavCommand?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as NeoApp
        // A recreated activity (rotation) gets the same intent again: it was handled the first time.
        if (savedInstanceState == null) handle(intent)
        setContent {
            AppTheme {
                NeoNavigation(app, command, onHandled = { command = null })
                PhoneRequestHost(app.phoneRequests)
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
                command = NavCommand.Home()
            }
        }
        intent.getStringExtra(EXTRA_SESSION)?.let { command = NavCommand.Session(it) }
        sharedOf(intent)?.let { command = NavCommand.Share(it) }
        val cwd = intent.getStringExtra(EXTRA_GITHUB_CWD)
        val machine = intent.getStringExtra(EXTRA_GITHUB_MACHINE)
        val number = intent.getLongExtra(EXTRA_GITHUB_NUMBER, 0)
        if (cwd != null && machine != null && number > 0) {
            val kind = if (intent.getStringExtra(EXTRA_GITHUB_KIND) == "pr") Kind.Pr else Kind.Issue
            command = NavCommand.Github(GithubItem(machine, cwd, kind, number))
        }
    }
}

private fun NavHostController.goHome() {
    if (currentDestination?.route == "home") return
    navigate("home") { popUpTo(graph.id) { inclusive = true } }
}

/** Routes: pairing (no pairing yet, or pairing again) and home (the sidebar and the chats). */
@Composable
private fun NeoNavigation(app: NeoApp, command: NavCommand?, onHandled: () -> Unit) {
    val nav = rememberNavController()
    val start = remember { if (app.pairings.all().isEmpty()) "pairing" else "home" }
    var open by remember { mutableStateOf<String?>(null) }
    var share by remember { mutableStateOf<Shared?>(null) }
    var github by remember { mutableStateOf<GithubItem?>(null) }

    LaunchedEffect(command) {
        when (command) {
            is NavCommand.Home -> nav.goHome()
            is NavCommand.Session -> if (app.pairings.all().isNotEmpty()) {
                nav.goHome()
                open = command.id
            }
            is NavCommand.Share -> if (app.pairings.all().isNotEmpty()) {
                nav.goHome()
                share = command.shared
            }
            is NavCommand.Github -> if (app.pairings.all().isNotEmpty()) {
                nav.goHome()
                github = command.item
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
                    nav.goHome()
                },
            )
        }
        composable("home") {
            HomeScreen(
                app,
                open = open,
                onOpened = { open = null },
                share = share,
                onShareTaken = { share = null },
                github = github,
                onGithubOpened = { github = null },
                onPair = { nav.navigate("pairing") { launchSingleTop = true } },
            )
        }
    }
}
