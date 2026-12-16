// neoui's Dev components drawn natively, the way a developer reads them: a file tree with its
// changes, a place in the code, a commit, a test run, a stack trace, an issue or pull request,
// CI checks and a timeline. Diff and CommandOutput live with the rest in NeoUi.kt and Code.kt.
package dev.neoworks.neo.ui.render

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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Fill
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.fill.CheckCircle
import com.adamglin.phosphoricons.fill.MinusCircle
import com.adamglin.phosphoricons.fill.XCircle
import com.adamglin.phosphoricons.regular.ChatCircle
import com.adamglin.phosphoricons.regular.Circle
import com.adamglin.phosphoricons.regular.CircleDashed
import com.adamglin.phosphoricons.regular.FolderSimple
import com.adamglin.phosphoricons.regular.GitCommit
import com.adamglin.phosphoricons.regular.GitMerge
import com.adamglin.phosphoricons.regular.GitPullRequest
import dev.neoworks.neo.protocol.UiNode
import dev.neoworks.neo.ui.toneColor
import dev.neoworks.ui.NeoTheme

// ---- Shared bits ----------------------------------------------------------------------------

@Composable
private fun mono() = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)

@Composable
private fun Muted(text: String, modifier: Modifier = Modifier, maxLines: Int = 1) {
    Text(
        text,
        modifier,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
    )
}

/** +added −removed, each only when there is some. */
@Composable
private fun LineCounts(added: Double?, removed: Double?) {
    val colors = NeoTheme.colors
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        added?.takeIf { it > 0 }?.let { Text("+${it.toInt()}", style = mono(), color = colors.success) }
        removed?.takeIf { it > 0 }?.let { Text("−${it.toInt()}", style = mono(), color = colors.danger) }
    }
}

/** A status as an icon and its color: passed, failed, skipped, else pending. */
@Composable
private fun statusMark(status: String?): Pair<ImageVector, Color> {
    val colors = NeoTheme.colors
    return when (status) {
        "passed" -> PhosphorIcons.Fill.CheckCircle to colors.success
        "failed" -> PhosphorIcons.Fill.XCircle to colors.danger
        "skipped" -> PhosphorIcons.Fill.MinusCircle to colors.faint
        else -> PhosphorIcons.Regular.CircleDashed to colors.warning
    }
}

/** Opens [url] on tap when there is one. */
@Composable
private fun Modifier.opens(url: String?): Modifier {
    if (url == null) return this
    val open = rememberUrlOpener()
    return clickable { open(url) }
}

@Composable
private fun Framed(modifier: Modifier, content: @Composable () -> Unit) {
    Surface(
        modifier.fillMaxWidth(),
        shape = RoundedCornerShape(dev.neoworks.neo.ui.INNER_RADIUS),
        color = dev.neoworks.neo.ui.cardFill(),
    ) { Box(Modifier.padding(14.dp)) { content() } }
}

// ---- FileTree -------------------------------------------------------------------------------

/** A directory of the tree: its own files and its subdirectories, by name. */
private class Dir(val name: String) {
    val dirs = LinkedHashMap<String, Dir>()
    val files = ArrayList<UiNode>()
}

/** Files into directories; a directory with one subdirectory and no files joins it (`apps/android`). */
private fun treeOf(files: List<UiNode>): Dir {
    val root = Dir("")
    for (file in files) {
        val parts = file.str("path").orEmpty().split('/').filter { it.isNotEmpty() }
        var dir = root
        for (part in parts.dropLast(1)) dir = dir.dirs.getOrPut(part) { Dir(part) }
        dir.files += file
    }
    fun squash(dir: Dir): Dir {
        var d = dir
        var name = d.name
        while (d.files.isEmpty() && d.dirs.size == 1) {
            d = d.dirs.values.first()
            name = if (name.isEmpty()) d.name else "$name/${d.name}"
        }
        return Dir(name).also { out ->
            d.dirs.values.forEach { out.dirs[it.name] = squash(it) }
            out.files += d.files
        }
    }
    return Dir("").also { out ->
        root.dirs.values.forEach { val s = squash(it); out.dirs[s.name] = s }
        out.files += root.files
    }
}

@Composable
internal fun FileTreeView(node: UiNode, modifier: Modifier, files: List<UiNode> = remember(node) { node.nodes("files") }) {
    val tree = remember(files) { treeOf(files) }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) { DirRows(tree, 0) }
}

