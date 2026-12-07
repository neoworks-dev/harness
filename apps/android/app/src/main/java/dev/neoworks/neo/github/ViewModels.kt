// The state behind the GitHub screens. The list of a repository, and one issue or pull request
// with its diff and settings. Reads fill the state; a write asks, then reads the page again, and
// a failure of either is kept for the screen to show (a failed write doesn't hide the page).
package dev.neoworks.neo.github

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.neoworks.neo.machines.Machine
import dev.neoworks.neo.protocol.DiffLine
import dev.neoworks.neo.ui.render.expandToFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** How long typing in the search waits before asking GitHub. */
private const val SEARCH_DELAY_MS = 500L

/** The labels' colours by name (0xRRGGBB). */
fun colorsOf(labels: List<Label>): Map<String, Long> = labels.associate { it.name to it.rgb }

// ---- The list ---------------------------------------------------------------------------------

data class ListState(
    val repo: String? = null,
    val kind: Kind = Kind.Issue,
    /** Closed ones too. */
    val all: Boolean = false,
    val query: String = "",
    /** Null until the first answer for the kind and filters shown. */
    val items: List<Summary>? = null,
    val loading: Boolean = true,
    val error: GithubException? = null,
    /** The repository's labels' colours by name (0xRRGGBB), once read. */
    val labelColors: Map<String, Long> = emptyMap(),
    /** What the search suggests: the repository's labels and who can be assigned, once read. */
    val labels: List<Label> = emptyList(),
    val people: List<Person> = emptyList(),
)

class GithubListViewModel(
    private val client: GithubClient,
    val cwd: String,
    /**
     * Opening the page fills the rest of this repository's cache in the background (when due),
     * once the list is in: its calls would otherwise queue in front of the page's own.
     */
    private val prefetch: GithubPrefetch? = null,
) : ViewModel() {
    private val _state = MutableStateFlow(ListState())
    val state: StateFlow<ListState> = _state.asStateFlow()
    private var job: Job? = null
    private var colorsAsked = false
    private var prefetched = false

    init {
        load()
    }

    fun setKind(kind: Kind) {
        if (kind == _state.value.kind) return
        _state.update { it.copy(kind = kind, items = null) }
        load()
    }

    fun setAll(all: Boolean) {
        if (all == _state.value.all) return
        _state.update { it.copy(all = all, items = null) }
        load()
    }

    /** Typing: asks once the user pauses. */
    fun setQuery(query: String) {
        if (query == _state.value.query) return
        _state.update { it.copy(query = query) }
        load(wait = SEARCH_DELAY_MS)
    }

    fun load(wait: Long = 0) {
        job?.cancel()
        _state.update { it.copy(loading = true, error = null) }
        job = viewModelScope.launch {
            // What this tab and filter showed last time, with the labels' colours, at once; the
            // fresh list and colours replace them below.
            withContext(Dispatchers.IO) {
                val now = _state.value
                val repo = client.cachedRepo(cwd) ?: return@withContext
                val kept = client.cachedList(cwd, repo, now.kind, now.all, now.query)
                val labels = if (now.labels.isEmpty()) client.cachedLabels(cwd, repo) else null
                val people = if (now.people.isEmpty()) client.cachedPeople(cwd, repo) else null
                _state.update { cur ->
                    var next = cur.copy(repo = repo)
                    if (labels != null) next = next.copy(labelColors = colorsOf(labels), labels = labels)
                    if (people != null) next = next.copy(people = people)
                    val same = cur.kind == now.kind && cur.all == now.all && cur.query == now.query
                    if (kept != null && same) next = next.copy(items = kept)
                    next
                }
            }
            if (wait > 0) delay(wait)
            try {
                val repo = client.repo(cwd)
                // The colours go with the list, not after it: two answers of `gh` at once, not in turn.
                askColors(repo)
                val now = _state.value
                val items = client.list(cwd, repo, now.kind, now.all, now.query)
                _state.update { it.copy(repo = repo, items = items, loading = false) }
                if (!prefetched) {
                    prefetched = true
                    prefetch?.folderLater(cwd)
                }
            } catch (e: GithubException) {
                _state.update { it.copy(items = it.items ?: emptyList(), loading = false, error = e) }
            }
        }
    }

    /** The labels and the people, once a run: only they dress the page, so no complaint if they don't come. */
    private fun askColors(repo: String) {
        if (colorsAsked) return
        colorsAsked = true
        viewModelScope.launch {
            runCatching { client.labels(cwd, repo) }
                .onSuccess { labels -> _state.update { it.copy(labelColors = colorsOf(labels), labels = labels) } }
                .onFailure { colorsAsked = false }
        }
        viewModelScope.launch {
            runCatching { client.people(cwd, repo) }.onSuccess { people -> _state.update { it.copy(people = people) } }
        }
    }

    companion object {
        fun factory(machine: Machine, cwd: String): ViewModelProvider.Factory =
            viewModelFactory { initializer { GithubListViewModel(machine.github, cwd, machine.prefetch) } }
    }
}

