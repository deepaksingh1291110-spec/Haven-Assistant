package com.haven.assistant.tools

import android.content.Context
import android.content.Intent
import com.haven.assistant.ai.llm.ThinkingParser
import com.haven.assistant.core.config.AppConstants
import com.haven.assistant.core.config.AssistantPrefs
import com.haven.assistant.core.logging.CommandLog
import com.haven.assistant.core.permissions.PermissionUtils
import com.haven.assistant.core.util.TimeFormatter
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

/** Finds the command, checks it with [SafetyGate], then runs it. */
object ToolEngine {

    private const val MAX_LISTED = 8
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

    /** Returns null when the model replied with normal chat text. */
    fun executeModelJson(
        context: Context,
        rawAnswer: String,
        userInput: String,
        tier: SpeakerTier = SpeakerTier.OWNER,
    ): ToolResult? {
        val command = ModelToolCallParser.parse(rawAnswer) ?: return null
        val result = execute(context, command, userInput, tier)
        val isMessage = command.action == "reply_message" || command.action == "send_sms"
        return result.copy(
            action = command.action,
            modelJson = ThinkingParser.strip(rawAnswer),
            skipModelFollowup = result.skipModelFollowup || isMessage || result.draftReply != null,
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
                skipModelFollowup = true,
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
            "add_calendar_event" -> {
                val title = target.ifBlank { params["title"].orEmpty() }
                val start = params["start_millis"]?.toLongOrNull()
                    ?: (System.currentTimeMillis() + 3_600_000L)
                val end = params["end_millis"]?.toLongOrNull() ?: (start + 3_600_000L)
                done(command, PersonalDataTools.addCalendarEvent(context, title, start, end))
            }

            "get_messages" ->
                done(command, true to NotificationReplyClient.formatRecentMessages(context, target))
            "reply_message" -> reply(context, command)
            "send_sms" -> draftSms(command)

            "add_task" -> addTask(context, command, tier)
            "list_tasks" -> listTasks(context, command)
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

        val labeled = withAiLabel(text)
        val match = NotificationReplyClient.findReplyTarget(command.target, app)
            ?: return share(context, command, app, labeled)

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

    private fun listTasks(context: Context, command: Command): ToolResult {
        val now = System.currentTimeMillis()
        // Active tasks first, then missed, then done.
        val tasks = TaskStore.all(context).sortedWith(
            compareBy<Task> {
                when {
                    it.done -> 2
                    TaskScheduler.nextTriggerMillis(it, now) == null -> 1
                    else -> 0
                }
            }.thenBy { TaskScheduler.nextTriggerMillis(it, now) ?: it.createdAt },
        )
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
