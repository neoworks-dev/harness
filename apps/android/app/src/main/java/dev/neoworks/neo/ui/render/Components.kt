// The view's components (protocol/schemas/view.schema.json) as Compose: card, row, stack, text,
// image, file, code, diff, table, kv, progress, button, link, neoui. Phone first: a row wraps
// instead of squeezing, tables and code scroll sideways. An unknown component is a muted line.
package dev.neoworks.neo.ui.render

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Bold
import com.adamglin.phosphoricons.bold.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.neoworks.neo.protocol.ButtonComponent
import dev.neoworks.neo.protocol.CardComponent
import dev.neoworks.neo.protocol.CodeComponent
import dev.neoworks.neo.protocol.Component
import dev.neoworks.neo.protocol.DiffComponent
import dev.neoworks.neo.protocol.FileComponent
import dev.neoworks.neo.protocol.ImageComponent
import dev.neoworks.neo.protocol.KvComponent
import dev.neoworks.neo.protocol.LinkComponent
import dev.neoworks.neo.protocol.NeoUiComponent
import dev.neoworks.neo.protocol.ProgressComponent
import dev.neoworks.neo.protocol.RowComponent
import dev.neoworks.neo.protocol.StackComponent
import dev.neoworks.neo.protocol.TableComponent
import dev.neoworks.neo.protocol.TextComponent
import dev.neoworks.neo.protocol.UnknownComponent
import dev.neoworks.neo.protocol.stringOrNull
import dev.neoworks.neo.ui.toneColor
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject

/** Draws a component. Buttons inside press through [LocalRenderEnv]. */
@Composable
fun RenderComponent(component: Component, modifier: Modifier = Modifier) {
    when (component) {
        is CardComponent -> CardView(component, modifier)
        is RowComponent -> RowView(component, modifier)
        is StackComponent -> Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(gap(component.gap))) {
            component.children.forEach { RenderComponent(it) }
        }
        is TextComponent -> TextView(component, modifier)
        is ImageComponent -> ImageBox(component.src, component.alt, component.caption, modifier, component.width, component.height)
        is FileComponent -> FileRow(component.path, component.name, modifier)
        is CodeComponent -> CodeBox(component.code, component.language, modifier)
        is DiffComponent -> DiffBox(component.path, component.lines, modifier)
        is TableComponent -> TableView(component, modifier)
        is KvComponent -> KvList(component.items, modifier)
        is ProgressComponent -> ProgressBar(component.value, component.label, modifier)
        is ButtonComponent -> ButtonView(component, modifier)
        is LinkComponent -> LinkView(component.url, component.text, modifier)
        is NeoUiComponent -> RenderUiDoc(component.ui, modifier)
        is UnknownComponent -> Fallback("component", component.type, modifier)
    }
}

/** The view's gap names as spacing. */
fun gap(name: String?, default: Dp = 8.dp): Dp = when (name) {
    "none" -> 0.dp
    "s" -> 4.dp
    "m" -> 8.dp
    "l" -> 16.dp
    else -> default
}

