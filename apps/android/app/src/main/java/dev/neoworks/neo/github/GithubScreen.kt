// A repository's GitHub page: its issues and pull requests, open ones or all, searched. A row
// opens the item's page. The repository is the one of the chat it was opened from.
package dev.neoworks.neo.github

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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

@Composable
fun GithubScreen(viewModel: GithubListViewModel, onBack: () -> Unit, onOpen: (Kind, Long) -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val colors = NeoTheme.colors
    val now = remember(state.items) { System.currentTimeMillis() }

    Column(Modifier.fillMaxSize().background(colors.canvas)) {
        GhTopBar("GitHub", state.repo, onBack) {
            IconButton(PhosphorIcons.Regular.ArrowClockwise, "Refresh", { viewModel.load() })
        }
        Tabs(state.kind, viewModel::setKind)
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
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
            Button(
                onClick = { viewModel.setAll(!state.all) },
                variant = if (state.all) ButtonVariant.Primary else ButtonVariant.Surface,
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text(if (state.all) "All" else "Open") }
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
            else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                if (state.loading) {
                    item(key = "loading") {
                        Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) {
                            LoadingSpinner(size = 16.dp, color = colors.muted)
                        }
                    }
                }
                items(items, key = { it.number }) { item ->
                    ItemRow(state, item, now) { onOpen(state.kind, item.number) }
                    Box(Modifier.padding(start = 52.dp).fillMaxWidth().heightIn(min = 1.dp, max = 1.dp).background(colors.line))
                }
            }
        }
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

@Composable
private fun ItemRow(state: ListState, item: Summary, now: Long, onClick: () -> Unit) {
    val colors = NeoTheme.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.padding(top = 1.dp)) { StateMark(item.state, state.kind == Kind.Pr) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                item.title,
                style = NeoTypography.BodySmall.copy(fontWeight = FontWeight.Medium),
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            LabelRow(item.labels, state.labelColors)
            Text(
                listOfNotNull(
                    "#${item.number}",
                    item.author.takeIf { it.isNotEmpty() },
                    item.comments.takeIf { it > 0 }?.let { if (it == 1) "1 comment" else "$it comments" },
                    ago(item.updatedMs, now),
                ).joinToString(" · "),
                style = NeoTypography.Caption,
                color = colors.faint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
