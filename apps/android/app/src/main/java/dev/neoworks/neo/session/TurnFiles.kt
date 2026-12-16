// A turn's changed files (the view's `f<seq>` card, see the daemon's turnFiles) drawn for a phone:
// a compact list, each file its name, folder, line counts and a small revert, instead of the
// generic rows of text and wide buttons it is made of. A file opens on its whole diff.
package dev.neoworks.neo.session

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.regular.ArrowCounterClockwise
import com.adamglin.phosphoricons.regular.Check
import dev.neoworks.neo.protocol.ButtonComponent
import dev.neoworks.neo.protocol.RowComponent
import dev.neoworks.neo.protocol.StackComponent
import dev.neoworks.neo.protocol.ViewItem
import dev.neoworks.neo.protocol.stringOrNull
import dev.neoworks.neo.ui.render.DiffViewer
import dev.neoworks.neo.ui.render.LocalOverlays
import dev.neoworks.neo.ui.render.RenderEnv
import dev.neoworks.neo.ui.render.plainText
import dev.neoworks.ui.Icon
import dev.neoworks.ui.NeoTheme
import dev.neoworks.ui.Text
import dev.neoworks.ui.tokens.NeoTypography
import kotlinx.serialization.json.JsonObject

/** One file of the card: its path, whether the turn made it, its counts, and its revert button. */
data class TurnFile(val path: String, val created: Boolean, val added: Int, val removed: Int, val revert: ButtonComponent)

/** The files of a turn's changed-files card; null for any other item. */
fun turnFilesOf(item: ViewItem): List<TurnFile>? {
    if (!Regex("^f\\d+$").matches(item.ref)) return null
    val rows = (item.component as? StackComponent)?.children ?: return null
    val files = rows.mapNotNull { row ->
        val cells = (row as? RowComponent)?.children ?: return@mapNotNull null
        val button = cells.filterIsInstance<ButtonComponent>().firstOrNull { it.action == "neo.revert" } ?: return@mapNotNull null
        val path = (button.args as? JsonObject)?.get("path").stringOrNull() ?: return@mapNotNull null
        val counts = cells.getOrNull(1)?.plainText().orEmpty()
        val added = Regex("\\+(\\d+)").find(counts)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val removed = Regex("[−-](\\d+)").find(counts)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        TurnFile(path, counts.startsWith("new"), added, removed, button)
    }
    return files.takeIf { it.isNotEmpty() }
}

@Composable
internal fun TurnFilesCard(files: List<TurnFile>, env: RenderEnv, loadFile: suspend (String) -> List<dev.neoworks.neo.protocol.DiffLine>?) {
    val colors = NeoTheme.colors
    val overlays = LocalOverlays.current
    val shape = RoundedCornerShape(dev.neoworks.neo.ui.INNER_RADIUS)
    Column(Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 8.dp).clip(shape).background(dev.neoworks.neo.ui.cardFill())) {
        files.forEachIndexed { i, file ->
            if (i > 0) Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp).heightIn(min = 1.dp, max = 1.dp).background(colors.line))
            var reverted by remember(file.path) { mutableStateOf(false) }
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable { overlays?.open { DiffViewer(file.path, emptyList(), loadFile, overlays::close) } }
                    .padding(start = 12.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                    Text(
                        file.path.substringAfterLast('/'),
                        style = NeoTypography.BodySmall.copy(fontFamily = NeoTheme.fontFamilies.mono, fontWeight = FontWeight.Medium),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    folderOf(file.path)?.let {
                        Text(it, style = NeoTypography.Caption, color = colors.faint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (file.created) Text("new", style = NeoTypography.Caption, color = colors.success)
                if (file.added > 0) Text("+${file.added}", style = NeoTypography.Caption, color = colors.success)
                if (file.removed > 0) Text("−${file.removed}", style = NeoTypography.Caption, color = colors.danger)
                // Small, off to the side: putting a file back is the rare thing here.
                Box(
                    Modifier.size(40.dp).clip(CircleShape).clickable(enabled = !reverted, onClickLabel = "Revert ${file.path}") {
                        reverted = true
                        env.press(file.revert.action, file.revert.args)
                    },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (reverted) PhosphorIcons.Regular.Check else PhosphorIcons.Regular.ArrowCounterClockwise,
                        if (reverted) "Reverted" else "Revert",
                        size = 16.dp,
                        tint = if (reverted) colors.success else colors.muted,
                    )
                }
            }
        }
    }
}

/** The last two folders of a path, `…/neo/session`; null for a bare name. */
fun folderOf(path: String): String? {
    val parts = path.split('/').filter { it.isNotEmpty() }.dropLast(1)
    if (parts.isEmpty()) return null
    return if (parts.size <= 2) parts.joinToString("/") else "…/" + parts.takeLast(2).joinToString("/")
}
