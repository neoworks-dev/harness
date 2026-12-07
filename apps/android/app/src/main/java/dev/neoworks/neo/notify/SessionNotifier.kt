// Turns the session store's changes into notifications, by [NotificationPolicy]; fills the ones that
// ask with the question's buttons (read from the session's view, see [SessionViews]); keeps the
// ongoing "working" notification and a live one for each chat prompted from the phone; and runs
// what the buttons do ([answer], [reply], [stop]).
package dev.neoworks.neo.notify

import android.content.Context
import dev.neoworks.neo.R
import dev.neoworks.neo.bus.BusException
import dev.neoworks.neo.bus.ViewLeases
import dev.neoworks.neo.protocol.Outgoing
import dev.neoworks.neo.sessions.SessionEvent
import dev.neoworks.neo.sessions.SessionsView
import dev.neoworks.neo.machines.Machines
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement

class SessionNotifier(
    private val context: Context,
    private val machines: Machines,
    leases: ViewLeases,
    scope: CoroutineScope,
) {
    private val posted = ConcurrentHashMap<String, NoteKind>()

    private val lock = Any()
    /** The question each asking notification carries buttons for (absent: none known yet). */
    private val postedQuestion = HashMap<String, Question>()
    /** Questions answered from a notification, until their card in the view says so too. */
    private val answered = HashMap<String, MutableSet<String>>()

    private val views = SessionViews(machines, leases, scope)
    private val store: SessionsView get() = machines

    /** The connection of the computer [session] is on. */
    private fun busOf(session: String) = machines.of(session)?.bus ?: error("no computer has $session")

    /** The chats whose running turn the user started from the phone. */
    private val prompts = MutableStateFlow<Prompts>(emptyMap())
    /** The chats that have a live notification up (touched from the main thread only). */
    private val liveShown = HashSet<String>()

    /** Whether the app is on screen, and which session it shows. */
    private data class Screen(val visible: Boolean = false, val session: String? = null) {
        /** The session being looked at: only counts while the app is on screen. */
        val foreground: String? get() = if (visible) session else null
    }

    private val screen = MutableStateFlow(Screen())

    /**
     * The session the user has open on screen, or null. Set it when a session screen is shown and
     * clear it when it goes; no notification is made for that session, and its pending one is dropped.
     * Only counts while the app is [visible]: a session left open in a backgrounded app still notifies.
     */
    @Volatile
    var foregroundSession: String? = null
        set(value) {
            field = value
            screen.update { it.copy(session = value) }
            dropForeground()
        }

    /** Whether the app is on screen (set from the process lifecycle). */
    @Volatile
    var visible: Boolean = false
        set(value) {
            field = value
            screen.update { it.copy(visible = value) }
            dropForeground()
        }

    private fun foreground(): String? = screen.value.foreground

    private fun dropForeground() {
        val session = foreground() ?: return
        if (posted.containsKey(session)) {
            forget(session)
            Notifications.cancel(context, session)
        }
    }

    private fun forget(session: String) {
        posted.remove(session)
        synchronized(lock) {
            postedQuestion.remove(session)
            answered.remove(session)
        }
    }

    init {
        scope.launch {
            store.events.collect { event ->
                when (event) {
                    is SessionEvent.Changed -> {
                        prompts.update { it.afterChange(event.session, System.currentTimeMillis()) }
                        handle(event)
                    }
                    is SessionEvent.Removed -> {
                        prompts.update { it - event.id }
                        forget(event.id)
                        Notifications.cancel(context, event.id)
                    }
                }
            }
        }
        // Follow the views that are worth reading: the sessions that ask, the ones being worked on.
        scope.launch {
            combine(store.sessions, screen, prompts) { sessions, now, marks ->
                if (!Notifications.canPost(context)) {
                    emptySet()
                } else {
                    val ids = askingSessions(sessions, now.foreground).mapTo(LinkedHashSet<String>()) { it.id }
                    val live = liveChats(sessions, marks, now.visible, now.foreground).map { it.id }
                    ids += live
                    progressTarget(sessions, now.visible, now.foreground, live.toSet())?.let { ids += it.id }
                    ids
                }
            }.distinctUntilChanged().collect { views.follow(it) }
        }
        // A question's buttons arrive with the view, after the notification: update it, quietly.
        scope.launch {
            combine(views.views, store.sessions) { _, _ -> }.collect {
                for ((session, kind) in posted) if (kind == NoteKind.Asking) refreshQuestion(session)
            }
        }
        val progress = combine(store.sessions, views.views, screen, prompts) { sessions, held, now, marks ->
            if (!Notifications.canPost(context)) {
                null
            } else {
                // A chat with its own live notification isn't in the shared one too.
                val own = liveChats(sessions, marks, now.visible, now.foreground).mapTo(HashSet()) { it.id }
                progressOf(sessions, held, now.visible, now.foreground, own)
            }
        }.distinctUntilChanged()
        scope.launch {
            progress.throttleLatest(PROGRESS_INTERVAL_MS).collect { p ->
                if (p == null) Notifications.cancelProgress(context) else Notifications.postProgress(context, p)
            }
        }
        // Ending is not throttled: the notification goes the moment there is nothing to show.
        scope.launch { progress.collect { if (it == null) Notifications.cancelProgress(context) } }

        // The chats prompted from the phone each have a live notification while their turn runs.
        // Its text changes at most every few seconds; the clock on it runs by itself.
        val live = combine(store.sessions, views.views, screen, prompts) { sessions, held, now, marks ->
            if (!Notifications.canPost(context)) emptyList() else liveOf(sessions, held, marks, now.visible, now.foreground)
        }.distinctUntilChanged()
        scope.launch {
            live.throttleLatest(LIVE_INTERVAL_MS).collect { list ->
                for (p in list) {
                    liveShown += p.session
                    Notifications.postLive(context, p)
                }
                dropLive(list)
            }
        }
        // When a turn ends, its notification goes at once (the finished or asking one takes over).
        scope.launch { live.collect { dropLive(it) } }
    }

    private fun dropLive(current: List<Progress>) {
        val now = current.mapTo(HashSet()) { it.session }
        val gone = liveShown.filter { it !in now }
        liveShown.removeAll(gone.toSet())
        gone.forEach { Notifications.cancelLive(context, it) }
    }

    /** The user sent [session] a message from the phone: its turn gets a live notification while it runs. */
    fun prompted(session: String) {
        prompts.update { it.afterPrompt(session, System.currentTimeMillis()) }
    }

    /** The live notification's Stop: ends the running turn. Nothing to report on failure; the chat tells. */
    suspend fun stop(session: String) {
        try {
            busOf(session).request(ActionReceiver.REQUEST_TIMEOUT_MS) { Outgoing.sessionCancel(it, session) }
        } catch (e: CancellationException) {
            if (e !is TimeoutCancellationException) throw e
        } catch (_: Exception) {
        }
    }

    private fun handle(event: SessionEvent.Changed) {
        val session = event.session
        when (val action = NotificationPolicy.decide(event.old, session, foreground(), posted[session.id])) {
            is NoteAction.Post -> {
                posted[session.id] = action.kind
                val question = if (action.kind == NoteKind.Asking) questionOf(session.id) else null
                synchronized(lock) {
                    if (question != null) postedQuestion[session.id] = question else postedQuestion.remove(session.id)
                }
                Notifications.post(context, session, action.kind, question)
            }
            NoteAction.Clear -> {
                forget(session.id)
                Notifications.cancel(context, session.id)
            }
            NoteAction.None -> Unit
        }
    }

    private fun questionOf(session: String): Question? {
        val view = views.views.value[session] ?: return null
        val skip = synchronized(lock) { answered[session].orEmpty().toSet() }
        return findQuestion(view.items, skip)
    }

    /** Brings an asking notification in line with the question the view holds now. */
    private fun refreshQuestion(session: String) {
        synchronized(lock) {
            if (posted[session] != NoteKind.Asking) return
            val view = views.views.value[session] ?: return
            val skip = answered[session].orEmpty()
            val question = findQuestion(view.items, skip)
            if (question == postedQuestion[session]) return
            // What was answered from here is gone and nothing else is open: nothing left to show.
            if (question == null && skip.isNotEmpty()) {
                forget(session)
                Notifications.cancel(context, session)
                return
            }
            if (question != null) postedQuestion[session] = question else postedQuestion.remove(session)
            val info = store.get(session) ?: return
            Notifications.post(context, info, NoteKind.Asking, question, quiet = true)
        }
    }

    /** The button of a question was pressed: sends the answer; a failure shows on the notification. */
    suspend fun answer(session: String, ref: String, action: String, args: JsonElement?) {
        try {
            busOf(session).request(ActionReceiver.REQUEST_TIMEOUT_MS) { Outgoing.uiAction(it, session, ref, action, args) }
        } catch (e: CancellationException) {
            if (e is TimeoutCancellationException) failed(session, e) else throw e
            return
        } catch (e: Exception) {
            failed(session, e)
            return
        }
        synchronized(lock) { answered.getOrPut(session) { HashSet() }.add(ref) }
        if (views.views.value[session] == null) {
            // Nothing to tell what else is open; the session's next change posts again if anything is.
            forget(session)
            Notifications.cancel(context, session)
        } else {
            refreshQuestion(session)
        }
    }

    /** What was typed into Reply: sends it to the session as input. */
    suspend fun reply(session: String, text: String) {
        if (text.isBlank()) {
            restore(session)
            return
        }
        try {
            busOf(session).request(ActionReceiver.REQUEST_TIMEOUT_MS) { Outgoing.sessionInput(it, session, text.trim()) }
        } catch (e: CancellationException) {
            if (e is TimeoutCancellationException) failed(session, e) else throw e
            return
        } catch (e: Exception) {
            failed(session, e)
            return
        }
        // The turn it starts is the phone's, so it gets a live notification too.
        prompted(session)
        // Until the session's change replaces it (running again clears a finished one).
        restore(session, context.getString(R.string.note_sent))
    }

    private fun failed(session: String, error: Exception) {
        val why = when (error) {
            is TimeoutCancellationException -> "no answer from the daemon"
            is BusException -> error.error.message
            else -> error.message ?: error.toString()
        }
        restore(session, context.getString(R.string.note_send_failed, why))
    }

    /**
     * Posts the session's notification again, with [status] for its text: a RemoteInput reply keeps
     * its spinner until the notification is updated. Gone when the session no longer has one.
     */
    private fun restore(session: String, status: String? = null) {
        val kind = posted[session]
        val info = store.get(session)
        if (kind == null || info == null) {
            Notifications.cancel(context, session)
            return
        }
        val question = synchronized(lock) { postedQuestion[session] }
        Notifications.post(context, info, kind, question, status, quiet = true)
    }

    private companion object {
        const val PROGRESS_INTERVAL_MS = 1_000L
        const val LIVE_INTERVAL_MS = 3_000L
    }
}
