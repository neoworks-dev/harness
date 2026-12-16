// How the session list is ordered for the phone, as plain functions: what needs the user's answer
// first, then what is working, then what ended with a reply not read yet, then the rest by activity. A subagent's session is folded into the
// one that delegated it: its row counts them, and their questions and work are the parent's too.
package dev.neoworks.neo.sessions

import dev.neoworks.neo.protocol.SessionInfo

/** A top-level session and the subagent sessions under it (at any depth). */
data class SessionRow(val info: SessionInfo, val subagents: List<SessionInfo> = emptyList()) {
    /** Open questions here and in its subagents. */
    val asking: Int get() = (info.asking ?: 0) + subagents.sumOf { it.asking ?: 0 }

    /** Whether it or a subagent of it is in a turn, or it waits on subagents still working. */
    val working: Boolean get() = info.running || subagents.any { it.running } || !info.waitingOn.isNullOrEmpty()

    /** Its turn ended and the user hasn't opened it since: the reply waits for them. */
    val yourTurn: Boolean get() = asking == 0 && !working && info.unseen == true

    val runningSubagents: Int get() = subagents.count { it.running }
}

data class SessionGroups(
    val needsAnswer: List<SessionRow>,
    val working: List<SessionRow>,
    /** Ended with a reply not read yet. */
    val yourTurn: List<SessionRow>,
    val recent: List<SessionRow>,
)

/**
 * Splits [sessions] (newest activity first) into what needs an answer, what is working and the
 * rest, each in the order given. A session whose parent is not in the list stands on its own.
 */
fun groupSessions(sessions: List<SessionInfo>): SessionGroups {
    val ids = sessions.mapTo(HashSet()) { it.id }
    val children = sessions.filter { it.parent != null && it.parent != it.id && it.parent in ids }.groupBy { it.parent }
    val seen = HashSet<String>()

    fun collect(session: SessionInfo, out: MutableList<SessionInfo>) {
        for (child in children[session.id].orEmpty()) {
            if (!seen.add(child.id)) continue
            out += child
            collect(child, out)
        }
    }

    val rows = ArrayList<SessionRow>()
    val roots = sessions.filter { it.parent == null || it.parent == it.id || it.parent !in ids }
    // A parent cycle has no root; whatever the roots do not reach stands on its own too.
    for (root in roots + sessions) {
        if (!seen.add(root.id)) continue
        val subagents = ArrayList<SessionInfo>()
        collect(root, subagents)
        rows += SessionRow(root, subagents)
    }
    return SessionGroups(
        needsAnswer = rows.filter { it.asking > 0 },
        working = rows.filter { it.asking == 0 && it.working },
        yourTurn = rows.filter { it.yourTurn },
        recent = rows.filter { it.asking == 0 && !it.working && !it.yourTurn },
    )
}

/** A working directory in a few words: `~` for the home directory, `…/` for what is left out. */
fun shortPath(cwd: String): String {
    var path = cwd.trimEnd('/')
    if (path.isEmpty()) return "/"
    val home = Regex("^/(home|Users)/[^/]+").find(path)
    if (home != null) path = "~" + path.removePrefix(home.value)
    val parts = path.split('/')
    return if (parts.size <= 3) path else "…/" + parts.takeLast(2).joinToString("/")
}

/**
 * Whether [cwd] is a user's home directory. A chat made without a project starts there, so it is
 * how a general chat is told from one working in a folder.
 */
fun isHome(cwd: String): Boolean = Regex("^/(home|Users)/[^/]+$").matches(cwd.trimEnd('/'))

/** The project a session works in: its directory's last name. */
fun projectName(cwd: String): String {
    val path = cwd.trimEnd('/')
    if (path.isEmpty()) return "/"
    if (isHome(path)) return "~"
    return path.substringAfterLast('/')
}

/** [projectName], or null for a general chat (one in the home directory), which has no project to name. */
fun projectLabel(cwd: String): String? = if (isHome(cwd)) null else projectName(cwd)

/** How long ago, in a few characters: now, 5m, 3h, 2d, 6w. */
fun ago(then: Long, now: Long): String {
    val seconds = ((now - then) / 1000).coerceAtLeast(0)
    return when {
        seconds < 60 -> "now"
        seconds < 3600 -> "${seconds / 60}m"
        seconds < 86_400 -> "${seconds / 3600}h"
        seconds < 7 * 86_400 -> "${seconds / 86_400}d"
        else -> "${seconds / (7 * 86_400)}w"
    }
}
