package com.haven.assistant.chat.markdown

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.em

/** The colors inline text needs. */
internal data class InlineColors(
    val codeBackground: Color,
    val codeText: Color,
    val link: Color,
)

/**
 * Styles the text of one block: bold, italic, code, strikethrough, links, math and a few
 * HTML tags. A style is applied only once its closing mark exists, so nothing vanishes
 * while a reply is still arriving.
 */
internal object MarkdownInlineParser {

    /** Never throws. If something goes wrong, the text is shown as it is. */
    fun parse(text: String, colors: InlineColors): AnnotatedString = try {
        buildAnnotatedString { Parser(text, this, colors).parse(0, text.length, 0) }
    } catch (e: Exception) {
        AnnotatedString(text)
    }
}

private const val MAX_DEPTH = 6
private const val MAX_LABEL_LENGTH = 300
private const val MAX_URL_LENGTH = 2000
private const val MAX_TAG_LENGTH = 200
private const val ESCAPABLE = "\\`*_{}[]()#+-.!~|><$"

private val italic = SpanStyle(fontStyle = FontStyle.Italic)
private val bold = SpanStyle(fontWeight = FontWeight.Bold)
private val boldItalic = SpanStyle(fontWeight = FontWeight.Bold, fontStyle = FontStyle.Italic)
private val strike = SpanStyle(textDecoration = TextDecoration.LineThrough)
private val underline = SpanStyle(textDecoration = TextDecoration.Underline)

