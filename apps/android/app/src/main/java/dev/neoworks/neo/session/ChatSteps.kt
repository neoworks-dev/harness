// The agent's work in the chat. Tool calls and thoughts are quiet lines, not cards: a run of them
// is a header over a step per line along a thin rule (open from the start, the header folds it),
// and a step opens into what it did (an edit's diff is open from the start). A question for the user (a permission request or a choice) stands apart: what is asked,
// its command or diff, a note, and its options as full-width buttons.
package dev.neoworks.neo.session

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Bold
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.bold.Check
import com.adamglin.phosphoricons.bold.X
import com.adamglin.phosphoricons.regular.Brain
import com.adamglin.phosphoricons.regular.CaretDown
import com.adamglin.phosphoricons.regular.CaretRight
import com.adamglin.phosphoricons.regular.FileText
import com.adamglin.phosphoricons.regular.Globe
import com.adamglin.phosphoricons.regular.ListChecks
import com.adamglin.phosphoricons.regular.MagnifyingGlass
import com.adamglin.phosphoricons.regular.PencilSimple
import com.adamglin.phosphoricons.regular.ShieldWarning
import com.adamglin.phosphoricons.regular.Terminal
import dev.neoworks.neo.protocol.ButtonComponent
import dev.neoworks.neo.protocol.CodeComponent
import dev.neoworks.neo.protocol.DiffComponent
import dev.neoworks.neo.protocol.Component
import dev.neoworks.neo.protocol.RowComponent
import dev.neoworks.neo.protocol.StackComponent
import dev.neoworks.neo.protocol.ViewItem
import dev.neoworks.neo.protocol.stringOrNull
import dev.neoworks.neo.ui.render.ButtonView
import dev.neoworks.neo.ui.render.Lang
import dev.neoworks.neo.ui.render.LocalFlatCode
import dev.neoworks.neo.ui.render.LocalRenderEnv
import dev.neoworks.neo.ui.render.RenderComponent
import dev.neoworks.neo.ui.render.buttons
import dev.neoworks.neo.ui.render.highlight
import dev.neoworks.neo.ui.render.plainText
import dev.neoworks.neo.ui.render.pressArgs
import dev.neoworks.neo.ui.render.syntaxColors
import dev.neoworks.neo.ui.render.takesNote
import dev.neoworks.ui.Button
import dev.neoworks.ui.ButtonVariant
import dev.neoworks.ui.Icon
import dev.neoworks.ui.LoadingSpinner
import dev.neoworks.ui.NeoTheme
import dev.neoworks.ui.Text
import dev.neoworks.ui.tokens.NeoRadius
import dev.neoworks.ui.tokens.NeoTypography
import kotlinx.serialization.json.JsonObject

// ---- Steps ----------------------------------------------------------------------------------

/** A run of tool calls and thoughts: one line saying what it does now; opened, a line per step. */
@Composable
internal fun StepsRow(row: ChatRow.Steps, viewModel: SessionViewModel, imageUrl: suspend (String) -> String?) {
    if (row.items.size == 1) {
        StepLine(row.items.single(), viewModel, imageUrl)
        return
    }
    val colors = NeoTheme.colors
    // Open from the start: what was run and written is the point; the header folds it away.
    var open by rememberSaveable(row.key) { mutableStateOf(true) }
    val headline = row.headline
    Column(Modifier.fillMaxWidth().animateContentSize()) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { open = !open }.padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) {
                when {
                    row.running -> LoadingSpinner(size = 14.dp, thickness = 1.5f, color = colors.muted)
                    row.failed > 0 -> Icon(PhosphorIcons.Bold.X, null, size = 13.dp, tint = colors.danger)
                    else -> Icon(PhosphorIcons.Bold.Check, null, size = 13.dp, tint = colors.faint)
                }
            }
            Text(
                if (row.running) stepTitle(headline) else "${row.items.size} steps",
                // Running, the title is long and shortens; done, the count is short and the summary takes the room.
                if (row.running) Modifier.weight(1f, fill = false) else Modifier,
                style = NeoTypography.BodySmall,
                color = colors.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!row.running) {
                Text(
                    summary(row.items),
                    Modifier.weight(1f),
                    style = NeoTypography.Caption,
                    color = colors.faint,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                Text("${row.items.size}", style = NeoTypography.Caption, color = colors.faint)
            }
            Icon(if (open) PhosphorIcons.Regular.CaretDown else PhosphorIcons.Regular.CaretRight, null, size = 12.dp, tint = colors.faint)
        }
        if (open) {
            // In line with the chat, not indented under the header: nesting makes it harder to read.
            Column(Modifier.fillMaxWidth()) { row.items.forEach { StepLine(it, viewModel, imageUrl) } }
        }
    }
}

