// The agent sheet: which agent the chat runs on, and its model, effort and mode, as the desktop's
// pickers offer them (session.settings). Picking sends /harness, /model, /effort or /mode as input,
// which is how the daemon takes them. Models: the agent's own by default, any of them by search
// (ModelSearch.kt).
package dev.neoworks.neo.session

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Bold
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.bold.Check
import com.adamglin.phosphoricons.regular.MagnifyingGlass
import com.adamglin.phosphoricons.regular.X
import dev.neoworks.neo.NeoApp
import dev.neoworks.neo.protocol.ConfigOption
import dev.neoworks.neo.protocol.ConfigValue
import dev.neoworks.neo.protocol.HarnessSettings
import dev.neoworks.ui.Icon
import dev.neoworks.neo.ui.HarnessIcon
import dev.neoworks.ui.LoadingSpinner
import dev.neoworks.ui.NeoTheme
import dev.neoworks.ui.Text
import dev.neoworks.ui.tokens.NeoRadius
import dev.neoworks.ui.tokens.NeoTypography

/** What asks before the agents act, on every harness (/approvals). */
private val APPROVALS = listOf(
    ConfigValue("ask", "Ask", "Edits are previewed first; commands ask"),
    ConfigValue("review", "Review", "Each edit is written, then kept or reverted"),
    ConfigValue("edits", "Edits", "Edits go ahead, reviewed after the turn; commands ask"),
    ConfigValue("auto", "Auto", "Nothing asks"),
)

/** The agent and its settings; [onCommand] sends a /command as input. */
@Composable
fun SettingsSheet(viewModel: SessionViewModel, onCommand: (String) -> Unit) {
    val colors = NeoTheme.colors
    val places = (LocalContext.current.applicationContext as NeoApp).places
    val state by viewModel.state.collectAsStateWithLifecycle()
    var harnesses by remember { mutableStateOf<List<HarnessSettings>?>(null) }
    LaunchedEffect(Unit) { harnesses = viewModel.settings() }
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        Text("Agent", style = NeoTypography.Title.copy(fontWeight = FontWeight.Medium))
        val list = harnesses
        if (list == null) {
            LoadingSpinner(size = 20.dp, color = colors.muted)
            return@Column
        }
        if (list.isEmpty()) {
            Text("The desktop didn't say what can be set.", style = NeoTypography.BodySmall, color = colors.muted)
            return@Column
        }
        val current = list.firstOrNull { it.current } ?: list.first()
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            list.forEach { h -> AgentCard(h, Modifier.weight(1f)) { if (!h.current) onCommand("/harness ${h.name}") } }
        }
        current.error?.let { Text(it, style = NeoTypography.Caption, color = colors.danger) }
        current.options.firstOrNull { it.category == "model" && it.values.isNotEmpty() }?.let { option ->
            ModelPicker(option, places.recentModels(current.name)) { value ->
                places.rememberModel(current.name, value)
                onCommand("/model $value")
            }
        }
        current.options.firstOrNull { it.category == "thought_level" && it.values.isNotEmpty() }?.let { option ->
            Section("Effort") { Segments(option) { onCommand("/effort $it") } }
        }
        current.options.firstOrNull { it.category == "mode" && it.values.isNotEmpty() }?.let { option ->
            // What asks is Approvals' job; the mode left to pick is whether it plans first.
            val plan = option.values.firstOrNull { it.value == "plan" }
            val other = option.values.firstOrNull { it.value != "plan" }
            if (plan != null && other != null && option.values.size == 2) {
                PlanFirst(option.current == "plan") { on -> onCommand("/mode ${if (on) plan.value else other.value}") }
            } else {
                Section("Mode") { Options(option) { onCommand("/mode $it") } }
            }
        }
        val approvals = state.info?.approvals ?: "ask"
        Section("Approvals") { Options(ConfigOption("approvals", approvals, APPROVALS)) { onCommand("/approvals $it") } }
    }
}

