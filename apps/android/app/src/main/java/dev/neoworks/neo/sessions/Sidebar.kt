// What the sidebar lists, as plain functions: the projects (the sessions' working directories),
// then Pinned, Active (working or asking, not pinned) and the picked project's other chats. A
// chat is listed once, in the first of those it belongs to; subagents fold into their parent.
package dev.neoworks.neo.sessions

import dev.neoworks.neo.protocol.SessionInfo

/** A project: a working directory and how many top-level chats are in it, how many busy. */
data class Project(val cwd: String, val name: String, val chats: Int, val busy: Int, val lastActivity: Long)

data class SidebarLists(
    /** Most recently active first. */
    val projects: List<Project>,
    val pinned: List<SessionRow>,
    val active: List<SessionRow>,
    /** The picked project's other chats (all projects' when none is picked), newest first. */
    val chats: List<SessionRow>,
    /** Questions open across every chat, for the inbox's badge. */
    val asking: Int,
)

fun sidebar(sessions: List<SessionInfo>, pinned: Set<String>, project: String?): SidebarLists {
    val groups = groupSessions(sessions)
    val rows = (groups.needsAnswer + groups.working + groups.recent).sortedByDescending { it.info.lastActivity }
    val projects = rows.groupBy { it.info.cwd.trimEnd('/') }.map { (cwd, chats) ->
        Project(
            cwd = cwd,
            name = projectName(cwd),
            chats = chats.size,
            busy = chats.count { it.working || it.asking > 0 },
            lastActivity = chats.maxOf { it.info.lastActivity },
        )
    }.sortedByDescending { it.lastActivity }

    val pinnedRows = rows.filter { it.info.id in pinned }
    val active = rows.filter { it.info.id !in pinned && (it.working || it.asking > 0) }
        .sortedWith(compareByDescending<SessionRow> { it.asking > 0 }.thenByDescending { it.info.lastActivity })
    val shown = (pinnedRows + active).mapTo(HashSet()) { it.info.id }
    val picked = project?.trimEnd('/')
    val chats = rows.filter { it.info.id !in shown && (picked == null || it.info.cwd.trimEnd('/') == picked) }
    return SidebarLists(projects, pinnedRows, active, chats, rows.sumOf { it.asking })
}
