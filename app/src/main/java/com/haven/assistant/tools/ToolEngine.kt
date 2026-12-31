package com.haven.assistant.tools

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.provider.AlarmClock
import android.widget.Toast
import com.haven.assistant.accessibility.HavenAccessibilityService
import com.haven.assistant.ai.llm.ThinkingParser
import com.haven.assistant.core.config.AppConstants
import com.haven.assistant.core.config.AppSettings
import com.haven.assistant.core.config.AssistantPrefs
import com.haven.assistant.core.logging.CommandLog
import com.haven.assistant.core.permissions.PermissionUtils
import com.haven.assistant.core.util.TimeFormatter
import com.haven.assistant.messaging.HavenNotificationListener
import com.haven.assistant.messaging.NotificationReplyClient
import com.haven.assistant.tasks.data.Task
import com.haven.assistant.tasks.data.TaskStore
import com.haven.assistant.tasks.scheduler.TaskScheduler
import com.haven.assistant.tools.device.AppIntentTools
import com.haven.assistant.tools.device.HardwareControlTools
import com.haven.assistant.tools.device.PersonalDataTools
import com.haven.assistant.tools.device.SystemInfoTools
import com.haven.assistant.tools.model.Command
import com.haven.assistant.tools.model.DraftReply
import com.haven.assistant.tools.model.SpeakerTier
import com.haven.assistant.tools.model.ToolResult
import com.haven.assistant.tools.parser.ModelToolCallParser
import com.haven.assistant.tools.parser.RulesRouter
import com.haven.assistant.tools.safety.SafetyGate
import java.util.Calendar
import java.util.Locale
import org.json.JSONObject

/** Finds the command, checks it with [SafetyGate], then runs it. */
object ToolEngine {

    private const val MAX_LISTED = 8
    private const val SCREEN_CHANNEL = "screen_control"
    private const val SCREEN_NOTIFICATION = 7301

    // A DraftReply with one of these as its app is a change waiting for approval.
    // Its sender is the item's title, and its text holds the details as JSON.
    private const val TASK_EDIT = "task_edit"
    private const val TASK_DELETE = "task_delete"
    private const val EVENT_EDIT = "event_edit"
    private const val EVENT_DELETE = "event_delete"
    val CHANGE_KINDS = setOf(TASK_EDIT, TASK_DELETE, EVENT_EDIT, EVENT_DELETE)
    private const val TASK_HELP =
        "Try:\n- remind me to drink water in 10 minutes\n- remind me to study at 9 pm\n" +
            "- remind me every day at 7 am to exercise\n" +
            "- remind me every Monday and Friday at 6 pm to go to the gym\n- show my tasks"
    private const val UNKNOWN_ANSWER =
        "I didn't recognize a built-in command for that yet. Select a .gguf model in Models to " +
            "handle open-ended requests.\n\nTry: \"turn on flashlight\", \"is wifi on\", " +
            "\"battery status\", \"open WhatsApp\", \"check messages\", or " +
            "\"remind me to study at 9 pm\"."

    fun handleInput(context: Context, input: String, tier: SpeakerTier = SpeakerTier.OWNER): ToolResult {
        val command = RulesRouter.parse(input)
        if (command.action == "unknown") {
            CommandLog.add(context, input, command.layer, "unknown", "no_rule_match")
            return ToolResult(
                ok = false,
                thinking = "1. Layer: ${command.layer}\n2. Result: No rule matched.\n" +
                    "3. Next: Handing off to on-device GGUF model if available.",
                answer = UNKNOWN_ANSWER,
                unknown = true,
            )
        }
        return execute(context, command, input, tier)
    }

