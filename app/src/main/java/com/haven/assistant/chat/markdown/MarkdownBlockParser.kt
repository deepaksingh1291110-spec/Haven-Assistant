package com.haven.assistant.chat.markdown

/**
 * One block of a Markdown reply. Its text still has to go through the inline parser,
 * except for code and math, which are kept exactly as written.
 */
internal sealed interface MarkdownBlock {
    data class Heading(val level: Int, val text: String) : MarkdownBlock
    data class Paragraph(val text: String) : MarkdownBlock

    /** [level] is the nesting depth, 0 to 3. */
    data class Bullet(val level: Int, val text: String) : MarkdownBlock

    /** [number] is what was written, with its mark, such as "1." or "2)". */
    data class Numbered(val level: Int, val number: String, val text: String) : MarkdownBlock

    data class Code(val language: String, val code: String) : MarkdownBlock
    data class Quote(val text: String) : MarkdownBlock

    /** A formula on its own lines, as raw LaTeX. */
    data class Math(val latex: String) : MarkdownBlock

    /** Every row has exactly as many cells as [header]. */
    data class Table(
        val header: List<String>,
        val aligns: List<CellAlign>,
        val rows: List<List<String>>,
    ) : MarkdownBlock

    object Rule : MarkdownBlock
}

internal enum class CellAlign { LEFT, CENTER, RIGHT }

/**
 * Splits text into blocks, line by line. Has no Android code. Text that is still
 * arriving is handled: an unclosed code block runs to the end.
 */
internal object MarkdownBlockParser {

    private const val MAX_MATH_LINES = 30
    private const val MAX_COLUMNS = 30
    private const val MAX_LEVEL = 3

    private class Fence(val char: Char, val length: Int, val language: String)
    private class FoundMath(val latex: String, val nextIndex: Int)

    /** Never throws. If something goes wrong, the text is shown as it is. */
    fun parse(raw: String): List<MarkdownBlock> = try {
        parseLines(raw.replace("\r\n", "\n").replace('\r', '\n').split('\n'))
    } catch (e: Exception) {
        listOf(MarkdownBlock.Paragraph(raw))
    }

