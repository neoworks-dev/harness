// What on GitHub needs the user, found by comparing a page as it was (the cache) with how it is now
// (the prefetch): their pull request's checks failing or passing again, a review on it, a review
// asked of them, a comment that mentions them. Nothing for a page seen for the first time, so the
// first prefetch doesn't announce everything that already was. Pure, so tests reach it.
package dev.neoworks.neo.github

/** One thing to tell the user about an issue or pull request. */
data class GithubAlert(val number: Long, val pr: Boolean, val title: String, val text: String)

/** The alerts between [before] and [after] of one issue or pull request, for the user [me]. */
fun alertsOf(before: Detail?, after: Detail, me: String?): List<GithubAlert> {
    if (before == null || me.isNullOrEmpty()) return emptyList()
    val texts = buildList {
        val mine = after.author.equals(me, ignoreCase = true)
        if (after.isPr && mine) {
            val failed = after.checks.filter { it.state == "fail" }
            val wasFailing = before.checks.any { it.state == "fail" }
            val wasRunning = before.checks.any { it.state == "pending" }
            when {
                failed.isNotEmpty() && !wasFailing -> add(
                    if (failed.size == 1) "Check failed: ${failed.single().name}" else "${failed.size} checks failed",
                )
                failed.isEmpty() && (wasFailing || wasRunning) && after.checks.isNotEmpty() &&
                    after.checks.none { it.state == "pending" } -> add("Checks passed")
            }
            val seen = before.reviews.size
            after.reviews.drop(seen).filter { !it.author.equals(me, ignoreCase = true) }.forEach { review ->
                when (review.state) {
                    "APPROVED" -> add("${review.author} approved")
                    "CHANGES_REQUESTED" -> add("${review.author} requested changes")
                    "COMMENTED" -> add("${review.author} reviewed")
                }
            }
        }
        if (after.isPr && after.reviewers.any { it.equals(me, ignoreCase = true) } &&
            before.reviewers.none { it.equals(me, ignoreCase = true) }
        ) {
            add("Your review is requested")
        }
        val known = before.comments.mapTo(HashSet()) { it.id }
        after.comments
            .filter { it.id !in known && !it.author.equals(me, ignoreCase = true) && mentions(it.body, me) }
            .forEach { add("${it.author} mentioned you") }
    }
    return texts.map { GithubAlert(after.number, after.isPr, after.title, it) }
}

/** Whether [body] says @[me] as a whole name (not @me-and-more). */
fun mentions(body: String, me: String): Boolean =
    Regex("(?<![\\w@])@${Regex.escape(me)}(?![\\w-])", RegexOption.IGNORE_CASE).containsMatchIn(body)
