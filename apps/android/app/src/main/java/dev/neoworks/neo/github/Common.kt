// Pieces the GitHub screens share: the page header, state marks, label chips, markdown text, a
// text field, a failure card.
package dev.neoworks.neo.github

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Fill
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.fill.CheckCircle
import com.adamglin.phosphoricons.regular.ArrowLeft
import com.adamglin.phosphoricons.regular.GitMerge
import com.adamglin.phosphoricons.regular.GitPullRequest
import com.adamglin.phosphoricons.regular.RadioButton
import com.adamglin.phosphoricons.regular.WarningCircle
import dev.neoworks.neo.ui.render.RenderBlocks
import dev.neoworks.ui.Button
import dev.neoworks.ui.ButtonSize
import dev.neoworks.ui.ButtonVariant
import dev.neoworks.ui.Icon
import dev.neoworks.ui.IconButton
import dev.neoworks.ui.NeoTheme
import dev.neoworks.ui.Text
import dev.neoworks.ui.tokens.NeoRadius
import dev.neoworks.ui.tokens.NeoTypography

/** How long ago in words: `just now`, `5m ago`, `3d ago`. */
fun since(ms: Long, now: Long): String = dev.neoworks.neo.sessions.ago(ms, now).let { if (it == "now") "just now" else "$it ago" }

/** The top of a GitHub page: back, a title over a line under it, and what the page offers at the end. */
@Composable
fun GhTopBar(title: String, subtitle: String?, onBack: () -> Unit, actions: @Composable () -> Unit = {}) {
    val colors = NeoTheme.colors
    Column(Modifier.fillMaxWidth().background(colors.canvas).statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp, top = 4.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            IconButton(PhosphorIcons.Regular.ArrowLeft, "Back", onBack)
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    style = NeoTypography.Body.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!subtitle.isNullOrEmpty()) {
                    Text(subtitle, style = NeoTypography.Caption, color = colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            actions()
        }
        Box(Modifier.fillMaxWidth().heightIn(min = 1.dp, max = 1.dp).background(colors.line))
    }
}

/** The mark of a state, as github.com has it: open green, merged and closed issues violet, a closed pull request red, a draft muted. */
@Composable
fun StateMark(state: String, pr: Boolean, size: Dp = 20.dp) {
    val (icon, tint) = stateLook(state, pr)
    Icon(icon, state, size = size, tint = tint)
}

@Composable
private fun stateLook(state: String, pr: Boolean): Pair<ImageVector, Color> {
    val colors = NeoTheme.colors
    return when {
        state == "merged" -> PhosphorIcons.Regular.GitMerge to colors.accent
        state == "closed" && pr -> PhosphorIcons.Regular.GitPullRequest to colors.danger
        state == "closed" -> PhosphorIcons.Fill.CheckCircle to colors.accent
        state == "draft" -> PhosphorIcons.Regular.GitPullRequest to colors.muted
        pr -> PhosphorIcons.Regular.GitPullRequest to colors.success
        else -> PhosphorIcons.Regular.RadioButton to colors.success
    }
}

/** A state in words, on a pill of its colour. */
@Composable
fun StatePill(state: String, pr: Boolean) {
    val (_, tint) = stateLook(state, pr)
    Row(
        Modifier.clip(CircleShape).background(tint.copy(alpha = 0.16f)).padding(horizontal = 10.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        StateMark(state, pr, 14.dp)
        Text(state.replaceFirstChar { it.uppercase() }, style = NeoTypography.Caption.copy(fontWeight = FontWeight.Medium), color = tint)
    }
}

/** A label as github.com draws one on a dark page: its colour faint behind, its text in it (lightened when too dark). */
@Composable
fun LabelChip(name: String, rgb: Long?, modifier: Modifier = Modifier) {
    val colors = NeoTheme.colors
    val dark = colors.canvas.luminance() < 0.5f
    val base = rgb?.let { Color((0xFF000000 or it).toInt()) } ?: colors.muted
    val text = if (dark && base.luminance() < 0.35f) lighten(base) else if (!dark && base.luminance() > 0.6f) darken(base) else base
    Text(
        name,
        modifier
            .clip(CircleShape)
            .background(base.copy(alpha = 0.16f))
            .border(1.dp, base.copy(alpha = 0.4f), CircleShape)
            .padding(horizontal = 8.dp, vertical = 1.dp),
        style = NeoTypography.Caption.copy(fontWeight = FontWeight.Medium),
        color = text,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

private fun lighten(c: Color) = Color(c.red + (1 - c.red) * 0.45f, c.green + (1 - c.green) * 0.45f, c.blue + (1 - c.blue) * 0.45f)

private fun darken(c: Color) = Color(c.red * 0.55f, c.green * 0.55f, c.blue * 0.55f)

/** Labels in a wrapping row; [colors] is the repository's labels by name, when known. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LabelRow(labels: List<String>, colors: Map<String, Long>, modifier: Modifier = Modifier) {
    if (labels.isEmpty()) return
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        labels.forEach { LabelChip(it, colors[it]) }
    }
}

/** A body or comment written in markdown. */
@Composable
fun Markdown(text: String, modifier: Modifier = Modifier) {
    val blocks = remember(text) { parseMarkdown(text) }
    if (blocks.isEmpty()) return
    RenderBlocks(blocks, modifier.fillMaxWidth(), MaterialTheme.typography.bodyMedium)
}

/** The page couldn't be had: what is wrong, and Try again. */
@Composable
fun GhFailure(error: GithubException, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    val colors = NeoTheme.colors
    Column(
        modifier.fillMaxWidth().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(PhosphorIcons.Regular.WarningCircle, null, size = 32.dp, tint = colors.warning)
        Text(error.friendly, style = NeoTypography.BodySmall, color = colors.muted)
        Button(onClick = onRetry, size = ButtonSize.Small, variant = ButtonVariant.Surface) { Text("Try again") }
    }
}

/** A multi-line text field on a sunken ground; [minHeight] keeps a finger's room to type in. */
@Composable
fun GhField(
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    minHeight: Int = 48,
    singleLine: Boolean = false,
    keyboard: KeyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
) {
    var field by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    if (field.text != value) field = field.copy(text = value, selection = TextRange(value.length))
    GhField(field, { field = it; if (it.text != value) onChange(it.text) }, placeholder, modifier, minHeight, singleLine, keyboard)
}

/** GhField with the cursor in hand, for what reads the word at it (GhSuggestField). */
@Composable
fun GhField(
    value: TextFieldValue,
    onChange: (TextFieldValue) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    minHeight: Int = 48,
    singleLine: Boolean = false,
    keyboard: KeyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
) {
    val colors = NeoTheme.colors
    val style = NeoTypography.BodySmall.copy(fontFamily = NeoTheme.fontFamilies.sans, color = colors.text)
    BasicTextField(
        value = value,
        onValueChange = onChange,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = minHeight.dp)
            .clip(RoundedCornerShape(NeoRadius.Control))
            .background(colors.sunken)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        textStyle = style,
        singleLine = singleLine,
        cursorBrush = SolidColor(colors.accent),
        keyboardOptions = keyboard,
        decorationBox = { field ->
            Box {
                if (value.text.isEmpty()) Text(placeholder, style = style.copy(color = colors.faint))
                field()
            }
        },
    )
}

/** A small caps heading over a block of the page. */
@Composable
fun GhSection(title: String, modifier: Modifier = Modifier) {
    Text(
        title.uppercase(),
        modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 6.dp),
        style = NeoTypography.Label,
        color = NeoTheme.colors.muted,
    )
}
