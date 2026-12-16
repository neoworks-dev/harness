// One issue or pull request. The conversation: title, state, what is set on it, a pull request's
// checks and reviews, the description and the comments, with a box to comment under it and close
// or reopen. A pull request has a second tab, Files, to review the diff (ReviewScreen.kt). The
// sliders button opens the settings sheet (SettingsSheet.kt).
package dev.neoworks.neo.github

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.sp
import com.adamglin.phosphoricons.regular.ArrowLeft
import dev.neoworks.neo.ui.LocalTabBarSpace
import dev.neoworks.neo.ui.PageHeader
import dev.neoworks.neo.ui.PageSheet
import dev.neoworks.neo.ui.PageTitle
import dev.neoworks.neo.ui.RoundButton
import dev.neoworks.neo.ui.pressable
import dev.neoworks.neo.ui.sheetColor
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Fill
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.fill.CheckCircle
import com.adamglin.phosphoricons.fill.XCircle
import com.adamglin.phosphoricons.regular.ArrowRight
import com.adamglin.phosphoricons.regular.PaperPlaneRight
import com.adamglin.phosphoricons.regular.PencilSimple
import com.adamglin.phosphoricons.regular.Circle
import com.adamglin.phosphoricons.regular.CircleNotch
import com.adamglin.phosphoricons.regular.MinusCircle
import com.adamglin.phosphoricons.regular.PaperPlaneRight
import com.adamglin.phosphoricons.regular.SlidersHorizontal
import com.adamglin.phosphoricons.regular.DotsThreeVertical
import dev.neoworks.ui.Button
import dev.neoworks.ui.ButtonSize
import dev.neoworks.ui.ButtonVariant
import dev.neoworks.ui.Icon
import dev.neoworks.ui.IconButton
import dev.neoworks.ui.LoadingSpinner
import dev.neoworks.ui.NeoTheme
import dev.neoworks.ui.Text
import dev.neoworks.ui.tokens.NeoTypography

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GithubItemScreen(
    viewModel: GithubItemViewModel,
    onBack: () -> Unit,
    /** The item as the lines a chat's input starts with (see chatRef). */
    onSend: (String) -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val colors = NeoTheme.colors
    val snackbar = remember { SnackbarHostState() }
    var tab by rememberSaveable { mutableStateOf(0) }
    var settings by rememberSaveable { mutableStateOf(false) }
    var closing by rememberSaveable { mutableStateOf(false) }
    // The text being rewritten: the description, or a comment.
    var editing by remember { mutableStateOf<Editing?>(null) }
    val detail = state.detail
    val people = remember(detail, state.people) { peopleOf(detail, state.people) }
    val pr = viewModel.kind == Kind.Pr

    LaunchedEffect(state.notice) {
        state.notice?.let {
            snackbar.showSnackbar(it)
            viewModel.noticeShown()
        }
    }
    LaunchedEffect(tab) { if (tab == 1) viewModel.loadFiles() }

    // This page opens over the tabs, which hide: its sheet runs to the bottom, no room kept for them.
    CompositionLocalProvider(LocalTabBarSpace provides 0.dp) {
    Box(Modifier.fillMaxSize().background(colors.canvas)) {
        Column(Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
            PageHeader(
                start = { RoundButton(PhosphorIcons.Regular.ArrowLeft, "Back", onBack) },
                end = {
                    if (state.busy || (state.refreshing && detail != null)) {
                        LoadingSpinner(Modifier.padding(end = 4.dp), size = 18.dp, color = colors.muted)
                    }
                    RoundButton(PhosphorIcons.Regular.PaperPlaneRight, "Send to chat", {
                        if (detail != null) onSend(chatRef(repoOfUrl(detail.url), viewModel.kind, viewModel.number, detail.title))
                    }, enabled = detail != null)
                    RoundButton(PhosphorIcons.Regular.SlidersHorizontal, "Settings", { settings = true }, enabled = detail != null)
                    RoundButton(PhosphorIcons.Regular.DotsThreeVertical, "More", { closing = true }, enabled = detail != null && !state.busy)
                },
            )
            PageSheet(Modifier.weight(1f)) { Column(Modifier.fillMaxSize()) {
                if (pr) {
                    Segments(
                        listOf("Conversation", detail?.files?.size?.let { "Files · $it" } ?: "Files"),
                        tab,
                        { tab = it },
                        Modifier.padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 4.dp),
                    )
                }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when {
                        detail != null && tab == 1 -> ReviewFiles(viewModel, state, detail)
                        detail != null -> Conversation(
                            viewModel,
                            state,
                            detail,
                            label = "${if (pr) "Pull request" else "Issue"} #${viewModel.number}",
                            onEdit = { editing = it },
                        )
                        state.error != null -> GhFailure(state.error!!, { viewModel.refresh() })
                        else -> LoadingSpinner(Modifier.align(Alignment.Center), color = colors.muted)
                    }
                }
                if (detail != null && tab == 0) Composer(state.busy, people) { body, done -> viewModel.comment(body, done) }
            } }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 96.dp))
    }
    }

    if (settings && detail != null) {
        ModalBottomSheet(onDismissRequest = { settings = false }, containerColor = sheetColor()) {
            SettingsSheet(viewModel, state, detail) { settings = false }
        }
    }
    editing?.let { edit ->
        ModalBottomSheet(onDismissRequest = { editing = null }, containerColor = sheetColor()) {
            EditSheet(edit, state.busy, people, onCancel = { editing = null }) { text ->
                val done: (Boolean) -> Unit = { ok -> if (ok) editing = null }
                val comment = edit.comment
                if (comment == null) viewModel.editBody(text, done) else viewModel.editComment(comment, text, done)
            }
        }
    }
    if (closing && detail != null) {
        ModalBottomSheet(onDismissRequest = { closing = false }, containerColor = sheetColor()) {
            val open = dev.neoworks.neo.ui.render.rememberUrlOpener()
            val copy = dev.neoworks.neo.ui.render.rememberCopier()
            MoreSheet(
                pr = pr,
                open = detail.open,
                onEdit = {
                    closing = false
                    editing = Editing(null, detail.body)
                },
                onBrowser = detail.url.takeIf { it.isNotEmpty() }?.let { url -> { closing = false; open(url) } },
                onCopy = detail.url.takeIf { it.isNotEmpty() }?.let { url -> { closing = false; copy(url) } },
                onPick = { reason ->
                    closing = false
                    if (detail.open) viewModel.close(reason) else viewModel.reopen()
                },
            )
        }
    }
}