@Composable
private fun CardView(card: CardComponent, modifier: Modifier) {
    val tone = toneColor(card.tone)
    Surface(
        modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, tone ?: MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (card.title != null) {
                Text(
                    card.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = tone ?: LocalContentColor.current,
                )
            }
            card.children.forEach { RenderComponent(it) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RowView(row: RowComponent, modifier: Modifier) {
    val spacing = gap(row.gap)
    FlowRow(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(spacing),
        verticalArrangement = Arrangement.spacedBy(spacing),
    ) {
        row.children.forEach { RenderComponent(it) }
    }
}

@Composable
private fun TextView(text: TextComponent, modifier: Modifier) {
    val style = when (text.role) {
        "title" -> MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
        "code" -> MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace)
        else -> MaterialTheme.typography.bodyMedium
    }
    CompositionLocalProvider(LocalContentColor provides (toneColor(text.tone) ?: LocalContentColor.current)) {
        RenderBlocks(text.blocks, modifier, style)
    }
}

@Composable
private fun TableView(table: TableComponent, modifier: Modifier) {
    val columns = maxOf(table.columns.size, table.rows.maxOfOrNull { it.size } ?: 0)
    if (columns == 0) return
    val widths = remember(table) {
        List(columns) { c ->
            columnWidth(maxOf(table.columns.getOrNull(c)?.length ?: 0, table.rows.maxOfOrNull { it.getOrNull(c)?.length ?: 0 } ?: 0))
        }
    }
    val header: (@Composable (Int) -> Unit)? = if (table.columns.isEmpty()) {
        null
    } else {
        { c -> Text(table.columns.getOrElse(c) { "" }, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold) }
    }
    GridTable(widths, table.rows.size, modifier, header) { r, c ->
        Text(table.rows[r].getOrElse(c) { "" }, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun LinkView(url: String, text: String?, modifier: Modifier = Modifier) {
    val open = rememberUrlOpener()
    Text(
        text ?: url,
        modifier.clickable { open(url) },
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.tertiary,
        textDecoration = TextDecoration.Underline,
    )
}

// ---- Buttons --------------------------------------------------------------------------------

/** The time now, ticking each second while [ticking]. */
@Composable
private fun rememberNow(ticking: Boolean): State<Long> = produceState(System.currentTimeMillis(), ticking) {
    while (ticking) {
        value = System.currentTimeMillis()
        delay(1000)
    }
}

private val allowing = setOf("allow", "allow_once", "keep", "yes", "approve", "accept", "ok", "always")
private val denying = setOf("reject", "deny", "revert", "no", "cancel", "decline", "never")

/**
 * A button of a view item. `copy:` actions copy here; `input` asks for text first; a `deadline` counts
 * down in its label; the item's note, a `stays` flag and the input go into the press args.
 */
@Composable
fun ButtonView(button: ButtonComponent, modifier: Modifier = Modifier) {
    val env = LocalRenderEnv.current
    val copy = rememberCopier()
    var asking by remember { mutableStateOf(false) }
    val now = rememberNow(button.deadline != null)
    val label = button.deadline?.let { "${button.label} · ${countdown(it, now.value)}" } ?: button.label

    fun send(value: String?) {
        val note = if (button.note == true) env.note() else null
        env.press(button.action, pressArgs(button.args, note, value, button.stays == true))
    }

    val onClick: () -> Unit = {
        when {
            button.action.startsWith(COPY_PREFIX) -> copy(button.action.removePrefix(COPY_PREFIX))
            button.input != null -> asking = true
            else -> send(null)
        }
    }

    val option = (button.args as? JsonObject)?.get("option").stringOrNull()
    val asksUser = button.action == ACTION_PERMIT || button.action == ACTION_CHOOSE
    when {
        asksUser && option in allowing -> Button(onClick, modifier) { Text(label) }
        asksUser && option in denying -> OutlinedButton(
            onClick,
            modifier,
            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.6f)),
        ) { Text(label) }
        button.current == true -> FilledTonalButton(onClick, modifier) {
            Icon(PhosphorIcons.Bold.Check, null, Modifier.size(18.dp))
            Text(label, Modifier.padding(start = 6.dp))
        }
        asksUser -> FilledTonalButton(onClick, modifier) { Text(label) }
        else -> OutlinedButton(onClick, modifier) { Text(label) }
    }

    if (asking) {
        var text by remember { mutableStateOf(button.input?.value.orEmpty()) }
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text(button.label) },
            text = {
                OutlinedTextField(
                    text,
                    { text = it },
                    Modifier.fillMaxWidth(),
                    singleLine = button.input?.multiline != true,
                    minLines = if (button.input?.multiline == true) 3 else 1,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    asking = false
                    send(text)
                }) { Text("Send") }
            },
            dismissButton = { TextButton(onClick = { asking = false }) { Text("Cancel") } },
        )
    }
}
