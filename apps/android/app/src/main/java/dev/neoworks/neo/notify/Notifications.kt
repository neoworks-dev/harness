// Notification plumbing: the three channels, the permission, and the notifications themselves.
// What to notify about is [NotificationPolicy]; who calls this is [SessionNotifier] and the service.
package dev.neoworks.neo.notify

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dev.neoworks.neo.EXTRA_SESSION
import dev.neoworks.neo.MainActivity
import dev.neoworks.neo.R
import dev.neoworks.neo.protocol.SessionInfo

object Notifications {
    const val CHANNEL_CONNECTION = "connection"
    const val CHANNEL_QUESTIONS = "questions"
    const val CHANNEL_FINISHED = "finished"

    /** The service's notification id; session notifications use their session id as tag and id 0. */
    const val CONNECTION_ID = 1
    private const val SESSION_NOTE_ID = 0

    /** Android 13+ asks before any notification shows; earlier versions never do. */
    fun needsPermission(): Boolean = Build.VERSION.SDK_INT >= 33

    /** Whether notifications may be posted now (permission granted and not switched off in settings). */
    fun canPost(context: Context): Boolean {
        if (needsPermission() &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    fun createChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        fun channel(id: String, name: Int, description: Int, importance: Int) {
            val channel = NotificationChannel(id, context.getString(name), importance)
            channel.description = context.getString(description)
            manager.createNotificationChannel(channel)
        }
        channel(CHANNEL_CONNECTION, R.string.channel_connection, R.string.channel_connection_description, NotificationManager.IMPORTANCE_LOW)
        channel(CHANNEL_QUESTIONS, R.string.channel_questions, R.string.channel_questions_description, NotificationManager.IMPORTANCE_HIGH)
        channel(CHANNEL_FINISHED, R.string.channel_finished, R.string.channel_finished_description, NotificationManager.IMPORTANCE_DEFAULT)
    }

    /** Opens the app on a session, or just the app when [session] is null. */
    fun openIntent(context: Context, session: String?): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (session != null) intent.putExtra(EXTRA_SESSION, session)
        return PendingIntent.getActivity(
            context,
            session?.hashCode() ?: 0,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    /** The notification for a session: [kind] says which channel and wording. */
    fun session(context: Context, info: SessionInfo, kind: NoteKind): Notification {
        val title = info.displayTitle()
        val builder = NotificationCompat.Builder(context, if (kind == NoteKind.Asking) CHANNEL_QUESTIONS else CHANNEL_FINISHED)
            .setSmallIcon(R.drawable.ic_stat_neo)
            .setContentIntent(openIntent(context, info.id))
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setWhen(info.lastActivity)
        when (kind) {
            NoteKind.Asking -> builder
                .setContentTitle(context.getString(R.string.note_needs_answer, title))
                .setContentText(info.preview ?: context.getString(R.string.note_open))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
            NoteKind.Finished -> builder
                .setContentTitle(title)
                .setContentText(info.preview ?: context.getString(R.string.note_finished_empty))
        }
        return builder.build()
    }

    /** Posts (or replaces: one notification per session) when notifications are allowed. */
    fun post(context: Context, info: SessionInfo, kind: NoteKind) {
        if (!canPost(context)) return
        runCatching {
            NotificationManagerCompat.from(context).notify(info.id, SESSION_NOTE_ID, session(context, info, kind))
        }
    }

    fun cancel(context: Context, session: String) {
        NotificationManagerCompat.from(context).cancel(session, SESSION_NOTE_ID)
    }
}
