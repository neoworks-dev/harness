// neoui (docs/neoui.md): the evaluated library components drawn natively. The daemon has parsed and
// evaluated the program; this draws UiNodes, keeps what is purely visual (selected tab, open
// accordion, what is typed in a field) and sends what the user does: neoui.input and neoui.press.
// Phone first: a Grid is one column, a row wraps, tables scroll sideways. The Dev components are in
// DevNodes.kt, charts and shapes in Charts.kt; anything else (an app's own component) is a compact
// dump of its props, its child nodes still drawn.
package dev.neoworks.neo.ui.render

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Fill
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.fill.CheckCircle
import com.adamglin.phosphoricons.fill.RadioButton
import com.adamglin.phosphoricons.fill.WarningCircle
import com.adamglin.phosphoricons.regular.CaretDown
import com.adamglin.phosphoricons.regular.CaretUp
import com.adamglin.phosphoricons.regular.Circle
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.neoworks.neo.protocol.Block
import dev.neoworks.neo.protocol.BlockSerializer
import dev.neoworks.neo.protocol.KvItem
import dev.neoworks.neo.protocol.NeoJson
import dev.neoworks.neo.protocol.UiDoc
import dev.neoworks.neo.protocol.UiNode
import androidx.compose.ui.draw.clip
import com.adamglin.phosphoricons.fill.Info
import com.adamglin.phosphoricons.regular.ArrowUpRight
import dev.neoworks.neo.ui.CARD_RADIUS
import dev.neoworks.neo.ui.INNER_RADIUS
import dev.neoworks.neo.ui.OnCard
import dev.neoworks.neo.ui.Pill
import dev.neoworks.neo.ui.PillKind
import dev.neoworks.neo.ui.SoftField
import dev.neoworks.neo.ui.cardFill
import dev.neoworks.neo.ui.onToneContainer
import dev.neoworks.neo.ui.toneColor
import dev.neoworks.neo.ui.toneContainer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put

/**
 * What the user did in one doc, on its way to the daemon: field values wait here (typing is
 * debounced about 150 ms) and always go before a button press. Nothing is sent while the doc streams.
 */
class UiDocState(
    private val doc: String,
    private val press: (action: String, args: JsonElement?) -> Unit,
    private val scope: CoroutineScope,
) {
    var streaming = false
    private val pending = LinkedHashMap<String, JsonElement>()
    private var job: Job? = null

    fun input(key: String, value: JsonElement, debounce: Boolean) {
        if (streaming) return
        pending[key] = value
        job?.cancel()
        if (debounce) job = scope.launch { delay(150); send() } else send()
    }

    fun pressButton(key: String) {
        if (streaming) return
        job?.cancel()
        send()
        press("neoui.press", buildJsonObject { put("doc", doc); put("key", key) })
    }

    private fun send() {
        val values = pending.toMap()
        pending.clear()
        for ((key, value) in values) {
            press("neoui.input", buildJsonObject { put("doc", doc); put("key", key); put("value", value) })
        }
    }
}

private val LocalUiDoc = compositionLocalOf<UiDocState?> { null }

