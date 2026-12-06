// The Quick Settings tile: neo, with how many chats run and wait on the user under it; lit while
// something runs or waits. A tap opens the chat that has waited longest (else the newest running
// one, else the app).
package dev.neoworks.neo.glance

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import dev.neoworks.neo.EXTRA_SESSION
import dev.neoworks.neo.MainActivity
import dev.neoworks.neo.NeoApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class SessionsTile : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var following: Job? = null
    private var overview = Overview(0, 0, emptyList())

    override fun onStartListening() {
        val app = application as NeoApp
        following = scope.launch {
            app.sessionStore.sessions.collect {
                overview = overviewOf(it)
                show()
            }
        }
    }

    override fun onStopListening() {
        following?.cancel()
        following = null
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun show() {
        val tile = qsTile ?: return
        tile.label = "neo"
        tile.subtitle = overview.summary
        tile.state = if (overview.running + overview.waiting > 0) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }

    override fun onClick() {
        val intent = openIntent(this, overview.target)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
            startActivityAndCollapse(intent)
        }
    }

    companion object {
        /** Asks the system to have the tile read the chats again (it listens only while shown). */
        fun refresh(context: Context) {
            requestListeningState(context, ComponentName(context, SessionsTile::class.java))
        }
    }
}

/** Opens the app on [session], or as it was when null. */
fun openIntent(context: Context, session: String?): Intent =
    Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        if (session != null) {
            putExtra(EXTRA_SESSION, session)
            // One per session, so the system doesn't take one tap's intent for another's.
            data = android.net.Uri.parse("neo-session://$session")
        }
    }
