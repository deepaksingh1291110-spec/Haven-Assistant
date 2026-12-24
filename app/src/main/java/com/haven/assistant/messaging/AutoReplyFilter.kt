package com.haven.assistant.messaging

import com.haven.assistant.core.config.AppConstants
import java.util.Locale

/** Decides which incoming messages Haven must not answer by itself. Has no Android code. */
object AutoReplyFilter {

    /** [logName] is written to the command log. */
    enum class Skip(val logName: String) {
        OWN_REPLY("own_reply"),
        SENSITIVE("sensitive"),
        TOO_LONG("too_long"),
        MEDIA_OR_FILE("media_or_file"),
        NOT_ALLOWED("not_in_whitelist"),
    }

    private const val MAX_CHARS = 400
    private const val MAX_LINES = 8

    // One-time codes, passwords and bank alerts.
    private val sensitiveWords = listOf(
        "otps?", "one[ -]time password", "verification code", "verify your",
        "login code", "security code", "cvv", "upi pin", "passwords?",
        "credited", "debited", "a/c", "account balance",
    ).map(::wholeWords)

    private val mediaEmoji = listOf(
        "📷", "📸", "🎥", "🎬", "📹", "📄", "📎", "📁", "🎤", "🎙", "🎵", "🎶",
        "🔊", "📍", "👤", "🖼", "💟", "📊",
    )

    private const val MEDIA_KINDS =
        "photo|image|video|gif|sticker|audio|voice message|voice note|document|file|" +
            "contact|location|live location|poll|album|missed voice call|missed video call|" +
            "incoming voice call|incoming video call"

    // "Photo", "Photo (2)" or "Document • 3 pages", but not "Contact me later".
    private val mediaLabel = Regex("""^($MEDIA_KINDS)(\s*[(:•].*)?$""")
    private val mediaCount = Regex("""^\d+ (photos?|images?|videos?|files?|documents?)$""")
    private val fileName = Regex(
        """\.(pdf|docx?|xlsx?|pptx?|zip|rar|7z|apk|mp3|mp4|wav|m4a|mkv|mov|avi|epub|csv|json|xml)""" +
            """(\s|\(|$|[.,!?])""",
    )

    /** Returns why the message is skipped, or null if it may be answered. */
    fun check(text: String, sender: String, whitelist: String): Skip? {
        val message = text.trim()
        val lower = message.lowercase(Locale.ROOT)
        return when {
            AppConstants.AI_SIGNATURE in message -> Skip.OWN_REPLY
            sensitiveWords.any { it.containsMatchIn(lower) } -> Skip.SENSITIVE
            message.length > MAX_CHARS || message.lines().size > MAX_LINES -> Skip.TOO_LONG
            isMedia(message, lower) -> Skip.MEDIA_OR_FILE
            !isAllowed(sender, whitelist) -> Skip.NOT_ALLOWED
            else -> null
        }
    }

    private fun isMedia(message: String, lower: String): Boolean =
        mediaEmoji.any { message.startsWith(it) } ||
            mediaLabel.matches(lower) ||
            mediaCount.matches(lower) ||
            fileName.containsMatchIn(lower)

    /** An empty list allows everyone. An entry must match whole words of the name. */
    private fun isAllowed(sender: String, whitelist: String): Boolean {
        val entries = whitelist.split(',', '\n')
            .map { it.trim().lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
        val name = sender.trim().lowercase(Locale.ROOT)
        return entries.isEmpty() ||
            entries.any { wholeWords(Regex.escape(it)).containsMatchIn(name) }
    }

    // Letters, marks and digits on either side mean it is part of a longer word.
    private fun wholeWords(pattern: String) =
        Regex("""(?<![\p{L}\p{M}\p{N}])(?:$pattern)(?![\p{L}\p{M}\p{N}])""")
}
