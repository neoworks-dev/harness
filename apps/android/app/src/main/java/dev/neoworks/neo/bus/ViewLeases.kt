// The daemon keeps one view subscription per session per connection: a second view.subscribe
// only sends another snapshot, and one view.unsubscribe ends them all. The app may follow a
// session from two places at once (its chat and the inbox), so each holder takes a lease, and
// only the last one to let go sends the unsubscribe.
package dev.neoworks.neo.bus

class ViewLeases {
    private val held = HashMap<String, Int>()

    /** Someone follows [session] now. */
    @Synchronized
    fun take(session: String) {
        held[session] = (held[session] ?: 0) + 1
    }

    /** Someone stopped; true when nobody follows [session] any more and it should be unsubscribed. */
    @Synchronized
    fun release(session: String): Boolean {
        val left = (held[session] ?: return false) - 1
        if (left > 0) {
            held[session] = left
            return false
        }
        held.remove(session)
        return true
    }
}
