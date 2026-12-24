package com.haven.assistant.chat.markdown

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.unit.em
import com.haven.assistant.chat.markdown.MathSymbols.ACCENTS
import com.haven.assistant.chat.markdown.MathSymbols.BIG
import com.haven.assistant.chat.markdown.MathSymbols.BINARY
import com.haven.assistant.chat.markdown.MathSymbols.COMPLEX_CHARS
import com.haven.assistant.chat.markdown.MathSymbols.DISCARD_ARG
import com.haven.assistant.chat.markdown.MathSymbols.DOUBLE_STRUCK
import com.haven.assistant.chat.markdown.MathSymbols.ELLIPSIS
import com.haven.assistant.chat.markdown.MathSymbols.ENV_CLOSE
import com.haven.assistant.chat.markdown.MathSymbols.ENV_OPEN
import com.haven.assistant.chat.markdown.MathSymbols.ENV_WITH_ARGUMENT
import com.haven.assistant.chat.markdown.MathSymbols.FUNCTIONS
import com.haven.assistant.chat.markdown.MathSymbols.GREEK_LOWER
import com.haven.assistant.chat.markdown.MathSymbols.IGNORED
import com.haven.assistant.chat.markdown.MathSymbols.ORDINARY
import com.haven.assistant.chat.markdown.MathSymbols.RELATIONS
import com.haven.assistant.chat.markdown.MathSymbols.RELATION_SPACE
import com.haven.assistant.chat.markdown.MathSymbols.THIN_SPACE

// Turns LaTeX into styled text. The symbol tables are in MathSymbols.

private const val MAX_MATH_LENGTH = 600 // longest inline formula looked for
private const val MAX_LATEX_LENGTH = 3000 // longest formula converted
private const val MAX_NESTING = 60 // nested { { } }
private const val MAX_LEVEL = 12 // nested fractions

/**
 * Converts LaTeX math (without the $ signs) into styled text.
 * Never throws. Empty input gives empty text.
 */
internal fun latexToAnnotated(latex: String): AnnotatedString {
    val text = latex.trim()
    if (text.isEmpty()) return AnnotatedString("")
    // Too long to be a normal formula: show as it is.
    if (text.length > MAX_LATEX_LENGTH) return AnnotatedString(text)
    return try {
        MathParser(text).parse()
    } catch (e: Exception) {
        AnnotatedString(text)
    }
}

/** A formula found inside a line of text. [end] = index just AFTER its closing sign. */
internal class MathSpan(val latex: String, val end: Int)

/**
 * Is there an inline formula that starts at src[i]? Looks only inside
 * src[i, to). Returns null when there is none, or when the closing sign
 * has not arrived yet (streaming).
 *
 * Understood:   $$ ... $$      $ ... $      \( ... \)      \[ ... \]
 *
 * The single-dollar rule protects normal text with prices:
 *   - the character after the opening $ must not be a space,
 *   - the character before the closing $ must not be a space,
 *   - the character after the closing $ must not be a digit.
 * So "it costs $5 and $10" is NOT math, but "$x + 1$" is.
 */
internal fun findInlineMath(src: String, i: Int, to: Int): MathSpan? {
    if (i < 0 || i >= to) return null
    val c = src[i]

    if (c == '$') {
        // ---- $$ ... $$ (written inside a sentence) ----
        if (i + 1 < to && src[i + 1] == '$') {
            val close = src.indexOf("\$\$", i + 2)
            if (close < 0 || close + 2 > to) return null
            if (close - i > MAX_MATH_LENGTH) return null
            val body = src.substring(i + 2, close)
            if (body.isBlank()) return null
            return MathSpan(body, close + 2)
        }

        // ---- $ ... $ ----
        if (i + 1 >= to) return null
        if (src[i + 1].isWhitespace()) return null
        val limit = minOf(to, i + 1 + MAX_MATH_LENGTH)
        var j = i + 1
        while (j < limit) {
            val ch = src[j]
            if (ch == '\\') {          // an escaped character (\$ , \{ ...): skip both
                j += 2
                continue
            }
            if (ch == '$') {
                // The FIRST unescaped $ decides: it either closes the formula
                // or this was not a formula at all (for example a price).
                val okBefore = j > i + 1 && !src[j - 1].isWhitespace()
                val okAfter = j + 1 >= to || !src[j + 1].isDigit()
                return if (okBefore && okAfter) MathSpan(src.substring(i + 1, j), j + 1) else null
            }
            j++
        }
        return null
    }

    // ---- \( ... \)   and   \[ ... \] ----
    if (c == '\\' && i + 1 < to) {
        val closer = when (src[i + 1]) {
            '(' -> "\\)"
            '[' -> "\\]"
            else -> return null
        }
        val close = src.indexOf(closer, i + 2)
        if (close < 0 || close + 2 > to) return null
        if (close - i > MAX_MATH_LENGTH) return null
        val body = src.substring(i + 2, close)
        if (body.isBlank()) return null
        return MathSpan(body, close + 2)
    }
    return null
}

