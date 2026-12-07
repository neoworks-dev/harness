// What the buttons on a notification do while the app is in the background: answer the question
// the notification is about, send the text typed into its Reply field, or stop the running turn
// (the live notification's Stop). All go over the app's
// bus connection (the connection service keeps it up) and report back on the notification.
package dev.neoworks.neo.notify

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.RemoteInput
import dev.neoworks.neo.NeoApp
import dev.neoworks.neo.protocol.NeoJson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement

class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val session = intent.getStringExtra(EXTRA_NOTE_SESSION) ?: return
        val app = context.applicationContext as NeoApp
        when (intent.action) {
            ACTION_ANSWER -> {
                val ref = intent.getStringExtra(EXTRA_REF) ?: return
                val action = intent.getStringExtra(EXTRA_ACTION) ?: return
                val args = intent.getStringExtra(EXTRA_ARGS)?.let { runCatching { NeoJson.parseToJsonElement(it) }.getOrNull() }
                inBackground { app.notifier.answer(session, ref, action, args) }
            }
            ACTION_STOP -> inBackground { app.notifier.stop(session) }
            ACTION_REPLY -> {
                val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_REPLY)?.toString().orEmpty()
                inBackground { app.notifier.reply(session, text) }
            }
        }
    }

    /** Runs [work] past the end of onReceive (goAsync), within the few seconds a receiver gets. */
    private fun inBackground(work: suspend () -> Unit) {
        val result = goAsync()
        scope.launch {
            try {
                withTimeoutOrNull(WORK_LIMIT_MS) { work() }
            } finally {
                result.finish()
            }
        }
    }

    companion object {
        const val ACTION_ANSWER = "dev.neoworks.neo.NOTE_ANSWER"
        const val ACTION_REPLY = "dev.neoworks.neo.NOTE_REPLY"
        const val ACTION_STOP = "dev.neoworks.neo.NOTE_STOP"
        const val KEY_REPLY = "reply"
        private const val EXTRA_NOTE_SESSION = "dev.neoworks.neo.NOTE_SESSION"
        private const val EXTRA_REF = "dev.neoworks.neo.NOTE_REF"
        private const val EXTRA_ACTION = "dev.neoworks.neo.NOTE_UI_ACTION"
        private const val EXTRA_ARGS = "dev.neoworks.neo.NOTE_ARGS"

        // A broadcast may run ~10 s; the bus request inside is bounded below that.
        private const val WORK_LIMIT_MS = 9_000L
        const val REQUEST_TIMEOUT_MS = 7_000L

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /** Pressing it answers [question]'s option [index] (a button that doesn't open the app). */
        fun answerIntent(context: Context, session: String, ref: String, index: Int, answer: QuickAnswer): PendingIntent {
            val intent = base(context, ACTION_ANSWER, session, "answer/$ref/$index")
                .putExtra(EXTRA_REF, ref)
                .putExtra(EXTRA_ACTION, answer.action)
                .putExtra(EXTRA_ARGS, answer.args?.let { NeoJson.encodeToString(JsonElement.serializer(), it) })
            return PendingIntent.getBroadcast(
                context, 0, intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }

        /** Pressing it stops the turn of [session] (the live notification's button). */
        fun stopIntent(context: Context, session: String): PendingIntent =
            PendingIntent.getBroadcast(
                context, 0, base(context, ACTION_STOP, session, "stop"),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )

        /** The Reply field's: mutable, as Android needs to put the typed text into it. */
        fun replyIntent(context: Context, session: String): PendingIntent {
            val intent = base(context, ACTION_REPLY, session, "reply")
            return PendingIntent.getBroadcast(
                context, 0, intent,
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }

        // A data URI makes each button its own PendingIntent: they are told apart by action, data
        // and class, never by extras.
        private fun base(context: Context, action: String, session: String, what: String) =
            Intent(action, Uri.Builder().scheme("neo-note").authority("note").appendPath(session).appendPath(what).build())
                .setClass(context, ActionReceiver::class.java)
                .putExtra(EXTRA_NOTE_SESSION, session)
    }
}
