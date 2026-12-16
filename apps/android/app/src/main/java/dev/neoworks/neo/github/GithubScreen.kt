// A repository's GitHub page: its issues and pull requests, open ones or all, searched. A row
// opens the item's page. The repository is the one of the chat it was opened from.
package dev.neoworks.neo.github

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import com.adamglin.phosphoricons.regular.PaperPlaneRight
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.regular.ArrowClockwise
import com.adamglin.phosphoricons.regular.ChatCircle
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import com.adamglin.phosphoricons.regular.MagnifyingGlass
import dev.neoworks.neo.sessions.ago
import dev.neoworks.ui.Button
import dev.neoworks.ui.ButtonSize
import dev.neoworks.ui.ButtonVariant
import dev.neoworks.ui.Icon
import dev.neoworks.ui.IconButton
import dev.neoworks.ui.LoadingSpinner
import dev.neoworks.ui.NeoTheme
import dev.neoworks.ui.Text
import dev.neoworks.ui.tokens.NeoTypography
import dev.neoworks.neo.ui.bottomSpace
import dev.neoworks.neo.ui.PageHeader
import dev.neoworks.neo.ui.PageSheet
import dev.neoworks.neo.ui.PageTitle
import dev.neoworks.neo.ui.RoundButton
import androidx.compose.foundation.layout.statusBarsPadding
import com.adamglin.phosphoricons.regular.ArrowLeft

/**
 * [onSend]: the picked items, as the lines a chat's input starts with (see chatRefs). A long press
 * picks a row; while any is picked, a tap picks or drops one and the bar sends them.
 */
@Composable
fun GithubScreen(
    viewModel: GithubListViewModel,
    onBack: () -> Unit,
    onOpen: (Kind, Long) -> Unit,
    onSend: (String) -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val colors = NeoTheme.colors
    val now = remember(state.items) { System.currentTimeMillis() }
    var picked by remember(state.kind) { mutableStateOf(listOf<Long>()) }
    fun toggle(number: Long) {
        picked = if (number in picked) picked - number else picked + number
    }
    BackHandler(enabled = picked.isNotEmpty()) { picked = emptyList() }

    Column(Modifier.fillMaxSize().background(colors.canvas)) {
        if (picked.isEmpty()) {
            Box(Modifier.statusBarsPadding()) {
                PageHeader(
                    start = {
                        RoundButton(PhosphorIcons.Regular.ArrowLeft, "Back", onBack)
                        Text("GitHub", Modifier.padding(start = 4.dp), style = PageTitle)
                    },
                    end = { RoundButton(PhosphorIcons.Regular.ArrowClockwise, "Refresh", { viewModel.load() }) },
                )
            }
        } else {
            GhTopBar("${picked.size} selected", "Send to the chat", { picked = emptyList() }) {
                IconButton(PhosphorIcons.Regular.PaperPlaneRight, "Send to chat", {
                    val titles = state.items.orEmpty().associate { it.number to it.title }
                    onSend(chatRefs(state.repo, state.kind, picked.map { it to titles[it].orEmpty() }))
                    picked = emptyList()
                })
            }
        }
        PageSheet { Column(Modifier.fillMaxSize()) {
        state.repo?.let {
            Text(it, Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 4.dp), style = NeoTypography.Caption, color = colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Tabs(state.kind, viewModel::setKind)
        Box(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp)) {
            val people = remember(state.people) { state.people.map { it.login } }
            GhSuggestField(
                state.query,
                viewModel::setQuery,
                "Search ${if (state.kind == Kind.Issue) "issues" else "pull requests"}",
                SuggestMode.Search,
                state.labels,
                people,
                singleLine = true,
                keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.None, imeAction = ImeAction.Search),
            )
        }
        // GitHub's own filters, as its app has them: each chip is a qualifier in the search, on or off.
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(if (state.all) "Open and closed" else "Open", state.all) { viewModel.setAll(!state.all) }
            filtersFor(state.kind).forEach { (label, qualifier) ->
                FilterChip(label, hasQualifier(state.query, qualifier)) { viewModel.setQuery(toggleQualifier(state.query, qualifier)) }
            }
        }
        Box(Modifier.fillMaxWidth().heightIn(min = 1.dp, max = 1.dp).background(colors.line))
        val items = state.items
        when {
            state.error != null && items.isNullOrEmpty() -> GhFailure(state.error!!, { viewModel.load() })
            items == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LoadingSpinner(color = colors.muted) }
            items.isEmpty() -> Box(Modifier.fillMaxSize().padding(bottom = 80.dp), contentAlignment = Alignment.Center) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (state.loading) {
                        LoadingSpinner(size = 18.dp, color = colors.muted)
                    } else {
                        Icon(PhosphorIcons.Regular.MagnifyingGlass, null, size = 18.dp, tint = colors.faint)
                        Text(
                            if (state.query.isBlank()) "Nothing ${if (state.all) "here" else "open"}." else "Nothing found.",
                            style = NeoTypography.BodySmall,
                            color = colors.muted,
                        )
                    }
                }
            }
            else -> Box(Modifier.fillMaxSize()) {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottomSpace() + 24.dp)) {
                    items(items, key = { it.number }) { item ->
                        ItemRow(
                            state,
                            item,
                            now,
                            picked = item.number in picked,
                            onLongClick = { toggle(item.number) },
                        ) { if (picked.isEmpty()) onOpen(state.kind, item.number) else toggle(item.number) }
                        Box(Modifier.padding(start = 52.dp).fillMaxWidth().heightIn(min = 1.dp, max = 1.dp).background(colors.line))
                    }
                }
                // What is shown stays; the refresh is a thin line over its top, not a spinner pushing it down.
                if (state.loading) {
                    LinearProgressIndicator(
                        Modifier.fillMaxWidth().height(2.dp).align(Alignment.TopCenter),
                        color = colors.accent,
                        trackColor = colors.canvas,
                    )
                }
            }
        }
        } }
    }
}

