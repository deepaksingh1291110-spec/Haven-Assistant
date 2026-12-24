package com.haven.assistant.chat.markdown

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** The text styles and colors the blocks share. */
private class Look(
    val color: Color,
    val body: TextStyle,
    val headings: List<TextStyle>,
    val code: TextStyle,
    val label: TextStyle,
    val table: TextStyle,
    val codeText: Color,
    val codeBackground: Color,
    val faded: Color,
    val quoteBar: Color,
    val line: Color,
    val tableHeader: Color,
    val inline: InlineColors,
)

/** Draws [text] as Markdown. Works on a reply that is still arriving. */
@Composable
fun MarkdownText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onSurface,
    style: TextStyle = MaterialTheme.typography.bodyLarge,
) {
    val scheme = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val look = Look(
        color = color,
        body = style,
        headings = listOf(type.titleLarge, type.titleMedium, type.titleSmall)
            .map { it.copy(fontWeight = FontWeight.Bold) },
        code = type.bodyMedium.copy(fontFamily = FontFamily.Monospace),
        label = type.labelSmall,
        table = type.bodyMedium,
        codeText = scheme.onSurface,
        // Darker than surfaceVariant, so a code block stands out inside a bubble.
        codeBackground = lerp(scheme.surfaceVariant, Color.Black, 0.3f),
        faded = scheme.onSurfaceVariant.copy(alpha = 0.7f),
        quoteBar = scheme.primary.copy(alpha = 0.6f),
        line = scheme.outlineVariant,
        tableHeader = scheme.surfaceVariant,
        inline = InlineColors(
            codeBackground = scheme.surfaceVariant,
            codeText = scheme.onSurfaceVariant,
            link = scheme.primary,
        ),
    )
    val blocks = remember(text) { MarkdownBlockParser.parse(text) }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        blocks.forEach { Block(it, look) }
    }
}

@Composable
private fun Block(block: MarkdownBlock, look: Look) {
    when (block) {
        is MarkdownBlock.Heading -> InlineText(
            text = block.text,
            look = look,
            // Levels 3 to 6 look the same.
            style = look.headings[(block.level - 1).coerceIn(0, 2)],
            modifier = Modifier.fillMaxWidth(),
        )
        is MarkdownBlock.Paragraph ->
            InlineText(block.text, look, modifier = Modifier.fillMaxWidth())
        is MarkdownBlock.Bullet ->
            ListRow(block.level, if (block.level == 0) "•" else "◦", block.text, look)
        is MarkdownBlock.Numbered -> ListRow(block.level, block.number, block.text, look)
        is MarkdownBlock.Code -> CodeBlock(block.language, block.code, look)
        is MarkdownBlock.Quote -> Quote(block.text, look)
        is MarkdownBlock.Math -> MathBlock(block.latex, look)
        is MarkdownBlock.Table -> Table(block, look)
        MarkdownBlock.Rule -> HorizontalDivider(
            modifier = Modifier.padding(vertical = 4.dp),
            thickness = 1.dp,
            color = look.line,
        )
    }
}

@Composable
private fun InlineText(
    text: String,
    look: Look,
    modifier: Modifier = Modifier,
    style: TextStyle = look.body,
    color: Color = look.color,
    align: TextAlign = TextAlign.Start,
) {
    val styled = remember(text, look.inline) { MarkdownInlineParser.parse(text, look.inline) }
    Text(text = styled, modifier = modifier, style = style, color = color, textAlign = align)
}

@Composable
private fun ListRow(level: Int, marker: String, text: String, look: Look) {
    Row(modifier = Modifier.fillMaxWidth().padding(start = (16 * level).dp)) {
        // A minimum width, not a fixed one, so numbers are not cut off with large fonts.
        Text(
            text = marker,
            modifier = Modifier.widthIn(min = 16.dp).padding(end = 6.dp),
            style = look.body,
            color = look.color,
            softWrap = false,
        )
        InlineText(text, look, modifier = Modifier.weight(1f))
    }
}

/** Long lines scroll sideways instead of wrapping. */
@Composable
private fun CodeBlock(language: String, code: String, look: Look) {
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(look.codeBackground)
            .padding(12.dp),
    ) {
        // Keeps these two words out of a text selection.
        DisableSelection {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(text = language, style = look.label, color = look.faded)
                Text(
                    text = if (copied) "Copied" else "Copy",
                    style = look.label,
                    color = look.faded,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable {
                            clipboard.setText(AnnotatedString(code))
                            copied = true
                        }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                )
            }
        }
        Text(
            text = code,
            modifier = Modifier.padding(top = 4.dp).horizontalScroll(rememberScrollState()),
            style = look.code,
            color = look.codeText,
            softWrap = false,
        )
    }
}

@Composable
private fun Quote(text: String, look: Look) {
    // The minimum intrinsic height makes the bar as tall as the text.
    Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .fillMaxHeight()
                .background(look.quoteBar, RoundedCornerShape(2.dp)),
        )
        Spacer(modifier = Modifier.width(10.dp))
        InlineText(
            text = text,
            look = look,
            modifier = Modifier.weight(1f),
            color = look.color.copy(alpha = 0.75f),
        )
    }
}

/** A centered formula. A wide one scrolls sideways. */
@Composable
private fun MathBlock(latex: String, look: Look) {
    val formula = remember(latex) { latexToAnnotated(latex) }
    Box(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = formula,
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            style = look.body,
            color = look.color,
            textAlign = TextAlign.Center,
            softWrap = false,
        )
    }
}

/** Columns have fixed widths, so a wide table scrolls sideways. */
@Composable
private fun Table(table: MarkdownBlock.Table, look: Look) {
    // About 7 dp for each character of the longest cell.
    val widths = remember(table) {
        table.header.indices.map { column ->
            val longest = (table.rows + listOf(table.header)).maxOf { it[column].length }
            (longest * 7 + 24).coerceIn(72, 240).dp
        }
    }
    // All the columns, and the 1 dp lines between them.
    val total = widths.fold((widths.size - 1).dp) { sum, width -> sum + width }
    val shape = RoundedCornerShape(8.dp)

    Box(modifier = Modifier.clip(shape).border(1.dp, look.line, shape)) {
        Column(modifier = Modifier.horizontalScroll(rememberScrollState())) {
            val header = look.table.copy(fontWeight = FontWeight.Bold)
            TableRow(table.header, table.aligns, widths, header, look.tableHeader, look)
            table.rows.forEach { row ->
                Box(modifier = Modifier.width(total).height(1.dp).background(look.line))
                TableRow(row, table.aligns, widths, look.table, Color.Transparent, look)
            }
        }
    }
}

@Composable
private fun TableRow(
    cells: List<String>,
    aligns: List<CellAlign>,
    widths: List<Dp>,
    style: TextStyle,
    background: Color,
    look: Look,
) {
    Row(modifier = Modifier.height(IntrinsicSize.Min).background(background)) {
        widths.forEachIndexed { column, width ->
            if (column > 0) {
                Box(modifier = Modifier.width(1.dp).fillMaxHeight().background(look.line))
            }
            Box(modifier = Modifier.width(width).padding(horizontal = 10.dp, vertical = 6.dp)) {
                InlineText(
                    text = cells[column],
                    look = look,
                    modifier = Modifier.fillMaxWidth(),
                    style = style,
                    align = when (aligns[column]) {
                        CellAlign.LEFT -> TextAlign.Start
                        CellAlign.CENTER -> TextAlign.Center
                        CellAlign.RIGHT -> TextAlign.End
                    },
                )
            }
        }
    }
}
