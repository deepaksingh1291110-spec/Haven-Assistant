package com.haven.assistant.tools.parser

import com.haven.assistant.tasks.data.TaskStore
import com.haven.assistant.tools.model.Command

/**
 * Turns "remind me ..." sentences into an add_task command, or task_help when it cannot.
 * Time words are cut out, and what is left becomes the reminder text.
 */
object ReminderParser {

    private const val DAY =
        "(?:mon(?:day)?|tue(?:s(?:day)?)?|wed(?:nesday)?|thu(?:r(?:s(?:day)?)?)?" +
            "|fri(?:day)?|sat(?:urday)?|sun(?:day)?)s?"
    private const val FULL_DAY = "(?:monday|tuesday|wednesday|thursday|friday|saturday|sunday)"
    private const val AMOUNT = """\d{1,4}\s*(?:minutes?|mins?|hours?|hrs?)"""
    private const val MAX_IN_MINUTES = 7 * 24 * 60
    private const val MAX_TITLE = 80

    private val startRegex = pattern("""^\s*(?:please\s+)?(?:remind\s+me|set\s+(?:a\s+)?reminder)\b""")
    private val relativeRegex = pattern("""\bin\s+$AMOUNT(?:\s*(?:and\s+|,\s*)?$AMOUNT)*\b""")
    private val amountRegex = pattern("""(\d{1,4})\s*([mh])""")
    private val meridiemDots = pattern("""\b([ap])\.\s?m\b\.?""")

    private val clockAtRegex = pattern("""\bat\s+(\d{1,2})(?::(\d{2}))?(?:\s*(am|pm))?\b""")
    private val clockMeridiemRegex = pattern("""\b(\d{1,2})(?::(\d{2}))?\s*(am|pm)\b""")
    private val clockColonRegex = pattern("""\b(\d{1,2}):(\d{2})\b""")
    private val partOfDayRegex =
        pattern("""\b(?:(?:in\s+the|this)\s+(morning|afternoon|evening)|at\s+(night)|(tonight))\b""")

    private val dailyRegex = pattern("""\b(?:every\s*day|daily|each\s+day)\b""")
    private val weeklyRegex = pattern("""\bevery\s+$DAY(?:\s*(?:,|and|&)\s*$DAY)*\b""")
    private val dayTokenRegex = pattern("""\b$DAY\b""")
    private val namedDayRegex = pattern("""\b(?:on|next|this)\s+$FULL_DAY\b|\bday\s+after\s+tomorrow\b""")
    private val tomorrowRegex = pattern("""\btomorrow\b""")

    private val leadingFiller = pattern("""^(?:to|about|that|and|on|at|for)(?:\s+|$)""")
    private val trailingFiller = pattern("""(?:^|\s+)(?:to|about|that|and|on|at|in|for)$""")
    private val listRegex = pattern(
        """^\s*(?:(?:show|list|check|see|view)\s+(?:me\s+)?(?:all\s+)?)?""" +
            """(?:my\s+)?(?:tasks|reminders)\s*[?.!]?\s*$""",
    )

    // Calendar day numbers (Sunday = 1), matching what TaskStore saves.
    private val dayCodes =
        mapOf("mon" to 2, "tue" to 3, "wed" to 4, "thu" to 5, "fri" to 6, "sat" to 7, "sun" to 1)

    private class ClockMatch(val range: IntRange, val hour: Int, val minute: Int)

    fun listCommand(text: String): Command? =
        if (listRegex.matches(text.trim())) Command("list_tasks") else null

