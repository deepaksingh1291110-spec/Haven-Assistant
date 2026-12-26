package com.haven.assistant.tools.parser

import com.haven.assistant.tools.model.Command

/**
 * Fast rules that turn a phrase into a [Command].
 * Returns the "unknown" action when nothing matches, so the model can take over.
 */
object RulesRouter {

    private const val POLITE = """^(?:(?:please|can you|could you)\s+)?"""
    private const val APPS = "whatsapp|telegram|instagram|insta"

    private val replyOnApp = pattern(
        """${POLITE}reply\s+(?:to\s+)?(.+?)\s+on\s+($APPS)\b[\s,]*(?:(?:saying|with)\b|:)?\s*(.+)""",
    )
    private val replyWithSeparator = pattern(
        """${POLITE}reply\s+(?:to\s+)?(.+?)(?:[\s,]+(?:saying|with)\s+|\s*:\s*)(.+)""",
    )
    private val replySimple = pattern("""${POLITE}reply\s+(?:to\s+)?(\S+)\s+(.+)""")
    private val copyText = pattern("""^copy\s+(.+)""")
    private val searchMaps = pattern("""^(?:search maps for|maps)\s+(.+)""")
    private val searchWeb = pattern("""^(?:search google for|google)\s+(.+)""")
    private val findContact = pattern("""^(?:find contact|search contact|contact)\s+(.+)""")
    private val openApp = pattern("""^(?:open|launch)\s+(.+)""")

    // Only "open an app, then do something in it" is a screen command. A bare "tap" or
    // "type" typed into Haven would have no other app to work in.
    private val screenSteps = pattern(
        """${POLITE}((?:open|launch)\s+.+?\s+(?:and|then)\s+""" +
            """(?:tap|click|press|type|write|scroll|go back|send)\b.*)""",
    )

    private val timerPart = Regex("""(\d+)\s*(hours?|hrs?|minutes?|mins?|seconds?|secs?)\b""")
    private val volumeNumber = Regex("""\bvolume\s+(?:to\s+)?(\d{1,3})""")
    private val number = Regex("""\d{1,3}""")

    fun parse(rawInput: String): Command {
        val text = rawInput.trim()
        // Speech-to-text adds final punctuation, which would break exact matches.
        val phrase = text.trimEnd('.', '!', '?', ' ')
        val lower = phrase.lowercase()

        // Screen steps go first, as the text to type may hold words used by other rules.
        screenSteps.find(phrase)?.let { return Command("screen", target = it.groupValues[1]) }

        // Reminders first: their text may contain words used by other rules.
        ReminderParser.parse(text)?.let { return it }
        ReminderParser.listCommand(text)?.let { return it }

        return freeTextRule(text, phrase)
            ?: deviceRule(lower)
            ?: personalRule(lower)
            ?: mediaAndScreenRule(lower)
            ?: openApp.find(phrase)?.let { Command("open_app", target = it.groupValues[1].trim()) }
            ?: Command("unknown", target = text)
    }

    /** Commands that carry the user's own words. They go first so keywords inside are ignored. */
    private fun freeTextRule(text: String, phrase: String): Command? {
        replyOnApp.find(text)
            ?.takeUnless { has(it.groupValues[1].lowercase(), "saying") }
            ?.let { return reply(it.groupValues[1], it.groupValues[2], it.groupValues[3]) }
        replyWithSeparator.find(text)?.let { return reply(it.groupValues[1], "", it.groupValues[2]) }
        replySimple.find(text)?.let { return reply(it.groupValues[1], "", it.groupValues[2]) }

        copyText.find(text)?.let { return Command("copy_clipboard", target = it.groupValues[1].trim()) }
        searchMaps.find(phrase)?.let { return Command("open_maps", target = it.groupValues[1].trim()) }
        searchWeb.find(phrase)?.let { return Command("web_search", target = it.groupValues[1].trim()) }
        findContact.find(phrase)?.let {
            return Command("search_contacts", target = it.groupValues[1].trim())
        }
        return null
    }