@Composable
private fun DirRows(dir: Dir, depth: Int) {
    val indent = Modifier.padding(start = (depth * 14).dp)
    dir.dirs.values.forEach { sub ->
        Row(indent.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(PhosphorIcons.Regular.FolderSimple, null, Modifier.size(14.dp), MaterialTheme.colorScheme.onSurfaceVariant)
            Text("${sub.name}/", style = mono(), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        DirRows(sub, depth + 1)
    }
    dir.files.forEach { FileLine(it, indent) }
}

@Composable
private fun FileLine(file: UiNode, modifier: Modifier) {
    val colors = NeoTheme.colors
    val status = file.str("status")
    val (letter, color) = when (status) {
        "added" -> "A" to colors.success
        "deleted" -> "D" to colors.danger
        "modified" -> "M" to colors.warning
        "renamed" -> "R" to colors.info
        "untracked" -> "U" to colors.faint
        else -> " " to colors.faint
    }
    Column(modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(letter, Modifier.width(14.dp), style = mono(), color = color, fontWeight = FontWeight.Bold)
            Text(
                file.str("path").orEmpty().substringAfterLast('/'),
                Modifier.weight(1f),
                style = mono(),
                color = if (status == "deleted") colors.muted else LocalContentColor.current,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            LineCounts(file.num("added"), file.num("removed"))
        }
        file.str("note")?.let { Muted(it, Modifier.padding(start = 20.dp), maxLines = 2) }
    }
}

// ---- CodeRef, Commit ------------------------------------------------------------------------

@Composable
internal fun CodeRefView(node: UiNode, modifier: Modifier) {
    val line = node.num("line")?.toInt()
    Framed(modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                node.str("path").orEmpty() + (line?.let { ":$it" } ?: ""),
                style = mono(),
                color = NeoTheme.colors.accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            node.str("text")?.let {
                Text(it, Modifier.horizontalScroll(rememberScrollState()), style = mono(), softWrap = false)
            }
        }
    }
}

@Composable
internal fun CommitView(node: UiNode, modifier: Modifier) {
    val files = node.num("files")?.toInt()
    val meta = listOfNotNull(
        node.str("author"),
        node.str("date"),
        files?.let { if (it == 1) "1 file" else "$it files" },
    ).joinToString(" · ")
    Row(
        modifier.fillMaxWidth().opens(node.str("url")).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(PhosphorIcons.Regular.GitCommit, null, Modifier.size(18.dp), MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f)) {
            Text(node.str("title").orEmpty(), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(node.str("sha").orEmpty().take(7), style = mono(), color = NeoTheme.colors.accent)
                if (meta.isNotEmpty()) Muted(meta, Modifier.weight(1f, fill = false))
            }
        }
        LineCounts(node.num("added"), node.num("removed"))
    }
}

// ---- TestRun, StackTrace --------------------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TestRunView(node: UiNode, modifier: Modifier) {
    val tests = remember(node) { node.nodes("tests") }
    val failed = node.num("failed")?.toInt() ?: 0
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            node.str("name")?.let { Text(it, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold) }
            node.num("passed")?.let { Tag("${it.toInt()} passed", "success") }
            if (failed > 0) Tag("$failed failed", "danger")
            node.num("skipped")?.takeIf { it > 0 }?.let { Tag("${it.toInt()} skipped", "muted") }
            node.str("duration")?.let { Muted(it) }
        }
        tests.forEach { TestRow(it) }
    }
}

@Composable
internal fun TestRow(node: UiNode, modifier: Modifier = Modifier) {
    val status = node.str("status")
    val (icon, color) = statusMark(status ?: "passed")
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(icon, status, Modifier.size(16.dp), color)
            Text(node.str("name").orEmpty(), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            node.str("duration")?.let { Muted(it) }
        }
        node.str("message")?.takeIf { it.isNotBlank() }?.let { message ->
            Framed(Modifier.padding(start = 24.dp)) {
                Text(
                    tailLines(message, 40).first,
                    Modifier.horizontalScroll(rememberScrollState()),
                    style = mono(),
                    color = if (status == "failed") NeoTheme.colors.danger else LocalContentColor.current,
                    softWrap = false,
                )
            }
        }
    }
}

@Composable
internal fun StackTraceView(node: UiNode, modifier: Modifier) {
    val frames = remember(node) { node.nodes("frames") }
    Framed(modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                listOfNotNull(node.str("kind"), node.str("message")).joinToString(": "),
                style = mono(),
                color = NeoTheme.colors.danger,
                fontWeight = FontWeight.SemiBold,
            )
            frames.forEach { FrameRow(it) }
        }
    }
}

