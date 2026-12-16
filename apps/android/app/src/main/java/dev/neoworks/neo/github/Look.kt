// What the GitHub pages draw their rows and tabs with, in the app's chrome (ui/Chrome.kt): cards
// on the page's sheet that give under the finger, and a pill of tabs.
package dev.neoworks.neo.github

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.neoworks.neo.ui.CARD_RADIUS
import dev.neoworks.neo.ui.cardColor
import dev.neoworks.neo.ui.pressable
import dev.neoworks.neo.ui.sheetColor
import dev.neoworks.ui.NeoTheme
import dev.neoworks.ui.Text
import dev.neoworks.ui.tokens.NeoTypography

/**
 * A card on a GitHub page's sheet. With [onClick] it gives under the finger ([onLongClick] adds a
 * long press); [tint] washes over the card's colour, for a picked one.
 */
@Composable
fun GhCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    tint: Color = Color.Transparent,
    content: @Composable BoxScope.() -> Unit,
) {
    val shape = RoundedCornerShape(CARD_RADIUS)
    Box(
        modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.pressable(onClick, onLongClick, shape) else Modifier)
            .clip(shape)
            .background(cardColor())
            .background(tint),
        content = content,
    )
}

/** Tabs as a pill: the picked one is lifted onto the sheet's colour. */
@Composable
fun Segments(labels: List<String>, picked: Int, onPick: (Int) -> Unit, modifier: Modifier = Modifier) {
    val colors = NeoTheme.colors
    Row(modifier.fillMaxWidth().clip(CircleShape).background(cardColor()).padding(4.dp)) {
        labels.forEachIndexed { i, label ->
            val on = i == picked
            Box(
                Modifier
                    .weight(1f)
                    .height(40.dp)
                    .pressable({ onPick(i) }, shape = CircleShape)
                    .clip(CircleShape)
                    .background(if (on) sheetColor() else Color.Transparent)
                    .semantics {
                        role = Role.Tab
                        selected = on
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    style = NeoTypography.BodySmall.copy(fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium),
                    color = if (on) colors.text else colors.muted,
                    maxLines = 1,
                )
            }
        }
    }
}
