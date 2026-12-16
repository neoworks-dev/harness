// The review of a turn's edits, as a pull request. In the chat: a card listing the changed
// files, with Keep and Revert all at hand and Review to open the rest. Opened, full screen:
// every file's diff, one after the other; a file can be marked viewed (it folds away) or to be
// put back; a tap on a line comments on it. Finishing approves or requests changes.
package dev.neoworks.neo.session

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Bold
import com.adamglin.phosphoricons.Fill
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.bold.X
import com.adamglin.phosphoricons.fill.CheckCircle
import com.adamglin.phosphoricons.regular.ArrowCounterClockwise
import com.adamglin.phosphoricons.regular.CaretDown
import com.adamglin.phosphoricons.regular.CaretRight
import com.adamglin.phosphoricons.regular.ChatCircle
import com.adamglin.phosphoricons.regular.Circle
import com.adamglin.phosphoricons.regular.GitPullRequest
import com.adamglin.phosphoricons.regular.Trash
import androidx.compose.runtime.rememberCoroutineScope
import com.adamglin.phosphoricons.regular.FileText
import dev.neoworks.neo.protocol.DiffComponent
import dev.neoworks.neo.protocol.DiffLine
import kotlinx.coroutines.launch
import dev.neoworks.neo.protocol.ViewItem
import dev.neoworks.neo.sessions.shortPath
import dev.neoworks.neo.ui.CARD_RADIUS
import dev.neoworks.neo.ui.INNER_RADIUS
import dev.neoworks.neo.ui.OnCard
import dev.neoworks.neo.ui.PageHeader
import dev.neoworks.neo.ui.Pill
import dev.neoworks.neo.ui.PillKind
import dev.neoworks.neo.ui.RoundButton
import dev.neoworks.neo.ui.SectionTitle
import dev.neoworks.neo.ui.SoftField
import dev.neoworks.neo.ui.cardColor
import dev.neoworks.neo.ui.sheetColor
import dev.neoworks.neo.ui.render.ACTION_CHOOSE
import dev.neoworks.neo.ui.render.DiffRow
import dev.neoworks.neo.ui.render.LocalRenderEnv
import dev.neoworks.neo.ui.render.Shown
import dev.neoworks.neo.ui.render.digitsOf
import dev.neoworks.neo.ui.render.pressArgs
import dev.neoworks.neo.ui.render.rememberShown
import dev.neoworks.ui.Button
import dev.neoworks.ui.ButtonSize
import dev.neoworks.ui.ButtonVariant
import dev.neoworks.ui.Icon
import dev.neoworks.ui.IconButton
import dev.neoworks.ui.NeoTheme
import dev.neoworks.ui.Text
import dev.neoworks.ui.tokens.NeoRadius
import dev.neoworks.ui.tokens.NeoTypography

/** A choice about the turn's edits: diffs above its options, one of which asks for changes. */
internal fun isEditReview(preview: List<dev.neoworks.neo.protocol.Component>, options: List<AskOption>): Boolean =
    preview.any { it is DiffComponent } &&
        options.any { it.button.action == ACTION_CHOOSE && optionOf(it.button) == REVIEW_CHANGES }

private fun DiffComponent.added() = lines.count { it.kind == "add" }
private fun DiffComponent.removed() = lines.count { it.kind == "remove" }

