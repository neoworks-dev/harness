// Issues and pull requests sent from the GitHub page into a chat: the lines the chat's input
// starts with, one per item, for the user to say what to do with them and send.
package dev.neoworks.neo.github

/** One item as the chat gets it: `Issue owner/repo#12: Title` and its address. */
fun chatRef(repo: String?, kind: Kind, number: Long, title: String): String {
    val what = if (kind == Kind.Pr) "Pull request" else "Issue"
    val where = if (repo.isNullOrBlank()) "#$number" else "$repo#$number"
    val head = if (title.isBlank()) "$what $where" else "$what $where: ${title.trim()}"
    if (repo.isNullOrBlank()) return head
    val path = if (kind == Kind.Pr) "pull" else "issues"
    return "$head\nhttps://github.com/$repo/$path/$number"
}

/** The `owner/repo` of a GitHub address of an issue or pull request; null for any other. */
fun repoOfUrl(url: String): String? =
    Regex("""^https://github\.com/([^/]+/[^/]+)/(?:issues|pull)/\d+""").find(url)?.groupValues?.get(1)

/** Several items, in the order given, a blank line between them. */
fun chatRefs(repo: String?, kind: Kind, items: List<Pair<Long, String>>): String =
    items.joinToString("\n\n") { (number, title) -> chatRef(repo, kind, number, title) }
