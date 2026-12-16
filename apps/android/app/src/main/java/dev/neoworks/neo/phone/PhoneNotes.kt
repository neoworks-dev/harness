// The notifications an agent causes through the phone's tools: one it chose to send, and the one
// that says it waits for a photo or a file while the app isn't on screen.
package dev.neoworks.neo.phone

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import dev.neoworks.neo.R
import dev.neoworks.neo.notify.Notifications
import java.util.concurrent.atomic.AtomicInteger

object PhoneNotes {
    const val CHANNEL_AGENT = "agent"
    private const val TAG = "agent"
    private val ids = AtomicInteger(100)

    private fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(CHANNEL_AGENT, context.getString(R.string.channel_agent), NotificationManager.IMPORTANCE_DEFAULT)
        channel.description = context.getString(R.string.channel_agent_description)
        manager.createNotificationChannel(channel)
    }

    /** Puts up a notification an agent asked for; a tap opens the app. False when notifications are off. */
    fun send(context: Context, title: String, text: String?): Boolean {
        if (!Notifications.canPost(context)) return false
        ensureChannel(context)
        val note = NotificationCompat.Builder(context, CHANNEL_AGENT)
            .setSmallIcon(R.drawable.ic_stat_neo)
            .setContentTitle(title)
            .setContentIntent(Notifications.openIntent(context, null))
            .setAutoCancel(true)
            .apply {
                if (!text.isNullOrBlank()) {
                    setContentText(text)
                    setStyle(NotificationCompat.BigTextStyle().bigText(text))
                }
            }
            .build()
        return runCatching { NotificationManagerCompat.from(context).notify(TAG, ids.incrementAndGet(), note) }.isSuccess
    }

    /** Says an agent waits for the user to pick something, under [tag]; [clear] takes it down again. */
    fun asking(context: Context, tag: String, title: String, text: String) {
        if (!Notifications.canPost(context)) return
        val note = NotificationCompat.Builder(context, Notifications.CHANNEL_QUESTIONS)
            .setSmallIcon(R.drawable.ic_stat_neo)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(Notifications.openIntent(context, null))
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(tag, 0, note) }
    }

    fun clear(context: Context, tag: String) {
        NotificationManagerCompat.from(context).cancel(tag, 0)
    }
}
