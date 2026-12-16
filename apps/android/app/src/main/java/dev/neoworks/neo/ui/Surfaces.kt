// What the chat and neoui draw with, in the app's chrome: cards set off by their fill, no border;
// pill buttons, ink for the main one; fields on a soft fill. A card on a card takes the sheet's
// colour back, so nesting still reads.
package dev.neoworks.neo.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.neoworks.ui.Icon
import dev.neoworks.ui.NeoTheme
import dev.neoworks.ui.Text
import dev.neoworks.ui.tokens.NeoTypography

/** Whether what is drawn sits on a card already: then a card in it, or a field, takes the sheet's colour. */
val LocalOnCard = staticCompositionLocalOf { false }

/** A card's fill where it is drawn: set off from the sheet, or from the card it is in. */
@Composable
fun cardFill(): Color = if (LocalOnCard.current) sheetColor() else cardColor()

/** The corners of a block inside a card or the chat: code, output, a field. */
val INNER_RADIUS: Dp = 16.dp

/** Draws [content] as on a card, for [cardFill] inside it. */
@Composable
fun OnCard(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalOnCard provides !LocalOnCard.current, content = content)
}

enum class PillKind { Primary, Secondary, Danger, Ghost }

/**
 * A pill button: [PillKind.Primary] in ink, [PillKind.Secondary] on a card's fill, [PillKind.Danger]
 * on red's wash. Rounded as a pill on one line; a longer label wraps into a rounded box.
 */
@Composable
fun Pill(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: PillKind = PillKind.Secondary,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    trailing: ImageVector? = null,
    small: Boolean = false,
    maxLines: Int = 1,
) {
    val colors = NeoTheme.colors
    val (fill, ink) = when (kind) {
        PillKind.Primary -> colors.fill to colors.onFill
        PillKind.Secondary -> cardFill() to colors.text
        PillKind.Danger -> colors.dangerSoft to colors.danger
        PillKind.Ghost -> Color.Transparent to colors.text
    }
    val height = if (small) 36.dp else 44.dp
    val shape = RoundedCornerShape(height / 2)
    Row(
        modifier
            .heightIn(min = height)
            .then(if (enabled) Modifier.pressable(onClick, shape = shape) else Modifier.alpha(0.45f))
            .clip(shape)
            .background(fill)
            .padding(horizontal = if (small) 14.dp else 18.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        if (icon != null) Icon(icon, null, size = if (small) 14.dp else 16.dp, tint = ink)
        Text(
            label,
            style = (if (small) NeoTypography.BodySmall else NeoTypography.Body).copy(fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center),
            color = ink,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
        )
        if (trailing != null) Icon(trailing, null, size = 14.dp, tint = colors.muted)
    }
}

/** A text field on a soft fill, its placeholder faint inside it; [error] rings it red. */
@Composable
fun SoftField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    enabled: Boolean = true,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    error: Boolean = false,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
) {
    val colors = NeoTheme.colors
    val shape = RoundedCornerShape(INNER_RADIUS)
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(cardFill())
            .then(if (error) Modifier.border(1.5.dp, colors.danger, shape) else Modifier)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        enabled = enabled,
        textStyle = NeoTypography.Body.copy(fontFamily = NeoTheme.fontFamilies.sans, color = colors.text),
        cursorBrush = SolidColor(colors.text),
        singleLine = singleLine,
        minLines = minLines,
        maxLines = maxLines,
        visualTransformation = visualTransformation,
        keyboardOptions = keyboardOptions,
        decorationBox = { field ->
            Box {
                if (value.isEmpty() && placeholder != null) Text(placeholder, style = NeoTypography.Body, color = colors.faint)
                field()
            }
        },
    )
}
