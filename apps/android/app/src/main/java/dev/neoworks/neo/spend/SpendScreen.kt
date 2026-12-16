// The Spend page: what the agents cost over the last weeks, from the sidebar. A bar per day, then
// the projects and the harnesses that spent it, the biggest first. The daemon does the summing.
package dev.neoworks.neo.spend

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.regular.ArrowsClockwise
import com.adamglin.phosphoricons.regular.ArrowLeft
import com.adamglin.phosphoricons.regular.List
import dev.neoworks.neo.NeoApp
import dev.neoworks.neo.home.LocalSidebarDocked
import dev.neoworks.neo.protocol.Incoming
import dev.neoworks.neo.protocol.Outgoing
import dev.neoworks.neo.protocol.Spend
import dev.neoworks.neo.sessions.projectLabel
import dev.neoworks.neo.ui.HarnessIcon
import dev.neoworks.neo.ui.hasHarnessIcon
import dev.neoworks.neo.ui.render.BarChartView
import dev.neoworks.ui.Button
import dev.neoworks.ui.ButtonSize
import dev.neoworks.ui.ButtonVariant
import dev.neoworks.ui.IconButton
import dev.neoworks.ui.LoadingSpinner
import dev.neoworks.ui.NeoTheme
import dev.neoworks.ui.Text
import dev.neoworks.ui.tokens.NeoTypography
import dev.neoworks.neo.ui.CARD_RADIUS
import dev.neoworks.neo.ui.PageTitle
import dev.neoworks.neo.ui.PageHeader
import dev.neoworks.neo.ui.PageSheet
import dev.neoworks.neo.ui.RoundButton
import dev.neoworks.neo.ui.cardColor
import dev.neoworks.neo.ui.SectionTitle
import dev.neoworks.neo.ui.bottomSpace
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** What the page shows: [spend] once the daemon answered, [error] when it couldn't. */
data class SpendState(val spend: Spend? = null, val loading: Boolean = true, val error: String? = null)

class SpendViewModel(app: Application) : AndroidViewModel(app) {
    private val machines = (app as NeoApp).machines
    private val _state = MutableStateFlow(SpendState())
    val state: StateFlow<SpendState> = _state.asStateFlow()

    init {
        load()
    }

    /**
     * Asks every computer again and adds up what they spent; one that doesn't answer is left out.
     * What was shown stays until the answers come.
     */
    fun load() {
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            val replies = coroutineScope {
                machines.list.value.map { machine ->
                    async { runCatching { machine.bus.request { Outgoing.spendGet(it, SPEND_DAYS, utcOffsetMinutes()) } } }
                }.awaitAll()
            }
            val answers = replies.mapNotNull { (it.getOrNull() as? Incoming.SpendResult)?.spend }
            _state.update {
                if (answers.isNotEmpty()) {
                    SpendState(mergeSpend(answers), loading = false)
                } else {
                    val why = replies.firstNotNullOfOrNull { r -> r.exceptionOrNull()?.message }
                    it.copy(loading = false, error = why ?: "no computer answered")
                }
            }
        }
    }
}

@Composable
fun SpendScreen(viewModel: SpendViewModel, onBack: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val colors = NeoTheme.colors
    Column(Modifier.fillMaxSize().background(colors.canvas).statusBarsPadding()) {
        PageHeader(
            start = {
                RoundButton(PhosphorIcons.Regular.ArrowLeft, "Back", onBack)
                Text("Spend", Modifier.padding(start = 4.dp), style = PageTitle)
            },
            end = {
                if (state.loading && state.spend != null) {
                    LoadingSpinner(Modifier.padding(end = 12.dp), size = 18.dp, color = colors.muted)
                } else {
                    RoundButton(PhosphorIcons.Regular.ArrowsClockwise, "Refresh", viewModel::load)
                }
            },
        )
        PageSheet { Column(Modifier.fillMaxSize().padding(top = 16.dp)) {
        val spend = state.spend
        when {
            spend != null -> SpendBody(spend)
            state.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                LoadingSpinner(size = 24.dp, color = colors.muted)
            }
            else -> Column(
                Modifier.fillMaxSize().padding(horizontal = 32.dp).padding(bottom = 80.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
            ) {
                Text("The spend couldn't be had: ${state.error}", style = NeoTypography.BodySmall, color = colors.muted)
                Button(onClick = viewModel::load, size = ButtonSize.Small, variant = ButtonVariant.Surface) { Text("Try again") }
            }
        }
        } }
    }
}

@Composable
private fun SpendBody(spend: Spend) {
    val colors = NeoTheme.colors
    val numbers = remember(spend) { overview(spend) }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = bottomSpace() + 32.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Column(Modifier.padding(start = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(money(numbers.total), style = NeoTypography.Statement.copy(fontWeight = FontWeight.Bold))
            Text("in the last ${spend.days.size} days", style = NeoTypography.Caption, color = colors.muted)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Figure("Today", money(numbers.today), Modifier.weight(1f))
            Figure("Last 7 days", money(numbers.week), Modifier.weight(1f))
            Figure("Per day", money(numbers.perDay), Modifier.weight(1f))
        }
        if (spend.total <= 0.0) {
            Text("Nothing was spent in these days.", style = NeoTypography.BodySmall, color = colors.muted)
            return@Column
        }
        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(CARD_RADIUS)).background(cardColor()).padding(16.dp)) {
            val chart = remember(spend.days) { chartNode(spend.days) }
            BarChartView(chart, Modifier)
        }
        Ranking("Projects", spend.projects.map { Entry(projectLabel(it.cwd) ?: "No project", chats(it.sessions), it.cost, harness = null) })
        Ranking("Harnesses", spend.harnesses.map { Entry(it.harness, null, it.cost, harness = it.harness) })
    }
}

private fun chats(count: Int): String? = when {
    count <= 0 -> null
    count == 1 -> "1 chat"
    else -> "$count chats"
}

@Composable
private fun Figure(label: String, value: String, modifier: Modifier) {
    val colors = NeoTheme.colors
    Column(
        modifier.clip(RoundedCornerShape(CARD_RADIUS)).background(cardColor()).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(label, style = NeoTypography.Caption, color = colors.muted, maxLines = 1)
        Text(value, style = NeoTypography.Body.copy(fontWeight = FontWeight.Bold), maxLines = 1)
    }
}

/** A row of a list: [harness] draws its mark when it has one. */
private class Entry(val name: String, val detail: String?, val cost: Double, val harness: String?)

/** A titled list, the biggest first, each row with a bar for its share of the biggest. */
@Composable
private fun Ranking(title: String, entries: List<Entry>) {
    if (entries.isEmpty()) return
    val colors = NeoTheme.colors
    val biggest = entries.maxOf { it.cost }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, Modifier.padding(start = 4.dp, top = 8.dp, bottom = 6.dp), style = SectionTitle)
        entries.forEach { entry ->
            Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (hasHarnessIcon(entry.harness)) HarnessIcon(entry.harness, size = 14.dp)
                    Text(
                        entry.name,
                        Modifier.weight(1f, fill = false),
                        style = NeoTypography.BodySmall.copy(fontWeight = FontWeight.Medium),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(entry.detail.orEmpty(), Modifier.weight(1f), style = NeoTypography.Caption, color = colors.faint, maxLines = 1)
                    Text(money(entry.cost), style = NeoTypography.BodySmall, color = colors.muted)
                }
                Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(colors.sunken)) {
                    Box(
                        Modifier
                            .fillMaxWidth(share(entry.cost, biggest))
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(2.dp))
                            .background(colors.accent),
                    )
                }
            }
        }
    }
}
