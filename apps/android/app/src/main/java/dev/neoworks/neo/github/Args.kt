// The args of the commands (docs/github.md), built from what the screens know. Pure, so the
// shapes the daemon takes are tested without a screen.
package dev.neoworks.neo.github

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

fun listArgs(repo: String, all: Boolean, query: String): JsonObject = buildJsonObject {
    put("repo", repo)
    if (all) put("all", true)
    query.trim().takeIf { it.isNotEmpty() }?.let { put("query", it) }
}

fun numberArgs(repo: String, number: Long): JsonObject = buildJsonObject {
    put("repo", repo)
    put("number", number)
}

/** A file's text at [ref] (a commit or branch). */
fun fileAtArgs(repo: String, ref: String, path: String): JsonObject = buildJsonObject {
    put("repo", repo)
    put("ref", ref)
    put("path", path)
}

fun commentArgs(repo: String, kind: Kind, number: Long, body: String): JsonObject = buildJsonObject {
    put("repo", repo)
    put("kind", kind.wire)
    put("number", number)
    put("body", body)
}

/** `edit_body`: the issue's or pull request's description replaced by [body]. */
fun editBodyArgs(repo: String, kind: Kind, number: Long, body: String): JsonObject = buildJsonObject {
    put("repo", repo)
    put("kind", kind.wire)
    put("number", number)
    put("body", body)
}

/** `edit_comment`: the comment [id] (the number in its link) replaced by [body]. */
fun editCommentArgs(repo: String, id: Long, body: String): JsonObject = buildJsonObject {
    put("repo", repo)
    put("id", id)
    put("body", body)
}

/** Why an issue is closed; [wire] is what `close` takes. */
enum class CloseReason(val wire: String) {
    Completed("completed"),
    NotPlanned("not planned"),
}

fun closeArgs(repo: String, kind: Kind, number: Long, reason: CloseReason?): JsonObject = buildJsonObject {
    put("repo", repo)
    put("kind", kind.wire)
    put("number", number)
    // A pull request has no reason.
    if (kind == Kind.Issue && reason != null) put("reason", reason.wire)
}

fun reopenArgs(repo: String, kind: Kind, number: Long): JsonObject = buildJsonObject {
    put("repo", repo)
    put("kind", kind.wire)
    put("number", number)
}

/** A comment on lines of a pull request's diff (`review_comment`); [sha] is the PR's headSha. */
fun reviewCommentArgs(repo: String, number: Long, sha: String, target: LineTarget, body: String): JsonObject = buildJsonObject {
    put("repo", repo)
    put("number", number)
    put("sha", sha)
    put("path", target.path)
    put("start", target.start)
    put("end", target.end)
    if (target.old) put("old", true)
    put("body", body)
}

/** What an issue's settings sheet edits, as the names GitHub knows them by. */
data class IssueSettings(
    val title: String = "",
    val labels: Set<String> = emptySet(),
    val assignees: Set<String> = emptySet(),
    /** Empty for none. */
    val milestone: String = "",
    val issueType: String = "",
) {
    companion object {
        fun of(detail: Detail) = IssueSettings(
            title = detail.title,
            labels = detail.labels.toSet(),
            assignees = detail.assignees.toSet(),
            milestone = detail.milestone,
            issueType = detail.issueType,
        )
    }
}

/**
 * The `edit` args that turn [before] into [after]: only what changed, labels and assignees as
 * what to add and what to remove, a milestone or type as its name or null to clear it. Null
 * when nothing changed.
 */
fun editArgs(repo: String, kind: Kind, number: Long, before: IssueSettings, after: IssueSettings): JsonObject? {
    val changes = buildJsonObject {
        val title = after.title.trim()
        if (title.isNotEmpty() && title != before.title) put("title", title)
        names("addLabels", after.labels - before.labels)
        names("removeLabels", before.labels - after.labels)
        names("addAssignees", after.assignees - before.assignees)
        names("removeAssignees", before.assignees - after.assignees)
        if (after.milestone != before.milestone) put("milestone", after.milestone.takeIf { it.isNotEmpty() }?.let(::JsonPrimitive) ?: JsonNull)
        if (after.issueType != before.issueType) put("issueType", after.issueType.takeIf { it.isNotEmpty() }?.let(::JsonPrimitive) ?: JsonNull)
    }
    if (changes.isEmpty()) return null
    return buildJsonObject {
        put("repo", repo)
        put("kind", kind.wire)
        put("number", number)
        changes.forEach { (key, value) -> put(key, value) }
    }
}

private fun kotlinx.serialization.json.JsonObjectBuilder.names(key: String, names: Set<String>) {
    if (names.isNotEmpty()) put(key, JsonArray(names.sorted().map(::JsonPrimitive)))
}

/** An organization field to change: [value] is an option's name for a single select. */
data class FieldChange(val field: OrgField, val value: String)

/** The fields whose value differs from what the issue has, blanks left alone (a field can't be cleared here). */
fun fieldChanges(fields: List<OrgField>, before: Map<String, String>, after: Map<String, String>): List<FieldChange> =
    fields.mapNotNull { field ->
        val value = after[field.name]?.trim().orEmpty()
        if (value.isNotEmpty() && value != before[field.name]) FieldChange(field, value) else null
    }

fun setFieldArgs(repo: String, number: Long, owner: String, change: FieldChange): JsonObject = buildJsonObject {
    put("repo", repo)
    put("number", number)
    put("owner", owner)
    put("field", change.field.id)
    put("value", change.value)
}