    /**
     * Runs a screen command, or takes the answer to "which one?". Returns null when
     * [input] is neither. Only the chat may call this, with the user's own typed or spoken
     * words: model replies, messages and tasks never control the screen.
     */
    fun handleScreen(context: Context, input: String): ToolResult? {
        if (Looper.myLooper() != Looper.getMainLooper()) return null
        val command = RulesRouter.parse(input)
        val isCommand = command.action == "screen"
        val service = HavenAccessibilityService.instance
        if (!isCommand && service == null) return null
        if (!AssistantPrefs(context).isEnabled) {
            return if (isCommand) screenResult(false, "Assistant is switched off.") else null
        }
        if (service == null) {
            return screenResult(false, "First turn on Screen control in Settings > Tools.")
        }

        // A problem found at once is shown in the chat. Later results arrive while
        // another app is open, so they are shown as a notification.
        val app = context.applicationContext
        var atOnce: String? = null
        var returned = false
        val onDone: (String) -> Unit = { text ->
            if (returned) {
                showScreenResult(app, text)
            } else {
                atOnce = text
            }
        }
        if (isCommand) {
            val allowed = AppSettings(context).allowedScreenApps
            service.run(command.target, allowed, onDone)
        } else if (!service.answer(input, onDone)) {
            return null
        }
        returned = true
        CommandLog.add(context, input, "rules", "screen", "started")
        return screenResult(true, atOnce ?: "Working on it.")
    }

    // The task is the user's own message. The model's details are only hints, and the
    // permit checks the name and message against those words.
    private fun startScreenTask(
        context: Context,
        command: Command,
        userInput: String,
        tier: SpeakerTier,
    ): ToolResult {
        val service = HavenAccessibilityService.instance
        val problem = when {
            !AssistantPrefs(context).isEnabled -> "Assistant is switched off."
            tier != SpeakerTier.OWNER -> "Only the owner can control the screen."
            Looper.myLooper() != Looper.getMainLooper() -> "Screen control works only from the chat."
            SafetyGate.isLocked(context) -> "Unlock your phone first."
            service == null -> "First turn on Screen control in Settings > Tools."
            else -> null
        }
        if (problem != null || service == null) return screenResult(false, problem.orEmpty())

        val app = context.applicationContext
        var atOnce: String? = null
        var returned = false
        val allowed = AppSettings(context).allowedScreenApps
        service.runAgent(
            task = userInput,
            allowedApps = allowed,
            appName = command.params["app"],
            personName = command.params["person"],
            message = command.params["message"],
        ) { text ->
            if (returned) {
                showScreenResult(app, text)
            } else {
                atOnce = text
            }
        }
        returned = true
        CommandLog.add(context, userInput, "gguf", "screen_task", "started")
        return screenResult(true, atOnce ?: "Working on it.")
    }

    private fun screenResult(ok: Boolean, answer: String) = ToolResult(
        ok = ok,
        thinking = "1. Layer: rules\n2. Action: screen control",
        answer = answer,
        action = "screen",
        skipModelFollowup = true,
    )

