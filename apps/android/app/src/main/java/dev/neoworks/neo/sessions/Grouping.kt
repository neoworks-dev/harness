// How the session list is ordered for the phone, as plain functions: what needs the user's answer
// comes first, a subagent's session sits under the one that delegated it.
package dev.neoworks.neo.sessions

import dev.neoworks.neo.protocol.SessionInfo

/** A session as one row of the list; [depth] is 1 for a subagent, 2 for its own, and so on. */
data class SessionRow(val info: SessionInfo, val depth: Int)

data class SessionGroups(
    /** Sessions with an open permission request or choice, in them or in a subagent under them. */
    val needsAnswer: List<SessionRow>,
    val others: List<SessionRow>,
)

/**
 * Splits [sessions] (newest activity first) into what needs an answer and the rest. A session whose
 * parent is not in the list stands on its own; children follow their parent, in the order given.
 */
fun groupSessions(sessions: List<SessionInfo>): SessionGroups {
    val ids = sessions.mapTo(HashSet()) { it.id }
    val children = sessions.filter { it.parent != null && it.parent != it.id && it.parent in ids }.groupBy { it.parent }
    val seen = HashSet<String>()

    fun subtree(session: SessionInfo, depth: Int, out: MutableList<SessionRow>) {
        if (!seen.add(session.id)) return
        out += SessionRow(session, depth)
        children[session.id].orEmpty().forEach { subtree(it, depth + 1, out) }
    }

    fun asks(session: SessionInfo, visited: MutableSet<String>): Boolean {
        if (!visited.add(session.id)) return false
        return (session.asking ?: 0) > 0 || children[session.id].orEmpty().any { asks(it, visited) }
    }

    val needsAnswer = ArrayList<SessionRow>()
    val others = ArrayList<SessionRow>()
    val roots = sessions.filter { it.parent == null || it.parent == it.id || it.parent !in ids }
    // A parent cycle has no root; whatever the roots do not reach stands on its own too.
    for (root in roots + sessions) {
        val rows = ArrayList<SessionRow>()
        subtree(root, 0, rows)
        if (rows.isEmpty()) continue
        if (asks(root, HashSet())) needsAnswer += rows else others += rows
    }
    return SessionGroups(needsAnswer, others)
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