@Composable
internal fun FrameRow(node: UiNode, modifier: Modifier = Modifier) {
    val line = node.num("line")?.toInt()
    Column(modifier.padding(start = 8.dp)) {
        node.str("name")?.let { Text(it, style = mono(), maxLines = 1, overflow = TextOverflow.Ellipsis) }
        Text(
            node.str("path").orEmpty() + (line?.let { ":$it" } ?: ""),
            style = mono(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

// ---- Issue, PullRequest, Checks -------------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GithubItemView(node: UiNode, modifier: Modifier) {
    val colors = NeoTheme.colors
    val pr = node.component == "PullRequest"
    val state = node.str("state") ?: "open"
    val merged = Color(0xFF8957E5)
    val (icon, color) = when {
        pr && state == "merged" -> PhosphorIcons.Regular.GitMerge to merged
        pr && state == "draft" -> PhosphorIcons.Regular.GitPullRequest to colors.faint
        pr && state == "closed" -> PhosphorIcons.Regular.GitPullRequest to colors.danger
        pr -> PhosphorIcons.Regular.GitPullRequest to colors.success
        state == "closed" -> PhosphorIcons.Fill.CheckCircle to merged
        else -> PhosphorIcons.Regular.Circle to colors.success
    }
    val number = node.num("number")?.toInt()
    val meta = listOfNotNull(
        node.str("repo"),
        number?.let { "#$it" },
        node.str("author"),
        if (pr) node.str("branch")?.let { b -> node.str("base")?.let { "$b → $it" } ?: b } else null,
    ).joinToString(" · ")
    Row(
        modifier.fillMaxWidth().opens(node.str("url")).padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(icon, state, Modifier.padding(top = 2.dp).size(18.dp), color)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(node.str("title").orEmpty(), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (meta.isNotEmpty()) Muted(meta)
            val labels = node.strings("labels")
            val checks = node.str("checks")
            val review = node.str("review")
            if (labels.isNotEmpty() || checks != null || review != null) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    checks?.let { Tag("checks $it", if (it == "passing") "success" else if (it == "failing") "danger" else "muted") }
                    review?.let {
                        val label = if (it == "changes") "changes requested" else if (it == "approved") "approved" else "review pending"
                        Tag(label, if (it == "approved") "success" else if (it == "changes") "danger" else "muted")
                    }
                    labels.forEach { Tag(it, "muted") }
                }
            }
        }
        Column(horizontalAlignment = Alignment.End) {
            node.num("comments")?.takeIf { it > 0 }?.let {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    Icon(PhosphorIcons.Regular.ChatCircle, "Comments", Modifier.size(14.dp), MaterialTheme.colorScheme.onSurfaceVariant)
                    Muted(it.toInt().toString())
                }
            }
            LineCounts(node.num("added"), node.num("removed"))
        }
    }
}

@Composable
internal fun ChecksView(node: UiNode, modifier: Modifier) {
    val checks = remember(node) { node.nodes("checks") }
    Column(modifier.fillMaxWidth()) {
        checks.forEachIndexed { i, check ->
            if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            CheckRow(check)
        }
    }
}

@Composable
internal fun CheckRow(node: UiNode, modifier: Modifier = Modifier) {
    val status = node.str("status")
    val (icon, color) = statusMark(status)
    Row(
        modifier.fillMaxWidth().opens(node.str("url")).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(icon, status ?: "pending", Modifier.size(16.dp), color)
        Text(node.str("name").orEmpty(), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        node.str("duration")?.let { Muted(it) }
    }
}

// ---- Timeline -------------------------------------------------------------------------------

@Composable
internal fun TimelineView(node: UiNode, modifier: Modifier, items: List<UiNode> = remember(node) { node.nodes("items") }) {
    val line = MaterialTheme.colorScheme.outlineVariant
    Column(modifier.fillMaxWidth()) {
        items.forEachIndexed { i, item ->
            val dot = toneColor(item.str("tone")) ?: MaterialTheme.colorScheme.onSurfaceVariant
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.width(10.dp).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.padding(top = 5.dp).size(10.dp).background(dot, CircleShape))
                    if (i < items.lastIndex) Box(Modifier.width(1.5.dp).weight(1f).background(line))
                }
                Column(Modifier.weight(1f).padding(bottom = 12.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(item.str("title").orEmpty(), Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        item.str("time")?.let { Muted(it) }
                    }
                    item.str("detail")?.let { Muted(it, maxLines = 3) }
                }
            }
        }
    }
}
