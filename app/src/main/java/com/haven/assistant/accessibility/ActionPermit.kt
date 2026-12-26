package com.haven.assistant.accessibility

/** A thing the assistant may do on the screen. */
enum class ScreenAct {
    TAP, TYPE, SCROLL, BACK, SEND, MEDIA, FILE, CAMERA, VOICE, CALL, FORWARD, DELETE
}

/** Who a spoken or typed name points to. */
sealed class PersonMatch {
    data class One(val name: String) : PersonMatch()
    data class Many(val names: List<String>) : PersonMatch()
    object NotFound : PersonMatch()
}

/**
 * What one command from the user allows. Everything else is blocked.
 *
 * It is built only from the user's own typed or spoken words. Never build it from a
 * received message, screen text or a model reply.
 */
class ActionPermit private constructor(
    /** "whatsapp", "telegram", "instagram" or the name after "open". */
    val app: String?,
    /** The only person who may be messaged. */
    val person: String?,
    /** The words to type or send. They never unlock anything. */
    val message: String?,
    private val allowed: Set<ScreenAct>,
    /** Set when the whole command must not run. */
    val refusal: String?,
) {

    fun allows(act: ScreenAct): Boolean = refusal == null && act in usable

    // Nothing is ever sent while the app does not know who it is for.
    private val usable: Set<ScreenAct>
        get() = if (person == null) allowed - ScreenAct.SEND else allowed

    /** Returns why a button with this [label] may not be tapped, or null if it may. */
    fun blockedReason(label: String): String? {
        refusal?.let { return it }
        val text = normalize(label)
        if (has(text, MONEY_BUTTONS)) return "Payments are always blocked."
        val needed = actsFor(text)
        if (needed.isEmpty() || needed.any { it in usable }) return null
        return "Your command did not ask for this: ${label.trim().take(40)}"
    }

    /**
     * Adds the name and message the model understood from [command], after checking them.
     * A name must be about 50% or more like the user's words, with numbers exact. A
     * message must be the user's own words. The model cannot unlock any other action.
     */
    fun withModelDetails(command: String, name: String?, text: String?): ActionPermit {
        if (refusal != null) return this
        val said = words(normalize(command))
        val newName = name?.trim()?.takeIf { it.isNotEmpty() }
        val newText = text?.trim()?.takeIf { it.isNotEmpty() }
        val problem = when {
            newName != null && !wasSaid(newName, said) ->
                "I did not hear a name like \"$newName\" in your command."
            newText != null && !quotes(said, newText) ->
                "The message \"$newText\" is not in your words, so I stopped."
            else -> null
        }
        val who = newName ?: person
        val what = newText ?: message
        val acts = if (who != null || what != null) allowed + ScreenAct.TYPE else allowed
        return ActionPermit(app, who, what, acts, problem)
    }

    /** The same permit for the full name the user chose. Nothing else is unlocked. */
    fun withPerson(fullName: String): ActionPermit =
        ActionPermit(app, fullName, message, allowed, refusal)

    /** Checks the open chat before typing. [person] must be the full name by now. */
    fun isSamePerson(chatTitle: String): Boolean {
        val wanted = person ?: return false
        return words(normalize(chatTitle)) == words(normalize(wanted))
    }

    companion object {

        private val MEDIA_WORDS = listOf(
            "photo", "photos", "pic", "pics", "picture", "pictures", "image", "images",
            "gallery", "screenshot", "video", "videos", "tasveer", "tasvir",
            "फोटो", "तस्वीर", "गैलरी", "वीडियो",
        )
        private val FILE_WORDS = listOf("file", "files", "document", "documents", "pdf")
        private val CAMERA_WORDS = listOf("camera", "selfie", "take a photo", "take photo", "कैमरा")
        private val VOICE_WORDS = listOf(
            "voice message", "voice note", "audio", "record", "recording", "microphone",
        )
        private val CALL_WORDS = listOf(
            "call", "voice call", "video call", "phone karo", "call karo", "कॉल",
        )
        private val FORWARD_WORDS = listOf("forward", "share")
        private val DELETE_WORDS = listOf(
            "delete", "remove", "clear chat", "block", "report", "log out", "logout",
        )
        private val SEND_WORDS = listOf("send", "bhejo", "bhej do", "bhej", "भेजो")
        private val TYPE_WORDS = listOf("type", "write", "search", "find", "likho", "लिखो")
        private val NEGATIONS = listOf("don't", "dont", "do not", "never", "no", "not", "without", "mat", "nahi")

        // Money words in a command, and money labels on buttons.
        private val MONEY_COMMANDS = listOf(
            "pay", "payment", "payments", "upi", "send money", "transfer money", "money",
            "rupee", "rupees", "rupaye", "paisa", "paise", "wallet", "bank",
        )
        private val MONEY_BUTTONS = MONEY_COMMANDS + listOf("request money", "check balance")

        // These words cannot be part of a name.
        private val NOT_NAMES = setOf("i", "i'm", "im", "i'll", "we", "you", "he", "she", "they", "to", "me", "main", "mai")

        private val APPS = listOf("whatsapp", "telegram", "instagram")

        private val FLAGS = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)

        private val QUOTED = Regex("\"([^\"]+)\"|“([^”]+)”")
        private val FILLER = Regex("^(?:(?:hey|ok|okay) haven[ ,]*|haven[ ,]+|please )+", RegexOption.IGNORE_CASE)
        private val TELL = Regex(
            "^(.*?(?:^|\\b(?:and|then|whatsapp|telegram|instagram)\\s+))" +
                "(tell|text|message|msg|reply to)\\s+(.+)$",
            FLAGS,
        )
        private val AFTER_NAME = Regex(
            "^(.{1,40}?)(?:\\s+on (?:whatsapp|telegram|instagram)(?:\\s+(?:that|saying))?" +
                "|\\s+that|\\s+saying|\\s*:)\\s+(.+)$",
            FLAGS,
        )
        private val HINGLISH = Regex(
            "^(?:(?:whatsapp|telegram|instagram|insta) (?:par|pe|me|mein) )?(.{1,40}?) (?:ko|को) (.+)$",
            FLAGS,
        )
        private val HINGLISH_SAY = Regex(
            "^(?:(?:whatsapp|telegram|instagram|insta) (?:par|pe|me|mein) )?" +
                "(?:bolo|bol do|bol de|bol|batao|bata do|bata de|likho|likh do|kaho|keh do|" +
                "बोलो|बोल दो|बताओ|बता दो|लिखो)(?: (?:ki|ke|कि))?\\s+(.+)$",
            FLAGS,
        )
        private val HINGLISH_SEND = Regex(
            "\\s*(?:bhejo|bhej do|bhej de|send karo|send kar do|भेजो|भेज दो)$",
            RegexOption.IGNORE_CASE,
        )
        private val SEND_TO = Regex("^(.*?\\bsend)\\s+(.+)\\s+to\\s+(.+?)$", FLAGS)
        private val TYPE = Regex("^((?:.*?\\b(?:and|then)\\s+)?(?:type|write))\\s+(.+)$", FLAGS)
        private val AND_SEND = Regex("\\s+(?:and|then|aur)\\s+(?:send(?: it)?|bhej do)$", RegexOption.IGNORE_CASE)
        private val ON_APP_AT_END = Regex("\\s+(?:on|in) (?:whatsapp|telegram|instagram)$", RegexOption.IGNORE_CASE)
        private val MEDIA_REQUEST = Regex(
            "^(?:(?:a|an|the|my|this|that|last|latest|recent)\\s+)*" +
                "(?:photo|photos|pic|pics|picture|image|screenshot|video|file|document|pdf|" +
                "tasveer|फोटो|तस्वीर)$",
            RegexOption.IGNORE_CASE,
        )
        private val OPEN = Regex(
            "\\b(?:open|launch)\\s+(.+?)(?=\\s+(?:and|then)\\b|[,.]|$)",
            RegexOption.IGNORE_CASE,
        )
        private val CLAUSE_BREAK = Regex("\\b(?:and|but|then|aur|lekin)\\b|[,.;]")
        private val NOT_WORD = Regex("[^\\p{L}\\p{M}\\p{N}₹']+")

        /** Finds everyone whose name starts with [wanted]. Several people means: ask. */
        fun matchPerson(wanted: String, names: List<String>): PersonMatch {
            val start = words(normalize(wanted))
            if (start.isEmpty()) return PersonMatch.NotFound
            var found = names.distinct().filter { words(normalize(it)).take(start.size) == start }
            // Speech may be misheard, so close names count when none matches exactly.
            if (found.isEmpty()) {
                found = names.distinct().filter { isClose(start, words(normalize(it))) }
            }
            return when (found.size) {
                0 -> PersonMatch.NotFound
                1 -> PersonMatch.One(found.first())
                else -> PersonMatch.Many(found)
            }
        }

        /** Reads the user's answer to [personQuestion]: a number or a name. */
        fun pickPerson(answer: String, offered: List<String>): String? {
            val text = answer.trim().trimEnd('.', '!', '?', '।')
            text.toIntOrNull()?.let { return offered.getOrNull(it - 1) }
            // A full name wins, so "Rahul" can be chosen over "Rahul Sharma".
            val exact = offered.filter { words(normalize(it)) == words(normalize(text)) }
            if (exact.size == 1) return exact.first()
            return (matchPerson(text, offered) as? PersonMatch.One)?.name
        }

        fun personQuestion(names: List<String>): String =
            "I found ${names.size} people:\n" +
                names.mapIndexed { index, name -> "${index + 1}. $name" }.joinToString("\n") +
                "\nSay the full name or the number."

        /** [command] is the user's own words, without the added time line. */
        fun from(command: String): ActionPermit {
            var text = command.trim().replace('’', '\'').replace(FILLER, "").trimEnd('.', '!', '?', '।')

            // Quoted words are content to send, not a request.
            val quoted = QUOTED.find(text)?.let { it.groupValues[1].ifEmpty { it.groupValues[2] } }
            text = text.replace(QUOTED, " ").trim()

            // "scan" is the part that asks for things. Message words are left out of it.
            var scan = text
            var person: String? = null
            var message: String? = quoted
            var sends = false
            var money = false

            val tell = TELL.find(text)
            val hinglish = HINGLISH.find(text)
            val sendTo = SEND_TO.find(text)
            val type = TYPE.find(text)

            // "type please send it to me" is text to type, so whichever verb comes first wins.
            val typeAt = type?.groupValues?.get(1)?.length ?: Int.MAX_VALUE
            val typeFirst = type != null &&
                typeAt < (tell?.groups?.get(2)?.range?.first ?: Int.MAX_VALUE) &&
                typeAt < (hinglish?.groups?.get(2)?.range?.first ?: Int.MAX_VALUE) &&
                typeAt < (sendTo?.groupValues?.get(1)?.length ?: Int.MAX_VALUE)

            if (type != null && typeFirst) {
                val (before, rest) = type.destructured
                // Checked on the whole command, so it also works after quoted text.
                val andSend = AND_SEND.containsMatchIn(text)
                message = quoted ?: rest.replace(AND_SEND, "")
                scan = if (andSend) "$before and send" else before
            } else if (tell != null) {
                val (before, verb, rest) = tell.destructured
                val (name, body) = splitName(rest)
                person = name
                message = quoted ?: body.replace(ON_APP_AT_END, "").ifBlank { null }
                scan = "$before $verb"
                sends = !isNegated(before)
            } else if (hinglish != null) {
                val (name, rest) = hinglish.destructured
                person = name.trim()
                val say = HINGLISH_SAY.find(rest)
                if (say != null) {
                    message = quoted ?: say.groupValues[1]
                    scan = ""
                    sends = true
                } else {
                    val thing = rest.replace(HINGLISH_SEND, "").trim()
                    // Only "mat bhejo" forbids sending. "main nahi aaunga bhej do" is a message.
                    val forbidden = words(normalize(thing)).lastOrNull() in setOf("mat", "nahi", "na")
                    sends = has(normalize(rest), SEND_WORDS) && !forbidden
                    // "apni photo bhejo" asks for the gallery. "main aa raha hu bhej do" is text.
                    val asksFile = words(normalize(thing)).size <= 5 &&
                        actsFor(normalize(thing)).isNotEmpty()
                    if (sends && !asksFile) {
                        message = quoted ?: thing.ifBlank { null }
                        scan = "bhejo"
                    } else {
                        scan = rest
                    }
                }
                money = isMoney(rest.takeIf { say == null }.orEmpty())
            } else if (sendTo != null) {
                val (verb, thing, name) = sendTo.destructured
                person = name.replace(ON_APP_AT_END, "").trim()
                money = isMoney(thing)
                if (MEDIA_REQUEST.matches(thing.trim())) {
                    scan = "$verb $thing"
                } else {
                    message = quoted ?: thing
                    scan = verb
                }
                sends = !isNegated(verb)
            }

            val allowed = mutableSetOf(ScreenAct.TAP, ScreenAct.SCROLL, ScreenAct.BACK)
            // Each part is judged alone, so "don't send the photo" unlocks nothing.
            normalize(scan).split(CLAUSE_BREAK)
                .filterNot { isNegated(it) }
                .forEach { part ->
                    val clause = normalize(part)
                    allowed += actsFor(clause)
                    if (has(clause, TYPE_WORDS)) allowed += ScreenAct.TYPE
                }
            if (sends) allowed += ScreenAct.SEND
            if (message != null || person != null) allowed += ScreenAct.TYPE

            val refusal = if (money || has(normalize(scan), MONEY_COMMANDS)) {
                "Haven never handles payments or bank apps."
            } else {
                null
            }

            val lower = normalize(text)
            val app = APPS.firstOrNull { has(lower, listOf(it)) }
                ?: OPEN.find(scan)?.groupValues?.get(1)?.trim()

            return ActionPermit(app, person, message, allowed, refusal)
        }

        /** Splits "Rahul Sharma that I am late" into the name and the message. */
        private fun splitName(rest: String): Pair<String?, String> {
            AFTER_NAME.find(rest)?.let { match ->
                val (name, body) = match.destructured
                val parts = words(normalize(name))
                if (parts.size <= 3 && parts.none { it in NOT_NAMES }) return name.trim() to body.trim()
            }
            val name = rest.substringBefore(' ')
            return name.ifBlank { null } to rest.substringAfter(' ', "").trim()
        }

        private fun actsFor(text: String): Set<ScreenAct> {
            val acts = mutableSetOf<ScreenAct>()
            // "video call" is a call, not a video from the gallery.
            val isCall = has(text, CALL_WORDS)
            if (isCall) acts += ScreenAct.CALL
            if (!isCall && has(text, MEDIA_WORDS)) acts += ScreenAct.MEDIA
            if (has(text, FILE_WORDS)) acts += ScreenAct.FILE
            // The attach button leads to both photos and files.
            if (has(text, listOf("attach", "attachment"))) {
                acts += ScreenAct.MEDIA
                acts += ScreenAct.FILE
            }
            if (has(text, CAMERA_WORDS)) acts += ScreenAct.CAMERA
            if (has(text, VOICE_WORDS)) acts += ScreenAct.VOICE
            if (has(text, FORWARD_WORDS)) acts += ScreenAct.FORWARD
            if (has(text, DELETE_WORDS)) acts += ScreenAct.DELETE
            if (has(text, SEND_WORDS)) acts += ScreenAct.SEND
            return acts
        }

        // Words of the request itself, which must not count as part of a name.
        private val COMMAND_WORDS = setOf(
            "open", "launch", "find", "search", "send", "message", "msg", "tell", "text", "and",
            "then", "on", "in", "to", "a", "the", "say", "whatsapp", "telegram", "instagram",
            "ko", "ki", "pe", "par", "bol", "bolo", "bhejo", "bhej", "do", "aur",
        )
        private val NUMBERS = mapOf(
            "one" to "1", "two" to "2", "three" to "3", "four" to "4", "five" to "5",
            "six" to "6", "seven" to "7", "eight" to "8", "nine" to "9", "ten" to "10",
        )
        private const val CLOSE_ENOUGH = 0.5

        private fun wasSaid(name: String, said: List<String>): Boolean =
            isClose(words(normalize(name)), said.filterNot { it in COMMAND_WORDS })

        /** True when [wanted] is, on average, half or more like words in [others]. */
        private fun isClose(wanted: List<String>, others: List<String>): Boolean {
            val from = wanted.map { NUMBERS[it] ?: it }
            val to = others.map { NUMBERS[it] ?: it }
            if (from.isEmpty() || to.isEmpty()) return false
            // "price 2" must never become "price 1".
            if (from.any { word -> word.any(Char::isDigit) && word !in to }) return false
            return from.map { word -> to.maxOf { similarity(word, it) } }.average() >= CLOSE_ENOUGH
        }

        /** 1.0 for the same word, lower for each letter that differs. */
        private fun similarity(first: String, second: String): Double {
            var previous = IntArray(second.length + 1) { it }
            for (i in first.indices) {
                val current = IntArray(second.length + 1)
                current[0] = i + 1
                for (j in second.indices) {
                    val swap = if (first[i] == second[j]) 0 else 1
                    current[j + 1] = minOf(current[j] + 1, previous[j + 1] + 1, previous[j] + swap)
                }
                previous = current
            }
            return 1.0 - previous[second.length].toDouble() / maxOf(first.length, second.length, 1)
        }

        private fun quotes(said: List<String>, text: String): Boolean {
            val wanted = words(normalize(text))
            if (wanted.isEmpty()) return false
            return said.joinToString(" ", " ", " ").contains(wanted.joinToString(" ", " ", " "))
        }

        private fun isMoney(thing: String): Boolean {
            val text = normalize(thing)
            return words(text).size <= 4 && ('₹' in text || has(text, MONEY_COMMANDS))
        }

        private fun isNegated(text: String): Boolean = has(normalize(text), NEGATIONS)

        private fun words(text: String): List<String> =
            text.split(NOT_WORD).filter { it.isNotEmpty() }

        private fun normalize(text: String): String = text.lowercase().replace('’', '\'').trim()

        /** Whole words only, so "pic" does not match "topic". */
        private fun has(text: String, phrases: List<String>): Boolean {
            val padded = words(text).joinToString(" ", prefix = " ", postfix = " ")
            return phrases.any { " $it " in padded }
        }
    }
}