    private fun parseLines(lines: List<String>): List<MarkdownBlock> {
        val blocks = mutableListOf<MarkdownBlock>()
        val paragraph = mutableListOf<String>()
        // True after a list item, so an indented line can continue it.
        var inItem = false

        fun flush() {
            if (paragraph.isNotEmpty()) {
                blocks.add(MarkdownBlock.Paragraph(paragraph.joinToString("\n")))
                paragraph.clear()
            }
        }

        fun add(block: MarkdownBlock) {
            flush()
            blocks.add(block)
            inItem = block is MarkdownBlock.Bullet || block is MarkdownBlock.Numbered
        }

        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trim()

            if (trimmed.isEmpty()) {
                flush()
                inItem = false
                i++
                continue
            }

            val fence = fenceAt(trimmed)
            if (fence != null) {
                val indent = line.length - line.trimStart().length
                val code = mutableListOf<String>()
                i++
                while (i < lines.size && !closes(lines[i].trim(), fence)) {
                    code.add(dropIndent(lines[i], indent))
                    i++
                }
                i++ // the closing line
                add(MarkdownBlock.Code(fence.language, code.joinToString("\n").trimEnd('\n')))
                continue
            }

            val math = mathAt(lines, i)
            if (math != null) {
                add(MarkdownBlock.Math(math.latex))
                i = math.nextIndex
                continue
            }

            val heading = headingAt(trimmed)
            if (heading != null) {
                add(heading)
                i++
                continue
            }

            // Checked before lists, because "- - -" also looks like a bullet.
            if (isRule(trimmed)) {
                add(MarkdownBlock.Rule)
                i++
                continue
            }

            if (trimmed.startsWith(">")) {
                val quote = mutableListOf<String>()
                while (i < lines.size && lines[i].trim().startsWith(">")) {
                    quote.add(lines[i].trim().drop(1).trim())
                    i++
                }
                add(MarkdownBlock.Quote(quote.joinToString("\n").trim()))
                continue
            }

            val width = indentWidth(line)
            val item = listItem(trimmed, level = minOf(width / 2, MAX_LEVEL))
            if (item != null) {
                add(item)
                i++
                continue
            }

            val header = tableHeader(trimmed, lines.getOrNull(i + 1)?.trim())
            if (header != null) {
                val aligns = splitRow(lines[i + 1].trim()).map { alignOf(it) }
                val rows = mutableListOf<List<String>>()
                i += 2
                while (i < lines.size && '|' in lines[i]) {
                    val cells = splitRow(lines[i].trim())
                    rows.add(List(header.size) { cells.getOrElse(it) { "" } })
                    i++
                }
                add(MarkdownBlock.Table(header, aligns, rows))
                continue
            }

            if (inItem && paragraph.isEmpty() && width >= 2) {
                val continued = when (val last = blocks.lastOrNull()) {
                    is MarkdownBlock.Bullet -> last.copy(text = join(last.text, trimmed))
                    is MarkdownBlock.Numbered -> last.copy(text = join(last.text, trimmed))
                    else -> null
                }
                if (continued != null) {
                    blocks[blocks.lastIndex] = continued
                    i++
                    continue
                }
            }

            paragraph.add(trimmed)
            inItem = false
            i++
        }
        flush()
        return blocks
    }

    /** Three or more ` or ~, with an optional language name. */
    private fun fenceAt(trimmed: String): Fence? {
        val char = trimmed.first()
        if (char != '`' && char != '~') return null
        val length = trimmed.takeWhile { it == char }.length
        if (length < 3) return null
        val info = trimmed.drop(length).trim()
        // "```code``` text" on one line is inline code.
        if (char == '`' && '`' in info) return null
        return Fence(char, length, info.takeWhile { !it.isWhitespace() })
    }

    private fun closes(trimmed: String, fence: Fence): Boolean =
        trimmed.length >= fence.length && trimmed.all { it == fence.char }

    private fun dropIndent(line: String, indent: Int): String {
        var start = 0
        while (start < indent && start < line.length && line[start].isWhitespace()) start++
        return line.substring(start)
    }

    /**
     * A `$$ … $$` or `\[ … \]` formula that fills whole lines. Null if it is not closed
     * yet, or if text follows it, which makes it part of a sentence.
     */
    private fun mathAt(lines: List<String>, start: Int): FoundMath? {
        val first = lines[start].trim()
        val (open, close) = when {
            first.startsWith("$$") -> "$$" to "$$"
            first.startsWith("\\[") -> "\\[" to "\\]"
            else -> return null
        }
        val body = StringBuilder()
        var rest = first.drop(open.length)
        var index = start
        while (true) {
            val end = rest.indexOf(close)
            if (end >= 0) {
                if (rest.substring(end + close.length).isNotBlank()) return null
                body.append(rest.substring(0, end))
                return if (body.isBlank()) null else FoundMath(body.toString(), index + 1)
            }
            body.append(rest).append('\n')
            index++
            if (index >= lines.size || index > start + MAX_MATH_LINES) return null
            rest = lines[index].trim()
        }
    }

    // The space after the # marks is required, so "#hashtag" stays text.
    private fun headingAt(trimmed: String): MarkdownBlock.Heading? {
        val level = trimmed.takeWhile { it == '#' }.length
        if (level !in 1..6 || trimmed.getOrNull(level)?.isWhitespace() != true) return null
        return MarkdownBlock.Heading(level, trimmed.drop(level).trim())
    }

    /** ---, *** or ___, with or without spaces between. */
    private fun isRule(trimmed: String): Boolean {
        val marks = trimmed.filterNot { it.isWhitespace() }
        val first = marks.first()
        return marks.length >= 3 && first in "-*_" && marks.all { it == first }
    }

    // A tab counts as two spaces.
    private fun indentWidth(line: String): Int {
        val indent = line.takeWhile { it == ' ' || it == '\t' }
        return indent.length + indent.count { it == '\t' }
    }

    private fun listItem(body: String, level: Int): MarkdownBlock? {
        if (body.length >= 2 && body[0] in "-*+" && body[1].isWhitespace()) {
            return MarkdownBlock.Bullet(level, body.drop(2).trim())
        }
        // "1." or "1)" followed by a space or nothing, so "1.5 kg" is not a list.
        val digits = body.takeWhile { it in '0'..'9' }.length
        if (digits !in 1..9) return null
        val mark = body.getOrNull(digits)
        if (mark != '.' && mark != ')') return null
        val after = body.getOrNull(digits + 1)
        if (after != null && !after.isWhitespace()) return null
        return MarkdownBlock.Numbered(level, body.take(digits + 1), body.drop(digits + 1).trim())
    }

    // Only a row of dashes with the same number of columns makes a table.
    private fun tableHeader(line: String, next: String?): List<String>? {
        if ('|' !in line || next == null || '|' !in next) return null
        val dashes = splitRow(next)
        val isDelimiter = dashes.all { cell ->
            val core = cell.removePrefix(":").removeSuffix(":")
            core.isNotEmpty() && core.all { it == '-' }
        }
        val header = splitRow(line)
        val fits = header.size == dashes.size && header.size <= MAX_COLUMNS
        return if (isDelimiter && fits) header else null
    }

    private fun alignOf(cell: String): CellAlign = when {
        cell.startsWith(":") && cell.endsWith(":") -> CellAlign.CENTER
        cell.endsWith(":") -> CellAlign.RIGHT
        else -> CellAlign.LEFT
    }

    /** Cells of "| a | b |". A pipe written as \| or inside `code` does not split. */
    private fun splitRow(trimmed: String): List<String> {
        val row = trimmed.removePrefix("|")
        val cells = mutableListOf<String>()
        val cell = StringBuilder()
        var inCode = false
        var i = 0
        while (i < row.length) {
            val char = row[i]
            when {
                char == '\\' && row.getOrNull(i + 1) == '|' -> {
                    cell.append('|')
                    i++
                }
                char == '|' && !inCode -> {
                    cells.add(cell.toString().trim())
                    cell.clear()
                }
                else -> {
                    // A backtick without a partner is just a character.
                    if (char == '`') inCode = !inCode && row.indexOf('`', i + 1) >= 0
                    cell.append(char)
                }
            }
            i++
        }
        val last = cell.toString().trim()
        if (last.isNotEmpty() || cells.isEmpty()) cells.add(last)
        return cells
    }

    private fun join(first: String, second: String): String =
        if (first.isEmpty()) second else "$first\n$second"
}