@Composable
private fun Conversation(
    viewModel: GithubItemViewModel,
    state: ItemState,
    detail: Detail,
    /** What it is, over its title: "Issue #12". */
    label: String,
    onEdit: (Editing) -> Unit,
) {
    val colors = NeoTheme.colors
    val now = remember(detail) { System.currentTimeMillis() }
    // The comment box under the list is what keeps it off the system bar.
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = if (detail.isPr) 8.dp else 20.dp, bottom = 16.dp)) {
        item(key = "head") { Head(detail, label, state.labelColors, now) }
        if (detail.isPr) {
            if (detail.checks.isNotEmpty()) {
                item(key = "checks-h") { GhSection("Checks") }
                items(detail.checks, key = { "check:${it.name}:${it.job}" }) { CheckRow(it) }
            }
            if (detail.reviews.isNotEmpty()) {
                item(key = "reviews-h") { GhSection("Reviews") }
                items(detail.reviews.size, key = { "review:$it" }) { i -> ReviewRow(detail.reviews[i], now) }
            }
        }
        item(key = "body-h") {
            Row(Modifier.fillMaxWidth().padding(end = 12.dp), verticalAlignment = Alignment.Bottom) {
                GhSection("Description", Modifier.weight(1f))
                IconButton(PhosphorIcons.Regular.PencilSimple, "Edit the description", { onEdit(Editing(null, detail.body)) }, enabled = !state.busy)
            }
        }
        item(key = "body") {
            Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
                if (detail.body.isBlank()) {
                    Text("No description.", style = NeoTypography.BodySmall, color = colors.faint)
                } else {
                    Markdown(detail.body)
                }
            }
        }
        item(key = "comments-h") { GhSection(if (detail.comments.isEmpty()) "Comments" else "Comments · ${detail.comments.size}") }
        if (detail.comments.isEmpty()) {
            item(key = "none") { Text("No comments yet.", Modifier.padding(horizontal = 20.dp), style = NeoTypography.BodySmall, color = colors.faint) }
        }
        items(detail.comments.size, key = { "c:${detail.comments[it].id}:$it" }) { i ->
            val c = detail.comments[i]
            // A comment without an id (none in its link) can't be named to edit.
            val edit = if (c.id > 0 && !state.busy) ({ onEdit(Editing(c.id, c.body)) }) else null
            CommentCard(c.author, c.atMs, now, c.body, c.reactions, onEdit = edit)
        }
    }
}