/**
 * Reads LaTeX text from left to right and builds the styled result.
 *
 * @param src          the LaTeX (without $ signs)
 * @param forceUpright true = letters are NOT italic (inside \mathrm, \text...)
 * @param scriptDepth  > 0 = we are inside a small raised/lowered part (no
 *                     extra spaces there)
 * @param level        how deep we are inside \frac{ \frac{..} ..} (limit)
 */
private class MathParser(
    private val src: String,
    private var forceUpright: Boolean = false,
    private var scriptDepth: Int = 0,
    private val level: Int = 0
) {
    private val len = src.length
    private var pos = 0
    private val out = AnnotatedString.Builder()

    // true = the last thing written is a "value" (letter, digit, ")" ...).
    // It tells a minus SIGN ("-1") from a minus BETWEEN two things ("a - b").
    private var prevOperand = false

    // Open \begin{...} environments: the closing bracket each one needs.
    private val envStack = ArrayList<String>()

    // How many { } groups are open right now (limit).
    private var nesting = 0

    private val italicStyle = SpanStyle(fontStyle = FontStyle.Italic)
    private val boldStyle = SpanStyle(fontWeight = FontWeight.Bold)

    /** Parses everything and returns the result. */
    fun parse(): AnnotatedString {
        if (level > MAX_LEVEL) return AnnotatedString(src)
        parseSeq(false)
        // Close environments that were never closed (unfinished text).
        while (envStack.isNotEmpty()) out.append(envStack.removeAt(envStack.size - 1))
        return out.toAnnotatedString()
    }

    // ---- the main loop -----------------------------------------------------

    /**
     * Parses things one after the other. If [inGroup] is true we stop in
     * front of the "}" that closes the group (the caller eats it).
     */
    private fun parseSeq(inGroup: Boolean) {
        if (nesting >= MAX_NESTING) {
            // Too deep: write the rest as it is and stop.
            out.append(src.substring(pos))
            pos = len
            return
        }
        nesting++
        while (pos < len) {
            if (inGroup && src[pos] == '}') break
            val before = pos
            parseOne()
            if (pos == before) pos++        // safety net: always move forward
        }
        nesting--
    }

    /** Parses ONE thing: a character, a {group}, a \command, a ^ or _ part. */
    private fun parseOne() {
        if (pos >= len) return
        val c = src[pos]
        when {
            c.isWhitespace() -> pos++                 // TeX ignores spaces in formulas
            c == '{' -> {
                pos++
                parseSeq(true)
                if (pos < len && src[pos] == '}') pos++
            }
            c == '}' -> pos++                         // stray closing brace: skip
            c == '\\' -> parseCommand()
            c == '^' -> { pos++; parseScript(true) }
            c == '_' -> { pos++; parseScript(false) }
            c == '-' -> { pos++; appendBinary("−") }
            c == '+' -> { pos++; appendBinary("+") }
            c == '*' -> { pos++; appendBinary("∗") }
            c == '=' || c == '<' || c == '>' -> { pos++; appendRelation(c.toString()) }
            c == '\'' -> { pos++; out.append("′"); prevOperand = true }
            c == ',' -> {
                pos++
                out.append(",")
                if (scriptDepth == 0) out.append(THIN_SPACE)
                prevOperand = false
            }
            c == '(' || c == '[' -> { pos++; out.append(c); prevOperand = false }
            c == ')' || c == ']' -> { pos++; out.append(c); prevOperand = true }
            c == '&' -> { pos++; out.append("\u2003"); prevOperand = false }   // table column gap
            c == '~' -> { pos++; out.append("\u00A0") }                        // fixed space
            c == '$' -> pos++                                                  // stray dollar sign: skip
            c.isLetter() -> { pos++; appendItalic(c.toString()); prevOperand = true }
            else -> { pos++; out.append(c); prevOperand = true }               // digits . ! | ...
        }
    }

    // ---- small writing helpers --------------------------------------------

    private fun skipSpaces() {
        while (pos < len && src[pos].isWhitespace()) pos++
    }

    /** Writes a letter/word in italic (or upright when forceUpright is on). */
    private fun appendItalic(text: String) {
        if (forceUpright) {
            out.append(text)
        } else {
            out.pushStyle(italicStyle)
            out.append(text)
            out.pop()
        }
    }

    /** "=", "<", "≤", "→" ...: a bit of space on both sides. */
    private fun appendRelation(sym: String) {
        if (scriptDepth == 0) {
            out.append(RELATION_SPACE); out.append(sym); out.append(RELATION_SPACE)
        } else {
            out.append(sym)
        }
        prevOperand = false
    }

    /** "+", "−", "×", "·": space on both sides, but NOT when it is a sign ("−1"). */
    private fun appendBinary(sym: String) {
        if (scriptDepth == 0 && prevOperand) {
            out.append(THIN_SPACE); out.append(sym); out.append(THIN_SPACE)
        } else {
            out.append(sym)
        }
        prevOperand = false
    }

    /** "⋯", "…": space on both sides. */
    private fun appendEllipsis(sym: String) {
        if (scriptDepth == 0) {
            out.append(THIN_SPACE); out.append(sym); out.append(THIN_SPACE)
        } else {
            out.append(sym)
        }
        prevOperand = false
    }

    // ---- ^ and _  (raised and lowered text) --------------------------------

    /**
     * Reads the ONE thing after ^ or _ and writes it small and raised
     * (sup = true) or lowered (sup = false).
     * x^2 -> 2 raised.   x^{n+1} -> n+1 raised.   x_i -> i lowered.
     * Example from your chat:  \text{SO}_4^{2-}  ->  SO  ₄  ²⁻
     */
    private fun parseScript(sup: Boolean) {
        skipSpaces()
        if (pos >= len) return
        out.pushStyle(
            SpanStyle(
                baselineShift = if (sup) BaselineShift.Superscript else BaselineShift.Subscript,
                fontSize = 0.75.em
            )
        )
        scriptDepth++
        val before = pos
        parseOne()                       // a {group}, a \command or one character
        if (pos == before) pos++
        scriptDepth--
        out.pop()
        prevOperand = true               // the script belongs to its base: still a "value"
    }

    // ---- argument readers ---------------------------------------------------

    /**
     * Reads the content of the {...} that starts at pos (the braces are
     * removed, nested braces are counted) and moves behind the "}".
     */
    private fun readBraceContent(): String {
        pos++                                   // skip "{"
        val start = pos
        var depth = 1
        while (pos < len) {
            val c = src[pos]
            if (c == '\\') { pos += 2; continue }     // \{ and \} are not real braces
            if (c == '{') depth++
            if (c == '}') {
                depth--
                if (depth == 0) {
                    val content = src.substring(start, pos)
                    pos++                              // skip "}"
                    return content
                }
            }
            pos++
        }
        // No closing brace (unfinished text): take the rest.
        return src.substring(start, minOf(pos, len))
    }

    /**
     * Reads one ARGUMENT of a command and returns its LaTeX text:
     * a {group}, a \command, or a single character.
     */
    private fun readArgSource(): String {
        skipSpaces()
        if (pos >= len) return ""
        val c = src[pos]
        if (c == '{') return readBraceContent()
        if (c == '\\') {
            val start = pos
            pos++
            if (pos < len && src[pos].isLetter()) {
                while (pos < len && src[pos].isLetter()) pos++
            } else if (pos < len) {
                pos++
            }
            return src.substring(start, pos)
        }
        pos++
        return c.toString()
    }

    /** Converts a piece of LaTeX with a fresh parser (used for fraction parts...). */
    private fun renderSub(source: String): AnnotatedString {
        if (level >= MAX_LEVEL) return AnnotatedString(source)
        return MathParser(source, forceUpright, scriptDepth, level + 1).parse()
    }

    /** Writes [part], with brackets around it when it is more than one simple thing. */
    private fun appendWrapped(part: AnnotatedString) {
        val t = part.text
        // "2x" needs brackets too, or "1/2x" could be read as half of x.
        val numberTimesLetter = t.length > 1 && t.first().isDigit() && t.any { it.isLetter() }
        val simple = t.length <= 1 || isBracketed(t) ||
            (!numberTimesLetter && t.none { it.isWhitespace() || it in COMPLEX_CHARS })
        if (simple) {
            out.append(part)
        } else {
            out.append("(")
            out.append(part)
            out.append(")")
        }
    }

    /** True if one pair of brackets surrounds everything, unlike "(a)(b)". */
    private fun isBracketed(text: String): Boolean {
        if (!text.startsWith("(") || !text.endsWith(")")) return false
        var depth = 0
        for (i in 0 until text.lastIndex) {
            if (text[i] == '(') depth++
            if (text[i] == ')') depth--
            if (depth == 0) return false
        }
        return true
    }

    // ---- \commands -----------------------------------------------------------

    private fun parseCommand() {
        pos++                                       // skip the backslash
        if (pos >= len) {
            out.append("\\")
            return
        }
        val c = src[pos]

        // A command made of ONE non-letter: \, \; \\ \{ \% ...
        if (!c.isLetter()) {
            pos++
            symbolCommand(c)
            return
        }

        // A command made of letters: \alpha \frac ...
        val start = pos
        while (pos < len && src[pos].isLetter()) pos++
        wordCommand(src.substring(start, pos))
    }

    /** \, \; \: \! \\ \{ \} \% \$ \& \# \_ \| and friends. */
    private fun symbolCommand(c: Char) {
        when (c) {
            ',' -> out.append(THIN_SPACE)
            ';', ':' -> out.append(RELATION_SPACE)
            '!' -> { /* negative space: nothing */ }
            ' ' -> out.append(" ")
            '\\' -> { out.append("\n"); prevOperand = false }     // new row
            '|' -> { out.append("‖"); prevOperand = true }
            else -> { out.append(c); prevOperand = true }          // \{ \} \% \$ \& \# \_
        }
    }

    /** A command with a name, like \alpha, \frac, \text. */
    private fun wordCommand(name: String) {
        // ---- the symbol tables -------------------------------------------
        val greek = GREEK_LOWER[name]
        if (greek != null) { appendItalic(greek); prevOperand = true; return }

        val ordinary = ORDINARY[name]
        if (ordinary != null) { out.append(ordinary); prevOperand = true; return }

        val ellipsis = ELLIPSIS[name]
        if (ellipsis != null) { appendEllipsis(ellipsis); return }

        val binary = BINARY[name]
        if (binary != null) { appendBinary(binary); return }

        val relation = RELATIONS[name]
        if (relation != null) { appendRelation(relation); return }

        val big = BIG[name]
        if (big != null) { out.append(big); prevOperand = false; return }

        if (name in FUNCTIONS) { appendFunction(name); return }
        if (name in IGNORED) return

        if (name in DISCARD_ARG) {
            readArgSource()
            return
        }

        val accent = ACCENTS[name]
        if (accent != null) { appendAccent(name, accent); return }

        // ---- commands with arguments ---------------------------------------
        when (name) {
            "frac", "dfrac", "tfrac", "cfrac" -> appendFraction()
            "binom", "dbinom", "tbinom" -> appendBinomial()
            "sqrt" -> appendSqrt()
            "text", "textrm", "mbox", "hbox", "textnormal" -> appendPlainText()
            "mathrm", "operatorname", "mathsf", "mathtt" -> parseStyledArg(upright = true, bold = false)
            "mathbf", "textbf", "boldsymbol", "bm" -> parseStyledArg(upright = true, bold = true)
            "mathit", "textit", "emph", "mathcal", "mathscr", "mathfrak" ->
                parseStyledArg(upright = false, bold = false)
            "mathbb" -> appendDoubleStruck()
            "left", "right" -> {
                // \left( ... \right)  : the brackets are written normally.
                // "\left." means "no bracket": skip the dot.
                skipSpaces()
                if (pos < len && src[pos] == '.') pos++
            }
            "quad" -> out.append("\u2003")
            "qquad" -> out.append("\u2003\u2003")
            "bmod" -> { out.append(" mod "); prevOperand = false }
            "pmod" -> {
                val arg = renderSub(readArgSource())
                out.append(" (mod ")
                out.append(arg)
                out.append(")")
                prevOperand = true
            }
            "begin" -> beginEnvironment()
            "end" -> endEnvironment()
            else -> {
                // Unknown command: show its name as plain text, never garbage.
                out.append(name)
                prevOperand = true
            }
        }
    }

    /** sin, cos, log, lim ... : upright name, small space after (not before ^ or _). */
    private fun appendFunction(name: String) {
        out.append(name)
        skipSpaces()
        if (pos < len && src[pos] != '^' && src[pos] != '_') out.append(THIN_SPACE)
        prevOperand = false
    }

    /** \frac{a}{b}  ->  a/b   (brackets when a part is longer than one simple thing). */
    private fun appendFraction() {
        val top = renderSub(readArgSource())
        val bottom = renderSub(readArgSource())
        appendWrapped(top)
        out.append("/")
        appendWrapped(bottom)
        prevOperand = true
    }

    /** \binom{m}{k}  ->  C(m, k). */
    private fun appendBinomial() {
        val top = renderSub(readArgSource())
        val bottom = renderSub(readArgSource())
        out.append("C(")
        out.append(top)
        out.append(", ")
        out.append(bottom)
        out.append(")")
        prevOperand = true
    }

    /** \sqrt{x} -> √x ,  \sqrt{x+1} -> √(x + 1) ,  \sqrt[3]{x} -> small 3 then √x. */
    private fun appendSqrt() {
        skipSpaces()
        // Optional root number in [ ].
        if (pos < len && src[pos] == '[') {
            val close = src.indexOf(']', pos)
            if (close > pos) {
                val index = renderSub(src.substring(pos + 1, close))
                pos = close + 1
                out.pushStyle(SpanStyle(baselineShift = BaselineShift.Superscript, fontSize = 0.75.em))
                out.append(index)
                out.pop()
            }
        }
        val inside = renderSub(readArgSource())
        out.append("√")
        appendWrapped(inside)
        prevOperand = true
    }

    /** \text{any words} : written exactly as given (spaces kept), not italic. */
    private fun appendPlainText() {
        skipSpaces()
        if (pos >= len) return
        val text = if (src[pos] == '{') readBraceContent() else src[pos++].toString()
        out.append(text)
        prevOperand = true
    }

    /** \mathrm{..}, \mathbf{..}, \mathit{..}: reads ONE argument with a changed look. */
    private fun parseStyledArg(upright: Boolean, bold: Boolean) {
        val savedUpright = forceUpright
        forceUpright = upright
        if (bold) out.pushStyle(boldStyle)
        skipSpaces()
        if (pos < len) {
            val before = pos
            parseOne()
            if (pos == before) pos++
        }
        if (bold) out.pop()
        forceUpright = savedUpright
        prevOperand = true
    }

    /** \mathbb{R} -> ℝ. Letters without a special sign stay as they are. */
    private fun appendDoubleStruck() {
        val raw = readArgSource()
        val sb = StringBuilder()
        for (ch in raw) sb.append(DOUBLE_STRUCK[ch] ?: ch.toString())
        out.append(sb.toString())
        prevOperand = true
    }

    /** \hat{x}, \bar{x}, \vec{v}: a mark on ONE character. */
    private fun appendAccent(name: String, mark: String) {
        val inside = renderSub(readArgSource())
        out.append(inside)
        // A combining mark only looks right on one character.
        if (inside.text.length == 1) out.append(mark)
        prevOperand = true
    }

    /** \begin{pmatrix} ... : we write the brackets; rows are lines, columns are gaps. */
    private fun beginEnvironment() {
        val env = readArgSource()

        // \begin{array}{cc} ... : the {cc} that follows is the COLUMN CODE
        // (how to align each column), not content. Skip it, together with an
        // optional position like [t], so it is not printed as stray text.
        if (env in ENV_WITH_ARGUMENT) {
            skipSpaces()
            if (pos < len && src[pos] == '[') {
                val close = src.indexOf(']', pos)
                if (close > pos) pos = close + 1
            }
            skipSpaces()
            if (pos < len && src[pos] == '{') readBraceContent()
        }

        out.append(ENV_OPEN[env] ?: "")
        envStack.add(ENV_CLOSE[env] ?: "")
        prevOperand = false
    }

    private fun endEnvironment() {
        readArgSource()
        if (envStack.isNotEmpty()) out.append(envStack.removeAt(envStack.size - 1))
        prevOperand = true
    }
}