/** Plan mode as one switch: on, the agent reads and proposes a plan, and changes nothing until it is approved. */
@Composable
private fun PlanFirst(on: Boolean, onChange: (Boolean) -> Unit) {
    val colors = NeoTheme.colors
    val shape = RoundedCornerShape(NeoRadius.Card)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surface)
            .border(1.dp, colors.line, shape)
            .clickable { onChange(!on) }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text("Plan first", style = NeoTypography.BodySmall.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium))
            Text(
                "Reads and proposes a plan; changes nothing until you approve it",
                style = NeoTypography.Caption.copy(fontSize = 12.sp),
                color = colors.muted,
            )
        }
        androidx.compose.material3.Switch(
            checked = on,
            onCheckedChange = onChange,
            colors = androidx.compose.material3.SwitchDefaults.colors(
                checkedTrackColor = colors.accent,
                uncheckedTrackColor = colors.sunken,
                uncheckedBorderColor = colors.lineStrong,
                uncheckedThumbColor = colors.muted,
            ),
        )
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title.uppercase(), style = NeoTypography.Label, color = NeoTheme.colors.muted)
        content()
    }
}

/** An agent with the model it runs now; the current one is set off. */
@Composable
private fun AgentCard(harness: HarnessSettings, modifier: Modifier, onClick: () -> Unit) {
    val colors = NeoTheme.colors
    val shape = RoundedCornerShape(NeoRadius.Card)
    val model = harness.options.firstOrNull { it.category == "model" }?.let { o ->
        o.values.firstOrNull { it.value == o.current }?.let(::modelName) ?: o.current?.substringAfterLast('/')
    }
    Column(
        modifier
            .clip(shape)
            .background(if (harness.current) colors.surface else colors.canvas)
            .border(if (harness.current) 1.5.dp else 1.dp, if (harness.current) colors.accent else colors.line, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            HarnessIcon(harness.name, size = 14.dp, tint = colors.text)
            Text(
                harness.title,
                Modifier.weight(1f),
                style = NeoTypography.Caption.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (harness.current) Icon(PhosphorIcons.Bold.Check, "Current", size = 12.dp, tint = colors.accent)
        }
        Text(
            model ?: if (harness.error != null) "unavailable" else "—",
            style = NeoTypography.Caption,
            color = colors.muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The current model, a search over all of them, and the agent's own (or the found) ones. */
@Composable
private fun ModelPicker(option: ConfigOption, recent: List<String>, onPick: (String) -> Unit) {
    val colors = NeoTheme.colors
    var query by rememberSaveable { mutableStateOf("") }
    val groups = remember(option, query) { modelChoices(option.values, option.current, recent, query) }
    Section("Model") {
        SearchField(query, { query = it }, "Search ${option.values.size} models")
        val shape = RoundedCornerShape(NeoRadius.Card)
        if (groups.isEmpty()) {
            Text("No model matches.", Modifier.padding(4.dp), style = NeoTypography.Caption, color = colors.muted)
        }
        groups.forEach { group ->
            group.title?.let {
                Text(it, Modifier.padding(start = 4.dp, top = 4.dp), style = NeoTypography.Caption.copy(fontWeight = FontWeight.Medium), color = colors.faint)
            }
            Column(Modifier.fillMaxWidth().clip(shape).background(colors.surface).border(1.dp, colors.line, shape)) {
                group.models.forEachIndexed { index, model ->
                    ModelRow(model, model.value == option.current) { if (model.value != option.current) onPick(model.value) }
                    if (index < group.models.lastIndex) {
                        Box(Modifier.padding(start = 16.dp).fillMaxWidth().height(1.dp).background(colors.line))
                    }
                }
            }
        }
        if (query.isBlank() && option.values.size > groups.sumOf { it.models.size }) {
            Text(
                "Search for the other ${option.values.size - groups.sumOf { it.models.size }}.",
                Modifier.padding(start = 4.dp),
                style = NeoTypography.Caption,
                color = colors.faint,
            )
        }
    }
}

@Composable
private fun ModelRow(model: ConfigValue, selected: Boolean, onClick: () -> Unit) {
    val colors = NeoTheme.colors
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                modelName(model),
                style = NeoTypography.BodySmall.copy(fontSize = 14.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // Claude Code's descriptions start with the name again: "Opus 5.5 · Best for…".
            val described = model.description?.removePrefix(modelName(model))?.trimStart(' ', '·', '-', '—')
            val detail = described?.takeIf { it.isNotBlank() } ?: providerOf(model.value)
            detail?.let {
                Text(it, style = NeoTypography.Caption.copy(fontSize = 12.sp), color = colors.faint, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (selected) Icon(PhosphorIcons.Bold.Check, "Current", size = 16.dp, tint = colors.accent)
    }
}

@Composable
private fun SearchField(value: String, onChange: (String) -> Unit, placeholder: String) {
    val colors = NeoTheme.colors
    Row(
        Modifier.fillMaxWidth().clip(CircleShape).background(colors.sunken).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(PhosphorIcons.Regular.MagnifyingGlass, null, size = 16.dp, tint = colors.muted)
        BasicTextField(
            value = value,
            onValueChange = onChange,
            modifier = Modifier.weight(1f),
            singleLine = true,
            textStyle = NeoTypography.BodySmall.copy(fontFamily = NeoTheme.fontFamilies.sans, color = colors.text),
            cursorBrush = SolidColor(colors.accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            decorationBox = { field ->
                Box {
                    if (value.isEmpty()) Text(placeholder, style = NeoTypography.BodySmall, color = colors.faint)
                    field()
                }
            },
        )
        if (value.isNotEmpty()) {
            Box(Modifier.clip(CircleShape).clickable { onChange("") }.padding(2.dp)) {
                Icon(PhosphorIcons.Regular.X, "Clear", size = 14.dp, tint = colors.muted)
            }
        }
    }
}

/** Few short values in one segmented row: effort. */
@Composable
private fun Segments(option: ConfigOption, onPick: (String) -> Unit) {
    val colors = NeoTheme.colors
    Row(
        Modifier.fillMaxWidth().clip(CircleShape).background(colors.sunken).padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        option.values.forEach { v ->
            val selected = v.value == option.current
            Box(
                Modifier
                    .weight(1f)
                    .clip(CircleShape)
                    .background(if (selected) colors.surface else colors.sunken)
                    .clickable { if (!selected) onPick(v.value) }
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    v.name,
                    style = NeoTypography.Caption.copy(fontSize = 12.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal),
                    color = if (selected) colors.text else colors.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Values that need a word each: mode, as rows with their descriptions. */
@Composable
private fun Options(option: ConfigOption, onPick: (String) -> Unit) {
    val colors = NeoTheme.colors
    val shape = RoundedCornerShape(NeoRadius.Card)
    Column(Modifier.fillMaxWidth().clip(shape).background(colors.surface).border(1.dp, colors.line, shape)) {
        option.values.forEach { v ->
            val selected = v.value == option.current
            Row(
                Modifier.fillMaxWidth().clickable { if (!selected) onPick(v.value) }.padding(horizontal = 16.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    Modifier.size(18.dp).clip(CircleShape).border(1.5.dp, if (selected) colors.accent else colors.lineStrong, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (selected) Box(Modifier.size(9.dp).clip(CircleShape).background(colors.accent))
                }
                Column(Modifier.weight(1f)) {
                    Text(v.name, style = NeoTypography.BodySmall.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium))
                    v.description?.takeIf { it.isNotBlank() }?.let {
                        Text(it, style = NeoTypography.Caption.copy(fontSize = 12.sp), color = colors.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}