/** Title, state, who and when, and what is set on it. */
@Composable
private fun Head(detail: Detail, label: String, labelColors: Map<String, Long>, now: Long) {
    val colors = NeoTheme.colors
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(label, style = NeoTypography.Caption, color = colors.muted)
        // The page title, a size down so a long one doesn't fill the page.
        Text(detail.title, style = PageTitle.copy(fontSize = 26.sp, lineHeight = 32.sp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatePill(detail.state, detail.isPr)
            if (detail.author.isNotEmpty()) Avatar(detail.author, 20)
            Text(
                listOfNotNull(
                    detail.author.takeIf { it.isNotEmpty() },
                    "opened ${since(detail.createdMs, now)}",
                    detail.stateReason.takeIf { it.isNotEmpty() && !detail.open },
                ).joinToString(" · "),
                Modifier.weight(1f),
                style = NeoTypography.Caption,
                color = colors.muted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (detail.isPr) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(detail.head, Modifier.weight(1f, fill = false), style = branch(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Icon(PhosphorIcons.Regular.ArrowRight, null, size = 12.dp, tint = colors.faint)
                Text(detail.base, Modifier.weight(1f, fill = false), style = branch(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("+${detail.additions}", style = NeoTypography.Caption, color = colors.success)
                Text("−${detail.deletions}", style = NeoTypography.Caption, color = colors.danger)
            }
        }
        LabelRow(detail.labels, labelColors)
    }
        Properties(detail)
    }
}

@Composable
private fun branch() = NeoTypography.Caption.copy(fontFamily = NeoTheme.fontFamilies.mono, color = NeoTheme.colors.muted)

/** What is set on it besides labels: one line each, the ones that are. */
@Composable
private fun Properties(detail: Detail) {
    val colors = NeoTheme.colors
    val lines = listOfNotNull(
        "Assignees" to detail.assignees.joinToString(", ").takeIf { it.isNotEmpty() },
        "Reviewers" to detail.reviewers.joinToString(", ").takeIf { it.isNotEmpty() },
        "Type" to detail.issueType.takeIf { it.isNotEmpty() },
        "Milestone" to detail.milestone.takeIf { it.isNotEmpty() },
        "Projects" to detail.projects.joinToString(", ").takeIf { it.isNotEmpty() },
        "Parent" to detail.parent.takeIf { it > 0 }?.let { "#$it" },
        "Blocked by" to detail.blockedBy.joinToString(", ") { "#$it" }.takeIf { it.isNotEmpty() },
        "Blocking" to detail.blocking.joinToString(", ") { "#$it" }.takeIf { it.isNotEmpty() },
    ).mapNotNull { (key, value) -> value?.let { key to it } }
    if (lines.isEmpty()) return
    GhCard {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            lines.forEach { (key, value) ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(key, Modifier.width(84.dp), style = NeoTypography.Caption, color = colors.muted)
                    Text(value, Modifier.weight(1f), style = NeoTypography.Caption, color = colors.text)
                }
            }
        }
    }
}

@Composable
private fun CheckRow(check: Check) {
    val colors = NeoTheme.colors
    val (icon, tint) = checkLook(check.state)
    val open = dev.neoworks.neo.ui.render.rememberUrlOpener()
    GhCard(Modifier.padding(horizontal = 16.dp, vertical = 3.dp), onClick = check.url.takeIf { it.isNotEmpty() }?.let { url -> { open(url) } }) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(icon, check.state, size = 20.dp, tint = tint)
            Text(check.name, Modifier.weight(1f), style = NeoTypography.BodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                when (check.state) {
                    "pass" -> "Passed"
                    "fail" -> "Failed"
                    "skipped" -> "Skipped"
                    else -> "Running"
                },
                style = NeoTypography.Caption,
                color = colors.muted,
            )
        }
    }
}

@Composable
private fun checkLook(state: String): Pair<ImageVector, Color> {
    val colors = NeoTheme.colors
    return when (state) {
        "pass" -> PhosphorIcons.Fill.CheckCircle to colors.success
        "fail" -> PhosphorIcons.Fill.XCircle to colors.danger
        "skipped" -> PhosphorIcons.Regular.MinusCircle to colors.faint
        else -> PhosphorIcons.Regular.CircleNotch to colors.warning
    }
}

@Composable
private fun ReviewRow(review: Review, now: Long) {
    val colors = NeoTheme.colors
    val (word, tint) = when (review.state) {
        "APPROVED" -> "approved" to colors.success
        "CHANGES_REQUESTED" -> "requested changes" to colors.danger
        "DISMISSED" -> "review dismissed" to colors.faint
        "PENDING" -> "pending review" to colors.faint
        else -> "reviewed" to colors.muted
    }
    GhCard(Modifier.padding(horizontal = 16.dp, vertical = 3.dp)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(review.author, style = NeoTypography.BodySmall.copy(fontWeight = FontWeight.SemiBold))
                Text(word, style = NeoTypography.BodySmall, color = tint)
                Text(since(review.atMs, now), style = NeoTypography.Caption, color = colors.faint)
            }
            if (review.body.isNotBlank()) Markdown(review.body)
        }
    }
}