    // A toast cuts long text, so a notification holds the full list of names.
    private fun showScreenResult(context: Context, text: String) {
        Toast.makeText(context, text, Toast.LENGTH_LONG).show()
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                SCREEN_CHANNEL,
                "Screen control",
                NotificationManager.IMPORTANCE_HIGH,
            ),
        )
        val builder = Notification.Builder(context, SCREEN_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Haven")
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setAutoCancel(true)
        context.packageManager.getLaunchIntentForPackage(context.packageName)?.let { open ->
            builder.setContentIntent(
                PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE),
            )
        }
        manager.notify(SCREEN_NOTIFICATION, builder.build())
    }

    /** Returns null when the model replied with normal chat text. */
    fun executeModelJson(
        context: Context,
        rawAnswer: String,
        userInput: String,
        tier: SpeakerTier = SpeakerTier.OWNER,
    ): ToolResult? {
        val command = ModelToolCallParser.parse(rawAnswer) ?: return null
        if (command.action == "screen_task") {
            return startScreenTask(context, command, userInput, tier)
                .copy(modelJson = ThinkingParser.strip(rawAnswer))
        }
        val result = execute(context, command, userInput, tier)
        return result.copy(
            action = command.action,
            modelJson = ThinkingParser.strip(rawAnswer),
            // A draft waits for the user. The model hears the outcome after Send or Cancel.
            skipModelFollowup = result.skipModelFollowup || result.draftReply != null,
        )
    }

    fun executeConfirmedReply(context: Context, draft: DraftReply): ToolResult {
        if (!AssistantPrefs(context).isEnabled) {
            return ToolResult(
                ok = false,
                thinking = "SafetyGate: Assistant is switched off.",
                answer = "Assistant is off. Reply was not sent.",
            )
        }
        if (draft.app in CHANGE_KINDS) return applyChange(context, draft)
        val text = withAiLabel(draft.text)
        val (ok, message) = if (draft.app.equals("sms", ignoreCase = true)) {
            PersonalDataTools.sendSms(context, draft.sender, text)
        } else {
            NotificationReplyClient.sendReply(draft.sender, draft.app, text)
        }
        val outcome = if (ok) "sent" else "failed"
        CommandLog.add(context, "confirm_reply:${draft.sender}", "user_confirm", "reply_message", outcome)
        return ToolResult(
            ok = ok,
            thinking = "1. Action: reply_message (confirmed by user)\n" +
                "2. Target: ${draft.sender} (${draft.app})\n3. Outcome: $message",
            answer = message,
        )
    }

    private fun execute(context: Context, command: Command, input: String, tier: SpeakerTier): ToolResult {
        val blocked = SafetyGate.check(context, command, tier)
        if (blocked != null) {
            CommandLog.add(context, input, command.layer, command.action, "blocked")
            return ToolResult(
                ok = false,
                thinking = "1. Layer: ${command.layer}\n2. Parsed: ${command.action} " +
                    "(${command.target})\n3. SafetyGate: $blocked",
                answer = blocked,
                action = command.action,
            )
        }
        val result = dispatch(context, command, tier)
        CommandLog.add(context, input, command.layer, command.action, if (result.ok) "ok" else "failed")
        return result
    }

    private fun dispatch(context: Context, command: Command, tier: SpeakerTier): ToolResult {
        val target = command.target
        val params = command.params
        fun number(key: String) = params[key]?.trim()?.toIntOrNull()
        fun flag(key: String) = params[key]?.equals("true", ignoreCase = true) ?: true

        return when (command.action) {
            "flashlight" ->
                done(command, HardwareControlTools.setFlashlight(context, flag("on")))
            "set_volume" -> done(
                command,
                HardwareControlTools.setVolume(context, params["mode"] ?: "up", number("value") ?: 50),
            )
            "media_control" -> done(
                command,
                HardwareControlTools.mediaControl(context, params["command"] ?: target.ifEmpty { "toggle" }),
            )
            "set_brightness" -> done(
                command,
                HardwareControlTools.setBrightness(context, number("percent") ?: target.toIntOrNull() ?: 50),
            )
            "set_dnd" -> done(command, HardwareControlTools.setDnd(context, flag("on")))
            "set_rotation" -> done(command, HardwareControlTools.setRotation(context, flag("auto")))

            "get_status" -> done(command, true to SystemInfoTools.getStatusSummary(context))
            "battery_storage" -> done(command, true to SystemInfoTools.getBatteryAndStorage(context))
            "get_location" -> done(command, SystemInfoTools.getLastLocation(context))

            // Reached only from voice triggers, tasks or the model, never from the chat.
            "screen" -> done(
                command,
                false to "Screen commands work only when you type or speak them in Haven's chat.",
            )

            "open_panel" -> done(command, AppIntentTools.openPanel(context, target))
            "open_app" -> done(command, AppIntentTools.openApp(context, target))
            "open_camera" -> done(command, AppIntentTools.openCamera(context))
            "open_recorder" -> done(command, AppIntentTools.openAudioRecorder(context))
            "open_maps" -> done(command, AppIntentTools.openMaps(context, target))
            "web_search" -> done(command, AppIntentTools.openWebSearch(context, target))
            "set_timer" ->
                done(command, AppIntentTools.setTimer(context, number("seconds") ?: 0))
            "set_alarm" -> {
                // Never guess an hour: a wrong alarm is worse than none.
                val hour = number("hour")
                if (hour == null) {
                    done(command, false to "What time should the alarm ring?")
                } else {
                    done(command, AppIntentTools.setAlarm(context, hour, number("minute") ?: 0, target))
                }
            }
            "get_clipboard" -> done(command, AppIntentTools.getClipboard(context))
            "copy_clipboard" -> done(
                command,
                AppIntentTools.copyToClipboard(context, params["text"].orEmpty().ifEmpty { target }),
            )

            "search_contacts" -> done(command, PersonalDataTools.searchContacts(context, target))
            "get_call_log" ->
                done(command, PersonalDataTools.getRecentCalls(context, number("limit") ?: 5))
            "get_sms" -> done(command, PersonalDataTools.getRecentSms(context, number("limit") ?: 5))
            "get_calendar" ->
                done(command, PersonalDataTools.getUpcomingEvents(context, number("limit") ?: 5))
            "add_calendar_event" -> addEvent(context, command)

            "get_messages" -> {
                val listener = ComponentName(context, HavenNotificationListener::class.java)
                val access = PermissionUtils.hasNotificationListenerAccess(context, listener)
                done(command, access to NotificationReplyClient.formatRecentMessages(context, target))
            }
            "reply_message" -> reply(context, command)
            "send_sms" -> draftSms(command)

            "add_task" -> addTask(context, command, tier)
            "list_tasks" -> listTasks(context, command)
            "edit_task" -> draftTaskChange(context, command, delete = false)
            "delete_task" -> draftTaskChange(context, command, delete = true)
            "edit_event" -> draftEventChange(context, command, delete = false)
            "delete_event" -> draftEventChange(context, command, delete = true)
            "next_alarm" -> done(command, true to nextAlarm(context))
            "show_alarms" -> done(command, showAlarms(context))
            "task_help" -> done(command, false to "$target\n\n$TASK_HELP")
            else -> done(command, false to "Unsupported action: ${command.action}")
        }
    }

    private fun header(command: Command): String {
        val target = if (command.target.isEmpty()) "" else " (target: ${command.target})"
        return "1. Layer: ${command.layer}\n2. Action: ${command.action}$target"
    }

    private fun done(command: Command, outcome: Pair<Boolean, String>) = ToolResult(
        ok = outcome.first,
        thinking = "${header(command)}\n3. ${if (outcome.first) "Done." else "Not done."}",
        answer = outcome.second,
    )

    private fun draft(command: Command, draft: DraftReply, preview: String) = ToolResult(
        ok = true,
        thinking = "${header(command)}\n3. Draft mode: waiting for your confirmation.",
        answer = preview,
        draftReply = draft,
        skipModelFollowup = true,
    )

    private fun draftSms(command: Command): ToolResult {
        val number = command.target.trim()
        val text = command.params["text"].orEmpty().trim()
        if (number.isEmpty() || text.isEmpty()) {
            return done(command, false to "Please give both the phone number and message text.")
        }
        val preview = "Ready to send SMS to $number:\n\"${withAiLabel(text)}\""
        return draft(command, DraftReply("sms", number, text), preview)
    }

    private fun reply(context: Context, command: Command): ToolResult {
        val text = command.params["text"].orEmpty().trim()
        val app = command.params["app"].orEmpty().trim().lowercase(Locale.ROOT)
        if (text.isEmpty()) return done(command, false to "What should I say to ${command.target}?")

        // Several people with this name: list them instead of choosing or sharing.
        NotificationReplyClient.whichPerson(command.target, app)?.let {
            return done(command, false to it).copy(finalAnswer = true)
        }

        val labeled = withAiLabel(text)
        val match = NotificationReplyClient.findReplyTarget(command.target, app)
            // Only one app is opened, so the model may only answer after this.
            ?: return share(context, command, app, labeled).copy(finalAnswer = true)

        // The model may misread a request, so you approve what it writes before it is sent.
        if (command.layer == "gguf") {
            val preview = "Ready to reply to ${match.sender} (${match.appLabel}):\n\"$labeled\""
            return draft(command, DraftReply(match.appLabel, match.sender, text), preview)
        }
        val (ok, message) = NotificationReplyClient.sendReply(match.sender, match.appLabel, labeled)
        val answer = if (ok) "Sent to ${match.sender} (${match.appLabel}):\n\"$labeled\"" else message
        return done(command, ok to answer)
    }

    /** With no notification to reply to, opens the messaging app with the text filled in. */
    private fun share(context: Context, command: Command, app: String, text: String): ToolResult {
        val packageName = when (app) {
            "whatsapp" -> "com.whatsapp"
            "telegram" -> "org.telegram.messenger"
            "instagram" -> "com.instagram.android"
            else -> null
        }
        val intent = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, text)
            .setPackage(packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            val where = app.ifEmpty { "your messaging app" }
            done(command, true to "Opened $where with your message ready:\n\"$text\"")
        } catch (_: Exception) {
            val where = app.ifEmpty { "messaging app" }
            done(command, false to "Could not open $where automatically.")
        }
    }

    private fun addTask(context: Context, command: Command, tier: SpeakerTier): ToolResult {
        val params = command.params
        fun invalid(reason: String) = done(command, false to "$reason\n\n$TASK_HELP")

        val title = params["title"].orEmpty().ifBlank { command.target }.trim()
        if (title.isEmpty()) return invalid("What should I remind you about?")
        val repeat = params["repeat"] ?: TaskStore.REPEAT_NONE
        val known = listOf(TaskStore.REPEAT_NONE, TaskStore.REPEAT_DAILY, TaskStore.REPEAT_WEEKLY)
        if (repeat !in known) return invalid("I don't support that repeat pattern.")

        val days = params["days"].orEmpty().split(",")
            .mapNotNull { it.trim().toIntOrNull() }
            .filter { it in 1..7 }
        if (repeat == TaskStore.REPEAT_WEEKLY && days.isEmpty()) return invalid("Which days?")

        val now = System.currentTimeMillis()
        var hour = params["hour"]?.toIntOrNull() ?: -1
        var minute = params["minute"]?.toIntOrNull() ?: 0
        var onceAt = 0L

        if (repeat == TaskStore.REPEAT_NONE && params["mode"] == "in") {
            val minutes = params["minutes"]?.toLongOrNull() ?: 0L
            if (minutes <= 0) return invalid("In how many minutes?")
            onceAt = now + minutes * 60_000L
            val time = Calendar.getInstance().apply { timeInMillis = onceAt }
            hour = time.get(Calendar.HOUR_OF_DAY)
            minute = time.get(Calendar.MINUTE)
        } else {
            if (hour !in 0..23 || minute !in 0..59) return invalid("What time?")
            if (repeat == TaskStore.REPEAT_NONE) {
                onceAt = nextClockTime(hour, minute, params["tomorrow"] == "true", now)
            }
        }

        val task = Task(
            id = TaskStore.newId(),
            title = title,
            hour = hour,
            minute = minute,
            repeat = repeat,
            days = if (repeat == TaskStore.REPEAT_WEEKLY) days else emptyList(),
            onceAtMillis = onceAt,
            createdBy = tier.name.lowercase(Locale.ROOT),
        )
        TaskStore.save(context, task)
        val exact = TaskScheduler.schedule(context, task)

        var answer = "Okay, I will remind you: $title\n${describe(context, task, now)}"
        if (!exact) {
            answer += "\n\nNote: Android allowed only an approximate alarm, so it may be a little late."
        }
        if (!PermissionUtils.canPostNotifications(context)) {
            answer += "\n\nNote: notifications are off for Haven, so the reminder cannot show."
        }
        return done(command, true to answer)
    }

    /** The model gives a date and clock time, and the app works out the milliseconds. */
    private fun addEvent(context: Context, command: Command): ToolResult {
        val title = command.target.ifBlank { command.params["title"].orEmpty() }.trim()
        if (title.isEmpty()) return done(command, false to "What is the event called?")
        // Never guess a time.
        val hour = command.params["hour"]?.trim()?.toIntOrNull()
            ?: return done(command, false to "What time is the event?")
        val date = command.params["date"].orEmpty().trim()
        val tomorrow = command.params["tomorrow"] == "true"
        val now = System.currentTimeMillis()
        val picked = newStart(now, date, tomorrow, hour, command.params["minute"])
            ?: return done(command, false to "I could not understand that date or time.")
        val start = picked - picked % 60_000L
        if (start < now) return done(command, false to "That time has already passed. Which day?")
        return done(command, PersonalDataTools.addCalendarEvent(context, title, start))
    }

    private fun listTasks(context: Context, command: Command): ToolResult {
        val now = System.currentTimeMillis()
        val tasks = sortedTasks(context, now)
        if (tasks.isEmpty()) {
            return done(
                command,
                true to "You have no tasks yet. Try: \"remind me to drink water in 10 minutes\".",
            )
        }
        val lines = tasks.take(MAX_LISTED).mapIndexed { index, task ->
            val title = task.title.ifBlank { "Reminder" }
            "${index + 1}. $title\n    ${describe(context, task, now)}"
        }
        val hidden = tasks.size - lines.size
        val more = if (hidden > 0) {
            "\n\n...and $hidden more. Open Settings > Tools > Tasks to see all."
        } else {
            ""
        }
        return done(command, true to lines.joinToString("\n\n") + more)
    }

    /** Active tasks first, then missed, then done. "task 2" means the 2nd of this order. */
    private fun sortedTasks(context: Context, now: Long): List<Task> =
        TaskStore.all(context).sortedWith(
            compareBy<Task> {
                when {
                    it.done -> 2
                    TaskScheduler.nextTriggerMillis(it, now) == null -> 1
                    else -> 0
                }
            }.thenBy { TaskScheduler.nextTriggerMillis(it, now) ?: it.createdAt },
        )

    // ---- Changing tasks and events ----

    private fun draftTaskChange(context: Context, command: Command, delete: Boolean): ToolResult {
        val now = System.currentTimeMillis()
        val tasks = sortedTasks(context, now)
        if (tasks.isEmpty()) return done(command, false to "There are no saved tasks.")
        val query = command.target.trim()
        if (query.isEmpty()) return done(command, false to "Which task? Say its name.")

        val number = query.toIntOrNull()
        val named = tasks.filter { it.title.contains(query, ignoreCase = true) }
        val exact = named.filter { it.title.equals(query, ignoreCase = true) }
        val matches = when {
            number != null -> listOfNotNull(tasks.getOrNull(number - 1))
            else -> exact.ifEmpty { named }
        }
        if (matches.isEmpty()) return done(command, false to "No task matches \"$query\".")
        if (matches.size > 1) {
            val lines = matches.take(MAX_LISTED).joinToString("\n") {
                "${tasks.indexOf(it) + 1}. ${it.title} (${describe(context, it, now)})"
            }
            return done(command, false to "More than one task matches. Say its number:\n$lines")
        }

        val task = matches.first()
        val details = JSONObject().put("id", task.id)
        val current = "${task.title}\n${describe(context, task, now)}"
        if (delete) {
            return draft(command, change(TASK_DELETE, task.title, details), "Delete this task?\n$current")
        }

        val newTitle = command.params["new_title"].orEmpty().trim()
        val hour = command.params["hour"]?.trim()?.toIntOrNull()
        val minute = command.params["minute"]?.trim()?.toIntOrNull()
        if (newTitle.isEmpty() && hour == null && minute == null) {
            return done(command, false to "What should I change: the name or the time?")
        }
        val changes = mutableListOf<String>()
        if (newTitle.isNotEmpty()) {
            details.put("title", newTitle)
            changes += "Name: $newTitle"
        }
        if (hour != null || minute != null) {
            val h = hour ?: task.hour
            // A new hour without minutes means on the hour.
            val m = minute ?: if (hour != null) 0 else task.minute
            if (h !in 0..23 || m !in 0..59) return done(command, false to "What time?")
            details.put("hour", h).put("minute", m)
                .put("tomorrow", command.params["tomorrow"] == "true")
            changes += "Time: ${TimeFormatter.clockText(context, h, m)}"
        }
        val preview = "Change this task?\n$current\n\n${changes.joinToString("\n")}"
        return draft(command, change(TASK_EDIT, task.title, details), preview)
    }

    private fun draftEventChange(context: Context, command: Command, delete: Boolean): ToolResult {
        val search = PersonalDataTools.findEvents(context, command.target)
        search.error?.let { return done(command, false to it) }
        val events = search.events
        if (events.isEmpty()) {
            return done(command, false to "No upcoming event matches \"${command.target}\".")
        }
        if (events.size > 1) {
            val lines = events.joinToString("\n") { "\u2022 ${it.describe()}" }
            return done(command, false to "More than one event matches. Say the full title:\n$lines")
        }

        val event = events.first()
        if (event.repeating || !event.writable) {
            return done(command, false to "\"${event.title}\" can only be changed in the calendar app.")
        }
        val details = JSONObject().put("id", event.id)
        if (delete) {
            val preview = "Delete this event?\n${event.describe()}"
            return draft(command, change(EVENT_DELETE, event.title, details), preview)
        }

        val newTitle = command.params["new_title"].orEmpty().trim()
        val hour = command.params["hour"]?.trim()?.toIntOrNull()
        val date = command.params["date"].orEmpty().trim()
        val tomorrow = command.params["tomorrow"] == "true"
        val moved = hour != null || date.isNotEmpty() || tomorrow
        if (newTitle.isEmpty() && !moved) {
            return done(command, false to "What should I change: the title, date or time?")
        }
        val changes = mutableListOf<String>()
        if (newTitle.isNotEmpty()) {
            details.put("title", newTitle)
            changes += "Title: $newTitle"
        }
        if (moved) {
            if (event.allDay) {
                return done(command, false to "Change the date of an all-day event in the calendar app.")
            }
            val start = newStart(event.start, date, tomorrow, hour, command.params["minute"])
                ?: return done(command, false to "I could not understand that date or time.")
            if (start < System.currentTimeMillis()) {
                return done(command, false to "That time has already passed. Which day?")
            }
            details.put("start", start)
            changes += "New time: ${TimeFormatter.formatWhen(context, start, System.currentTimeMillis())}"
        }
        val preview = "Change this event?\n${event.describe()}\n\n${changes.joinToString("\n")}"
        return draft(command, change(EVENT_EDIT, event.title, details), preview)
    }

    /** Parts that were not given stay as they were. [date] is yyyy-MM-dd. */
    private fun newStart(
        old: Long,
        date: String,
        tomorrow: Boolean,
        hour: Int?,
        minuteText: String?,
    ): Long? {
        val time = Calendar.getInstance().apply { timeInMillis = old }
        if (date.isNotEmpty()) {
            val parts = date.split("-").mapNotNull { it.toIntOrNull() }
            if (parts.size != 3 || parts[1] !in 1..12 || parts[2] !in 1..31) return null
            time.set(parts[0], parts[1] - 1, parts[2])
        } else if (tomorrow) {
            val day = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, 1) }
            time.set(day.get(Calendar.YEAR), day.get(Calendar.MONTH), day.get(Calendar.DAY_OF_MONTH))
        }
        val minute = minuteText?.trim()?.toIntOrNull()
        if (hour != null) {
            if (hour !in 0..23) return null
            time.set(Calendar.HOUR_OF_DAY, hour)
            time.set(Calendar.MINUTE, minute ?: 0)
        }
        if (minute != null && minute !in 0..59) return null
        return time.timeInMillis
    }

    private fun change(kind: String, title: String, details: JSONObject) =
        DraftReply(kind, title, details.toString())

    /** Runs a change the user has approved. */
    private fun applyChange(context: Context, draft: DraftReply): ToolResult {
        val details = JSONObject(draft.text)
        val (ok, message) = if (draft.app == TASK_EDIT || draft.app == TASK_DELETE) {
            applyTaskChange(context, draft.app, details)
        } else {
            val event = PersonalDataTools.findEvents(context, draft.sender).events
                .firstOrNull { it.id == details.getLong("id") }
            when {
                event == null -> false to "That event was not found."
                draft.app == EVENT_DELETE -> PersonalDataTools.deleteEvent(context, event)
                else -> PersonalDataTools.updateEvent(
                    context,
                    event,
                    newTitle = details.optString("title").ifEmpty { null },
                    newStart = if (details.has("start")) details.getLong("start") else null,
                )
            }
        }
        val outcome = if (ok) "ok" else "failed"
        CommandLog.add(context, "confirm:${draft.sender}", "user_confirm", draft.app, outcome)
        return ToolResult(
            ok = ok,
            thinking = "1. Action: ${draft.app} (confirmed by user)\n2. Outcome: $message",
            answer = message,
        )
    }

    private fun applyTaskChange(context: Context, kind: String, details: JSONObject): Pair<Boolean, String> {
        val task = TaskStore.get(context, details.getString("id"))
            ?: return false to "That task no longer exists."
        if (kind == TASK_DELETE) {
            if (!TaskStore.delete(context, task.id)) return false to "Could not delete the task."
            TaskScheduler.cancel(context, task.id)
            return true to "Deleted task \"${task.title}\"."
        }

        val now = System.currentTimeMillis()
        var updated = task.copy(title = details.optString("title").ifEmpty { task.title })
        if (details.has("hour")) {
            val hour = details.getInt("hour")
            val minute = details.getInt("minute")
            val once = if (task.repeat == TaskStore.REPEAT_NONE) {
                nextClockTime(hour, minute, details.optBoolean("tomorrow"), now)
            } else {
                0L
            }
            updated = updated.copy(
                hour = hour,
                minute = minute,
                onceAtMillis = once,
                done = false,
                snoozeUntilMillis = 0L,
            )
        }
        if (!TaskStore.save(context, updated)) return false to "Could not save the task."
        TaskScheduler.schedule(context, updated)
        return true to "Updated task \"${updated.title}\"\n${describe(context, updated, now)}"
    }

    // ---- Clock app alarms ----

    /** Android only tells other apps the time of the next alarm, not the list. */
    private fun nextAlarm(context: Context): String {
        val next = context.getSystemService(AlarmManager::class.java).nextAlarmClock
            ?: return "No alarm is set."
        val now = System.currentTimeMillis()
        return "Next alarm: ${TimeFormatter.formatWhen(context, next.triggerTime, now)}"
    }

    private fun showAlarms(context: Context): Pair<Boolean, String> = try {
        context.startActivity(
            Intent(AlarmClock.ACTION_SHOW_ALARMS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        true to "Opening your alarms. ${nextAlarm(context)}"
    } catch (_: Exception) {
        false to "Could not open the clock app. ${nextAlarm(context)}"
    }

    private fun describe(context: Context, task: Task, now: Long): String {
        val clock = TimeFormatter.clockText(context, task.hour, task.minute)
        val repeat = when (task.repeat) {
            TaskStore.REPEAT_DAILY -> "Every day at $clock"
            TaskStore.REPEAT_WEEKLY -> {
                val names = TimeFormatter.dayNames.filterKeys { it in task.days }.values
                "Every ${names.joinToString(", ")} at $clock"
            }
            else -> "Once"
        }
        val next = TaskScheduler.nextTriggerMillis(task, now)
        val status = when {
            task.done -> "Done"
            next == null -> "Missed"
            else -> "Next: ${TimeFormatter.formatWhen(context, next, now)}"
        }
        return "$repeat \u2022 $status"
    }

    private fun nextClockTime(hour: Int, minute: Int, tomorrow: Boolean, now: Long): Long {
        val time = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        if (tomorrow || time.timeInMillis <= now) time.add(Calendar.DAY_OF_YEAR, 1)
        return time.timeInMillis
    }

    /** Added by app code to every outgoing message, so the model cannot remove it. */
    private fun withAiLabel(raw: String): String {
        val text = raw.trim()
        return if (text.endsWith(AppConstants.AI_SIGNATURE)) text else text + AppConstants.AI_LABEL
    }
}