/** What a run of steps did, counted: `3 reads · 2 commands · 1 edit`. */
private fun summary(items: List<ViewItem>): String {
    val counts = linkedMapOf<String, Int>()
    for (item in items) {
        val kind = when (stepKind(item)) {
            StepKind.Thought -> "thought"
            StepKind.Read -> "read"
            StepKind.Edit -> "edit"
            StepKind.Search -> "search"
            StepKind.Web -> "fetch"
            StepKind.Plan -> "plan"
            StepKind.Command -> "command"
        }
        counts[kind] = (counts[kind] ?: 0) + 1
    }
    return counts.entries.joinToString(" · ") { (kind, n) ->
        val plural = if (kind == "search") "searches" else "${kind}s"
        "$n ${if (n == 1) kind else plural}"
    }
}

private enum class StepKind { Thought, Read, Edit, Search, Web, Plan, Command }

private fun stepKind(item: ViewItem): StepKind {
    if (item.kind == "thought") return StepKind.Thought
    val label = (item.label ?: "").substringAfter(": ").lowercase()
    return when {
        label.startsWith("read") || label.startsWith("view") || label.startsWith("list") -> StepKind.Read
        label.startsWith("edit") || label.startsWith("write") || label.startsWith("create") ||
            label.startsWith("update") || label.startsWith("multiedit") || label.startsWith("apply") -> StepKind.Edit
        label.startsWith("grep") || label.startsWith("glob") || label.startsWith("search") || label.startsWith("find") -> StepKind.Search
        label.startsWith("fetch") || label.startsWith("web") -> StepKind.Web
        label == "plan" || label.endsWith("plan") || label.startsWith("todo") -> StepKind.Plan
        else -> StepKind.Command
    }
}

private fun stepIcon(kind: StepKind): ImageVector = when (kind) {
    StepKind.Thought -> PhosphorIcons.Regular.Brain
    StepKind.Read -> PhosphorIcons.Regular.FileText
    StepKind.Edit -> PhosphorIcons.Regular.PencilSimple
    StepKind.Search -> PhosphorIcons.Regular.MagnifyingGlass
    StepKind.Web -> PhosphorIcons.Regular.Globe
    StepKind.Plan -> PhosphorIcons.Regular.ListChecks
    StepKind.Command -> PhosphorIcons.Regular.Terminal
}

/** What a step did in words: a command's description, else its title with paths cut to their ends. */
internal fun stepTitle(item: ViewItem): String = when {
    item.kind == "thought" -> "Thinking"
    item.description != null -> item.description
    else -> shortenPaths(item.label ?: item.command ?: "Tool")
}

/** The command under a step's title, or the first line of a thought. */
internal fun stepDetail(item: ViewItem): String? = when {
    item.kind == "thought" -> item.component.plainText().lineSequence().firstOrNull { it.isNotBlank() }
    item.command != null && (item.description != null || item.label != null) -> item.command
    else -> null
}