@Composable
fun RenderUiDoc(doc: UiDoc, modifier: Modifier = Modifier) {
    val env = LocalRenderEnv.current
    val currentEnv by rememberUpdatedState(env)
    val scope = rememberCoroutineScope()
    val state = remember(doc.id) { UiDocState(doc.id, { action, args -> currentEnv.press(action, args) }, scope) }
    state.streaming = doc.streaming == true
    CompositionLocalProvider(LocalUiDoc provides state) {
        val root = doc.root
        if (root == null) {
            Text(
                doc.errors?.firstOrNull()?.let { "[ui: ${it.message}]" } ?: "…",
                modifier,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            UiNodeView(root, modifier)
        }
    }
}

// ---- Reading props --------------------------------------------------------------------------

private fun JsonElement?.display(): String? = when (this) {
    null, is JsonNull -> null
    is JsonPrimitive -> content
    else -> null
}

internal fun UiNode.str(name: String): String? = props[name].display()
internal fun UiNode.bool(name: String): Boolean? = (props[name] as? JsonPrimitive)?.booleanOrNull
internal fun UiNode.num(name: String): Double? = (props[name] as? JsonPrimitive)?.doubleOrNull
internal fun UiNode.strings(name: String): List<String> = (props[name] as? JsonArray)?.mapNotNull { it.display() }.orEmpty()
internal fun UiNode.numbers(name: String): List<Double> =
    (props[name] as? JsonArray)?.map { (it as? JsonPrimitive)?.doubleOrNull ?: 0.0 }.orEmpty()

/** The node or nodes a prop holds. */
internal fun UiNode.nodes(name: String): List<UiNode> = when (val p = props[name]) {
    is JsonArray -> p.mapNotNull { UiNode.of(it) }
    is JsonObject -> listOfNotNull(UiNode.of(p))
    else -> emptyList()
}

private fun isNode(el: JsonElement?): Boolean = el is JsonObject && el["component"] != null

/** A cell or an item: a node, or the text of a value. */
private fun cellText(el: JsonElement): String {
    val node = UiNode.of(el) ?: return el.display().orEmpty()
    return node.str("label") ?: node.str("text") ?: node.str("title") ?: ""
}

/** Runs of two or more Metrics are drawn as one strip, Shapes side by side as one picture; every other node stands alone. */
internal fun groupMetrics(nodes: List<UiNode>): List<List<UiNode>> {
    val groups = ArrayList<List<UiNode>>()
    var i = 0
    while (i < nodes.size) {
        var j = i
        val kind = nodes[i].component
        if (kind == "Metric" || kind == "Shape") while (j < nodes.size && nodes[j].component == kind) j++
        if (j - i >= 2) {
            groups += nodes.subList(i, j)
            i = j
        } else {
            groups += listOf(nodes[i])
            i++
        }
    }
    return groups
}

// ---- The tree -------------------------------------------------------------------------------

@Composable
private fun UiColumn(nodes: List<UiNode>, spacing: Dp = 8.dp, modifier: Modifier = Modifier) {
    val groups = remember(nodes) { groupMetrics(nodes) }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(spacing)) {
        groups.forEach { group ->
            when {
                group[0].component == "Shape" -> ShapesView(group)
                group.size > 1 -> MetricStrip(group)
                else -> UiNodeView(group[0])
            }
        }
    }
}

