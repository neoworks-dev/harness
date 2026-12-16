// Markdown blocks (TextComponent.blocks): paragraphs with styled spans and links, headings, lists,
// code, quotes, rules, tables and neoui fences.
package dev.neoworks.neo.ui.render

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Fill
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.fill.CheckSquare
import com.adamglin.phosphoricons.regular.Square
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import dev.neoworks.neo.protocol.Block
import dev.neoworks.neo.protocol.CodeBlock
import dev.neoworks.neo.protocol.HeadingBlock
import dev.neoworks.neo.protocol.ListBlock
import dev.neoworks.neo.protocol.NeoUiBlock
import dev.neoworks.neo.protocol.ParagraphBlock
import dev.neoworks.neo.protocol.QuoteBlock
import dev.neoworks.neo.protocol.RuleBlock
import dev.neoworks.neo.protocol.Span
import dev.neoworks.neo.protocol.TableBlock
import dev.neoworks.neo.protocol.UnknownBlock

@Composable
fun RenderBlocks(
    blocks: List<Block>,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodyMedium,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        blocks.forEach { RenderBlock(it, style) }
    }
}

@Composable
fun RenderBlock(block: Block, style: TextStyle = MaterialTheme.typography.bodyMedium) {
    when (block) {
        is ParagraphBlock -> SpansText(block.spans, style)
        is HeadingBlock -> {
            val heading = when (block.level) {
                1 -> MaterialTheme.typography.headlineSmall
                2 -> MaterialTheme.typography.titleLarge
                3 -> MaterialTheme.typography.titleMedium
                else -> MaterialTheme.typography.titleSmall
            }
            SpansText(block.spans, heading.copy(fontWeight = FontWeight.SemiBold))
        }
        is ListBlock -> ListView(block, style)
        is CodeBlock -> CodeBox(block.code, block.language)
        is QuoteBlock -> Row(Modifier.height(IntrinsicSize.Min)) {
            Box(Modifier.width(3.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outlineVariant))
            CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant) {
                RenderBlocks(block.blocks, Modifier.padding(start = 10.dp), style)
            }
        }
        is RuleBlock -> HorizontalDivider(Modifier.padding(vertical = 4.dp))
        is TableBlock -> TableBlockView(block, style)
        is NeoUiBlock -> RenderUiDoc(block.ui)
        is UnknownBlock -> Fallback("block", block.type)
    }
}

@Composable
private fun ListView(list: ListBlock, style: TextStyle) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        list.items.forEachIndexed { i, entry ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                when {
                    entry.checked != null -> Icon(
                        if (entry.checked == true) PhosphorIcons.Fill.CheckSquare else PhosphorIcons.Regular.Square,
                        if (entry.checked == true) "Done" else "Open",
                        Modifier.size(20.dp),
                        MaterialTheme.colorScheme.primary,
                    )
                    list.ordered -> Text("${(list.start ?: 1) + i}.", style = style)
                    else -> Text("•", Modifier.padding(horizontal = 4.dp), style = style)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    entry.blocks.forEach { RenderBlock(it, style) }
                }
            }
        }
    }
}

@Composable
private fun TableBlockView(table: TableBlock, style: TextStyle) {
    val columns = maxOf(table.header.size, table.rows.maxOfOrNull { it.size } ?: 0)
    if (columns == 0) return
    val widths = remember(table) {
        List(columns) { c ->
            val lengths = table.rows.map { it.getOrNull(c)?.spans?.plain()?.length ?: 0 } +
                (table.header.getOrNull(c)?.spans?.plain()?.length ?: 0)
            columnWidth(lengths.max())
        }
    }
    val header: (@Composable (Int) -> Unit)? = if (table.header.isEmpty()) {
        null
    } else {
        { c ->
            SpansText(
                table.header.getOrNull(c)?.spans.orEmpty(),
                style.copy(fontWeight = FontWeight.SemiBold, textAlign = textAlign(table.align?.getOrNull(c))),
            )
        }
    }
    GridTable(widths, table.rows.size, header = header) { r, c ->
        SpansText(
            table.rows[r].getOrNull(c)?.spans.orEmpty(),
            style.copy(textAlign = textAlign(table.align?.getOrNull(c))),
        )
    }
}

/** Spans as one text: bold, italic, code, strike, and links that open when tapped. */
@Composable
fun SpansText(spans: List<Span>, style: TextStyle, modifier: Modifier = Modifier) {
    val open = rememberUrlOpener()
    val linkColor = MaterialTheme.colorScheme.tertiary
    val codeBackground = MaterialTheme.colorScheme.surfaceContainerHighest
    val text = remember(spans, linkColor, codeBackground, open) { spansToText(spans, linkColor, codeBackground, open) }
    Text(text, modifier, style = style)
}

fun spansToText(spans: List<Span>, linkColor: Color, codeBackground: Color, open: (String) -> Unit): AnnotatedString =
    buildAnnotatedString {
        for (span in spans) {
            var look = SpanStyle()
            if (span.bold == true) look = look.copy(fontWeight = FontWeight.Bold)
            if (span.italic == true) look = look.copy(fontStyle = FontStyle.Italic)
            if (span.code == true) look = look.copy(fontFamily = FontFamily.Monospace, background = codeBackground)
            if (span.strike == true) look = look.copy(textDecoration = TextDecoration.LineThrough)
            val href = span.href
            if (href != null) {
                val linked = look.copy(
                    color = linkColor,
                    textDecoration = TextDecoration.combine(listOfNotNull(TextDecoration.Underline, look.textDecoration)),
                )
                val link = LinkAnnotation.Clickable(href, TextLinkStyles(style = linked)) { open(href) }
                withLink(link) { append(span.text) }
            } else {
                withStyle(look) { append(span.text) }
            }
        }
    }