private class Parser(
    private val src: String,
    private val out: AnnotatedString.Builder,
    colors: InlineColors,
) {
    private val code = SpanStyle(
        fontFamily = FontFamily.Monospace,
        fontSize = 0.9.em,
        background = colors.codeBackground,
        color = colors.codeText,
    )
    private val link = SpanStyle(color = colors.link, textDecoration = TextDecoration.Underline)

    // Remembers failed searches for a closing mark, so long odd input stays fast.
    private val failedFrom = HashMap<String, Int>()

    /** Parses src from [from] up to [to]. Every handler returns where to go on. */
    fun parse(from: Int, to: Int, depth: Int) {
        if (depth > MAX_DEPTH) {
            out.append(src.substring(from, to))
            return
        }
        var i = from
        while (i < to) {
            val next = when (val char = src[i]) {
                '\\' -> backslash(i, to)
                '$' -> dollar(i, to)
                '`' -> codeSpan(i, to)
                '*', '_' -> emphasis(i, to, depth)
                '~' -> strikethrough(i, to, depth)
                '[' -> markdownLink(i, to, depth)
                '<' -> html(i, to, depth)
                'h' -> webAddress(i, to)
                else -> {
                    out.append(char)
                    i + 1
                }
            }
            i = maxOf(next, i + 1)
        }
    }

    private fun styled(style: SpanStyle, content: () -> Unit) {
        out.pushStyle(style)
        content()
        out.pop()
    }

    private fun literal(from: Int, end: Int): Int {
        out.append(src.substring(from, end))
        return end
    }

    private fun backslash(i: Int, to: Int): Int {
        val next = if (i + 1 < to) src[i + 1] else null
        // \( … \) and \[ … \] are formulas, when they are closed.
        if (next == '(' || next == '[') {
            val math = findInlineMath(src, i, to)
            if (math != null) {
                out.append(latexToAnnotated(math.latex))
                return math.end
            }
        }
        if (next != null && next in ESCAPABLE) {
            out.append(next)
            return i + 2
        }
        return literal(i, i + 1)
    }

    // Prices such as "$5 and $10" are not formulas; findInlineMath decides.
    private fun dollar(i: Int, to: Int): Int {
        val math = findInlineMath(src, i, to) ?: return literal(i, i + runLength('$', i, to))
        out.append(latexToAnnotated(math.latex))
        return math.end
    }

    // Underscores and stars inside a web address are part of it, not styling.
    private fun webAddress(i: Int, to: Int): Int {
        if (!src.startsWith("http://", i) && !src.startsWith("https://", i)) {
            return literal(i, i + 1)
        }
        var end = i
        while (end < to && !src[end].isWhitespace() && src[end] != '<') end++
        return literal(i, end)
    }

    private fun codeSpan(i: Int, to: Int): Int {
        val ticks = runLength('`', i, to)
        val end = codeEnd(i, to)
        if (end < 0) return literal(i, i + ticks)
        var content = src.substring(i + ticks, end - ticks).replace('\n', ' ')
        // One space on each side lets code begin or end with a backtick.
        if (content.startsWith(" ") && content.endsWith(" ") && content.isNotBlank()) {
            content = content.substring(1, content.length - 1)
        }
        styled(code) { out.append(content) }
        return end
    }

    /** The index just after the closing backticks, or -1. */
    private fun codeEnd(i: Int, to: Int): Int {
        val ticks = runLength('`', i, to)
        return search("c$ticks@$to", i + ticks) {
            var p = i + ticks
            while (p < to) {
                val run = runLength('`', p, to)
                if (run == ticks) return@search p + run
                p += maxOf(run, 1)
            }
            -1
        }
    }

    private fun emphasis(i: Int, to: Int, depth: Int): Int {
        val mark = src[i]
        val run = runLength(mark, i, to)
        val after = i + run
        // "_" inside a word, as in snake_case, does not start a style.
        val insideWord = mark == '_' && i > 0 && src[i - 1].isLetterOrDigit()
        if (after < to && !src[after].isWhitespace() && !insideWord && depth < MAX_DEPTH) {
            for (length in minOf(run, 3) downTo 1) {
                val close = closingMark(mark, length, i + length, to)
                if (close < 0) continue
                val style = when (length) {
                    1 -> italic
                    2 -> bold
                    else -> boldItalic
                }
                styled(style) { parse(i + length, close, depth + 1) }
                return close + length
            }
        }
        return literal(i, after)
    }

    private fun strikethrough(i: Int, to: Int, depth: Int): Int {
        val run = runLength('~', i, to)
        if (run == 2 && depth < MAX_DEPTH && i + 2 < to && !src[i + 2].isWhitespace()) {
            val close = closingMark('~', 2, i + 2, to)
            if (close >= 0) {
                styled(strike) { parse(i + 2, close, depth + 1) }
                return close + 2
            }
        }
        return literal(i, i + run)
    }

    /** Where the closing run of [length] marks starts, or -1. */
    private fun closingMark(mark: Char, length: Int, start: Int, to: Int): Int =
        search("m$mark$length@$to", start) {
            var j = start
            while (j < to) {
                when (src[j]) {
                    '\\' -> j += 2
                    '`' -> {
                        val end = codeEnd(j, to)
                        j = if (end > 0) end else j + runLength('`', j, to)
                    }
                    mark -> {
                        val run = runLength(mark, j, to)
                        // "***" can close two styles at once, as in "**a *b***".
                        val fits = run == length || (run == 3 && length < 3)
                        val wordFollows =
                            mark == '_' && j + run < to && src[j + run].isLetterOrDigit()
                        if (fits && j > start && !src[j - 1].isWhitespace() && !wordFollows) {
                            return@search j + run - length
                        }
                        j += run
                    }
                    else -> j++
                }
            }
            -1
        }

    private fun html(i: Int, to: Int, depth: Int): Int {
        val tagEnd = tagEnd(i, to)
        if (tagEnd < 0 || depth >= MAX_DEPTH) return literal(i, i + 1)
        val inner = src.substring(i + 1, tagEnd).trim()
        val selfClosing = inner.endsWith("/")
        val body = inner.removeSuffix("/").trim()
        val name = body.takeWhile { it.isLetterOrDigit() }.lowercase()
        if (name == "br") {
            out.append('\n')
            return tagEnd + 1
        }
        // Unknown tags, as in "List<String>", stay as text.
        val style = styleFor(name, body.drop(name.length)) ?: return literal(i, i + 1)
        if (selfClosing) return tagEnd + 1
        val close = closingTag(name, tagEnd + 1, to)
        if (close < 0) return literal(i, i + 1)
        styled(style) { parse(tagEnd + 1, close, depth + 1) }
        return matchTag(close, name, closing = true, to = to) + 1
    }

    private fun styleFor(name: String, attributes: String): SpanStyle? = when (name) {
        "b", "strong" -> bold
        "i", "em" -> italic
        "u", "ins" -> underline
        "s", "del", "strike" -> strike
        "span", "font" -> colorIn(attributes)?.let { SpanStyle(color = it) } ?: SpanStyle()
        else -> null
    }

    private fun tagEnd(open: Int, to: Int): Int {
        for (p in open + 1 until minOf(to, open + 1 + MAX_TAG_LENGTH)) {
            when (src[p]) {
                '>' -> return p
                '<', '\n' -> return -1
            }
        }
        return -1
    }

    /** If a [name] tag starts at [start], the index of its ">", otherwise -1. */
    private fun matchTag(start: Int, name: String, closing: Boolean, to: Int): Int {
        var p = start + 1
        if (closing) {
            if (p >= to || src[p] != '/') return -1
            p++
        }
        if (!src.startsWith(name, p, ignoreCase = true)) return -1
        p += name.length
        if (p >= to) return -1
        if (closing) {
            while (p < to && src[p] == ' ') p++
            return if (p < to && src[p] == '>') p else -1
        }
        return if (src[p] == '>' || src[p].isWhitespace()) tagEnd(start, to) else -1
    }

    /** Where the matching closing tag starts, counting tags of the same name inside. */
    private fun closingTag(name: String, start: Int, to: Int): Int =
        search("h$name@$to", start) {
            var depth = 0
            var p = src.indexOf('<', start)
            while (p in start until to) {
                if (matchTag(p, name, closing = true, to = to) >= 0) {
                    if (depth == 0) return@search p
                    depth--
                } else if (matchTag(p, name, closing = false, to = to) >= 0) {
                    depth++
                }
                p = src.indexOf('<', p + 1)
            }
            -1
        }

    // Links cannot be tapped, so the address is shown after the label. Images stay as text.
    private fun markdownLink(i: Int, to: Int, depth: Int): Int {
        if (i > 0 && src[i - 1] == '!') return literal(i, i + 1)
        val labelEnd = matching(i, to, '[', ']', MAX_LABEL_LENGTH)
        if (labelEnd <= i + 1 || labelEnd + 1 >= to || src[labelEnd + 1] != '(') {
            return literal(i, i + 1)
        }
        val urlEnd = matching(labelEnd + 1, to, '(', ')', MAX_URL_LENGTH)
        if (urlEnd < 0) return literal(i, i + 1)
        styled(link) { parse(i + 1, labelEnd, depth + 1) }
        val label = src.substring(i + 1, labelEnd).trim()
        val url = src.substring(labelEnd + 2, urlEnd).trim()
        if (url.isNotEmpty() && url != label) out.append(" ($url)")
        return urlEnd + 1
    }

    /** The bracket that closes the one at [open], on the same line, or -1. */
    private fun matching(open: Int, to: Int, left: Char, right: Char, limit: Int): Int {
        var nesting = 0
        var p = open + 1
        while (p < minOf(to, open + 1 + limit)) {
            when (src[p]) {
                '\\' -> p++
                '\n' -> return -1
                left -> nesting++
                right -> {
                    if (nesting == 0) return p
                    nesting--
                }
            }
            p++
        }
        return -1
    }

    private fun runLength(char: Char, start: Int, to: Int): Int {
        var p = start
        while (p < to && src[p] == char) p++
        return p - start
    }

    /** Runs [find], unless the same search already failed from here or earlier. */
    private inline fun search(key: String, start: Int, find: () -> Int): Int {
        val failed = failedFrom[key]
        if (failed != null && start >= failed) return -1
        val result = find()
        if (result < 0) failedFrom[key] = minOf(start, failed ?: start)
        return result
    }
}

