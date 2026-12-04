// Keeps the process, and so the bus connection, alive while the app is in the background: a
// foreground service (type remoteMessaging: no time limit on Android 14+) with a quiet ongoing
// notification that says where the connection stands and offers Disconnect.
//
// NeoApp starts it while the bus is connecting or connected and stops it otherwise; the service
// itself stops when the bus goes Disconnected or Failed (unpaired, Disconnect pressed).
package dev.neoworks.neo.service

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import dev.neoworks.neo.NeoApp
import dev.neoworks.neo.R
import dev.neoworks.neo.bus.BusState
import dev.neoworks.neo.bus.Reconnect
import dev.neoworks.neo.notify.Notifications
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class ConnectionService : LifecycleService() {
    private val app get() = application as NeoApp

    override fun onCreate() {
        super.onCreate()
        Notifications.createChannels(this)
        val bus = app.bus
        // Within seconds of startForegroundService; the real status follows from the flows below.
        enterForeground(notification(bus.state.value, bus.reconnect.value))
        lifecycleScope.launch {
            combine(bus.state, bus.reconnect) { state, reconnect -> state to reconnect }.collect { (state, reconnect) ->
                if (state is BusState.Disconnected || state is BusState.Failed) {
                    stopSelf()
                } else {
                    runCatching { NotificationManagerCompat.from(this@ConnectionService).notify(Notifications.CONNECTION_ID, notification(state, reconnect)) }
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_DISCONNECT) {
            app.bus.disconnect()
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    private fun enterForeground(notification: Notification) {
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING else 0
        ServiceCompat.startForeground(this, Notifications.CONNECTION_ID, notification, type)
    }

    private fun notification(state: BusState, reconnect: Reconnect?): Notification {
        val host = app.pairings.load()?.let { hostOf(it.url) } ?: ""
        val text = when {
            state is BusState.Connected -> getString(R.string.connection_connected, host)
            state is BusState.Failed -> getString(R.string.connection_failed, state.reason)
            reconnect != null -> getString(R.string.connection_reconnecting)
            else -> getString(R.string.connection_connecting, host)
        }
        val disconnect = PendingIntent.getService(
            this,
            0,
            Intent(this, ConnectionService::class.java).setAction(ACTION_DISCONNECT),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, Notifications.CHANNEL_CONNECTION)
            .setSmallIcon(R.drawable.ic_stat_neo)
            .setContentText(text)
            .setContentIntent(Notifications.openIntent(this, null))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, getString(R.string.connection_disconnect), disconnect)
            .build()
    }

    companion object {
        private const val ACTION_DISCONNECT = "dev.neoworks.neo.DISCONNECT"

        /** Starts the service; false when the system doesn't allow it right now (app in the background). */
        fun start(context: Context): Boolean = runCatching {
            ContextCompat.startForegroundService(context, Intent(context, ConnectionService::class.java))
        }.isSuccess

        fun stop(context: Context) {
            context.stopService(Intent(context, ConnectionService::class.java))
        }

        /** The host of a `ws://host:port` address, for "Connected to <host>". */
        fun hostOf(url: String): String = runCatching { java.net.URI(url).host }.getOrNull() ?: url
    }
}