    private fun deviceRule(lower: String): Command? {
        val switching = has(lower, "turn on", "turn off", "switch")
        if (has(lower, "flashlight", "torch") || (has(lower, "light", "lights") && switching)) {
            return command("flashlight", "on", !has(lower, "off"))
        }

        val asking = lower.startsWith("is ") || lower.startsWith("check ") ||
            has(lower, "status", "speed", "internet")
        if (asking && has(lower, "wifi", "wi-fi", "bluetooth", "internet", "speed", "status")) {
            return Command("get_status")
        }
        if (has(lower, "wifi", "wi-fi")) return Command("open_panel", target = "wifi")
        if (has(lower, "bluetooth")) return Command("open_panel", target = "bluetooth")
        if (has(lower, "battery", "charging", "storage", "free space")) return Command("battery_storage")

        if (has(lower, "unmute")) return command("set_volume", "mode", "up")
        if (has(lower, "mute")) return command("set_volume", "mode", "mute")
        if (has(lower, "volume up", "increase volume", "louder")) return command("set_volume", "mode", "up")
        if (has(lower, "volume down", "decrease volume", "quieter")) {
            return command("set_volume", "mode", "down")
        }
        volumeNumber.find(lower)?.let {
            return Command("set_volume", params = mapOf("mode" to "percent", "value" to it.groupValues[1]))
        }

        if (has(lower, "timer")) {
            val seconds = timerSeconds(lower)
            if (seconds > 0) return command("set_timer", "seconds", seconds)
        }
        return null
    }

    private fun personalRule(lower: String): Command? {
        // Call log and SMS go before the general message rule, which would swallow them.
        if (has(lower, "recent calls", "call log", "missed calls")) return Command("get_call_log")
        if (has(lower, "read sms", "recent sms", "check sms", "my sms")) return Command("get_sms")
        if (has(lower, "upcoming events", "my calendar", "calendar events")) return Command("get_calendar")

        val app = when {
            has(lower, "whatsapp") -> "whatsapp"
            has(lower, "telegram") -> "telegram"
            has(lower, "instagram", "insta") -> "instagram"
            else -> ""
        }
        val isMessage = has(lower, "message", "messages")
        val wantsToRead = isMessage || has(lower, "read", "check", "show", "any", "unread")
        if ((isMessage || app.isNotEmpty() || has(lower, "unread")) && wantsToRead) {
            return Command("get_messages", target = app)
        }
        return null
    }

    private fun mediaAndScreenRule(lower: String): Command? {
        val media = when {
            lower in setOf("pause", "pause music", "stop music") -> "pause"
            lower in setOf("play", "play music", "resume music") -> "play"
            lower in setOf("skip", "skip song") || has(lower, "next song", "next track") -> "next"
            has(lower, "previous song", "previous track", "prev song") -> "previous"
            else -> null
        }
        if (media != null) return command("media_control", "command", media)

        if (has(lower, "brightness")) {
            number.find(lower)?.let { return command("set_brightness", "percent", it.value) }
        }
        if (has(lower, "do not disturb", "dnd")) {
            return command("set_dnd", "on", !has(lower, "off", "disable"))
        }
        if (has(lower, "auto rotate", "auto-rotate", "rotation")) {
            return command("set_rotation", "auto", !has(lower, "off", "lock"))
        }

        return when {
            has(lower, "read clipboard", "what's on my clipboard") || lower == "clipboard" ->
                Command("get_clipboard")
            lower in setOf("open camera", "take a photo", "camera") -> Command("open_camera")
            has(lower, "open recorder", "record audio", "voice recorder") -> Command("open_recorder")
            has(lower, "where am i", "my location", "current location") -> Command("get_location")
            else -> null
        }
    }

    private fun reply(sender: String, app: String, message: String): Command {
        val appName = when (app.lowercase()) {
            "" -> ""
            "insta", "instagram" -> "instagram"
            "telegram" -> "telegram"
            else -> "whatsapp"
        }
        return Command(
            action = "reply_message",
            target = sender.trim().trimEnd(','),
            params = mapOf("app" to appName, "text" to message.trim()),
        )
    }

    /** Adds up every part, so "1 hour 30 minutes" is 5400. */
    private fun timerSeconds(lower: String): Int =
        timerPart.findAll(lower).sumOf { match ->
            val amount = match.groupValues[1].toLongOrNull() ?: 0L
            val unit = match.groupValues[2]
            val factor = when {
                unit.startsWith("h") -> 3600L
                unit.startsWith("m") -> 60L
                else -> 1L
            }
            amount.coerceAtMost(86_400L) * factor
        }.coerceAtMost(86_400L).toInt()

    /** True if any of [words] appears as a whole word, so "insta" does not match "install". */
    private fun has(text: String, vararg words: String): Boolean =
        words.any { Regex("""(?<![\p{L}\p{N}])${Regex.escape(it)}(?![\p{L}\p{N}])""").containsMatchIn(text) }

    private fun command(action: String, key: String, value: Any) =
        Command(action, params = mapOf(key to value.toString()))

    private fun pattern(source: String) =
        Regex(source, setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
}