// ---- One issue or pull request -------------------------------------------------------------------

/** What the settings sheet chooses from, and what the issue has. */
data class SettingsData(
    val labels: List<Label> = emptyList(),
    val people: List<Person> = emptyList(),
    val milestones: List<String> = emptyList(),
    val issueTypes: List<String> = emptyList(),
    val fields: List<OrgField> = emptyList(),
    /** The issue's organization fields, by name. */
    val values: Map<String, String> = emptyMap(),
)

data class ItemState(
    val detail: Detail? = null,
    val loading: Boolean = true,
    /** The page is being read again (over what is shown, if anything is). */
    val refreshing: Boolean = false,
    val error: GithubException? = null,
    /** A write is on its way. */
    val busy: Boolean = false,
    /** What the last failed write said, until shown. */
    val notice: String? = null,
    /** A pull request's files; null until read. */
    val files: List<DiffFile>? = null,
    val filesLoading: Boolean = false,
    val filesError: String? = null,
    /** Files shown whole: their lines with the hunks spread over the file, by path. */
    val whole: Map<String, List<DiffLine>> = emptyMap(),
    val wholeLoading: Set<String> = emptySet(),
    val settings: SettingsData? = null,
    val settingsLoading: Boolean = false,
    /** The repository's labels' colours by name (0xRRGGBB), once read. */
    val labelColors: Map<String, Long> = emptyMap(),
    /** Who can be assigned, for `@` in a comment; once read. */
    val people: List<Person> = emptyList(),
)

