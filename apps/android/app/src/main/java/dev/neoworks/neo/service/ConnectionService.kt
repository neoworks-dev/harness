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
import dev.neoworks.neo.glance.Overview
import dev.neoworks.neo.glance.overviewOf
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch

class ConnectionService : LifecycleService() {
    private val app get() = application as NeoApp

    @OptIn(kotlinx.coroutines.FlowPreview::class)
    override fun onCreate() {
        super.onCreate()
        Notifications.createChannels(this)
        val machines = app.machines
        // Within seconds of startForegroundService; the real status follows from the flows below.
        enterForeground(notification(machines.connection.value, machines.reconnect.value, null))
        // What runs and waits, at most every few seconds: a running chat's line changes all the time.
        val overview = app.sessionStore.sessions
            .map { overviewOf(it, limit = STATUS_ROWS) }
            .distinctUntilChanged()
            .sample(STATUS_EVERY_MS)
        lifecycleScope.launch {
            combine(machines.connection, machines.reconnect, overview.onStart { emit(overviewOf(app.sessionStore.sessions.value, STATUS_ROWS)) }) { state, reconnect, o ->
                Triple(state, reconnect, o)
            }.collect { (state, reconnect, o) ->
                if (state is BusState.Disconnected || state is BusState.Failed) {
                    stopSelf()
                } else {
                    runCatching { NotificationManagerCompat.from(this@ConnectionService).notify(Notifications.CONNECTION_ID, notification(state, reconnect, o)) }
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_DISCONNECT) {
            app.disconnectAll()
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    private fun enterForeground(notification: Notification) {
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING else 0
        ServiceCompat.startForeground(this, Notifications.CONNECTION_ID, notification, type)
    }

    /**
     * Where the connection stands; connected, what is being worked on: `2 running · 1 waiting`,
     * a line per chat (what it does now), and a tap opens the one that needs the user most.
     */
    private fun notification(state: BusState, reconnect: Reconnect?, overview: Overview?): Notification {
        // The computers it is connected to by name (all of them while connecting).
        val list = app.machines.list.value
        val connected = list.filter { it.bus.state.value is BusState.Connected }
        val host = (connected.ifEmpty { list }).joinToString(", ") { it.name }
        val text = when {
            state is BusState.Connected -> getString(R.string.connection_connected, host)
            state is BusState.Failed -> getString(R.string.connection_failed, state.reason)
            reconnect != null -> getString(R.string.connection_reconnecting)
            else -> getString(R.string.connection_connecting, host)
        }
        val busy = overview?.takeIf { state is BusState.Connected && it.rows.isNotEmpty() }
        val disconnect = PendingIntent.getService(
            this,
            0,
            Intent(this, ConnectionService::class.java).setAction(ACTION_DISCONNECT),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val builder = NotificationCompat.Builder(this, Notifications.CHANNEL_CONNECTION)
        if (busy != null) {
            val style = NotificationCompat.InboxStyle().setSummaryText(host)
            busy.rows.forEach { style.addLine(it.line) }
            builder.setContentTitle(busy.summary).setContentText(busy.rows.first().line).setStyle(style)
        } else {
            builder.setContentText(text)
        }
        return builder
            .setSmallIcon(R.drawable.ic_stat_neo)
            .setContentIntent(Notifications.openIntent(this, busy?.target))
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
        /** The chats the status lists (an expanded notification shows about this many lines). */
        private const val STATUS_ROWS = 6
        private const val STATUS_EVERY_MS = 3_000L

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
