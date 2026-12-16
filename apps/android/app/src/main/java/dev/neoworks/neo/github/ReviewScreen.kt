// The Files tab of a pull request: its diff, file after file, flat and the width of the screen,
// with the comments already made under the lines they are on. A tap on a line selects it and
// opens a box to comment on it; a tap on another line of the same file widens the selection to
// it (a range, within one hunk); a long press starts over from that line. The comment is posted
// as `review_comment` on the pull request's latest commit.
package dev.neoworks.neo.github

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.width
import androidx.compose.ui.platform.LocalConfiguration
import dev.neoworks.neo.ui.render.diffWidth
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.regular.CaretDown
import com.adamglin.phosphoricons.regular.CaretRight
import com.adamglin.phosphoricons.regular.FileText
import dev.neoworks.neo.protocol.DiffLine
import dev.neoworks.neo.sessions.shortPath
import dev.neoworks.neo.ui.bottomSpace
import dev.neoworks.neo.ui.cardColor
import dev.neoworks.neo.ui.pressable
import dev.neoworks.neo.ui.sheetColor
import dev.neoworks.neo.ui.render.DiffRow
import dev.neoworks.neo.ui.render.Shown
import dev.neoworks.neo.ui.render.digitsOf
import dev.neoworks.neo.ui.render.highlight
import dev.neoworks.neo.ui.render.langOf
import dev.neoworks.neo.ui.render.syntaxColors
import dev.neoworks.ui.Button
import dev.neoworks.ui.ButtonSize
import dev.neoworks.ui.ButtonVariant
import dev.neoworks.ui.Icon
import dev.neoworks.ui.IconButton
import dev.neoworks.ui.LoadingSpinner
import dev.neoworks.ui.NeoTheme
import dev.neoworks.ui.Text
import dev.neoworks.ui.tokens.NeoTypography

/** The lines picked: [anchor] is where the tap began, [extent] where the range was taken to. */
private data class Selection(val file: Int, val anchor: Int, val extent: Int)

/** What the list is made of, top to bottom. */
private sealed interface Entry {
    val key: String

