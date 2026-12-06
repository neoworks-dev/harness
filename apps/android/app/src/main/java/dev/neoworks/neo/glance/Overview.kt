// What the Quick Settings tile and the home screen widget show: how many chats run and how many
// wait on the user, and the chats themselves, those waiting first. Pure, so tests reach it.
package dev.neoworks.neo.glance

import dev.neoworks.neo.protocol.SessionInfo
import dev.neoworks.neo.sessions.projectName

/** One chat as the widget lists it. */
data class GlanceRow(val id: String, val title: String, val project: String, val waiting: Boolean)

data class Overview(val running: Int, val waiting: Int, val rows: List<GlanceRow>) {
    /** The tile's line under its name: `2 running · 1 waiting`, or that nothing is. */
    val summary: String
        get() = listOfNotNull(
            running.takeIf { it > 0 }?.let { "$it running" },
            waiting.takeIf { it > 0 }?.let { "$it waiting" },
        ).joinToString(" · ").ifEmpty { "Nothing running" }

    /** Where a tap goes: the chat that has waited longest, else the newest running one. */
    val target: String? get() = rows.firstOrNull()?.id
}

/** The overview of [sessions]: subagents' own chats left out; at most [limit] rows. */
fun overviewOf(sessions: List<SessionInfo>, limit: Int = 5): Overview {
    val top = sessions.filter { it.parent == null }
    // Waiting longest first: the one asked earliest is the one most in the way.
    val waiting = top.filter { (it.asking ?: 0) > 0 }.sortedBy { it.lastActivity }
    val running = top.filter { it.running && (it.asking ?: 0) == 0 }.sortedByDescending { it.lastActivity }
    val rows = (waiting.map { it to true } + running.map { it to false }).take(limit).map { (s, asking) ->
        GlanceRow(s.id, s.title?.takeIf { it.isNotBlank() } ?: "New chat", projectName(s.cwd), asking)
    }
    return Overview(running.size + waiting.count { it.running }, waiting.size, rows)
}