class GithubItemViewModel(
    private val client: GithubClient,
    val cwd: String,
    val kind: Kind,
    val number: Long,
) : ViewModel() {
    private val _state = MutableStateFlow(ItemState())
    val state: StateFlow<ItemState> = _state.asStateFlow()
    private var repo: String? = null

    init {
        viewModelScope.launch {
            // What the page showed last time, and the labels' colours, at once; the fresh ones
            // replace them, and a failure to read the page then is a notice over the kept page
            // rather than an error in its place.
            data class Kept(val detail: Detail?, val labels: List<Label>?, val people: List<Person>?)
            val kept = withContext(Dispatchers.IO) {
                val r = client.cachedRepo(cwd) ?: return@withContext Kept(null, null, null)
                Kept(client.cachedDetail(cwd, r, kind, number), client.cachedLabels(cwd, r), client.cachedPeople(cwd, r))
            }
            _state.update {
                var next = it
                if (kept.detail != null) next = next.copy(detail = kept.detail, loading = false)
                if (kept.labels != null) next = next.copy(labelColors = colorsOf(kept.labels))
                if (kept.people != null) next = next.copy(people = kept.people)
                next
            }
            // The page and the colours are asked together, not the one after the other.
            askColors()
            refresh(quiet = kept.detail != null)
        }
    }

    /** The colours only dress the labels, and the people only the `@`: no complaint if they don't come. */
    private fun askColors() {
        viewModelScope.launch {
            runCatching { client.labels(cwd, repo()) }.onSuccess { labels ->
                _state.update { it.copy(labelColors = colorsOf(labels)) }
            }
        }
        viewModelScope.launch {
            runCatching { client.people(cwd, repo()) }.onSuccess { people -> _state.update { it.copy(people = people) } }
        }
    }

    private suspend fun repo(): String = repo ?: client.repo(cwd).also { repo = it }

    /** Reads the page again; with [quiet] the page stays as it is meanwhile. */
    fun refresh(quiet: Boolean = false) {
        if (!quiet) _state.update { it.copy(loading = true, error = null) }
        _state.update { it.copy(refreshing = true) }
        viewModelScope.launch {
            try {
                val detail = client.detail(cwd, repo(), kind, number)
                _state.update { it.copy(detail = detail, loading = false, refreshing = false, error = null) }
            } catch (e: GithubException) {
                _state.update {
                    if (quiet && it.detail != null) it.copy(refreshing = false, notice = e.friendly)
                    else it.copy(loading = false, refreshing = false, error = e)
                }
            }
        }
    }

    /** The pull request's diff, split into its files; read once. */
    fun loadFiles(force: Boolean = false) {
        val now = _state.value
        if (kind != Kind.Pr || now.filesLoading || (now.files != null && !force)) return
        _state.update { it.copy(filesLoading = true, filesError = null) }
        viewModelScope.launch {
            try {
                val text = client.prDiff(cwd, repo(), number)
                val files = withContext(Dispatchers.Default) { splitDiff(text) }
                _state.update { it.copy(files = files, filesLoading = false) }
            } catch (e: GithubException) {
                _state.update { it.copy(filesLoading = false, filesError = e.friendly) }
            }
        }
    }

    /**
     * A file's hunks spread over the whole file as the head commit has it (see expandToFile),
     * kept under its path in [ItemState.whole]. Read once; a failure leaves the hunks.
     */
    fun loadWhole(file: DiffFile) {
        val now = _state.value
        val sha = now.detail?.headSha.orEmpty()
        if (file.path in now.whole || file.path in now.wholeLoading || file.deleted) return
        if (sha.isEmpty()) {
            _state.update { it.copy(notice = "This pull request's latest commit isn't known yet.") }
            return
        }
        _state.update { it.copy(wholeLoading = it.wholeLoading + file.path) }
        viewModelScope.launch {
            try {
                val text = client.fileAt(cwd, repo(), sha, file.path)
                val expanded = withContext(Dispatchers.Default) { expandToFile(file.lines, fileLines(text)) }
                _state.update { it.copy(whole = it.whole + (file.path to expanded), wholeLoading = it.wholeLoading - file.path) }
            } catch (e: GithubException) {
                _state.update { it.copy(wholeLoading = it.wholeLoading - file.path, notice = e.friendly) }
            }
        }
    }

    /** What the settings sheet offers, read when it opens. */
    fun loadSettings() {
        val now = _state.value
        if (now.settingsLoading || now.settings != null) return
        _state.update { it.copy(settingsLoading = true) }
        viewModelScope.launch {
            try {
                val repo = repo()
                val owner = repo.substringBefore('/')
                // Each is optional: an organization without issue types or fields still has labels.
                val data = coroutineScope {
                    val labels = async { client.labels(cwd, repo) }
                    val people = async { runCatching { client.people(cwd, repo) }.getOrDefault(emptyList()) }
                    val milestones = async { runCatching { client.milestones(cwd, repo) }.getOrDefault(emptyList()) }
                    val types = async { runCatching { client.issueTypes(cwd, repo, owner) }.getOrDefault(emptyList()) }
                    val fields = async { runCatching { client.orgFields(cwd, repo, owner) }.getOrDefault(emptyList()) }
                    val values = async { runCatching { client.fieldValues(cwd, repo, number) }.getOrDefault(emptyMap()) }
                    SettingsData(labels.await(), people.await(), milestones.await(), types.await(), fields.await(), values.await())
                }
                _state.update { it.copy(settings = data, settingsLoading = false) }
            } catch (e: GithubException) {
                _state.update { it.copy(settingsLoading = false, notice = e.friendly) }
            }
        }
    }

    /** Runs [action] and reads the page again; [done] hears whether it worked. */
    private fun write(done: (Boolean) -> Unit = {}, action: suspend (repo: String) -> Unit) {
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            val ok = try {
                action(repo())
                true
            } catch (e: GithubException) {
                _state.update { it.copy(notice = e.friendly) }
                false
            }
            _state.update { it.copy(busy = false) }
            if (ok) refresh(quiet = true)
            done(ok)
        }
    }

    fun comment(body: String, done: (Boolean) -> Unit) = write(done) { repo ->
        client.write(cwd, "comment", commentArgs(repo, kind, number, body))
    }

    fun close(reason: CloseReason?) = write { repo -> client.write(cwd, "close", closeArgs(repo, kind, number, reason)) }

    fun reopen() = write { repo -> client.write(cwd, "reopen", reopenArgs(repo, kind, number)) }

    /** The description rewritten. */
    fun editBody(body: String, done: (Boolean) -> Unit) = write(done) { repo ->
        client.write(cwd, "edit_body", editBodyArgs(repo, kind, number, body))
    }

    /** A comment rewritten; GitHub refuses one the user may not edit, and the notice says so. */
    fun editComment(id: Long, body: String, done: (Boolean) -> Unit) = write(done) { repo ->
        client.write(cwd, "edit_comment", editCommentArgs(repo, id, body))
    }

    /** A comment on lines of the pull request's diff, on the commit the page was read at. */
    fun reviewComment(target: LineTarget, body: String, done: (Boolean) -> Unit) {
        val sha = _state.value.detail?.headSha.orEmpty()
        if (sha.isEmpty()) {
            _state.update { it.copy(notice = "This pull request's latest commit isn't known yet.") }
            done(false)
            return
        }
        write(done) { repo -> client.write(cwd, "review_comment", reviewCommentArgs(repo, number, sha, target, body)) }
    }

    /** Saves the settings sheet: the `edit` of what changed, then each organization field that did. */
    fun saveSettings(after: IssueSettings, values: Map<String, String>, done: (Boolean) -> Unit) {
        val detail = _state.value.detail ?: return done(false)
        val data = _state.value.settings
        write(done) { repo ->
            editArgs(repo, kind, number, IssueSettings.of(detail), after)?.let { client.write(cwd, "edit", it) }
            if (data != null) {
                val owner = repo.substringBefore('/')
                for (change in fieldChanges(data.fields, data.values, values)) {
                    client.write(cwd, "set_field", setFieldArgs(repo, number, owner, change))
                }
                _state.update { it.copy(settings = data.copy(values = data.values + values.filterValues { v -> v.isNotBlank() })) }
            }
        }
    }

    fun noticeShown() = _state.update { it.copy(notice = null) }

    companion object {
        fun factory(machine: Machine, cwd: String, kind: Kind, number: Long): ViewModelProvider.Factory =
            viewModelFactory { initializer { GithubItemViewModel(machine.github, cwd, kind, number) } }
    }
}