/** One step: its icon, title and command; opened, what it did. */
@Composable
private fun StepLine(item: ViewItem, viewModel: SessionViewModel, imageUrl: suspend (String) -> String?) {
    val colors = NeoTheme.colors
    val kind = stepKind(item)
    // An edit shows its diff at once; a command's output and a thought wait for a tap.
    var open by rememberSaveable(item.ref) { mutableStateOf(kind == StepKind.Edit) }
    val env = rememberItemEnv(item.ref, viewModel, imageUrl)
    val syntax = syntaxColors()
    val detail = stepDetail(item)
    val shownDetail = remember(detail, kind, syntax) {
        detail?.let { if (kind == StepKind.Thought) AnnotatedString(it) else highlight(it, Lang.Shell, syntax) }
    }
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { open = !open }.padding(vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val tint = when (item.state) {
                "failed" -> colors.danger
                "running", "pending" -> colors.accent
                else -> colors.faint
            }
            Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) {
                if (item.state == "running") LoadingSpinner(size = 13.dp, thickness = 1.5f, color = colors.muted)
                else Icon(stepIcon(kind), null, size = 15.dp, tint = tint)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    stepTitle(item),
                    style = NeoTypography.BodySmall,
                    color = if (item.state == "failed") colors.danger else colors.muted,
                    maxLines = if (open) 4 else 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (shownDetail != null) {
                    BasicText(
                        shownDetail,
                        style = NeoTypography.Caption.copy(
                            fontFamily = if (kind == StepKind.Thought) NeoTheme.fontFamilies.sans else NeoTheme.fontFamilies.mono,
                            color = colors.faint,
                        ),
                        maxLines = if (open) 12 else 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (open) {
            // What it ran or wrote, full width and unboxed: the content itself, not a quote.
            Box(Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 8.dp)) {
                CompositionLocalProvider(LocalRenderEnv provides env.env, LocalFlatCode provides true) {
                    if (item.kind == "thought") {
                        CompositionLocalProvider(LocalContentColor provides colors.muted) { RenderComponent(item.component) }
                    } else {
                        RenderComponent(item.component)
                    }
                }
            }
        }
    }
}

// ---- Questions ------------------------------------------------------------------------------

private val DENYING = setOf("reject", "reject_once", "reject_always", "deny", "revert", "no", "cancel", "decline", "never", "abort")

/** The option id a question's button answers with. */
internal fun optionOf(button: ButtonComponent): String? = (button.args as? JsonObject)?.get("option").stringOrNull()

/** A button that says no: deny, reject, revert. */
internal fun denies(button: ButtonComponent): Boolean {
    val option = optionOf(button)?.lowercase()
    val label = button.label.lowercase()
    return option in DENYING || DENYING.any { label == it || label.startsWith("$it,") || label.startsWith("$it ") }
}

/** An option of a question: its button, and the line that describes it, if any. */
internal class AskOption(val button: ButtonComponent, val description: String?)

/**
 * What a question shows above its options, and the options: a button on its own, a row of
 * buttons, or a row of a button and its description (a choice's option with one).
 */
internal fun splitAsk(component: Component): Pair<List<Component>, List<AskOption>> {
    val preview = ArrayList<Component>()
    val options = ArrayList<AskOption>()
    val children = if (component is StackComponent) component.children else listOf(component)
    for (child in children) {
        when {
            child is ButtonComponent -> options += AskOption(child, null)
            child is RowComponent && child.children.isNotEmpty() && child.children.all { it is ButtonComponent } ->
                child.children.forEach { options += AskOption(it as ButtonComponent, null) }
            child is RowComponent && child.children.size == 2 && child.children[0] is ButtonComponent && child.children[1] !is ButtonComponent ->
                options += AskOption(child.children[0] as ButtonComponent, child.children[1].plainText().ifBlank { null })
            else -> preview += child
        }
    }
    return preview to options
}

/** A permission request or a choice: always open, set apart, with room for a note. */
@Composable
internal fun AskItem(item: ViewItem, note: MutableState<String>) {
    val colors = NeoTheme.colors
    val env = LocalRenderEnv.current
    val shape = RoundedCornerShape(NeoRadius.Card)
    val (preview, options) = remember(item.component) { splitAsk(item.component) }
    // A review of the turn's edits opens as a pull request.
    if (isEditReview(preview, options)) {
        ReviewCard(item, preview.filterIsInstance<DiffComponent>(), options, note)
        return
    }
    Column(
        Modifier.fillMaxWidth().clip(shape).background(colors.surface).border(1.dp, colors.warning.copy(alpha = 0.35f), shape).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(28.dp).clip(CircleShape).background(colors.warningSoft), contentAlignment = Alignment.Center) {
                Icon(PhosphorIcons.Regular.ShieldWarning, null, size = 16.dp, tint = colors.warning)
            }
            Column(Modifier.weight(1f).padding(top = 1.dp)) {
                Text("Needs your answer", style = NeoTypography.Caption, color = colors.warning)
                Text(
                    shortenPaths(item.label ?: "Allow this?"),
                    style = NeoTypography.BodySmall.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        item.command?.takeIf { preview.none { it is CodeComponent } }?.let { command ->
            val syntax = syntaxColors()
            BasicText(
                remember(command, syntax) { highlight(command, Lang.Shell, syntax) },
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(colors.sunken).padding(12.dp),
                style = NeoTypography.Caption.copy(fontFamily = NeoTheme.fontFamilies.mono, color = colors.text),
            )
        }
        preview.forEach { RenderComponent(it) }
        if (item.component.takesNote()) NoteField(note)
        if (options.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                options.forEachIndexed { index, option ->
                    val button = option.button
                    // Asking for text or counting down: the renderer's own button knows how.
                    if (button.input != null || button.deadline != null) {
                        ButtonView(button, Modifier.fillMaxWidth())
                    } else {
                        Button(
                            onClick = {
                                val text = if (button.note == true) env.note() else null
                                env.press(button.action, pressArgs(button.args, text, null, button.stays == true))
                            },
                            modifier = Modifier.fillMaxWidth(),
                            variant = when {
                                denies(button) -> ButtonVariant.Danger
                                index == 0 || button.current == true -> ButtonVariant.Primary
                                else -> ButtonVariant.Surface
                            },
                        ) { Text(button.label, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                    }
                    option.description?.let {
                        Text(it, Modifier.padding(horizontal = 4.dp), style = NeoTypography.Caption, color = colors.muted)
                    }
                }
            }
        }
    }
}

@Composable
private fun NoteField(note: MutableState<String>) {
    val colors = NeoTheme.colors
    BasicTextField(
        value = note.value,
        onValueChange = { note.value = it },
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.sunken)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        textStyle = NeoTypography.BodySmall.copy(fontFamily = NeoTheme.fontFamilies.sans, color = colors.text),
        cursorBrush = SolidColor(colors.accent),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        maxLines = 4,
        decorationBox = { field ->
            Box {
                if (note.value.isEmpty()) Text("Note for the agent (optional)", style = NeoTypography.BodySmall, color = colors.faint)
                field()
            }
        },
    )
}