    fun parse(text: String): Command? {
        val start = startRegex.find(text) ?: return null
        // Speech-to-text often writes "p.m.", so make it "pm".
        val rest = text.substring(start.range.last + 1)
            .replace(meridiemDots) { "${it.groupValues[1]}m" }

        val removals = mutableListOf<IntRange>()
        var repeat = TaskStore.REPEAT_NONE
        var days = emptyList<Int>()

        val weekly = weeklyRegex.find(rest)
        val daily = if (weekly == null) dailyRegex.find(rest) else null
        if (weekly != null) {
            repeat = TaskStore.REPEAT_WEEKLY
            days = dayTokenRegex.findAll(weekly.value)
                .mapNotNull { dayCodes[it.value.take(3).lowercase()] }
                .distinct()
                .sorted()
                .toList()
            removals += weekly.range
        } else if (daily != null) {
            repeat = TaskStore.REPEAT_DAILY
            removals += daily.range
        } else if (namedDayRegex.containsMatchIn(rest)) {
            // Saving these would ring on the wrong day.
            return help("I can't set a one-time reminder for that day yet. Use \"tomorrow\" or \"every Friday\".")
        }

        var mode = "clock"
        var minutes = 0
        var hour = 0
        var minute = 0
        var tomorrow = false
        val relative = if (repeat == TaskStore.REPEAT_NONE) relativeRegex.find(rest) else null

        if (relative != null) {
            minutes = totalMinutes(relative.value)
            if (minutes !in 1..MAX_IN_MINUTES) {
                return help("\"in\" works from 1 minute up to 7 days. For later, use a time like \"tomorrow at 9 am\".")
            }
            mode = "in"
            removals += relative.range
        } else {
            val clock = findClock(rest)
                ?: return help("I could not read a time. Use \"in 10 minutes\" or \"at 9 pm\".")
            hour = clock.hour
            minute = clock.minute
            removals += clock.range

            partOfDayRegex.find(rest)?.let { match ->
                hour = adjustHour(hour, clock, rest, match)
                removals += match.range
            }
            if (repeat == TaskStore.REPEAT_NONE) {
                tomorrowRegex.find(rest)?.let {
                    tomorrow = true
                    removals += it.range
                }
            }
        }

        val title = cleanTitle(removeRanges(rest, removals))
        if (title.isEmpty()) return help("What should I remind you about?")

        return Command(
            action = "add_task",
            params = mapOf(
                "title" to title,
                "repeat" to repeat,
                "mode" to mode,
                "minutes" to minutes.toString(),
                "hour" to hour.toString(),
                "minute" to minute.toString(),
                "days" to days.joinToString(","),
                "tomorrow" to tomorrow.toString(),
            ),
        )
    }

    private fun totalMinutes(phrase: String): Int =
        amountRegex.findAll(phrase).sumOf {
            val amount = it.groupValues[1].toInt()
            if (it.groupValues[2].equals("h", ignoreCase = true)) amount * 60 else amount
        }

    /** Makes "at 9 tonight" mean 21:00. An explicit am or pm always wins. */
    private fun adjustHour(hour: Int, clock: ClockMatch, text: String, partOfDay: MatchResult): Int {
        val timeText = text.substring(clock.range)
        if (timeText.contains("am", true) || timeText.contains("pm", true)) return hour

        val word = partOfDay.groupValues.drop(1).first { it.isNotEmpty() }.lowercase()
        val isEvening = when (word) {
            "morning" -> false
            "afternoon" -> hour in 1..11
            // "2 at night" stays early morning.
            else -> hour in 5..11
        }
        return if (isEvening) hour + 12 else hour
    }

    /** Tries "at 9", then "9 pm", then "21:00", and skips impossible times like "at 25". */
    private fun findClock(text: String): ClockMatch? {
        for (regex in listOf(clockAtRegex, clockMeridiemRegex, clockColonRegex)) {
            val match = regex.find(text) ?: continue
            val hour = match.groupValues[1].toInt()
            val minute = match.groupValues[2].ifEmpty { "0" }.toInt()
            val meridiem = match.groupValues.getOrElse(3) { "" }.lowercase()
            val hour24 = when (meridiem) {
                "am" -> if (hour in 1..12) hour % 12 else -1
                "pm" -> if (hour in 1..12) hour % 12 + 12 else -1
                else -> if (hour in 0..23) hour else -1
            }
            if (hour24 >= 0 && minute in 0..59) return ClockMatch(match.range, hour24, minute)
        }
        return null
    }

    /** Deletes from the end so earlier positions stay valid. Overlapping pieces are skipped. */
    private fun removeRanges(text: String, ranges: List<IntRange>): String {
        val result = StringBuilder(text)
        var limit = Int.MAX_VALUE
        for (range in ranges.sortedByDescending { it.first }) {
            if (range.last >= limit) continue
            result.delete(range.first, range.last + 1)
            limit = range.first
        }
        return result.toString()
    }

    /** Strips leftover glue words, so "to study at" becomes "study". */
    private fun cleanTitle(raw: String): String {
        val edges = charArrayOf(' ', ',', '.', ';', ':', '-')
        var title = raw.replace(Regex("""\s+"""), " ").trim(*edges)
        while (true) {
            val next = title.replace(leadingFiller, "").replace(trailingFiller, "").trim(*edges)
            if (next == title) break
            title = next
        }
        return title.take(MAX_TITLE)
    }

    private fun help(reason: String) = Command("task_help", target = reason)

    private fun pattern(source: String) = Regex(source, RegexOption.IGNORE_CASE)
}
