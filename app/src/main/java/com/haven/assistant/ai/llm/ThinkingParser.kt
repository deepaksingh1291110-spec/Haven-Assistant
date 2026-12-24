package com.haven.assistant.ai.llm

/** A model reply split into its reasoning and its final answer. */
data class ParsedReply(
    val thinking: String,
    val answer: String,
    val insideThinking: Boolean,
) {
    val hasThinking: Boolean get() = insideThinking || thinking.isNotEmpty()
}

/** The only place that understands thinking tags. Works on partial (streaming) text too. */
object ThinkingParser {

    private val TAGS = listOf(
        "ifm|think_faster", "ifm|think_fast", "ifm|think",
        "think_faster", "think_fast", "think",
    ).map { "<$it>" to "</$it>" }

    /** Positions of one thinking block. [close] is -1 while the block is still open. */
    private class Block(val start: Int, val open: String, val closeTag: String, val close: Int) {
        val contentStart: Int get() = start + open.length
        val end: Int get() = close + closeTag.length
    }

    fun parse(text: String): ParsedReply {
        val thoughts = mutableListOf<String>()
        val answers = mutableListOf<String>()
        var position = 0
        var inside = false

        while (position < text.length) {
            val block = nextBlock(text, position)
            if (block == null) {
                answers += text.substring(position)
                break
            }
            answers += text.substring(position, block.start)
            if (block.close < 0) {
                thoughts += text.substring(block.contentStart)
                inside = true
                break
            }
            thoughts += text.substring(block.contentStart, block.close)
            position = block.end
        }

        return ParsedReply(join(thoughts), join(answers), inside)
    }

    /** The reply without any reasoning. */
    fun strip(text: String): String = parse(text).answer

    /** The first block including its tags, or "" if there is none. */
    fun firstBlock(text: String): String {
        val block = nextBlock(text, 0) ?: return ""
        val end = if (block.close < 0) text.length else block.end
        return text.substring(block.start, end).trim()
    }

    fun isInsideThinking(text: String): Boolean = parse(text).insideThinking

    private fun nextBlock(text: String, from: Int): Block? {
        var start = -1
        var tags = TAGS.first()
        for (pair in TAGS) {
            val index = text.indexOf(pair.first, from, ignoreCase = true)
            if (index >= 0 && (start < 0 || index < start)) {
                start = index
                tags = pair
            }
        }
        if (start < 0) return null
        val (open, closeTag) = tags
        val close = text.indexOf(closeTag, start + open.length, ignoreCase = true)
        return Block(start, open, closeTag, close)
    }

    private fun join(parts: List<String>): String =
        parts.map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n\n")
}