@Composable
fun UiNodeView(node: UiNode, modifier: Modifier = Modifier) {
    when (node.component) {
        "Stack", "Box" -> StackView(node, modifier)
        "Grid" -> UiColumn(remember(node) { node.nodes("children") }, 8.dp, modifier)
        "Carousel" -> CarouselView(node, modifier)
        "Card" -> UiCard(node, modifier)
        "Header" -> Column(modifier) {
            Text(node.str("title").orEmpty(), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            node.str("subtitle")?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        "Separator" -> HorizontalDivider(modifier.padding(vertical = 4.dp))
        "Tabs" -> TabsView(node, modifier)
        "Accordion" -> Column(modifier) {
            remember(node) { node.nodes("items") }.forEach { AccordionRow(it) }
        }
        "Steps" -> StepsView(node, modifier)
        "Text" -> UiText(node, MaterialTheme.typography.bodyMedium, modifier)
        "Callout" -> CalloutView(node, modifier)
        "Code" -> CodeBox(node.str("code").orEmpty(), node.str("language"), modifier)
        "Diff" -> DiffBox(node.str("path"), remember(node) { parseUnifiedDiff(node.str("diff").orEmpty()) }, modifier)
        "CommandOutput" -> CommandOutputView(node, modifier)
        "Table" -> UiTable(node, modifier)
        "List" -> UiList(node, modifier)
        "KeyValue" -> KvList(remember(node) { node.nodes("pairs").map { it.toKv() } }, modifier)
        "KV" -> KvList(listOf(node.toKv()), modifier)
        "Tag" -> Tag(node.str("label").orEmpty(), node.str("tone"), modifier)
        "EntityList" -> EntityListView(node, modifier)
        "ListItem" -> EntityRow(node, modifier)
        "Metric" -> MetricView(node, modifier)
        "MetricIndicator" -> MetricIndicatorView(node, modifier)
        "Progress" -> ProgressBar(node.num("value") ?: 0.0, node.str("label"), modifier)
        "Image" -> ImageBox(node.str("src").orEmpty(), node.str("alt"), null, modifier)
        "ImageGallery" -> Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            remember(node) { node.nodes("images") }.forEach { UiNodeView(it) }
        }
        "Link" -> LinkView(node.str("url").orEmpty(), node.str("text"), modifier)
        "Buttons" -> ButtonsRow(remember(node) { node.nodes("buttons") }, modifier)
        "Button" -> UiButton(node, modifier)
        "FollowUpBlock" -> FollowUps(remember(node) { node.nodes("items") }, modifier)
        "FollowUpItem" -> FollowUps(listOf(node), modifier)
        "Form" -> Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            UiColumn(remember(node) { node.nodes("children") })
            ButtonsRow(remember(node) { node.nodes("buttons").flatMap { if (it.component == "Buttons") it.nodes("buttons") else listOf(it) } })
        }
        "FormControl" -> FormControlView(node, modifier)
        "Input" -> UiTextField(node, multiline = false, modifier = modifier)
        "TextArea" -> UiTextField(node, multiline = true, modifier = modifier)
        "CheckBox" -> UiCheckRow(node, isSwitch = false, modifier = modifier)
        "Switch" -> UiCheckRow(node, isSwitch = true, modifier = modifier)
        "Select" -> UiSelect(node, modifier)
        "RadioGroup" -> UiChoices(node, cards = false, modifier = modifier)
        "OptionCards" -> UiChoices(node, cards = true, modifier = modifier)
        "CheckBoxGroup" -> UiCheckGroup(node, modifier)
        "SwitchGroup" -> UiSwitchGroup(node, modifier)
        "Slider" -> UiSlider(node, modifier)
        "DatePicker" -> UiTextField(node, multiline = false, modifier = modifier)
        "FileTree" -> FileTreeView(node, modifier)
        "File" -> FileTreeView(node, modifier, listOf(node))
        "CodeRef" -> CodeRefView(node, modifier)
        "Commit" -> CommitView(node, modifier)
        "TestRun" -> TestRunView(node, modifier)
        "Test" -> TestRow(node, modifier)
        "StackTrace" -> StackTraceView(node, modifier)
        "Frame" -> FrameRow(node, modifier)
        "Issue", "PullRequest" -> GithubItemView(node, modifier)
        "Checks" -> ChecksView(node, modifier)
        "Check" -> CheckRow(node, modifier)
        "Timeline" -> TimelineView(node, modifier)
        "TimelineItem" -> TimelineView(node, modifier, listOf(node))
        "BarChart" -> BarChartView(node, modifier)
        "LineChart" -> LineChartView(node, area = false, modifier)
        "AreaChart" -> LineChartView(node, area = true, modifier)
        "PieChart" -> PieChartView(node, modifier)
        "Sparkline" -> SparklineView(node, modifier)
        "Shape" -> ShapesView(listOf(node), modifier)
        else -> GenericNode(node, modifier)
    }
}

private fun UiNode.toKv() = KvItem(str("key").orEmpty(), str("value").orEmpty(), str("tone"))

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StackView(node: UiNode, modifier: Modifier) {
    val isBox = node.component == "Box"
    val row = (node.str("direction") ?: node.str("dir")) == "row"
    val spacing = gap(node.str("gap"), if (isBox) 4.dp else 8.dp)
    val children = remember(node) { node.nodes("children") }
    val pad = when (node.str("pad")) {
        "s" -> 8.dp
        "m" -> 12.dp
        "l" -> 16.dp
        else -> 0.dp
    }
    val fill = toneContainer(node.str("fill"))
    val border = toneColor(node.str("border"))
    val body: @Composable () -> Unit = {
        if (row) {
            FlowRow(
                Modifier.fillMaxWidth().padding(pad),
                horizontalArrangement = Arrangement.spacedBy(spacing),
                verticalArrangement = Arrangement.spacedBy(spacing),
            ) { children.forEach { UiNodeView(it) } }
        } else {
            UiColumn(children, spacing, Modifier.padding(pad))
        }
    }
    if (fill != null || border != null) {
        Surface(
            modifier.fillMaxWidth(),
            shape = if (node.bool("rounded") == true) RoundedCornerShape(INNER_RADIUS) else RectangleShape,
            color = fill ?: Color.Transparent,
            border = border?.let { BorderStroke(1.dp, it) },
        ) { body() }
    } else {
        Box(modifier) { body() }
    }
}