/** The card in the chat: the files, Keep and Revert all, and Review to open the pull request. */
@Composable
internal fun ReviewCard(item: ViewItem, diffs: List<DiffComponent>, options: List<AskOption>, note: MutableState<String>) {
    val colors = NeoTheme.colors
    val env = LocalRenderEnv.current
    var open by rememberSaveable(item.ref) { mutableStateOf(false) }
    val draft = ReviewDrafts[item.ref]
    val shape = RoundedCornerShape(NeoRadius.Card)
    val keep = options.firstOrNull { optionOf(it.button) == REVIEW_APPROVE }?.button
    val revertAll = options.firstOrNull { optionOf(it.button) == "revert" }?.button
    Column(
        Modifier.fillMaxWidth().clip(shape).background(colors.surface).border(1.dp, colors.line, shape).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(28.dp).clip(CircleShape).background(colors.infoSoft), contentAlignment = Alignment.Center) {
                Icon(PhosphorIcons.Regular.GitPullRequest, null, size = 16.dp, tint = colors.info)
            }
            Column(Modifier.weight(1f)) {
                Text("Review the edits", style = NeoTypography.Caption, color = colors.info)
                Text(
                    "${diffs.size} ${if (diffs.size == 1) "file" else "files"} · +${diffs.sumOf { it.added() }} −${diffs.sumOf { it.removed() }}",
                    style = NeoTypography.BodySmall.copy(fontWeight = FontWeight.SemiBold),
                )
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            diffs.forEach { diff ->
                val path = diff.path.orEmpty()
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val viewed = path in draft.viewed
                    Icon(
                        if (viewed) PhosphorIcons.Fill.CheckCircle else PhosphorIcons.Regular.Circle,
                        if (viewed) "Viewed" else null,
                        size = 14.dp,
                        tint = if (viewed) colors.success else colors.faint,
                    )
                    Text(
                        path.substringAfterLast('/'),
                        Modifier.weight(1f),
                        style = NeoTypography.Caption.copy(
                            fontFamily = NeoTheme.fontFamilies.mono,
                            textDecoration = if (path in draft.revert) TextDecoration.LineThrough else null,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text("+${diff.added()}", style = NeoTypography.Caption, color = colors.success)
                    Text("−${diff.removed()}", style = NeoTypography.Caption, color = colors.danger)
                }
            }
        }
        val pending = draft.comments.size
        Button(onClick = { open = true }, modifier = Modifier.fillMaxWidth(), variant = ButtonVariant.Primary, icon = PhosphorIcons.Regular.GitPullRequest) {
            Text(if (pending > 0) "Continue review · $pending ${if (pending == 1) "comment" else "comments"}" else "Review changes")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            keep?.let { b ->
                Button(
                    onClick = { env.press(b.action, pressArgs(b.args, note.value.ifBlank { null }, null, false)) },
                    modifier = Modifier.weight(1f),
                ) { Text("Keep all") }
            }
            revertAll?.let { b ->
                Button(
                    onClick = { env.press(b.action, pressArgs(b.args, note.value.ifBlank { null }, null, false)) },
                    modifier = Modifier.weight(1f),
                    variant = ButtonVariant.Danger,
                ) { Text("Revert all") }
            }
        }
    }
    if (open) {
        val base = keep?.args ?: options.first().button.args
        ReviewScreen(
            ref = item.ref,
            diffs = diffs,
            onClose = { open = false },
            onSubmit = { option, final ->
                env.press(ACTION_CHOOSE, reviewArgs(base, option, final))
                open = false
            },
        )
    }
}

/** Where a new comment goes: a line of a file, by its index in the diff. */
private data class Target(val path: String, val index: Int)