// Soft shades that can be read on a dark screen. Black is left out: it would be invisible.
private val namedColors = mapOf(
    "red" to 0xFFEF5350, "orange" to 0xFFFFA726, "yellow" to 0xFFFFEE58,
    "gold" to 0xFFFFD54F, "lime" to 0xFFD4E157, "green" to 0xFF66BB6A,
    "teal" to 0xFF26A69A, "cyan" to 0xFF26C6DA, "aqua" to 0xFF26C6DA,
    "blue" to 0xFF64B5F6, "purple" to 0xFFBA68C8, "violet" to 0xFFBA68C8,
    "pink" to 0xFFF48FB1, "magenta" to 0xFFEC407A, "brown" to 0xFFA1887F,
    "gray" to 0xFF9E9E9E, "grey" to 0xFF9E9E9E, "white" to 0xFFFFFFFF,
)

// "color: red" or color="#f00", but not "background-color".
private val colorPattern = Regex("""(?<![a-z-])color\s*[=:]\s*["']?\s*(#?[a-z0-9]+)""")

private fun colorIn(attributes: String): Color? {
    val value = colorPattern.find(attributes.lowercase())?.groupValues?.get(1) ?: return null
    if (!value.startsWith("#")) return namedColors[value]?.let { Color(it) }
    val hex = value.drop(1)
    val full = if (hex.length == 3) hex.map { "$it$it" }.joinToString("") else hex
    val rgb = full.takeIf { it.length == 6 }?.toLongOrNull(16) ?: return null
    return Color(0xFF000000L or rgb)
}
