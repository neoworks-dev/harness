// What the notifications say and offer, as pure functions over the session list and a session's
// view: which question to answer from the shade, which sessions to follow for it, what the
// "working" line says. No Android in here, so the JVM tests reach it.
package dev.neoworks.neo.notify

import dev.neoworks.neo.protocol.SessionInfo
import dev.neoworks.neo.protocol.ViewItem
import dev.neoworks.neo.ui.render.ACTION_CHOOSE
import dev.neoworks.neo.ui.render.ACTION_PERMIT
import dev.neoworks.neo.ui.render.asksUser
import dev.neoworks.neo.ui.render.buttons
import dev.neoworks.neo.ui.render.plainText
import dev.neoworks.neo.view.SessionView
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.transform
import kotlinx.serialization.json.JsonElement

/** Android shows at most this many action buttons on a notification. */
const val MAX_ACTIONS = 3

/** One option of a question that a notification button can answer: the `ui.action` it sends. */
data class QuickAnswer(val label: String, val action: String, val args: JsonElement?)

/** An open question in a session's view: the item it is in and what can be answered without the app. */
data class Question(val ref: String, val title: String?, val answers: List<QuickAnswer>)

/**
 * The oldest open question in [items] (a permission request or a choice), or null when none is
 * open. [skip] are refs already answered whose card the view hasn't caught up on yet.
 */
fun findQuestion(items: List<ViewItem>, skip: Set<String> = emptySet()): Question? {
    val item = items.firstOrNull { it.kind == "tool" && it.ref !in skip && it.component.asksUser() } ?: return null
    return Question(item.ref, item.label?.takeIf { it.isNotBlank() } ?: item.command, quickAnswers(item))
}

/**
 * The options of the question in [item] that a button can answer on its own, at most
 * [MAX_ACTIONS]. A permission request with too many options drops the "always" ones first. A
 * choice answers from a notification only when every option fits and none needs typing.
 */
fun quickAnswers(item: ViewItem): List<QuickAnswer> {
    val asking = item.component.buttons().filter { it.action == ACTION_PERMIT || it.action == ACTION_CHOOSE }
    if (asking.isEmpty()) return emptyList()
    val picked = if (asking.any { it.action == ACTION_CHOOSE }) {
        if (asking.size > MAX_ACTIONS || asking.any { it.input != null || it.stays == true }) emptyList() else asking
    } else {
        if (asking.size <= MAX_ACTIONS) asking
        else asking.filterNot { it.label.contains("always", ignoreCase = true) }.ifEmpty { asking }.take(MAX_ACTIONS)
    }
    return picked.map { QuickAnswer(it.label, it.action, it.args) }
}

/** Whether there is room for a Reply button next to [answers] buttons. */
fun replyFits(answers: Int): Boolean = answers < MAX_ACTIONS

/** The sessions whose open questions are worth following: asking, not the one being looked at, not a subagent. */
fun askingSessions(sessions: List<SessionInfo>, foreground: String?): List<SessionInfo> =
    sessions.filter { it.parent == null && it.id != foreground && (it.asking ?: 0) > 0 }

// ---- Live progress -----------------------------------------------------------------------------

/** What the ongoing "working" notification shows: which session and what it is doing ([line] null: no idea yet). */
data class Progress(val session: String, val title: String, val line: String?)

/**
 * The session the ongoing notification follows: the newest running one that isn't asking (that
 * one has its own notification), not a subagent, and not the one on screen. None while the app is
 * on screen, which shows the sessions itself.
 */
fun progressTarget(sessions: List<SessionInfo>, visible: Boolean, foreground: String?): SessionInfo? {
    if (visible) return null
    return sessions
        .filter { it.running && it.parent == null && (it.asking ?: 0) == 0 && it.id != foreground }
        .maxByOrNull { it.lastActivity }
}

fun progressOf(sessions: List<SessionInfo>, views: Map<String, SessionView>, visible: Boolean, foreground: String?): Progress? {
    val session = progressTarget(sessions, visible, foreground) ?: return null
    return Progress(session.id, session.displayTitle(), views[session.id]?.let { progressLine(it.items) })
}

/**
 * What the agent is doing now: the title of the latest tool call, else the last line of its
 * latest reply; null when the turn has produced nothing yet (the user's message is the latest item).
 */
fun progressLine(items: List<ViewItem>, max: Int = 120): String? {
    for (item in items.asReversed()) {
        val line = when (item.kind) {
            "user" -> return null
            "tool" -> if (item.component.asksUser()) null else toolLine(item)
            "agent" -> item.component.plainText().lineSequence().map { it.trim() }.lastOrNull { it.isNotEmpty() }
            else -> null
        }
        if (line != null) return line.take(max)
    }
    return null
}

private fun toolLine(item: ViewItem): String? {
    val label = item.label?.trim()?.takeIf { it.isNotEmpty() }
    val command = item.command?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trim()
    return when {
        label != null && command != null && !label.contains(command) -> "$label: $command"
        else -> label ?: command
    }
}

/**
 * Passes the first value at once, then at most one per [intervalMs]: of what arrives while
 * waiting, only the latest is kept. For a stream of changes that is only worth showing ~1/s.
 */
fun <T> Flow<T>.throttleLatest(intervalMs: Long): Flow<T> = conflate().transform { value ->
    emit(value)
    delay(intervalMs)
}