@Composable
private fun ReviewScreen(ref: String, diffs: List<DiffComponent>, onClose: () -> Unit, onSubmit: (String, ReviewDraft) -> Unit) {
    val colors = NeoTheme.colors
    var draft by remember(ref) { mutableStateOf(ReviewDrafts[ref]) }
    fun update(next: ReviewDraft) {
        draft = next
        ReviewDrafts[ref] = next
    }
    var collapsed by remember(ref) { mutableStateOf(draft.viewed) }
    var target by remember { mutableStateOf<Target?>(null) }
    var finishing by remember { mutableStateOf(false) }
    // Files shown whole (the hunks spread over the file), once fetched; the daemon has the file.
    val fetchWhole = LocalRenderEnv.current.wholeDiff
    val scope = rememberCoroutineScope()
    var wholeOn by remember { mutableStateOf(emptySet<String>()) }
    var wholeFiles by remember { mutableStateOf(emptyMap<String, List<DiffLine>>()) }
    fun toggleWhole(diff: DiffComponent) {
        val path = diff.path.orEmpty()
        if (path in wholeOn) {
            wholeOn = wholeOn - path
            return
        }
        wholeOn = wholeOn + path
        if (path in wholeFiles || fetchWhole == null) return
        scope.launch {
            // The change with every line of the file around it (view.diff), without the hunk's header.
            val got = fetchWhole(path)?.filter { it.kind != "hunk" }
            if (got.isNullOrEmpty()) {
                wholeOn = wholeOn - path
            } else {
                wholeFiles = wholeFiles + (path to got)
            }
        }
    }

    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        // A page like the others: a round close button, the title, the files on the sheet.
        Column(Modifier.fillMaxSize().background(colors.canvas).systemBarsPadding().imePadding()) {
            PageHeader(
                start = { RoundButton(PhosphorIcons.Bold.X, "Close", onClose) },
                end = {
                    Text(
                        "${draft.viewed.size}/${diffs.size} viewed",
                        Modifier.clip(CircleShape).background(colors.surface).padding(horizontal = 14.dp, vertical = 8.dp),
                        style = NeoTypography.Caption.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.muted,
                    )
                },
            )
            Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 2.dp, bottom = 14.dp)) {
                Text("Review changes", style = SectionTitle)
                Text(
                    "${diffs.size} ${if (diffs.size == 1) "file" else "files"} · +${diffs.sumOf { it.added() }} −${diffs.sumOf { it.removed() }}",
                    style = NeoTypography.Caption,
                    color = colors.muted,
                )
            }
            Column(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(sheetColor())) {
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = androidx.compose.foundation.layout.PaddingValues(top = 8.dp)) {
                diffs.forEach { diff ->
                    val path = diff.path.orEmpty()
                    item(key = "h:$path") {
                        FileHeader(
                            diff = diff,
                            open = path !in collapsed,
                            viewed = path in draft.viewed,
                            reverting = path in draft.revert,
                            whole = if (fetchWhole == null) null else path in wholeOn,
                            onWhole = { toggleWhole(diff) },
                            onToggle = { collapsed = if (path in collapsed) collapsed - path else collapsed + path },
                            onViewed = {
                                // Viewing a file folds it away, like on GitHub; un-viewing opens it.
                                val viewing = path !in draft.viewed
                                update(draft.toggleViewed(path))
                                collapsed = if (viewing) collapsed + path else collapsed - path
                            },
                            onRevert = { update(draft.toggleRevert(path)) },
                        )
                    }
                    if (path !in collapsed) {
                        item(key = "d:$path") {
                            FileLines(
                                diff = if (path in wholeOn) wholeFiles[path]?.let { diff.copy(lines = it) } ?: diff else diff,
                                comments = draft.comments.filter { it.path == path },
                                target = target?.takeIf { it.path == path }?.index,
                                onTarget = { index -> target = Target(path, index) },
                                onCancel = { target = null },
                                onComment = { comment ->
                                    update(draft.comment(comment))
                                    target = null
                                },
                                onDelete = { update(draft.uncomment(it)) },
                            )
                        }
                    }
                }
            }
            if (finishing) {
                Finish(draft, { update(draft.copy(note = it)) }, onCancel = { finishing = false }) { option -> onSubmit(option, draft) }
            } else {
                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    val parts = listOfNotNull(
                        draft.comments.size.takeIf { it > 0 }?.let { "$it ${if (it == 1) "comment" else "comments"}" },
                        draft.revert.size.takeIf { it > 0 }?.let { "$it to revert" },
                    )
                    Text(
                        parts.joinToString(" · ").ifEmpty { "Tap a line to comment" },
                        Modifier.weight(1f).padding(start = 4.dp),
                        style = NeoTypography.Caption,
                        color = colors.muted,
                    )
                    Pill("Finish review", { finishing = true }, kind = PillKind.Primary)
                }
            }
            }
        }
    }
}

@Composable
private fun FileHeader(
    diff: DiffComponent,
    open: Boolean,
    viewed: Boolean,
    reverting: Boolean,
    /** Whether the whole file is shown; null when the screen can't fetch it (no button). */
    whole: Boolean?,
    onWhole: () -> Unit,
    onToggle: () -> Unit,
    onViewed: () -> Unit,
    onRevert: () -> Unit,
) {
    val colors = NeoTheme.colors
    val path = diff.path.orEmpty()
    // Each file starts on a card of its own, its lines on the sheet under it.
    Column(Modifier.fillMaxWidth().background(sheetColor()).padding(horizontal = 12.dp, vertical = 6.dp)) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(INNER_RADIUS)).background(cardColor())
                .clickable(onClick = onToggle).padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(if (open) PhosphorIcons.Regular.CaretDown else PhosphorIcons.Regular.CaretRight, null, size = 14.dp, tint = colors.faint)
            Column(Modifier.weight(1f)) {
                Text(
                    path.substringAfterLast('/'),
                    style = NeoTypography.BodySmall.copy(
                        fontFamily = NeoTheme.fontFamilies.mono,
                        fontWeight = FontWeight.Medium,
                        textDecoration = if (reverting) TextDecoration.LineThrough else null,
                    ),
                    color = if (reverting) colors.muted else colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("+${diff.added()}", style = NeoTypography.Caption, color = colors.success)
                    Text("−${diff.removed()}", style = NeoTypography.Caption, color = colors.danger)
                    Text(
                        if (reverting) "will be reverted" else shortPath(path.substringBeforeLast('/', "")),
                        style = NeoTypography.Caption,
                        color = if (reverting) colors.danger else colors.faint,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (whole != null) {
                IconButton(
                    PhosphorIcons.Regular.FileText,
                    if (whole) "Show only the changes" else "Show the whole file",
                    onWhole,
                    variant = if (whole) ButtonVariant.Surface else ButtonVariant.Ghost,
                    size = ButtonSize.Small,
                    iconSize = 15.dp,
                )
            }
            IconButton(
                PhosphorIcons.Regular.ArrowCounterClockwise,
                if (reverting) "Keep this file" else "Revert this file",
                onRevert,
                variant = if (reverting) ButtonVariant.Danger else ButtonVariant.Ghost,
                size = ButtonSize.Small,
                iconSize = 15.dp,
            )
            Row(
                Modifier
                    .clip(CircleShape)
                    .background(if (viewed) colors.successSoft else colors.surface)
                    .clickable(onClick = onViewed)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    if (viewed) PhosphorIcons.Fill.CheckCircle else PhosphorIcons.Regular.Circle,
                    null,
                    size = 13.dp,
                    tint = if (viewed) colors.success else colors.muted,
                )
                Text("Viewed", style = NeoTypography.Caption, color = if (viewed) colors.success else colors.muted)
            }
        }
    }
}

