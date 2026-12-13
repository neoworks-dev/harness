// The last view of the chats opened lately, kept for the app's life: a chat opened again shows
// what it showed at once, as a stale view, until its new subscription's snapshot replaces it.
package dev.neoworks.neo.session

import dev.neoworks.neo.view.SessionView

class ViewCache(private val capacity: Int = 16) {
    // Access order: the least recently used comes first and is dropped when full.
    private val held = LinkedHashMap<String, SessionView>(capacity, 0.75f, true)

    /** The view last held under [key] (a session, or `session#agent`); null when none is. */
    @Synchronized
    fun get(key: String): SessionView? = held[key]

    @Synchronized
    fun put(key: String, view: SessionView) {
        held[key] = view
        if (held.size > capacity) held.remove(held.keys.first())
    }

    /** Drops what is held of [session] (and its agents' views), once it is gone. */
    @Synchronized
    fun remove(session: String) {
        held.keys.removeAll { it == session || it.startsWith("$session#") }
    }
}
