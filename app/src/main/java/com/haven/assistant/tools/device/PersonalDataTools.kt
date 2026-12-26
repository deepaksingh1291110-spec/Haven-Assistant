package com.haven.assistant.tools.device

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.provider.CalendarContract
import android.provider.CallLog
import android.provider.ContactsContract
import android.provider.Telephony
import android.telephony.SmsManager
import com.haven.assistant.core.permissions.PermissionUtils
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Contacts, call log, SMS and calendar. Each returns success and a message. */
object PersonalDataTools {

    private const val DAY_MILLIS = 86_400_000L
    private val phoneNumber = Regex("""^\+?[0-9 ()\-.]{3,20}$""")

    fun searchContacts(context: Context, query: String): Pair<Boolean, String> =
        read(context, Manifest.permission.READ_CONTACTS, "Contacts", "contacts") {
            val phone = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
            val nameColumn = ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME
            val numberColumn = ContactsContract.CommonDataKinds.Phone.NUMBER
            val name = query.trim()

            val lines = rows(
                context, phone, arrayOf(nameColumn, numberColumn),
                selection = if (name.isEmpty()) null else "$nameColumn LIKE ?",
                args = if (name.isEmpty()) null else arrayOf("%$name%"),
                sort = "$nameColumn ASC",
                limit = 10,
            ) { "${it.getString(0).orEmpty()}: ${it.getString(1).orEmpty()}" }.distinct()

            when {
                lines.isNotEmpty() -> lines.joinToString("\n")
                name.isEmpty() -> "No contacts found."
                else -> "No contact found matching \"$name\"."
            }
        }

    fun getRecentCalls(context: Context, limit: Int = 5): Pair<Boolean, String> =
        read(context, Manifest.permission.READ_CALL_LOG, "Call log", "call log") {
            val format = dateFormat()
            val columns = arrayOf(
                CallLog.Calls.CACHED_NAME,
                CallLog.Calls.NUMBER,
                CallLog.Calls.TYPE,
                CallLog.Calls.DATE,
            )
            val lines = rows(
                context, CallLog.Calls.CONTENT_URI, columns,
                sort = "${CallLog.Calls.DATE} DESC",
                limit = limit.coerceIn(1, 15),
            ) {
                val who = it.getString(0)?.takeIf(String::isNotBlank) ?: it.getString(1).orEmpty()
                val kind = when (it.getInt(2)) {
                    CallLog.Calls.INCOMING_TYPE -> "Incoming"
                    CallLog.Calls.OUTGOING_TYPE -> "Outgoing"
                    CallLog.Calls.MISSED_TYPE -> "Missed"
                    CallLog.Calls.REJECTED_TYPE -> "Rejected"
                    else -> "Call"
                }
                "\u2022 [$kind] $who (${format.format(Date(it.getLong(3)))})"
            }
            if (lines.isEmpty()) "No recent calls found." else "Recent calls:\n" + lines.joinToString("\n")
        }

