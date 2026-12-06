// What the daemon's GitHub commands answer (docs/github.md; crates/github/src/model.rs, camelCase).
// Every field has a default: a newer daemon adding or an older one lacking a field never fails
// a screen, and the unknown ones are dropped (NeoJson ignores them).
package dev.neoworks.neo.github

import kotlinx.serialization.Serializable

/** What a list holds and a detail is of: `issue` or `pr` (the commands' `kind`). */
enum class Kind(val wire: String, val noun: String) {
    Issue("issue", "issue"),
    Pr("pr", "pull request");

    /** The list command of the kind: `issues` or `prs`. */
    val listCommand: String get() = if (this == Issue) "issues" else "prs"
}

/** A row of a list. state: open | closed | merged | draft. */
@Serializable
data class Summary(
    val number: Long,
    val title: String = "",
    val state: String = "open",
    val author: String = "",
    val labels: List<String> = emptyList(),
    val comments: Int = 0,
    val updatedMs: Long = 0,
)

/** The reactions of one kind on an item or comment; [content] is GitHub's word (`THUMBS_UP`). */
@Serializable
data class Reaction(val content: String = "", val count: Int = 0, val mine: Boolean = false)

@Serializable
data class Comment(
    val id: Long = 0,
    val author: String = "",
    val atMs: Long = 0,
    val body: String = "",
    val reactions: List<Reaction> = emptyList(),
)

/** state: APPROVED, CHANGES_REQUESTED, COMMENTED, DISMISSED, PENDING. */
@Serializable
data class Review(val author: String = "", val atMs: Long = 0, val state: String = "", val body: String = "")

/** A comment on a line of the diff. [old]: on the old version's line (a removed one). */
@Serializable
data class ReviewComment(
    val author: String = "",
    val atMs: Long = 0,
    val path: String = "",
    val line: Int? = null,
    val body: String = "",
    val reply: Boolean = false,
    val old: Boolean = false,
    /** The line moved on since a later push: [line] is where it was. */
    val outdated: Boolean = false,
)

/** state: pass | fail | pending | skipped. */
@Serializable
data class Check(
    val name: String = "",
    val state: String = "pending",
    val url: String = "",
    val job: Long = 0,
    val startedMs: Long = 0,
    val finishedMs: Long = 0,
)

@Serializable
data class FileChange(val path: String = "", val additions: Int = 0, val deletions: Int = 0)

/** One issue or pull request with everything its page shows. */
@Serializable
data class Detail(
    val kind: String = "issue",
    val number: Long,
    val title: String = "",
    val state: String = "open",
    val author: String = "",
    val labels: List<String> = emptyList(),
    val body: String = "",
    val url: String = "",
    val createdMs: Long = 0,
    val updatedMs: Long = 0,
    val comments: List<Comment> = emptyList(),
    val reactions: List<Reaction> = emptyList(),
    /** Why it was closed: `completed`, `not planned`, `duplicate`; empty when open or unknown. */
    val stateReason: String = "",
    val assignees: List<String> = emptyList(),
    val milestone: String = "",
    val issueType: String = "",
    val projects: List<String> = emptyList(),
    val reviewers: List<String> = emptyList(),
    val parent: Long = 0,
    val blockedBy: List<Long> = emptyList(),
    val blocking: List<Long> = emptyList(),
    // Pull requests only from here on.
    val reviews: List<Review> = emptyList(),
    val reviewComments: List<ReviewComment> = emptyList(),
    val checks: List<Check> = emptyList(),
    val files: List<FileChange> = emptyList(),
    val base: String = "",
    val head: String = "",
    /** The commit the head branch is at: what a line comment is made on. */
    val headSha: String = "",
    val decision: String = "",
    val additions: Int = 0,
    val deletions: Int = 0,
) {
    val isPr: Boolean get() = kind == "pr"
    val open: Boolean get() = state == "open" || state == "draft"
}

/** A label of the repository; [rgb] is 0xRRGGBB. */
@Serializable
data class Label(val name: String = "", val rgb: Long = 0x808080, val description: String = "")

/** Somebody who can be assigned. */
@Serializable
data class Person(val login: String = "", val avatarUrl: String = "")

/** An issue field the organization defines; dataType: single_select | text | number | date. */
@Serializable
data class OrgField(
    val id: Long,
    val name: String = "",
    val dataType: String = "text",
    val options: List<String> = emptyList(),
) {
    val isSelect: Boolean get() = dataType == "single_select"
}