/** The filter chips over a list: what each says and the qualifier it puts in the search. */
fun filtersFor(kind: Kind): List<Pair<String, String>> = buildList {
    add("Created by me" to "author:@me")
    add("Assigned to me" to "assignee:@me")
    add("Mentioning me" to "mentions:@me")
    if (kind == Kind.Pr) add("Review requested" to "review-requested:@me")
}

/** Whether [query] has [qualifier] as one of its words. */
fun hasQualifier(query: String, qualifier: String): Boolean = query.split(' ').any { it == qualifier }

/** [query] with [qualifier] added at its end, or taken out when it is there. */
fun toggleQualifier(query: String, qualifier: String): String {
    val words = query.split(' ').filter { it.isNotEmpty() }
    val next = if (qualifier in words) words - qualifier else words + qualifier
    return next.joinToString(" ")
}

/** A chip of the filter row: filled when on. */
@Composable
private fun FilterChip(label: String, on: Boolean, onClick: () -> Unit) {
    val colors = NeoTheme.colors
    Box(
        Modifier
            .heightIn(min = 36.dp)
            .clip(CircleShape)
            .background(if (on) colors.accent.copy(alpha = 0.16f) else colors.surface)
            .border(1.dp, if (on) colors.accent else colors.line, CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = NeoTypography.Caption.copy(fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium),
            color = if (on) colors.accent else colors.text,
            maxLines = 1,
        )
    }
}

@Composable
private fun Tabs(kind: Kind, onPick: (Kind) -> Unit) {
    Row(Modifier.fillMaxWidth()) {
        Tab("Issues", kind == Kind.Issue, Modifier.weight(1f)) { onPick(Kind.Issue) }
        Tab("Pull requests", kind == Kind.Pr, Modifier.weight(1f)) { onPick(Kind.Pr) }
    }
}

/** A tab: a 48dp-high word, the picked one underlined. */
@Composable
fun Tab(text: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val colors = NeoTheme.colors
    // A fixed height: with only a minimum, the weighted word inside stretched each tab to fill the
    // screen, and the list under them went out of sight.
    Column(modifier.height(48.dp).clickable(onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.weight(1f).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
            Text(
                text,
                style = NeoTypography.BodySmall.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal),
                color = if (selected) colors.text else colors.muted,
                maxLines = 1,
            )
        }
        Box(Modifier.fillMaxWidth().heightIn(min = 2.dp, max = 2.dp).background(if (selected) colors.accent else colors.canvas))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ItemRow(
    state: ListState,
    item: Summary,
    now: Long,
    picked: Boolean,
    onLongClick: () -> Unit,
    onClick: () -> Unit,
) {
    val colors = NeoTheme.colors
    val haptics = LocalHapticFeedback.current
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .background(if (picked) colors.accent.copy(alpha = 0.12f) else colors.canvas)
            .combinedClickable(
                onLongClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onLongClick()
                },
                onClick = onClick,
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.padding(top = 1.dp)) { StateMark(item.state, state.kind == Kind.Pr) }
        // As GitHub's app has it: who and which over the title, when at the end; the labels under it.
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    listOfNotNull("#${item.number}", item.author.takeIf { it.isNotEmpty() }).joinToString(" · "),
                    Modifier.weight(1f),
                    style = NeoTypography.Caption,
                    color = colors.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.comments > 0) {
                    Icon(PhosphorIcons.Regular.ChatCircle, "Comments", size = 13.dp, tint = colors.faint)
                    Text("${item.comments}", style = NeoTypography.Caption, color = colors.faint)
                }
                Text(ago(item.updatedMs, now), style = NeoTypography.Caption, color = colors.faint)
            }
            Text(
                item.title,
                style = NeoTypography.BodySmall.copy(fontWeight = FontWeight.SemiBold),
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            LabelRow(item.labels, state.labelColors)
        }
    }
}
