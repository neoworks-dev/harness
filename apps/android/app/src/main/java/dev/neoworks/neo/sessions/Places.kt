// What the phone remembers about where the user is: pinned chats, the chat open last (the app
// opens into it), the project picked in the sidebar. Kept in the app's private preferences and
// observable, so the sidebar redraws when a pin changes.
package dev.neoworks.neo.sessions

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val RECENT_MODELS = 5

class Places(context: Context) {
    private val prefs = context.getSharedPreferences("places", Context.MODE_PRIVATE)

    private val _pinned = MutableStateFlow(prefs.getStringSet("pinned", emptySet()).orEmpty().toSet())
    val pinned: StateFlow<Set<String>> = _pinned.asStateFlow()

    /** The project picked in the sidebar (a working directory); null for all of them. */
    private val _project = MutableStateFlow(prefs.getString("project", null)?.takeUnless(::isHome))
    val project: StateFlow<String?> = _project.asStateFlow()

    /** The chat open last; the app opens into it. */
    var lastSession: String?
        get() = prefs.getString("last", null)
        set(value) = prefs.edit { if (value == null) remove("last") else putString("last", value) }

    /** The models last picked for [harness], newest first. */
    fun recentModels(harness: String): List<String> =
        prefs.getString("models:$harness", null)?.split('\n')?.filter { it.isNotEmpty() }.orEmpty()

    fun rememberModel(harness: String, model: String) {
        val next = (listOf(model) + recentModels(harness).filter { it != model }).take(RECENT_MODELS)
        prefs.edit { putString("models:$harness", next.joinToString("\n")) }
    }

    fun togglePin(session: String) {
        val next = if (session in _pinned.value) _pinned.value - session else _pinned.value + session
        _pinned.value = next
        prefs.edit { putStringSet("pinned", next) }
    }

    /** Picks [cwd]; null, or the home directory (where chats without a project are), picks none. */
    fun pickProject(cwd: String?) {
        val project = cwd?.takeUnless(::isHome)
        _project.value = project
        prefs.edit { if (project == null) remove("project") else putString("project", project) }
    }

    /** Forgets what points at sessions the daemon no longer has. */
    fun forgetMissing(known: Set<String>) {
        val kept = _pinned.value.filterTo(HashSet()) { it in known }
        if (kept.size != _pinned.value.size) {
            _pinned.value = kept
            prefs.edit { putStringSet("pinned", kept) }
        }
        if (lastSession != null && lastSession !in known) lastSession = null
    }
}