    data class Header(val file: Int) : Entry { override val key get() = "h:$file" }
    data class Line(val file: Int, val index: Int) : Entry { override val key get() = "l:$file:$index" }
    data class Notes(val file: Int, val index: Int) : Entry { override val key get() = "n:$file:$index" }
    data class Compose(val file: Int, val index: Int) : Entry { override val key get() = "c:$file:$index" }
    data class Empty(val file: Int) : Entry { override val key get() = "e:$file" }
    data class Loose(val file: Int) : Entry { override val key get() = "o:$file" }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ReviewFiles(viewModel: GithubItemViewModel, state: ItemState, detail: Detail) {
    val colors = NeoTheme.colors
    val loaded = state.files
    when {
        loaded == null && state.filesError != null -> {
            GhFailure(GithubException("GhFailed", state.filesError), { viewModel.loadFiles(force = true) })
            return
        }
        loaded == null -> {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LoadingSpinner(color = colors.muted) }
            return
        }
        loaded.isEmpty() -> {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No changes in this pull request.", style = NeoTypography.BodySmall, color = colors.muted)
            }
            return
        }
    }
    val haptics = LocalHapticFeedback.current
    val syntax = syntaxColors()
    val now = remember(detail) { System.currentTimeMillis() }
    var collapsed by rememberSaveable { mutableStateOf(emptySet<Int>()) }
    var selection by remember { mutableStateOf<Selection?>(null) }
    var draft by rememberSaveable { mutableStateOf("") }
    // Files shown whole: the hunks spread over the file as it is at the head commit.
    var wholeOn by rememberSaveable { mutableStateOf(emptySet<Int>()) }
    val files = remember(loaded, wholeOn, state.whole) {
        loaded.mapIndexed { i, file -> if (i in wholeOn) state.whole[file.path]?.let { file.copy(lines = it) } ?: file else file }
    }

    val placed = remember(files, detail.reviewComments) { files.map { placeComments(it, detail.reviewComments) } }
    // Highlighting a file is done when its first line is drawn, not for the whole pull request up front.
    val shown = remember(files, syntax) { HashMap<Int, List<Shown>>() }
    fun shownOf(file: Int): List<Shown> = shown.getOrPut(file) {
        val f = files[file]
        val lang = langOf(f.path)
        f.lines.map { Shown(it, if (it.kind == "hunk") AnnotatedString(it.text) else highlight(it.text, lang, syntax)) }
    }
    val digits = remember(files) { files.map { digitsOf(it.lines) } }
    // Code isn't wrapped: a file's lines are all as wide as its longest and scroll sideways as one.
    val sideways = remember(files) { HashMap<Int, ScrollState>() }
    val screenWidth = LocalConfiguration.current.screenWidthDp.dp
    val people = remember(detail, state.people) { peopleOf(detail, state.people) }

    val range = selection?.let { selectRange(files[it.file].lines, it.anchor, it.extent) }
    val target = selection?.let { s -> range?.let { targetOf(files[s.file], it) } }

    val entries = remember(files, collapsed, placed, selection) {
        buildList {
            files.forEachIndexed { f, file ->
                add(Entry.Header(f))
                if (f in collapsed) return@forEachIndexed
                if (placed[f].loose.isNotEmpty()) add(Entry.Loose(f))
                if (file.lines.isEmpty()) add(Entry.Empty(f))
                file.lines.indices.forEach { i ->
                    add(Entry.Line(f, i))
                    if (placed[f].byLine.containsKey(i)) add(Entry.Notes(f, i))
                    val s = selection
                    if (s != null && s.file == f && target != null && i == selectRange(file.lines, s.anchor, s.extent).last) add(Entry.Compose(f, i))
                }
            }
        }
    }

    fun pick(file: Int, index: Int, restart: Boolean) {
        val s = selection
        selection = when {
            s == null || s.file != file || restart -> Selection(file, index, index)
            s.anchor == index && s.extent == index -> null
            else -> s.copy(extent = index)
        }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 8.dp, bottom = bottomSpace() + 48.dp)) {
        item(key = "summary") {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    "${files.size} ${if (files.size == 1) "file" else "files"} · +${detail.additions} −${detail.deletions}",
                    style = NeoTypography.BodySmall.copy(fontWeight = FontWeight.SemiBold),
                )
                Text(
                    "Tap a line to comment on it. Tap another to take in the lines between. Long-press to start over.",
                    style = NeoTypography.Caption,
                    color = colors.muted,
                )
            }
        }
        items(entries, key = { it.key }) { entry ->
            when (entry) {
                is Entry.Header -> {
                    val f = entry.file
                    val path = loaded[f].path
                    // On while its text is there or on its way; a fetch that failed leaves it off.
                    val showing = f in wholeOn && (path in state.whole || path in state.wholeLoading)
                    FileHeader(
                        file = files[f],
                        collapsed = f in collapsed,
                        // Not for a deleted file: the head has nothing of it.
                        whole = if (loaded[f].deleted) null else showing,
                        loadingWhole = path in state.wholeLoading,
                        onWhole = {
                            // The lines change, so a selection in this file would point at others.
                            if (selection?.file == f) selection = null
                            if (showing) {
                                wholeOn = wholeOn - f
                            } else {
                                wholeOn = wholeOn + f
                                viewModel.loadWhole(loaded[f])
                            }
                        },
                        onToggle = { collapsed = if (f in collapsed) collapsed - f else collapsed + f },
                    )
                }
                is Entry.Line -> {
                    val line = shownOf(entry.file)[entry.index]
                    val picked = selection?.takeIf { it.file == entry.file }?.let { s ->
                        selectRange(files[entry.file].lines, s.anchor, s.extent).let { entry.index in it }
                    } == true
                    val commentable = line.line.kind != "hunk"
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .background(if (picked) colors.info.copy(alpha = 0.22f) else sheetColor())
                            .then(
                                if (commentable) {
                                    Modifier.combinedClickable(
                                        onClick = { pick(entry.file, entry.index, restart = false) },
                                        onLongClick = {
                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                            pick(entry.file, entry.index, restart = true)
                                        },
                                    )
                                } else {
                                    Modifier
                                },
                            ),
                    ) {
                        val width = maxOf(diffWidth(files[entry.file].lines, digits[entry.file]), screenWidth)
                        val scroll = sideways.getOrPut(entry.file) { ScrollState(0) }
                        Box(Modifier.fillMaxWidth().horizontalScroll(scroll)) {
                            DiffRow(
                                line,
                                digits[entry.file],
                                wrap = false,
                                modifier = Modifier.width(width).heightIn(min = if (commentable) 28.dp else 0.dp),
                            )
                        }
                    }
                }
                is Entry.Notes -> placed[entry.file].byLine[entry.index].orEmpty().forEach {
                    CommentCard(it.author, it.atMs, now, it.body, tag = if (it.reply) "reply" else null)
                }
                is Entry.Loose -> placed[entry.file].loose.forEach {
                    CommentCard(it.author, it.atMs, now, it.body, tag = if (it.outdated) "outdated" else "line ${it.line ?: "?"}")
                }
                is Entry.Empty -> Text(
                    "No lines to show: a binary file, a rename or a file too large.",
                    Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    style = NeoTypography.Caption,
                    color = colors.faint,
                )
                is Entry.Compose -> LineComposer(
                    target = target,
                    draft = draft,
                    onDraft = { draft = it },
                    people = people,
                    busy = state.busy,
                    onCancel = { selection = null },
                ) { t ->
                    viewModel.reviewComment(t, draft.trim()) { ok ->
                        if (ok) {
                            draft = ""
                            selection = null
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FileHeader(
    file: DiffFile,
    collapsed: Boolean,
    /** Whether the whole file is shown; null for a file that can't be (no button). */
    whole: Boolean?,
    loadingWhole: Boolean,
    onWhole: () -> Unit,
    onToggle: () -> Unit,
) {
    val colors = NeoTheme.colors
    Column(Modifier.fillMaxWidth().background(cardColor())) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).pressable(onToggle).padding(start = 12.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(if (collapsed) PhosphorIcons.Regular.CaretRight else PhosphorIcons.Regular.CaretDown, null, size = 14.dp, tint = colors.faint)
            Column(Modifier.weight(1f)) {
                Text(
                    file.path.substringAfterLast('/'),
                    style = NeoTypography.BodySmall.copy(fontFamily = NeoTheme.fontFamilies.mono, fontWeight = FontWeight.Medium),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val dir = file.path.substringBeforeLast('/', "")
                val line = if (file.renamed) "from ${file.oldPath}" else shortPath(dir).takeIf { dir.isNotEmpty() }
                if (line != null) Text(line, style = NeoTypography.Caption, color = colors.faint, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text("+${file.added}", style = NeoTypography.Caption, color = colors.success)
            Text("−${file.removed}", style = NeoTypography.Caption, color = colors.danger)
            if (loadingWhole) LoadingSpinner(size = 16.dp, color = colors.muted)
            if (whole != null) {
                IconButton(
                    PhosphorIcons.Regular.FileText,
                    if (whole) "Show only the changes" else "Show the whole file",
                    onWhole,
                    variant = if (whole) ButtonVariant.Surface else ButtonVariant.Ghost,
                    size = ButtonSize.Small,
                    iconSize = 16.dp,
                )
            }
        }
        Box(Modifier.fillMaxWidth().heightIn(min = 1.dp, max = 1.dp).background(colors.line))
    }
}

/** Under the last selected line: what is selected, a field, Cancel and Comment. */
@Composable
private fun LineComposer(
    target: LineTarget?,
    draft: String,
    onDraft: (String) -> Unit,
    people: List<String>,
    busy: Boolean,
    onCancel: () -> Unit,
    onSend: (LineTarget) -> Unit,
) {
    if (target == null) return
    val colors = NeoTheme.colors
    Column(
        Modifier.fillMaxWidth().background(colors.sunken).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            when {
                target.old && target.single -> "Comment on removed line ${target.start}"
                target.old -> "Comment on removed lines ${target.start}–${target.end}"
                target.single -> "Comment on line ${target.start}"
                else -> "Comment on lines ${target.start}–${target.end}"
            },
            style = NeoTypography.Caption.copy(fontWeight = FontWeight.Medium),
            color = colors.muted,
        )
        GhSuggestField(draft, onDraft, "Write a comment", SuggestMode.Comment, emptyList(), people, minHeight = 72)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            Button(onClick = onCancel, variant = ButtonVariant.Ghost, modifier = Modifier.heightIn(min = 48.dp)) { Text("Cancel") }
            Button(
                onClick = { onSend(target) },
                variant = ButtonVariant.Primary,
                enabled = draft.isNotBlank() && !busy,
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text("Comment") }
        }
    }
}