/** A file's lines; a tap on one opens a comment on it, its comments show under it. */
@Composable
private fun FileLines(
    diff: DiffComponent,
    comments: List<ReviewComment>,
    target: Int?,
    onTarget: (Int) -> Unit,
    onCancel: () -> Unit,
    onComment: (ReviewComment) -> Unit,
    onDelete: (ReviewComment) -> Unit,
) {
    val path = diff.path.orEmpty()
    val shown = rememberShown(path, diff.lines)
    val digits = digitsOf(diff.lines)
    Column(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
        shown.forEachIndexed { index, line ->
            Line(line, digits, enabled = line.line.kind != "hunk") { onTarget(index) }
            comments.filter { it.anchors(line) }.forEach { CommentBubble(it) { onDelete(it) } }
            if (target == index) {
                CommentField(onCancel) { body ->
                    val l = line.line
                    onComment(ReviewComment(path, if (l.kind == "remove") null else l.new, if (l.kind == "remove") l.text else null, body))
                }
            }
        }
    }
}

/** Whether the comment is on this line: by its number now, or a removed line by its text. */
private fun ReviewComment.anchors(shown: Shown): Boolean {
    val l = shown.line
    return if (line != null) l.kind != "remove" && l.kind != "hunk" && l.new == line else l.kind == "remove" && l.text == quote
}

@Composable
private fun Line(line: Shown, digits: Int, enabled: Boolean, onClick: () -> Unit) {
    DiffRow(line, digits, wrap = true, modifier = if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
}

@Composable
private fun CommentBubble(comment: ReviewComment, onDelete: () -> Unit) {
    val colors = NeoTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(INNER_RADIUS))
            .background(colors.infoSoft)
            .padding(start = 14.dp, top = 4.dp, bottom = 4.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(PhosphorIcons.Regular.ChatCircle, null, size = 14.dp, tint = colors.info)
        Text(comment.body, Modifier.weight(1f), style = NeoTypography.BodySmall)
        IconButton(PhosphorIcons.Regular.Trash, "Delete comment", onDelete, size = ButtonSize.Small, iconSize = 14.dp)
    }
}

@Composable
private fun CommentField(onCancel: () -> Unit, onAdd: (String) -> Unit) {
    val colors = NeoTheme.colors
    var text by remember { mutableStateOf("") }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(CARD_RADIUS))
            .background(cardColor())
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OnCard { Field(text, { text = it }, "Comment on this line", minHeight = 56) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            Pill("Cancel", onCancel, kind = PillKind.Ghost, small = true)
            Pill("Comment", { onAdd(text.trim()) }, kind = PillKind.Primary, enabled = text.isNotBlank(), small = true)
        }
    }
}

/** Finishing: a summary for the agent, then Approve or Request changes. */
@Composable
private fun Finish(draft: ReviewDraft, onNote: (String) -> Unit, onCancel: () -> Unit, onSubmit: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Finish your review", Modifier.weight(1f), style = NeoTypography.Body.copy(fontWeight = FontWeight.Bold))
            RoundButton(PhosphorIcons.Bold.X, "Back to the review", onCancel, size = 40.dp)
        }
        Field(draft.note, onNote, "Summary for the agent (optional)", minHeight = 64)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("Request changes", { onSubmit(REVIEW_CHANGES) }, Modifier.weight(1f))
            Pill("Approve", { onSubmit(REVIEW_APPROVE) }, Modifier.weight(1f), kind = PillKind.Primary)
        }
    }
}

@Composable
private fun Field(value: String, onChange: (String) -> Unit, placeholder: String, minHeight: Int) {
    SoftField(
        value,
        onChange,
        Modifier.fillMaxWidth().heightIn(min = minHeight.dp),
        placeholder = placeholder,
        singleLine = false,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
    )
}