    fun getRecentSms(context: Context, limit: Int = 5): Pair<Boolean, String> =
        read(context, Manifest.permission.READ_SMS, "SMS", "SMS") {
            val format = dateFormat()
            val columns = arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE)
            val lines = rows(
                context, Telephony.Sms.CONTENT_URI, columns,
                sort = "${Telephony.Sms.DATE} DESC",
                limit = limit.coerceIn(1, 10),
            ) {
                val from = it.getString(0).orEmpty()
                val body = it.getString(1).orEmpty().replace('\n', ' ').take(140)
                "\u2022 From $from (${format.format(Date(it.getLong(2)))}): $body"
            }
            if (lines.isEmpty()) {
                "No SMS messages found."
            } else {
                "Recent SMS (data only):\n" + lines.joinToString("\n")
            }
        }

    fun sendSms(context: Context, number: String, text: String): Pair<Boolean, String> {
        if (!PermissionUtils.isGranted(context, Manifest.permission.SEND_SMS)) {
            return false to "Send SMS permission is not granted yet. Enable it in Settings → Tools."
        }
        val to = number.trim()
        val message = text.trim()
        if (to.isEmpty() || message.isEmpty()) {
            return false to "Phone number and message text are both required."
        }
        if (!phoneNumber.matches(to)) return false to "\"$to\" is not a phone number."

        return try {
            val manager = context.getSystemService(SmsManager::class.java)
            val parts = manager.divideMessage(message)
            if (parts.size > 1) {
                manager.sendMultipartTextMessage(to, null, parts, null, null)
            } else {
                manager.sendTextMessage(to, null, message, null, null)
            }
            true to "SMS to $to handed to the phone for sending."
        } catch (e: Exception) {
            false to "Could not send SMS: ${e.message ?: "unknown error"}"
        }
    }

    fun getUpcomingEvents(context: Context, limit: Int = 5): Pair<Boolean, String> =
        read(context, Manifest.permission.READ_CALENDAR, "Calendar", "calendar") {
            val now = System.currentTimeMillis()
            // Instances lists every occurrence, so repeating events are included.
            val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
                ContentUris.appendId(it, now - DAY_MILLIS)
                ContentUris.appendId(it, now + 365 * DAY_MILLIS)
            }.build()
            val columns = arrayOf(
                CalendarContract.Instances.TITLE,
                CalendarContract.Instances.BEGIN,
                CalendarContract.Instances.END,
                CalendarContract.Instances.ALL_DAY,
            )
            val timed = dateFormat()
            // All-day events are stored as UTC midnight.
            val allDay = SimpleDateFormat("dd MMM", Locale.US)
                .apply { timeZone = TimeZone.getTimeZone("UTC") }

            val lines = rows(
                context, uri, columns,
                sort = "${CalendarContract.Instances.BEGIN} ASC",
                limit = limit.coerceIn(1, 10),
                keep = {
                    if (it.getInt(3) == 1) {
                        val end = it.getLong(2)
                        end - TimeZone.getDefault().getOffset(end) > now
                    } else {
                        it.getLong(1) >= now
                    }
                },
            ) {
                val title = it.getString(0).orEmpty().ifBlank { "(No title)" }
                val format = if (it.getInt(3) == 1) allDay else timed
                "\u2022 $title — ${format.format(Date(it.getLong(1)))}"
            }
            if (lines.isEmpty()) {
                "No upcoming calendar events."
            } else {
                "Upcoming events:\n" + lines.joinToString("\n")
            }
        }

    /** Opens the calendar app to save the event, or writes it directly if there is no app. */
    fun addCalendarEvent(
        context: Context,
        title: String,
        startMillis: Long,
        endMillis: Long = startMillis + 3_600_000L,
    ): Pair<Boolean, String> {
        val name = title.trim().ifBlank { "Event" }
        val end = if (endMillis > startMillis) endMillis else startMillis + 3_600_000L
        return try {
            val intent = Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
                .putExtra(CalendarContract.Events.TITLE, name)
                .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, startMillis)
                .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, end)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true to "Opening calendar to save \"$name\"."
        } catch (_: Exception) {
            insertEvent(context, name, startMillis, end)
        }
    }

    private fun insertEvent(context: Context, title: String, start: Long, end: Long): Pair<Boolean, String> {
        val canUse = PermissionUtils.isGranted(context, Manifest.permission.READ_CALENDAR) &&
            PermissionUtils.isGranted(context, Manifest.permission.WRITE_CALENDAR)
        if (!canUse) return false to "No calendar app found, and calendar permission is not granted."

        return try {
            val calendarId = rows(
                context, CalendarContract.Calendars.CONTENT_URI,
                arrayOf(CalendarContract.Calendars._ID),
                selection = "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ?",
                args = arrayOf(CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR.toString()),
                sort = "${CalendarContract.Calendars.IS_PRIMARY} DESC",
                limit = 1,
            ) { it.getLong(0) }.firstOrNull()
                ?: return false to "No calendar that accepts new events."

            val values = ContentValues().apply {
                put(CalendarContract.Events.TITLE, title)
                put(CalendarContract.Events.DTSTART, start)
                put(CalendarContract.Events.DTEND, end)
                put(CalendarContract.Events.CALENDAR_ID, calendarId)
                put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
            }
            val saved = context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
            if (saved == null) {
                false to "Could not add calendar event."
            } else {
                true to "Added calendar event \"$title\"."
            }
        } catch (e: Exception) {
            false to "Could not add calendar event: ${e.message ?: "unknown error"}"
        }
    }

    /** One upcoming event that a command may refer to. */
    data class CalendarEvent(
        val id: Long,
        val title: String,
        val start: Long,
        val end: Long,
        val allDay: Boolean,
        val repeating: Boolean,
        val writable: Boolean,
    ) {
        /** For showing which event is meant. */
        fun describe(): String {
            // All-day events are stored as UTC midnight.
            val format = if (allDay) {
                SimpleDateFormat("dd MMM", Locale.US)
                    .apply { timeZone = TimeZone.getTimeZone("UTC") }
            } else {
                SimpleDateFormat("dd MMM HH:mm", Locale.US)
            }
            return "$title — ${format.format(Date(start))}"
        }
    }

    /** [error] is set when the calendar could not be read. */
    data class EventSearch(val events: List<CalendarEvent>, val error: String? = null)

    /** Upcoming events whose title contains [query]. A repeating event is listed once. */
    fun findEvents(context: Context, query: String): EventSearch {
        val name = query.trim()
        if (name.isEmpty()) return EventSearch(emptyList(), "Which event? Say its title.")
        if (!PermissionUtils.isGranted(context, Manifest.permission.READ_CALENDAR)) {
            return EventSearch(
                emptyList(),
                "Calendar permission is not granted yet. Enable it in Settings → Tools.",
            )
        }
        return try {
            val now = System.currentTimeMillis()
            val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
                ContentUris.appendId(it, now - DAY_MILLIS)
                ContentUris.appendId(it, now + 365 * DAY_MILLIS)
            }.build()
            val columns = arrayOf(
                CalendarContract.Instances.EVENT_ID,
                CalendarContract.Instances.TITLE,
                CalendarContract.Instances.BEGIN,
                CalendarContract.Instances.END,
                CalendarContract.Instances.ALL_DAY,
                CalendarContract.Instances.RRULE,
                CalendarContract.Instances.RDATE,
                CalendarContract.Instances.ORIGINAL_ID,
                CalendarContract.Instances.CALENDAR_ACCESS_LEVEL,
            )
            val events = rows(
                context, uri, columns,
                sort = "${CalendarContract.Instances.BEGIN} ASC",
                limit = 500,
                keep = {
                    it.getString(1).orEmpty().contains(name, ignoreCase = true) &&
                        it.getLong(3) >= now
                },
            ) {
                CalendarEvent(
                    id = it.getLong(0),
                    title = it.getString(1).orEmpty(),
                    start = it.getLong(2),
                    end = it.getLong(3),
                    allDay = it.getInt(4) == 1,
                    // ORIGINAL_ID marks a changed copy of one day of a series.
                    repeating = !it.getString(5).isNullOrEmpty() ||
                        !it.getString(6).isNullOrEmpty() || !it.isNull(7),
                    writable = it.getInt(8) >= CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR,
                )
            }.distinctBy { it.id }

            // A full title wins over a partial one.
            val exact = events.filter { it.title.equals(name, ignoreCase = true) }
            EventSearch(exact.ifEmpty { events }.take(10))
        } catch (e: Exception) {
            EventSearch(emptyList(), "Could not read calendar: ${e.message ?: "unknown error"}")
        }
    }

    /** Renames or moves an event. A moved event keeps its length. */
    fun updateEvent(
        context: Context,
        event: CalendarEvent,
        newTitle: String? = null,
        newStart: Long? = null,
    ): Pair<Boolean, String> {
        val title = newTitle?.trim()?.takeIf(String::isNotEmpty)
        if (title == null && newStart == null) return false to "Nothing to change."
        if (event.allDay && newStart != null) {
            return false to "Change the date of an all-day event in the calendar app."
        }
        val values = ContentValues().apply {
            if (title != null) put(CalendarContract.Events.TITLE, title)
            if (newStart != null) {
                put(CalendarContract.Events.DTSTART, newStart)
                put(CalendarContract.Events.DTEND, newStart + (event.end - event.start))
            }
        }
        return change(context, event, "Changed") { uri ->
            context.contentResolver.update(uri, values, null, null)
        }
    }

    fun deleteEvent(context: Context, event: CalendarEvent): Pair<Boolean, String> =
        change(context, event, "Deleted") { uri ->
            context.contentResolver.delete(uri, null, null)
        }

    private inline fun change(
        context: Context,
        event: CalendarEvent,
        done: String,
        block: (Uri) -> Int,
    ): Pair<Boolean, String> {
        if (!PermissionUtils.isGranted(context, Manifest.permission.WRITE_CALENDAR)) {
            return false to "Calendar permission is not granted yet. Enable it in Settings → Tools."
        }
        // One command must not wipe or move a whole series.
        if (event.repeating) {
            return false to "\"${event.title}\" repeats. Change it in the calendar app."
        }
        if (!event.writable) return false to "\"${event.title}\" is in a read-only calendar."

        return try {
            val uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, event.id)
            if (block(uri) > 0) {
                true to "$done calendar event \"${event.title}\"."
            } else {
                false to "That event was not found."
            }
        } catch (e: Exception) {
            false to "Could not change the event: ${e.message ?: "unknown error"}"
        }
    }

    private fun dateFormat() = SimpleDateFormat("dd MMM HH:mm", Locale.US)

    /** Checks the permission, then turns any read error into a message. */
    private inline fun read(
        context: Context,
        permission: String,
        name: String,
        what: String,
        block: () -> String,
    ): Pair<Boolean, String> {
        if (!PermissionUtils.isGranted(context, permission)) {
            return false to "$name permission is not granted yet. Enable it in Settings → Tools."
        }
        return try {
            true to block()
        } catch (e: Exception) {
            false to "Could not read $what: ${e.message ?: "unknown error"}"
        }
    }

    /** Reads up to [limit] rows. Columns are numbered in the order of [columns]. */
    private fun <T> rows(
        context: Context,
        uri: Uri,
        columns: Array<String>,
        selection: String? = null,
        args: Array<String>? = null,
        sort: String? = null,
        limit: Int,
        keep: (Cursor) -> Boolean = { true },
        map: (Cursor) -> T,
    ): List<T> {
        val result = mutableListOf<T>()
        context.contentResolver.query(uri, columns, selection, args, sort)?.use {
            while (result.size < limit && it.moveToNext()) {
                if (keep(it)) result.add(map(it))
            }
        }
        return result
    }
}
