// Turns the session store's changes into notifications, by [NotificationPolicy].
package dev.neoworks.neo.notify

import android.content.Context
import dev.neoworks.neo.sessions.SessionEvent
import dev.neoworks.neo.sessions.SessionStore
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

class SessionNotifier(
    private val context: Context,
    private val store: SessionStore,
    scope: CoroutineScope,
) {
    private val posted = ConcurrentHashMap<String, NoteKind>()

    /**
     * The session the user has open on screen, or null. Set it when a session screen is shown and
     * clear it when it goes; no notification is made for that session, and its pending one is dropped.
     * Only counts while the app is [visible]: a session left open in a backgrounded app still notifies.
     */
    @Volatile
    var foregroundSession: String? = null
        set(value) {
            field = value
            dropForeground()
        }

    /** Whether the app is on screen (set from the process lifecycle). */
    @Volatile
    var visible: Boolean = false
        set(value) {
            field = value
            dropForeground()
        }

    private fun foreground(): String? = if (visible) foregroundSession else null

    private fun dropForeground() {
        val session = foreground() ?: return
        if (posted.remove(session) != null) Notifications.cancel(context, session)
    }

    init {
        scope.launch {
            store.events.collect { event ->
                when (event) {
                    is SessionEvent.Changed -> handle(event)
                    is SessionEvent.Removed -> {
                        posted.remove(event.id)
                        Notifications.cancel(context, event.id)
                    }
                }
            }
        }
    }

    private fun handle(event: SessionEvent.Changed) {
        val session = event.session
        when (val action = NotificationPolicy.decide(event.old, session, foreground(), posted[session.id])) {
            is NoteAction.Post -> {
                posted[session.id] = action.kind
                Notifications.post(context, session, action.kind)
            }
            NoteAction.Clear -> {
                posted.remove(session.id)
                Notifications.cancel(context, session.id)
            }
            NoteAction.None -> Unit
        }
    }
}
