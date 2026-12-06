// Fills the GitHub cache ahead of the user: for a repository, its labels, people and milestones,
// its issues and pull requests (open, and all), each open one's page, and each open pull request's
// diff. So a page opens at once even the first time, and offline. A repository is done again
// only once its last prefetch is [FRESH_MS] old, a few calls at a time to go easy on `gh`. Each
// page is compared with the one it replaces, for what needs the user (Alerts.kt).
package dev.neoworks.neo.github

import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** How long a prefetch stays good. */
const val FRESH_MS = 15 * 60_000L

/** Calls in flight at once. */
private const val AT_ONCE = 3

/** Whether a repository last prefetched at [last] (null: never) is due again at [now]. */
fun prefetchDue(last: Long?, now: Long): Boolean = last == null || now - last >= FRESH_MS

class GithubPrefetch(
    private val client: GithubClient,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    /** What changed on an open item that needs the user (Alerts.kt), with its folder and repository. */
    private val alert: (cwd: String, repo: String, alert: GithubAlert) -> Unit = { _, _, _ -> },
) {
    private val running: MutableSet<String> = ConcurrentHashMap.newKeySet()
    /** Folders that turned out not to be GitHub repositories, not asked again this run. */
    private val notRepos: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Prefetches the repository of each folder in the background, one after another. */
    fun folders(cwds: Collection<String>) {
        scope.launch(Dispatchers.IO) {
            for (cwd in cwds.distinct()) runCatching { folder(cwd) }
        }
    }

    /** Prefetches [cwd]'s repository in the background (when due). */
    fun folderLater(cwd: String) {
        scope.launch(Dispatchers.IO) { runCatching { folder(cwd) } }
    }

    private suspend fun folder(cwd: String) {
        if (cwd in notRepos) return
        val repo = try {
            client.repo(cwd)
        } catch (e: GithubException) {
            if (e.kind == "NotRepo") notRepos += cwd
            return
        }
        val store = client.cache.store
        if (!prefetchDue(store.prefetchedAt(repo), clock())) return
        if (!running.add(repo)) return
        try {
            everything(cwd, repo)
            store.setPrefetched(repo, clock())
        } finally {
            running.remove(repo)
        }
    }

    private suspend fun everything(cwd: String, repo: String) = coroutineScope {
        val gate = Semaphore(AT_ONCE)
        // Each call on its own: one failing (a field this repo hasn't) doesn't stop the rest.
        suspend fun <T> quietly(call: suspend () -> T): T? = gate.withPermit { runCatching { call() }.getOrNull() }

        listOf(
            async { quietly { client.labels(cwd, repo) } },
            async { quietly { client.people(cwd, repo) } },
            async { quietly { client.milestones(cwd, repo) } },
            async { quietly { client.list(cwd, repo, Kind.Issue, true, "") } },
            async { quietly { client.list(cwd, repo, Kind.Pr, true, "") } },
        ).awaitAll()
        val issues = quietly { client.list(cwd, repo, Kind.Issue, false, "") }.orEmpty()
        val prs = quietly { client.list(cwd, repo, Kind.Pr, false, "") }.orEmpty()
        val me = quietly { client.viewer(cwd) }
        // A page as the cache had it, then fresh: what changed may need the user.
        suspend fun page(kind: Kind, number: Long) {
            val before = client.cachedDetail(cwd, repo, kind, number)
            val after = quietly { client.detail(cwd, repo, kind, number) } ?: return
            for (found in alertsOf(before, after, me)) alert(cwd, repo, found)
        }
        val pages = issues.map { item -> async { page(Kind.Issue, item.number) } } +
            prs.map { item -> async { page(Kind.Pr, item.number) } } +
            prs.map { item -> async { quietly { client.prDiff(cwd, repo, item.number) } } }
        pages.awaitAll()
    }
}
