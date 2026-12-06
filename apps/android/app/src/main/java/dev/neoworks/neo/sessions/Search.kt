// Searching every chat's conversation (session.search) from the chat list: what matched, grouped by
// chat in the order of each chat's best hit, a few lines each, the matched words set off.
package dev.neoworks.neo.sessions

import dev.neoworks.neo.protocol.SearchHit
import dev.neoworks.neo.protocol.SessionInfo

/** A chat's hits: the chat (null when the list doesn't know it) and its best few. */
data class SearchGroup(val session: String, val info: SessionInfo?, val hits: List<SearchHit>)

/** [hits] by chat, the chat of the best hit first; at most [perChat] each. */
fun groupHits(hits: List<SearchHit>, sessions: List<SessionInfo>, perChat: Int = 3): List<SearchGroup> {
    val byId = sessions.associateBy { it.id }
    return hits.groupBy { it.session }.map { (id, list) -> SearchGroup(id, byId[id], list.take(perChat)) }
}

/** A snippet's text in runs, each saying whether it is a matched word (between `[` and `]`). */
fun snippetRuns(snippet: String): List<Pair<String, Boolean>> {
    val runs = ArrayList<Pair<String, Boolean>>()
    var rest = snippet
    while (rest.isNotEmpty()) {
        val open = rest.indexOf('[')
        val close = if (open < 0) -1 else rest.indexOf(']', open + 1)
        if (open < 0 || close < 0) {
            runs += rest to false
            break
        }
        if (open > 0) runs += rest.substring(0, open) to false
        runs += rest.substring(open + 1, close) to true
        rest = rest.substring(close + 1)
    }
    return runs
}