/** A comment as a card: who and when over its text. */
@Composable
fun CommentCard(
    author: String,
    atMs: Long,
    now: Long,
    body: String,
    reactions: List<Reaction> = emptyList(),
    tag: String? = null,
    /** Shows a pencil that opens the comment to rewrite; null for none. */
    onEdit: (() -> Unit)? = null,
) {
    val colors = NeoTheme.colors
    GhCard(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Avatar(author, 24)
                Text(author, style = NeoTypography.BodySmall.copy(fontWeight = FontWeight.SemiBold))
                Text(since(atMs, now), style = NeoTypography.Caption, color = colors.faint)
                if (tag != null) Text(tag, style = NeoTypography.Caption, color = colors.warning)
                if (onEdit != null) {
                    Spacer(Modifier.weight(1f))
                    IconButton(PhosphorIcons.Regular.PencilSimple, "Edit the comment", onEdit, size = ButtonSize.Small, iconSize = 16.dp)
                }
            }
            Markdown(body)
            if (reactions.isNotEmpty()) {
                Text(
                    reactions.joinToString("   ") { "${emojiOf(it.content)} ${it.count}" },
                    style = NeoTypography.Caption,
                    color = colors.muted,
                )
            }
        }
    }
}

/** What is being rewritten: a comment by its [comment] id, or the description when that is null. */
data class Editing(val comment: Long?, val text: String)

/** The text to rewrite, in a field as tall as the sheet allows; Save sends it when it changed. */
@Composable
private fun EditSheet(edit: Editing, busy: Boolean, people: List<String>, onCancel: () -> Unit, onSave: (String) -> Unit) {
    var text by rememberSaveable(edit) { mutableStateOf(edit.text) }
    Column(
        Modifier.fillMaxWidth().imePadding().padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            if (edit.comment == null) "Edit the description" else "Edit the comment",
            style = NeoTypography.BodySmall.copy(fontWeight = FontWeight.SemiBold),
        )
        Box(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
            GhSuggestField(text, { text = it }, "Markdown", SuggestMode.Comment, emptyList(), people, minHeight = 160)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            Button(onClick = onCancel, variant = ButtonVariant.Ghost) { Text("Cancel") }
            Button(
                onClick = { onSave(text) },
                variant = ButtonVariant.Primary,
                enabled = !busy && text != edit.text,
            ) { Text("Save") }
        }
    }
}

/** GitHub's word for a reaction as its emoji. */
fun emojiOf(content: String): String = when (content) {
    "THUMBS_UP" -> "👍"
    "THUMBS_DOWN" -> "👎"
    "LAUGH" -> "😄"
    "HOORAY" -> "🎉"
    "CONFUSED" -> "😕"
    "HEART" -> "❤️"
    "ROCKET" -> "🚀"
    "EYES" -> "👀"
    else -> "•"
}

/** The comment box under the conversation; [onSend] gets the text and clears the box when it worked. */
@Composable
private fun Composer(busy: Boolean, people: List<String>, onSend: (String, (Boolean) -> Unit) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 12.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.weight(1f).heightIn(max = 210.dp)) {
                GhSuggestField(text, { text = it }, "Comment", SuggestMode.Comment, emptyList(), people, above = true)
            }
            IconButton(
                PhosphorIcons.Regular.PaperPlaneRight,
                "Send the comment",
                { onSend(text.trim()) { ok -> if (ok) text = "" } },
                variant = ButtonVariant.Primary,
                enabled = text.isNotBlank() && !busy,
            )
        }
    }
}

/**
 * The page's ⋯ menu, as GitHub's app has it: edit, open or copy the link, then close (as done or
 * as not planned, for an issue) or reopen.
 */
@Composable
private fun MoreSheet(
    pr: Boolean,
    open: Boolean,
    onEdit: () -> Unit,
    onBrowser: (() -> Unit)?,
    onCopy: (() -> Unit)?,
    onPick: (CloseReason?) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(bottom = 32.dp)) {
        SheetRow("Edit the description", onClick = onEdit)
        onBrowser?.let { SheetRow("Open on GitHub", onClick = it) }
        onCopy?.let { SheetRow("Copy link", onClick = it) }
        Box(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp).heightIn(min = 1.dp, max = 1.dp).background(NeoTheme.colors.line))
        when {
            !open -> SheetRow("Reopen") { onPick(null) }
            pr -> SheetRow("Close pull request") { onPick(null) }
            else -> {
                SheetRow("Close as completed") { onPick(CloseReason.Completed) }
                SheetRow("Close as not planned") { onPick(CloseReason.NotPlanned) }
            }
        }
    }
}

@Composable
internal fun SheetRow(text: String, selected: Boolean = false, onClick: () -> Unit) {
    val colors = NeoTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .heightIn(min = 56.dp)
            .pressable(onClick, shape = RoundedCornerShape(16.dp))
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text,
            Modifier.weight(1f),
            style = NeoTypography.Body.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal),
            color = if (selected) colors.accent else colors.text,
        )
    }
}
