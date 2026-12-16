// What the sidebar lists, as plain functions: the projects (the sessions' working directories,
// except the home directory, where chats without a project live), then Pinned, Active (asking,
// working, a reply not read yet or ended a moment ago; not pinned) and the picked project's other
// chats. A chat is listed once, in the first of those it belongs to; subagents fold into their
// parent.
package dev.neoworks.neo.sessions

import dev.neoworks.neo.protocol.SessionInfo

/** A project: a working directory and how many top-level chats are in it, how many busy. */
/** [latest]: the title of its newest chat, when it has one. */
data class Project(
    val cwd: String,
    val name: String,
    val chats: Int,
    val busy: Int,
    val lastActivity: Long,
    val latest: String? = null,
)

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

/** How long a chat stays in Active after its turn ended, read or not. */
const val ACTIVE_LINGER_MS = 15 * 60_000L

fun sidebar(
    sessions: List<SessionInfo>,
    pinned: Set<String>,
    project: String?,
    now: Long = System.currentTimeMillis(),
): SidebarLists {
    val groups = groupSessions(sessions)
    val rows = (groups.needsAnswer + groups.working + groups.yourTurn + groups.recent)
        .sortedByDescending { it.info.lastActivity }
    // A chat in the home directory has no project: it is only a chat.
    val projects = rows.filterNot { isHome(it.info.cwd) }.groupBy { it.info.cwd.trimEnd('/') }.map { (cwd, chats) ->
        Project(
            cwd = cwd,
            name = projectName(cwd),
            chats = chats.size,
            busy = chats.count { it.working || it.asking > 0 },
            lastActivity = chats.maxOf { it.info.lastActivity },
            latest = chats.firstNotNullOfOrNull { it.info.title?.takeIf(String::isNotBlank) },
        )
    }.sortedByDescending { it.lastActivity }

    val pinnedRows = rows.filter { it.info.id in pinned }
    // Asking, working, a reply not read yet, or ended a moment ago; in that order, newest first.
    val active = rows.filter {
        it.info.id !in pinned &&
            (it.asking > 0 || it.working || it.yourTurn || now - it.info.lastActivity < ACTIVE_LINGER_MS)
    }.sortedWith(
        compareByDescending<SessionRow> { it.asking > 0 }
            .thenByDescending { it.working }
            .thenByDescending { it.yourTurn }
            .thenByDescending { it.info.lastActivity },
    )
    val shown = (pinnedRows + active).mapTo(HashSet()) { it.info.id }
    // A picked home directory (left over from before general chats were told apart) is no project.
    val picked = project?.trimEnd('/')?.takeUnless(::isHome)
    val chats = rows.filter { it.info.id !in shown && (picked == null || it.info.cwd.trimEnd('/') == picked) }
    return SidebarLists(projects, pinnedRows, active, chats, rows.sumOf { it.asking })
}