@Composable
private fun CarouselView(node: UiNode, modifier: Modifier) {
    val children = remember(node) { node.nodes("children") }
    Row(modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        children.forEach { Box(Modifier.width(280.dp)) { UiNodeView(it) } }
    }
}

@Composable
private fun UiCard(node: UiNode, modifier: Modifier) {
    val variant = node.str("variant")
    val children = remember(node) { node.nodes("children") }
    TitledCard(node.str("title"), node.str("tone"), clear = variant == "clear", modifier) { UiColumn(children) }
}

/**
 * A card in the chat: set off by its fill, no border; a tone washes it in that tone's colour and
 * colours its title. [clear] keeps only the title and the spacing.
 */
@Composable
internal fun TitledCard(title: String?, tone: String?, clear: Boolean, modifier: Modifier, content: @Composable () -> Unit) {
    val fill = if (clear) Color.Transparent else toneContainer(tone) ?: cardFill()
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(CARD_RADIUS)).background(fill).padding(if (clear) 0.dp else 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        title?.let {
            Text(
                it,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = toneColor(tone) ?: LocalContentColor.current,
            )
        }
        if (clear) content() else OnCard(content)
    }
}

@Composable
private fun UiText(node: UiNode, style: androidx.compose.ui.text.TextStyle, modifier: Modifier = Modifier) {
    val blocks = remember(node) {
        node.props["blocks"]?.let { runCatching { NeoJson.decodeFromJsonElement(ListSerializer(BlockSerializer), it) }.getOrNull() }
    }
    val titled = node.str("role") == "title"
    val look = when {
        titled -> MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
        node.str("role") == "code" -> style.copy(fontFamily = FontFamily.Monospace)
        else -> style
    }
    CompositionLocalProvider(LocalContentColor provides (toneColor(node.str("tone")) ?: LocalContentColor.current)) {
        if (blocks != null) RenderBlocks(blocks, modifier, look) else Text(node.str("text").orEmpty(), modifier, style = look)
    }
}

@Composable
private fun CalloutView(node: UiNode, modifier: Modifier) {
    val tone = node.str("tone")
    val ink = toneColor(tone) ?: LocalContentColor.current
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(INNER_RADIUS)).background(toneContainer(tone) ?: cardFill()).padding(14.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            if (tone == "danger") PhosphorIcons.Fill.WarningCircle else PhosphorIcons.Fill.Info,
            null,
            Modifier.padding(top = 1.dp).size(18.dp),
            ink,
        )
        CompositionLocalProvider(LocalContentColor provides (onToneContainer(tone) ?: LocalContentColor.current)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                node.str("title")?.let { Text(it, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold) }
                UiText(node, MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun TabsView(node: UiNode, modifier: Modifier) {
    val tabs = remember(node) { node.nodes("tabs") }
    if (tabs.isEmpty()) return
    var selected by rememberSaveable { mutableIntStateOf(0) }
    val index = selected.coerceIn(0, tabs.lastIndex)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            tabs.forEachIndexed { i, tab ->
                Pill(tab.str("label").orEmpty(), { selected = i }, kind = if (i == index) PillKind.Primary else PillKind.Secondary, small = true)
            }
        }
        UiColumn(remember(tabs, index) { tabs[index].nodes("children") })
    }
}

