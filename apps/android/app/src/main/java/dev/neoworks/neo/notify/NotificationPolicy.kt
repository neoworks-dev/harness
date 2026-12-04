// When a change to a session is worth a notification. Pure: what the notifier does with the answer
// (post, update, cancel) is Android's business, the decision is this file's.
package dev.neoworks.neo.notify

import dev.neoworks.neo.protocol.SessionInfo

/** What a posted notification is about; one notification per session, the latest kind wins. */
enum class NoteKind {
    /** Questions are open for the user to answer (permission, choice). High importance. */
    Asking,

    /** A running turn ended. Default importance. */
    Finished,
}

sealed interface NoteAction {
    data object None : NoteAction
    data class Post(val kind: NoteKind) : NoteAction
    /** Whatever is posted for the session no longer holds (answered, running again, being looked at). */
    data object Clear : NoteAction
}

object NotificationPolicy {
    /**
     * What to do now that a session went from [old] (null: not known before) to [session].
     * [foreground] is the session the user has open on screen; [posted] what is up for this session.
     */
    fun decide(old: SessionInfo?, session: SessionInfo, foreground: String?, posted: NoteKind?): NoteAction {
        // Delegated subagent sessions: what they ask is copied to the session that delegated.
        if (session.parent != null) return NoteAction.None
        // The user is looking at it: nothing to tell, and what was up is read.
        if (session.id == foreground) return if (posted != null) NoteAction.Clear else NoteAction.None
        val asking = session.asking ?: 0
        val was = old?.asking ?: 0
        return when {
            asking > was -> NoteAction.Post(NoteKind.Asking)
            asking == 0 && posted == NoteKind.Asking -> NoteAction.Clear
            // Not while a question is open: that notification is the one to act on.
            asking == 0 && old?.running == true && !session.running -> NoteAction.Post(NoteKind.Finished)
            session.running && posted == NoteKind.Finished -> NoteAction.Clear
            else -> NoteAction.None
        }
    }
}

/** What a session is called: its title, else the directory it works in. */
fun SessionInfo.displayTitle(): String =
    title?.takeIf { it.isNotBlank() } ?: cwd.trimEnd('/').substringAfterLast('/').ifEmpty { cwd }
