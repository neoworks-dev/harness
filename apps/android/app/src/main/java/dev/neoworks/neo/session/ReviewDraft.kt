// A review of the agent's edits as the user writes it: which files they viewed, which go back,
// and their comments on lines. Answered as neo.choose {id, option, note?, review: {revert,
// comments}}: keep approves, changes asks the agent for changes. Viewed files are the phone's
// own; the daemon only hears the review.
package dev.neoworks.neo.session

import androidx.compose.runtime.mutableStateMapOf
import dev.neoworks.neo.protocol.stringOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * A comment on a line of a file. [line] is the line in the file as it is now; a removed line
 * has none, and [quote] says which one it was.
 */
data class ReviewComment(val path: String, val line: Int?, val quote: String?, val body: String) {
    /** What the agent reads: a removed line is quoted, as it has no number in the file now. */
    val text: String get() = if (line == null && quote != null) "On the removed line `${quote.trim()}`: $body" else body
}

data class ReviewDraft(
    val viewed: Set<String> = emptySet(),
    val revert: Set<String> = emptySet(),
    val comments: List<ReviewComment> = emptyList(),
    val note: String = "",
) {
    fun toggleViewed(path: String) = copy(viewed = if (path in viewed) viewed - path else viewed + path)
    fun toggleRevert(path: String) = copy(revert = if (path in revert) revert - path else revert + path)
    fun comment(comment: ReviewComment) = copy(comments = comments + comment)
    fun uncomment(comment: ReviewComment) = copy(comments = comments - comment)
}

/** The option ids of a review: approve keeps the edits, changes asks the agent for changes. */
const val REVIEW_APPROVE = "keep"
const val REVIEW_CHANGES = "changes"

/** The neo.choose args that answer the review choice [base] (its button's args) with [draft]. */
fun reviewArgs(base: JsonElement?, option: String, draft: ReviewDraft): JsonObject {
    val id = (base as? JsonObject)?.get("id").stringOrNull().orEmpty()
    return buildJsonObject {
        put("id", id)
        put("option", option)
        draft.note.trim().takeIf { it.isNotEmpty() }?.let { put("note", it) }
        put(
            "review",
            buildJsonObject {
                if (draft.revert.isNotEmpty()) putJsonArray("revert") { draft.revert.forEach { add(JsonPrimitive(it)) } }
                if (draft.comments.isNotEmpty()) {
                    putJsonArray("comments") {
                        draft.comments.forEach { c ->
                            add(
                                buildJsonObject {
                                    put("path", c.path)
                                    c.line?.let { put("line", it) }
                                    put("body", c.text)
                                },
                            )
                        }
                    }
                }
            },
        )
    }
}

/** Drafts by the review's ref, kept while the app runs: closing the review doesn't lose one. */
object ReviewDrafts {
    private val drafts = mutableStateMapOf<String, ReviewDraft>()

    operator fun get(ref: String): ReviewDraft = drafts[ref] ?: ReviewDraft()

    operator fun set(ref: String, draft: ReviewDraft) {
        drafts[ref] = draft
    }
}