@Composable
private fun AccordionRow(item: UiNode) {
    var open by rememberSaveable { mutableStateOf(item.bool("open") == true) }
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().clickable { open = !open }.padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                item.str("title").orEmpty(),
                Modifier.weight(1f),
                style = MaterialTheme.typography.titleSmall,
            )
            Icon(if (open) PhosphorIcons.Regular.CaretUp else PhosphorIcons.Regular.CaretDown, if (open) "Collapse" else "Expand")
        }
        if (open) {
            Box(Modifier.padding(bottom = 10.dp)) { UiColumn(remember(item) { item.nodes("children") }) }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
private fun StepsView(node: UiNode, modifier: Modifier) {
    val steps = remember(node) { node.nodes("steps") }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        steps.forEach { step ->
            val status = step.str("status")
            val (icon, color) = when (status) {
                "done" -> PhosphorIcons.Fill.CheckCircle to toneColor("success")
                "current" -> PhosphorIcons.Fill.RadioButton to toneColor("accent")
                "failed" -> PhosphorIcons.Fill.WarningCircle to toneColor("danger")
                else -> PhosphorIcons.Regular.Circle to toneColor("muted")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(icon, status, Modifier.size(20.dp), color ?: LocalContentColor.current)
                Column {
                    Text(step.str("title").orEmpty(), style = MaterialTheme.typography.bodyMedium)
                    step.str("detail")?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun CommandOutputView(node: UiNode, modifier: Modifier) {
    val output = remember(node) { tailLines(node.str("output").orEmpty(), 200) }
    val exit = node.num("exit")?.toInt()
    val mono = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(INNER_RADIUS), color = cardFill()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("$ ${node.str("command").orEmpty()}", Modifier.weight(1f), style = mono, fontWeight = FontWeight.Bold)
                if (exit != null && exit != 0) Tag("exit $exit", "danger")
            }
            if (output.second > 0) {
                Text("… ${output.second} earlier lines", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (output.first.isNotEmpty()) {
                Text(
                    output.first,
                    Modifier.horizontalScroll(rememberScrollState()),
                    style = mono,
                    color = if (exit != null && exit != 0) MaterialTheme.colorScheme.error else LocalContentColor.current,
                    softWrap = false,
                )
            }
            val meta = listOfNotNull(node.str("duration"), node.str("cwd")).joinToString(" · ")
            if (meta.isNotEmpty()) {
                Text(meta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

// ---- Tables and lists -----------------------------------------------------------------------

@Composable
private fun UiTable(node: UiNode, modifier: Modifier) {
    val columns = remember(node) { node.strings("columns") }
    val rows = remember(node) { (node.props["rows"] as? JsonArray)?.map { (it as? JsonArray) ?: emptyList() }.orEmpty() }
    val count = maxOf(columns.size, rows.maxOfOrNull { it.size } ?: 0)
    if (count == 0) return
    val widths = remember(node) {
        List(count) { c ->
            columnWidth(maxOf(columns.getOrNull(c)?.length ?: 0, rows.maxOfOrNull { r -> r.getOrNull(c)?.let(::cellText)?.length ?: 0 } ?: 0))
        }
    }
    val header: (@Composable (Int) -> Unit)? = if (columns.isEmpty()) {
        null
    } else {
        { c -> Text(columns.getOrElse(c) { "" }, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold) }
    }
    GridTable(widths, rows.size, modifier, header) { r, c ->
        rows[r].getOrNull(c)?.let { UiCell(it) }
    }
}

/** A table cell or list item: a node, or a value as text. */
@Composable
private fun UiCell(el: JsonElement) {
    if (isNode(el)) {
        val node = remember(el) { UiNode.of(el) }
        if (node != null) {
            UiNodeView(node)
            return
        }
    }
    Text(el.display().orEmpty(), style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun UiList(node: UiNode, modifier: Modifier) {
    val items = (node.props["items"] as? JsonArray).orEmpty()
    val ordered = node.bool("ordered") == true
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items.forEachIndexed { i, item ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(if (ordered) "${i + 1}." else "•", style = MaterialTheme.typography.bodyMedium)
                Box(Modifier.weight(1f)) { UiCell(item) }
            }
        }
    }
}

@Composable
private fun EntityListView(node: UiNode, modifier: Modifier) {
    val items = remember(node) { node.nodes("items") }
    Column(modifier.fillMaxWidth()) {
        items.forEachIndexed { i, item ->
            if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            EntityRow(item, Modifier.padding(vertical = 8.dp))
        }
    }
}

@Composable
private fun EntityRow(item: UiNode, modifier: Modifier = Modifier) {
    val trailing = item.props["trailing"]
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(item.str("title").orEmpty(), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            item.str("subtitle")?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (trailing != null) UiCell(trailing)
    }
}

// ---- Small content --------------------------------------------------------------------------

@Composable
internal fun Tag(label: String, tone: String?, modifier: Modifier = Modifier) {
    val t = tone ?: "muted"
    Surface(
        modifier,
        shape = CircleShape,
        color = toneContainer(t) ?: MaterialTheme.colorScheme.surfaceContainerHighest,
    ) {
        Text(
            label,
            Modifier.padding(horizontal = 10.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelMedium,
            color = onToneContainer(t) ?: LocalContentColor.current,
            maxLines = 1,
        )
    }
}

@Composable
private fun MetricView(node: UiNode, modifier: Modifier = Modifier) {
    val tone = toneColor(node.str("tone"))
    Column(modifier) {
        Text(node.str("label").orEmpty(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            node.str("value").orEmpty(),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            color = tone ?: LocalContentColor.current,
        )
        node.str("delta")?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = tone ?: MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MetricStrip(metrics: List<UiNode>) {
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) { metrics.forEach { MetricView(it) } }
}

@Composable
private fun MetricIndicatorView(node: UiNode, modifier: Modifier) {
    val up = node.str("direction") != "down"
    val tone = toneColor(node.str("tone") ?: if (up) "success" else "danger")
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(node.str("value").orEmpty(), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
        node.str("delta")?.let {
            Text((if (up) "▲ " else "▼ ") + it, style = MaterialTheme.typography.bodyMedium, color = tone ?: LocalContentColor.current)
        }
        node.str("subtext")?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// ---- Buttons --------------------------------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ButtonsRow(buttons: List<UiNode>, modifier: Modifier = Modifier) {
    if (buttons.isEmpty()) return
    FlowRow(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) { buttons.forEach { UiButton(it) } }
}

@Composable
private fun UiButton(node: UiNode, modifier: Modifier = Modifier) {
    val doc = LocalUiDoc.current
    val open = rememberUrlOpener()
    val copy = rememberCopier()
    val label = node.str("label").orEmpty()
    val url = node.str("url")
    val copied = node.str("copy")
    val key = node.key
    val enabled = node.bool("disabled") != true && doc?.streaming != true
    val onClick: () -> Unit = {
        when {
            url != null -> open(url)
            copied != null -> copy(copied)
            key != null -> doc?.pressButton(key)
            else -> Unit
        }
    }
    val kind = when (node.str("variant")) {
        "primary" -> PillKind.Primary
        "danger" -> PillKind.Danger
        else -> PillKind.Secondary
    }
    Pill(label, onClick, modifier, kind, enabled)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FollowUps(items: List<UiNode>, modifier: Modifier) {
    val doc = LocalUiDoc.current
    // What to say next, a pill each, an arrow saying a tap sends it.
    FlowRow(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items.forEach { item ->
            val key = item.key
            Pill(
                item.str("text").orEmpty(),
                { if (key != null) doc?.pressButton(key) },
                enabled = key != null && doc?.streaming != true,
                trailing = PhosphorIcons.Regular.ArrowUpRight,
                small = true,
                maxLines = 2,
            )
        }
    }
}

// ---- Fields ---------------------------------------------------------------------------------

@Composable
private fun FormControlView(node: UiNode, modifier: Modifier) {
    val input = remember(node) { node.nodes("input").firstOrNull() }
    val required = input?.bool("required") == true
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            node.str("label").orEmpty() + if (required) " *" else "",
            Modifier.padding(start = 4.dp),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
        )
        if (input != null) UiNodeView(input)
        node.str("hint")?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun UiTextField(node: UiNode, multiline: Boolean, modifier: Modifier) {
    val doc = LocalUiDoc.current
    val key = node.key
    val value = node.str("value").orEmpty()
    var text by remember(key) { mutableStateOf(value) }
    var focused by remember { mutableStateOf(false) }
    // The field keeps its own text while it has focus; the value coming back is for the others.
    LaunchedEffect(value) { if (!focused) text = value }
    val type = node.str("type")
    val placeholder = node.str("placeholder")
    val error = node.str("error")
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SoftField(
            value = text,
            onValueChange = {
                text = it
                if (key != null) doc?.input(key, JsonPrimitive(it), debounce = true)
            },
            modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused },
            placeholder = placeholder,
            enabled = key != null && doc?.streaming != true,
            singleLine = !multiline,
            minLines = if (multiline) 3 else 1,
            error = error != null,
            visualTransformation = if (type == "password") PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(
                keyboardType = when (type) {
                    "email" -> KeyboardType.Email
                    "url" -> KeyboardType.Uri
                    "number" -> KeyboardType.Number
                    "password" -> KeyboardType.Password
                    else -> KeyboardType.Text
                },
            ),
        )
        if (error != null) {
            Text(error, Modifier.padding(start = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun UiCheckRow(node: UiNode, isSwitch: Boolean, modifier: Modifier) {
    val doc = LocalUiDoc.current
    val key = node.key
    val value = node.bool("value") == true
    var checked by remember(key) { mutableStateOf(value) }
    LaunchedEffect(value) { checked = value }
    val enabled = key != null && doc?.streaming != true
    val change: (Boolean) -> Unit = {
        checked = it
        if (key != null) doc?.input(key, JsonPrimitive(it), debounce = false)
    }
    Row(
        modifier.fillMaxWidth().clickable(enabled = enabled) { change(!checked) },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (isSwitch) Switch(checked, change, enabled = enabled) else Checkbox(checked, change, enabled = enabled)
        Text(node.str("label").orEmpty(), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun UiSelect(node: UiNode, modifier: Modifier) {
    val doc = LocalUiDoc.current
    val key = node.key
    val options = remember(node) { node.nodes("options") }
    val value = node.str("value").orEmpty()
    var selected by remember(key) { mutableStateOf(value) }
    LaunchedEffect(value) { selected = value }
    var open by remember { mutableStateOf(false) }
    val enabled = key != null && doc?.streaming != true
    val shown = options.firstOrNull { it.str("value") == selected }
    Box(modifier) {
        Pill(
            shown?.let { it.str("label") ?: it.str("value") } ?: node.str("placeholder") ?: "Select",
            { open = true },
            enabled = enabled,
            trailing = PhosphorIcons.Regular.CaretDown,
        )
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            shadowElevation = 0.dp,
            tonalElevation = 0.dp,
        ) {
            options.forEach { option ->
                val v = option.str("value").orEmpty()
                DropdownMenuItem(
                    text = { Text(option.str("label") ?: v) },
                    onClick = {
                        open = false
                        selected = v
                        if (key != null) doc?.input(key, JsonPrimitive(v), debounce = false)
                    },
                )
            }
        }
    }
}

/** RadioGroup (plain rows) and OptionCards (framed, with a description). */
@Composable
private fun UiChoices(node: UiNode, cards: Boolean, modifier: Modifier) {
    val doc = LocalUiDoc.current
    val key = node.key
    val options = remember(node) { node.nodes("options") }
    val value = node.str("value").orEmpty()
    var selected by remember(key) { mutableStateOf(value) }
    LaunchedEffect(value) { selected = value }
    val enabled = key != null && doc?.streaming != true
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { option ->
            val v = option.str("value").orEmpty()
            val on = v == selected
            val choose = {
                selected = v
                if (key != null) doc?.input(key, JsonPrimitive(v), debounce = false)
            }
            val title = option.str("title") ?: option.str("label") ?: v
            val description = option.str("description")
            // As cards, each on a card's fill, the chosen one ringed in ink.
            Surface(
                Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(INNER_RADIUS),
                color = if (cards) cardFill() else Color.Transparent,
                border = if (cards && on) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
            ) {
                Row(
                    Modifier.clickable(enabled = enabled) { choose() }.padding(horizontal = if (cards) 12.dp else 0.dp, vertical = if (cards) 8.dp else 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    RadioButton(on, onClick = null, enabled = enabled)
                    Column {
                        Text(title, style = MaterialTheme.typography.bodyMedium)
                        if (description != null) {
                            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

/** One line of a CheckBoxGroup or SwitchGroup: the control, the label, the description under it. */
@Composable
private fun GroupItem(item: UiNode, on: Boolean, isSwitch: Boolean, enabled: Boolean, change: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled) { change(!on) }.padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (isSwitch) Switch(on, change, enabled = enabled) else Checkbox(on, change, enabled = enabled)
        Column(Modifier.weight(1f)) {
            Text(item.str("label") ?: item.str("name").orEmpty(), style = MaterialTheme.typography.bodyMedium)
            item.str("description")?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** CheckBoxGroup: its value is the list of the checked items' names, in the items' order. */
@Composable
private fun UiCheckGroup(node: UiNode, modifier: Modifier) {
    val doc = LocalUiDoc.current
    val key = node.key
    val items = remember(node) { node.nodes("items") }
    val value = remember(node) { node.strings("value").toSet() }
    var checked by remember(key) { mutableStateOf(value) }
    LaunchedEffect(value) { checked = value }
    val enabled = key != null && doc?.streaming != true
    Column(modifier.fillMaxWidth()) {
        items.forEach { item ->
            val name = item.str("name").orEmpty()
            GroupItem(item, name in checked, isSwitch = false, enabled = enabled) { on ->
                checked = if (on) checked + name else checked - name
                val list = items.mapNotNull { it.str("name") }.filter { it in checked }
                if (key != null) doc?.input(key, JsonArray(list.map { JsonPrimitive(it) }), debounce = false)
            }
        }
    }
}

/** SwitchGroup: its value is an object of item name to on/off; a change sends the one item. */
@Composable
private fun UiSwitchGroup(node: UiNode, modifier: Modifier) {
    val doc = LocalUiDoc.current
    val key = node.key
    val items = remember(node) { node.nodes("items") }
    val value = remember(node) {
        val given = node.props["value"] as? JsonObject
        items.associate { item ->
            val name = item.str("name").orEmpty()
            name to ((given?.get(name) as? JsonPrimitive)?.booleanOrNull ?: item.bool("checked") ?: false)
        }
    }
    var state by remember(key) { mutableStateOf(value) }
    LaunchedEffect(value) { state = value }
    val enabled = key != null && doc?.streaming != true
    Column(modifier.fillMaxWidth()) {
        items.forEach { item ->
            val name = item.str("name").orEmpty()
            GroupItem(item, state[name] == true, isSwitch = true, enabled = enabled) { on ->
                state = state + (name to on)
                if (key != null) doc?.input(key, buildJsonObject { put(name, on) }, debounce = false)
            }
        }
    }
}

@Composable
private fun UiSlider(node: UiNode, modifier: Modifier) {
    val doc = LocalUiDoc.current
    val key = node.key
    val min = node.num("min") ?: 0.0
    val max = (node.num("max") ?: 100.0).coerceAtLeast(min)
    val step = node.num("step")?.takeIf { it > 0 }
    val value = (node.num("value") ?: min).coerceIn(min, max)
    var current by remember(key) { mutableStateOf(value) }
    LaunchedEffect(value) { current = value }
    val enabled = key != null && doc?.streaming != true
    val steps = step?.let { (((max - min) / it).toInt() - 1).coerceAtLeast(0) } ?: 0
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Slider(
            value = current.toFloat(),
            onValueChange = { current = it.toDouble() },
            onValueChangeFinished = { if (key != null) doc?.input(key, JsonPrimitive(current), debounce = false) },
            modifier = Modifier.weight(1f),
            enabled = enabled,
            valueRange = min.toFloat()..max.toFloat(),
            steps = steps,
        )
        Text(sliderLabel(current, step), style = MaterialTheme.typography.bodyMedium)
    }
}

/** The number beside a Slider: whole when the step is whole, else to two places. */
internal fun sliderLabel(value: Double, step: Double?): String =
    if (step == null || step % 1.0 == 0.0) Math.round(value).toString() else "%.2f".format(value).trimEnd('0').trimEnd('.')

// ---- Everything else ------------------------------------------------------------------------

/** What isn't drawn natively: the component's name, its plain props in one muted line each, its child nodes drawn. */
@Composable
private fun GenericNode(node: UiNode, modifier: Modifier) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val nested = remember(node) {
        node.props.values.flatMap { p ->
            when {
                isNode(p) -> listOfNotNull(UiNode.of(p))
                p is JsonArray -> p.mapNotNull { UiNode.of(it) }
                else -> emptyList()
            }
        }
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(node.component, style = MaterialTheme.typography.labelSmall, color = muted)
        for ((name, value) in node.props) {
            if (isNode(value) || (value is JsonArray && value.any { isNode(it) })) continue
            val shown = value.display() ?: value.toString()
            Text("$name: ${shown.take(120)}", style = MaterialTheme.typography.labelSmall, color = muted, maxLines = 2)
        }
        if (nested.isNotEmpty()) {
            Column(Modifier.padding(start = 8.dp)) { UiColumn(nested) }
        }
    }
}
