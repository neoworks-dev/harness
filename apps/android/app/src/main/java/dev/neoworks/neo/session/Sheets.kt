// The chat's changes sheet: every file the chat changed, over all of it (the daemon reads the whole
// log: session.changes), one clean list with how much each changed. A file opens full screen as
// its whole self, from the chat's first version of it to its last, the changes marked
// (session.change).
package dev.neoworks.neo.session

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.regular.CaretRight
import com.adamglin.phosphoricons.regular.FileMinus
import com.adamglin.phosphoricons.regular.FilePlus
import com.adamglin.phosphoricons.regular.FileText
import dev.neoworks.neo.protocol.DiffLine
import dev.neoworks.neo.protocol.SessionChange
import dev.neoworks.neo.sessions.shortPath
import dev.neoworks.neo.ui.render.DiffViewer
import dev.neoworks.ui.Icon
import dev.neoworks.ui.LoadingSpinner
import dev.neoworks.ui.NeoTheme
import dev.neoworks.ui.Text
import dev.neoworks.ui.tokens.NeoTypography

/**
 * The files the chat changed. [load] asks the daemon for them (again when [version] changes, as
 * edits keep coming), [loadFile] for one file's whole diff when it is opened.
 */
@Composable
fun ChangesSheet(version: Any?, load: suspend () -> List<SessionChange>?, loadFile: suspend (String) -> List<DiffLine>?) {
    val colors = NeoTheme.colors
    var files by remember { mutableStateOf<List<SessionChange>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(version) {
        val got = load()
        if (got != null) {
            files = got
            failed = false
        } else if (files == null) {
            failed = true
        }
    }
    val list = remember(files) { files?.let(::changeList) }
    Column(
        Modifier.fillMaxWidth().heightIn(min = 160.dp).verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f)) {
                Text("Changes", style = NeoTypography.Title.copy(fontWeight = FontWeight.Medium))
                if (list != null && list.rows.isNotEmpty()) {
                    val count = list.rows.size
                    Text(
                        (if (count == 1) "1 file" else "$count files") + if (list.root.isNotEmpty()) " in ${shortPath(list.root)}" else "",
                        style = NeoTypography.Caption,
                        color = colors.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (list != null && list.rows.isNotEmpty()) Counts(list.added, list.removed, big = true)
        }
        when {
            list == null && failed -> Note("The changes couldn't be loaded.")
            list == null -> Box(Modifier.fillMaxWidth().padding(vertical = 24.dp), contentAlignment = Alignment.Center) {
                LoadingSpinner(size = 20.dp, color = colors.muted)
            }
            list.rows.isEmpty() -> Note("This chat hasn't changed any files.")
            else -> {
                val shape = RoundedCornerShape(14.dp)
                Column(Modifier.fillMaxWidth().clip(shape).background(colors.surface).border(1.dp, colors.line, shape)) {
                    list.rows.forEachIndexed { i, row ->
                        if (i > 0) Box(Modifier.fillMaxWidth().padding(start = 46.dp).height(1.dp).background(colors.line))
                        ChangeRowView(row) { open = row.change.path }
                    }
                }
            }
        }
    }
    open?.let { path -> DiffViewer(path, emptyList(), loadFile) { open = null } }
}

@Composable
private fun Note(text: String) {
    Text(text, Modifier.padding(horizontal = 4.dp, vertical = 8.dp), style = NeoTypography.BodySmall, color = NeoTheme.colors.muted)
}

@Composable
private fun ChangeRowView(row: ChangeRow, onClick: () -> Unit) {
    val colors = NeoTheme.colors
    val change = row.change
    val (icon, tint) = when {
        change.deleted -> PhosphorIcons.Regular.FileMinus to colors.danger
        change.created -> PhosphorIcons.Regular.FilePlus to colors.success
        else -> PhosphorIcons.Regular.FileText to colors.faint
    }
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 14.dp, end = 10.dp, top = 11.dp, bottom = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, null, size = 20.dp, tint = tint)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                row.name,
                style = NeoTypography.BodySmall.copy(fontFamily = NeoTheme.fontFamilies.mono, fontWeight = FontWeight.Medium),
                color = if (change.deleted) colors.muted else colors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (row.folder.isNotEmpty()) {
                Text(row.folder, style = NeoTypography.Caption, color = colors.faint, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            ChangeBar(row, Modifier.padding(top = 4.dp))
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Counts(change.added, change.removed)
            val tag = if (change.deleted) "deleted" else if (change.created) "new" else null
            if (tag != null) Text(tag, style = NeoTypography.Caption, color = tint)
        }
        Icon(PhosphorIcons.Regular.CaretRight, null, size = 14.dp, tint = colors.faint)
    }
}

/** How much the file changed beside the biggest change: green for what was added, red for what was taken out. */
@Composable
private fun ChangeBar(row: ChangeRow, modifier: Modifier = Modifier) {
    val colors = NeoTheme.colors
    val track = RoundedCornerShape(2.dp)
    Row(modifier.fillMaxWidth().height(3.dp).clip(track).background(colors.sunken)) {
        Segment(row.addedShare, colors.success)
        Segment(row.removedShare, colors.danger)
        // The rest of the track stays as it is.
        val rest = 1f - row.addedShare - row.removedShare
        if (rest > 0f) Box(Modifier.weight(rest))
    }
}

@Composable
private fun RowScope.Segment(share: Float, color: Color) {
    if (share > 0f) Box(Modifier.weight(share).height(3.dp).background(color))
}

@Composable
private fun Counts(added: Int, removed: Int, big: Boolean = false) {
    val style = (if (big) NeoTypography.BodySmall else NeoTypography.Caption).copy(fontWeight = FontWeight.Medium)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("+$added", style = style, color = NeoTheme.colors.success)
        Text("−$removed", style = style, color = NeoTheme.colors.danger)
    }
}
