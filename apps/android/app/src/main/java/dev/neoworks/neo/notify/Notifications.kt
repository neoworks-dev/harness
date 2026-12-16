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
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.style.StyleSpan
import dev.neoworks.neo.sessions.projectLabel
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import dev.neoworks.neo.EXTRA_GITHUB_CWD
import dev.neoworks.neo.EXTRA_GITHUB_MACHINE
import dev.neoworks.neo.EXTRA_GITHUB_KIND
import dev.neoworks.neo.EXTRA_GITHUB_NUMBER
import dev.neoworks.neo.EXTRA_SESSION
import dev.neoworks.neo.MainActivity
import dev.neoworks.neo.github.GithubAlert
import dev.neoworks.neo.R
import dev.neoworks.neo.protocol.SessionInfo

object Notifications {
    const val CHANNEL_CONNECTION = "connection"
    const val CHANNEL_QUESTIONS = "questions"
    const val CHANNEL_FINISHED = "finished"
    const val CHANNEL_PROGRESS = "progress"
    const val CHANNEL_GITHUB = "github"
    private const val GITHUB_ID = 3
    private const val PROGRESS_TAG = "progress"
    private const val LIVE_TAG = "live:"

    /** Android 16: where a notification can ask to be promoted (Notification.EXTRA_REQUEST_PROMOTED_ONGOING). */
    private const val PROMOTED_SDK = 36
    private const val EXTRA_REQUEST_PROMOTED_ONGOING = "android.requestPromotedOngoing"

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
        channel(CHANNEL_PROGRESS, R.string.channel_progress, R.string.channel_progress_description, NotificationManager.IMPORTANCE_LOW)
        channel(CHANNEL_GITHUB, R.string.channel_github, R.string.channel_github_description, NotificationManager.IMPORTANCE_DEFAULT)
    }

    /** What changed on GitHub that needs the user; a tap opens the issue or pull request in the app. */
    fun github(context: Context, machine: String, cwd: String, repo: String, alert: GithubAlert) {
        if (!canPost(context)) return
        val key = "$repo#${alert.number}"
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(EXTRA_GITHUB_MACHINE, machine)
            .putExtra(EXTRA_GITHUB_CWD, cwd)
            .putExtra(EXTRA_GITHUB_KIND, if (alert.pr) "pr" else "issue")
            .putExtra(EXTRA_GITHUB_NUMBER, alert.number)
        val open = PendingIntent.getActivity(context, key.hashCode(), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val note = NotificationCompat.Builder(context, CHANNEL_GITHUB)
            .setSmallIcon(R.drawable.ic_stat_neo)
            .setColor(Tone.Github.color)
            .setContentTitle(alert.text)
            .setContentText("#${alert.number} ${alert.title}")
            .setSubText(repo)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        // One per item: a newer alert on it replaces the older.
        runCatching { NotificationManagerCompat.from(context).notify(key, GITHUB_ID, note) }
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

    /**
     * The notification for a session: [kind] says which channel and wording. An asking one carries
     * [question]'s options as buttons; both kinds carry Reply when there is room. [status] replaces
     * the text (sent, failed); [quiet] is for updates, which must not sound again.
     */
    fun session(
        context: Context,
        info: SessionInfo,
        kind: NoteKind,
        question: Question? = null,
        status: String? = null,
        quiet: Boolean = false,
    ): Notification {
        val title = info.displayTitle()
        val tone = if (kind == NoteKind.Asking) Tone.Asking else Tone.Done
        val builder = NotificationCompat.Builder(context, if (kind == NoteKind.Asking) CHANNEL_QUESTIONS else CHANNEL_FINISHED)
            .setSmallIcon(R.drawable.ic_stat_neo)
            .setColor(tone.color)
            .setLargeIcon(badge(context, tone))
            .setSubText(statusLine(context, info, kind))
            .setContentIntent(openIntent(context, info.id))
            // A question stays until it is answered; the buttons on it must not take it away.
            .setAutoCancel(kind == NoteKind.Finished)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setWhen(info.lastActivity)
            .setOnlyAlertOnce(quiet)
        // A question shows on the lock screen with its buttons (a private notification would show
        // neither), so the owner can answer without taking the phone out. The buttons that allow
        // something ask for the unlock first, see [needsUnlock].
        if (kind == NoteKind.Asking) builder.setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        val answers = if (kind == NoteKind.Asking) question?.answers.orEmpty() else emptyList()
        // The status is the sub text and the badge; the title is the chat's, the text what it says, whole when expanded.
        val text = when (kind) {
            NoteKind.Asking -> status ?: question?.title ?: info.preview ?: context.getString(R.string.note_open)
            NoteKind.Finished -> status ?: info.preview ?: context.getString(R.string.note_finished_empty)
        }
        builder
            .setContentTitle(bold(title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
        if (kind == NoteKind.Asking) builder.setPriority(NotificationCompat.PRIORITY_HIGH)
        if (question != null) {
            answers.take(MAX_ACTIONS).forEachIndexed { index, answer ->
                builder.addAction(
                    NotificationCompat.Action.Builder(0, answer.label, ActionReceiver.answerIntent(context, info.id, question.ref, index, answer))
                        .setAuthenticationRequired(answer.needsUnlock())
                        .build(),
                )
            }
        }
        if (replyFits(answers.size)) builder.addAction(replyAction(context, info.id))
        return builder.build()
    }

    /** What a notification is about, as a colour: it tints the icon, the app name and the buttons. */
    enum class Tone(val color: Int, val glyph: String?) {
        Asking(0xFFDB9838.toInt(), "?"),
        Done(0xFF34674D.toInt(), "✓"),
        Working(0xFF4576B4.toInt(), null),
        Github(0xFF4576B4.toInt(), null),
    }

    /** The status line by the app's name: what the chat wants, or that it's done and what it changed. */
    private fun statusLine(context: Context, info: SessionInfo, kind: NoteKind): String {
        val project = projectLabel(info.cwd)
        val status = when (kind) {
            NoteKind.Asking -> context.getString(R.string.note_status_asking)
            NoteKind.Finished -> {
                val added = info.added ?: 0
                val removed = info.removed ?: 0
                val changes = if (added + removed > 0) " +$added −$removed" else ""
                context.getString(R.string.note_status_done) + changes
            }
        }
        return listOfNotNull(status, project).joinToString(" · ")
    }

    /** A circle in the tone with its glyph, as the notification's large icon. */
    private fun badge(context: Context, tone: Tone): Bitmap? {
        val glyph = tone.glyph ?: return null
        val size = (48 * context.resources.displayMetrics.density).toInt()
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tone.color }
        canvas.drawCircle(size / 2f, size / 2f, size / 2f, fill)
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            textSize = size * 0.5f
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
        }
        val y = size / 2f - (ink.descent() + ink.ascent()) / 2f
        canvas.drawText(glyph, size / 2f, y, ink)
        return bitmap
    }

    private fun bold(text: String): CharSequence =
        SpannableString(text).apply { setSpan(StyleSpan(Typeface.BOLD), 0, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }

    private fun replyAction(context: Context, session: String): NotificationCompat.Action {
        val input = RemoteInput.Builder(ActionReceiver.KEY_REPLY)
            .setLabel(context.getString(R.string.note_reply_hint))
            .build()
        return NotificationCompat.Action.Builder(0, context.getString(R.string.note_reply), ActionReceiver.replyIntent(context, session))
            .addRemoteInput(input)
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
            .setShowsUserInterface(false)
            .setAllowGeneratedReplies(false)
            // Typing to the agent is the owner's: from the lock screen it asks to unlock first.
            .setAuthenticationRequired(true)
            .build()
    }

    /** Posts (or replaces: one notification per session) when notifications are allowed. */
    fun post(
        context: Context,
        info: SessionInfo,
        kind: NoteKind,
        question: Question? = null,
        status: String? = null,
        quiet: Boolean = false,
    ) {
        if (!canPost(context)) return
        runCatching {
            NotificationManagerCompat.from(context)
                .notify(info.id, SESSION_NOTE_ID, session(context, info, kind, question, status, quiet))
        }
    }

    fun cancel(context: Context, session: String) {
        NotificationManagerCompat.from(context).cancel(session, SESSION_NOTE_ID)
    }

    /** The ongoing "working" notification: calm, no sound, no heads-up; one for the app. */
    fun progress(context: Context, progress: Progress): Notification =
        NotificationCompat.Builder(context, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_stat_neo)
            .setColor(Tone.Working.color)
            .setSubText(context.getString(R.string.note_status_working))
            .setContentTitle(bold(progress.title))
            .setContentText(progress.line ?: context.getString(R.string.note_working))
            .setContentIntent(openIntent(context, progress.session))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

    fun postProgress(context: Context, progress: Progress) {
        if (!canPost(context)) return
        runCatching { NotificationManagerCompat.from(context).notify(PROGRESS_TAG, SESSION_NOTE_ID, progress(context, progress)) }
    }

    fun cancelProgress(context: Context) {
        NotificationManagerCompat.from(context).cancel(PROGRESS_TAG, SESSION_NOTE_ID)
    }

    /**
     * A chat's own ongoing notification while a turn from the phone runs: its title, what it does
     * now, how long it has run (the system keeps the clock) and Stop. On Android 16 it asks to be a
     * promoted ongoing notification (a Live Update: a chip in the status bar, on the lock screen);
     * where that isn't offered, or the user turned it off, it is a plain ongoing one.
     */
    fun live(context: Context, progress: Progress): Notification {
        val builder = NotificationCompat.Builder(context, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_stat_neo)
            .setColor(Tone.Working.color)
            .setSubText(context.getString(R.string.note_status_working))
            .setContentTitle(bold(progress.title))
            .setContentText(progress.line ?: context.getString(R.string.note_working))
            .setContentIntent(openIntent(context, progress.session))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            // No end to measure against: a bar that only says it is going.
            .setProgress(0, 0, true)
            .addAction(0, context.getString(R.string.note_stop), ActionReceiver.stopIntent(context, progress.session))
        progress.startedAt?.let { builder.setWhen(it).setShowWhen(true).setUsesChronometer(true) }
        if (Build.VERSION.SDK_INT >= PROMOTED_SDK) {
            builder.addExtras(Bundle().apply { putBoolean(EXTRA_REQUEST_PROMOTED_ONGOING, true) })
        }
        return builder.build()
    }

    fun postLive(context: Context, progress: Progress) {
        if (!canPost(context)) return
        runCatching { NotificationManagerCompat.from(context).notify(LIVE_TAG + progress.session, SESSION_NOTE_ID, live(context, progress)) }
    }

    fun cancelLive(context: Context, session: String) {
        NotificationManagerCompat.from(context).cancel(LIVE_TAG + session, SESSION_NOTE_ID)
    }
}
