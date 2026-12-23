package com.haven.assistant.core.util

import android.content.Context
import android.text.format.DateFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt

/** Time text for tasks and reminders. Follows the phone's 12/24-hour setting. */
object TimeFormatter {

    private const val DAY_MILLIS = 86_400_000.0

    /** Keys are [Calendar.DAY_OF_WEEK] values, listed Monday first. */
    val dayNames: Map<Int, String> = linkedMapOf(
        Calendar.MONDAY to "Mon",
        Calendar.TUESDAY to "Tue",
        Calendar.WEDNESDAY to "Wed",
        Calendar.THURSDAY to "Thu",
        Calendar.FRIDAY to "Fri",
        Calendar.SATURDAY to "Sat",
        Calendar.SUNDAY to "Sun",
    )

    /** A time of day without a date, such as "7:30 AM". */
    fun clockText(context: Context, hour: Int, minute: Int): String {
        // UTC has no daylight saving, so no hour is ever skipped or shifted.
        val utc = TimeZone.getTimeZone("UTC")
        val time = Calendar.getInstance(utc).apply {
            clear()
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
        }.time
        return SimpleDateFormat(clockPattern(context), Locale.getDefault())
            .apply { timeZone = utc }
            .format(time)
    }

    /** "Today 7:30 AM", "Tomorrow 7:30 AM" or a date with the time. */
    fun formatWhen(context: Context, millis: Long, now: Long = System.currentTimeMillis()): String {
        val clock = format(clockPattern(context), millis)
        // Rounding keeps 23 and 25 hour days correct.
        val dayDiff = ((startOfDay(millis) - startOfDay(now)) / DAY_MILLIS).roundToInt()
        return when (dayDiff) {
            0 -> "Today $clock"
            1 -> "Tomorrow $clock"
            else -> {
                val pattern = if (yearOf(millis) == yearOf(now)) "EEE d MMM" else "EEE d MMM yyyy"
                "${format(pattern, millis)} $clock"
            }
        }
    }

    fun startOfDay(millis: Long): Long = Calendar.getInstance().apply {
        timeInMillis = millis
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    private fun clockPattern(context: Context): String =
        if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm a"

    private fun format(pattern: String, millis: Long): String =
        SimpleDateFormat(pattern, Locale.getDefault()).format(Date(millis))

    private fun yearOf(millis: Long): Int =
        Calendar.getInstance().apply { timeInMillis = millis }.get(Calendar.YEAR)
}
