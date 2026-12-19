package com.haven.assistant

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.DateFormat
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

enum class SpeakerTier { OWNER, FRIEND, UNKNOWN }

data class Command(
    val action: String,
    val target: String = "",
    val params: Map<String, String> = emptyMap(),
    val layer: String = "rules"
)

data class DraftReply(
    val app: String,
    val sender: String,
    val text: String
)

data class ToolResult(
    val ok: Boolean,
    val thinking: String,
    val answer: String,
    val draftReply: DraftReply? = null,
    val unknown: Boolean = false,
    val action: String = "",
    val modelJson: String = "",
    val skipModelFollowup: Boolean = false
)

// Phase 4: Fast rules layer (if/else + patterns). Returns "unknown" when no rule matches so a model can take over later.
object RulesRouter {

    private val timerRegex = Regex("""(\d+)\s*(sec|second|seconds|min|minute|minutes|hr|hour|hours)""")
    private val volumeNumRegex = Regex("""volume\s+(?:to\s+)?(\d{1,3})""")
    private val replyOnAppRegex = Regex(
        """reply\s+(?:to\s+)?(.+?)\s+on\s+(whatsapp|telegram|instagram|insta)\s+(?:saying|with|:)?\s*(.+)""",
        RegexOption.IGNORE_CASE
    )
    private val replySimpleRegex = Regex(
        """reply\s+(?:to\s+)?([^\s]+)\s+(?:saying|with|:)?\s*(.+)""",
        RegexOption.IGNORE_CASE
    )
    private val openAppRegex = Regex("""^(?:open|launch)\s+(.+)$""", RegexOption.IGNORE_CASE)

    fun parse(rawInput: String): Command {
        val text = rawInput.trim()
        val lower = text.lowercase()

        // 0. Tasks first: reminder text can contain words like "battery" or "timer" that other rules would grab.
        ReminderParser.parse(text)?.let { return it }
        ReminderParser.listCommand(text)?.let { return it }

        // 1. Flashlight / Torch
        if (lower.contains("flashlight") || lower.contains("torch") ||
            (lower.contains("light") && (lower.contains("turn on") || lower.contains("turn off") || lower.contains("switch")))
        ) {
            val on = !lower.contains("off")
            return Command("flashlight", params = mapOf("on" to on.toString()))
        }

        // 2. Status queries (Wi-Fi, Bluetooth, internet, speed)
        val isQuestion = lower.startsWith("is ") || lower.startsWith("check ") ||
            lower.contains("status") || lower.contains("speed") || lower.contains("internet")
        if (isQuestion && (lower.contains("wifi") || lower.contains("wi-fi") ||
                lower.contains("bluetooth") || lower.contains("internet") ||
                lower.contains("speed") || lower.contains("status"))
        ) {
            return Command("get_status")
        }

        // 3. Wi-Fi / Bluetooth toggle panels
        if (lower.contains("wifi") || lower.contains("wi-fi")) {
            return Command("open_panel", target = "wifi")
        }
        if (lower.contains("bluetooth")) {
            return Command("open_panel", target = "bluetooth")
        }

        // 4. Battery & storage
        if (lower.contains("battery") || lower.contains("charging") || lower.contains("storage") || lower.contains("free space")) {
            return Command("battery_storage")
        }

        // 5. Volume controls
        if (lower.contains("mute") && !lower.contains("unmute")) {
            return Command("set_volume", params = mapOf("mode" to "mute"))
        }
        if (lower.contains("volume up") || lower.contains("increase volume") || lower.contains("louder")) {
            return Command("set_volume", params = mapOf("mode" to "up"))
        }
        if (lower.contains("volume down") || lower.contains("decrease volume") || lower.contains("quieter")) {
            return Command("set_volume", params = mapOf("mode" to "down"))
        }
        volumeNumRegex.find(lower)?.let { match ->
            return Command("set_volume", params = mapOf("mode" to "percent", "value" to match.groupValues[1]))
        }

        // 6. Timer
        if (lower.contains("timer")) {
            val match = timerRegex.find(lower)
            if (match != null) {
                val amount = match.groupValues[1].toIntOrNull() ?: 0
                val unit = match.groupValues[2]
                val seconds = when {
                    unit.startsWith("hr") || unit.startsWith("hour") -> amount * 3600
                    unit.startsWith("min") -> amount * 60
                    else -> amount
                }
                if (seconds > 0) {
                    return Command("set_timer", params = mapOf("seconds" to seconds.toString()))
                }
            }
        }

        // 7. Reply to WhatsApp / Telegram / Instagram (Draft Mode)
        replyOnAppRegex.find(text)?.let { m ->
            return Command(
                action = "reply_message",
                target = m.groupValues[1].trim(),
                params = mapOf(
                    "app" to normalizeApp(m.groupValues[2]),
                    "text" to m.groupValues[3].trim()
                )
            )
        }
        replySimpleRegex.find(text)?.let { m ->
            return Command(
                action = "reply_message",
                target = m.groupValues[1].trim(),
                params = mapOf("app" to "", "text" to m.groupValues[2].trim())
            )
        }

        // 8. Read incoming WhatsApp / Telegram / Instagram messages
        if (lower.contains("message") || lower.contains("unread") ||
            lower.contains("whatsapp") || lower.contains("telegram") || lower.contains("instagram") || lower.contains("insta")
        ) {
            val appFilter = when {
                lower.contains("whatsapp") -> "whatsapp"
                lower.contains("telegram") -> "telegram"
                lower.contains("instagram") || lower.contains("insta") -> "instagram"
                else -> ""
            }
            if (lower.contains("read") || lower.contains("check") || lower.contains("show") ||
                lower.contains("any") || lower.contains("unread") || lower.contains("message")
            ) {
                return Command("get_messages", target = appFilter)
            }
        }

        // 8b. Media controls (play, pause, next, previous)
        if (lower == "pause" || lower == "pause music" || lower == "stop music") {
            return Command("media_control", params = mapOf("command" to "pause"))
        }
        if (lower == "play" || lower == "play music" || lower == "resume music") {
            return Command("media_control", params = mapOf("command" to "play"))
        }
        if (lower.contains("next song") || lower.contains("next track") || lower == "skip" || lower == "skip song") {
            return Command("media_control", params = mapOf("command" to "next"))
        }
        if (lower.contains("previous song") || lower.contains("previous track") || lower.contains("prev song")) {
            return Command("media_control", params = mapOf("command" to "previous"))
        }

        // 8c. Brightness, Do Not Disturb, Auto-rotate
        if (lower.contains("brightness")) {
            val pct = Regex("(\\d{1,3})").find(lower)?.groupValues?.get(1)?.toIntOrNull()
            if (pct != null) {
                return Command("set_brightness", params = mapOf("percent" to pct.toString()))
            }
        }
        if (lower.contains("do not disturb") || lower.contains(" dnd") || lower.startsWith("dnd")) {
            val on = !lower.contains("off") && !lower.contains("disable")
            return Command("set_dnd", params = mapOf("on" to on.toString()))
        }
        if (lower.contains("auto rotate") || lower.contains("auto-rotate") || lower.contains("rotation")) {
            val auto = !lower.contains("off") && !lower.contains("lock")
            return Command("set_rotation", params = mapOf("auto" to auto.toString()))
        }

        // 8d. Clipboard, Camera, Recorder, Location
        if (lower.contains("read clipboard") || lower.contains("what's on my clipboard") || lower == "clipboard") {
            return Command("get_clipboard")
        }
        if (lower.startsWith("copy ")) {
            val clipText = text.substring(5).trim()
            if (clipText.isNotEmpty()) return Command("copy_clipboard", target = clipText)
        }
        if (lower == "open camera" || lower == "take a photo" || lower == "camera") {
            return Command("open_camera")
        }
        if (lower.contains("open recorder") || lower.contains("record audio") || lower.contains("voice recorder")) {
            return Command("open_recorder")
        }
        if (lower.contains("where am i") || lower.contains("my location") || lower.contains("current location")) {
            return Command("get_location")
        }

        // 8e. Maps & Web search
        if (lower.startsWith("search maps for ") || lower.startsWith("maps ")) {
            val q = text.replaceFirst(Regex("^(?:search maps for|maps)\\s+", RegexOption.IGNORE_CASE), "").trim()
            return Command("open_maps", target = q)
        }
        if (lower.startsWith("search google for ") || lower.startsWith("google ")) {
            val q = text.replaceFirst(Regex("^(?:search google for|google)\\s+", RegexOption.IGNORE_CASE), "").trim()
            if (q.isNotEmpty()) return Command("web_search", target = q)
        }

        // 8f. Contacts, Call log, SMS read, Calendar read
        if (lower.startsWith("find contact ") || lower.startsWith("search contact ") || lower.startsWith("contact ")) {
            val q = text.replaceFirst(Regex("^(?:find contact|search contact|contact)\\s+", RegexOption.IGNORE_CASE), "").trim()
            return Command("search_contacts", target = q)
        }
        if (lower.contains("recent calls") || lower.contains("call log") || lower.contains("missed calls")) {
            return Command("get_call_log")
        }
        if (lower.contains("read sms") || lower.contains("recent sms") || lower.contains("check sms") || lower.contains("my sms")) {
            return Command("get_sms")
        }
        if (lower.contains("upcoming events") || lower.contains("my calendar") || lower.contains("calendar events")) {
            return Command("get_calendar")
        }

        // 9. Open app
        openAppRegex.find(text)?.let { m ->
            val appName = m.groupValues[1].trim()
            if (appName.isNotEmpty()) {
                return Command("open_app", target = appName)
            }
        }

        return Command("unknown", target = text)
    }

    private fun normalizeApp(raw: String): String = when (raw.lowercase()) {
        "insta", "instagram" -> "instagram"
        "telegram" -> "telegram"
        else -> "whatsapp"
    }
}

// Phase 6: Turns "remind me ..." sentences into an add_task command, or a task_help command when it cannot.
object ReminderParser {

    private val ic = RegexOption.IGNORE_CASE

    private const val DAY =
        "(?:mon(?:day)?|tue(?:s(?:day)?)?|wed(?:nesday)?|thu(?:r(?:s(?:day)?)?)?|fri(?:day)?|sat(?:urday)?|sun(?:day)?)s?"
    private const val MAX_IN_MINUTES = 7 * 24 * 60
    private const val MAX_TITLE = 80

    private val startRegex = Regex("""^\s*(?:please\s+)?(?:remind\s+me|set\s+(?:a\s+)?reminder)\b""", ic)
    private val relativeRegex = Regex("""\bin\s+(\d{1,4})\s*(minutes?|mins?|hours?|hrs?)\b""", ic)
    private val clockAtRegex = Regex("""\bat\s+(\d{1,2})(?::(\d{2}))?(?:\s*(am|pm))?\b""", ic)
    private val clockMeridiemRegex = Regex("""\b(\d{1,2})(?::(\d{2}))?\s*(am|pm)\b""", ic)
    private val clockColonRegex = Regex("""\b(\d{1,2}):(\d{2})\b""", ic)
    private val dailyRegex = Regex("""\b(?:every\s*day|daily|each\s+day)\b""", ic)
    private val weeklyRegex = Regex("""\bevery\s+$DAY(?:\s*(?:,|and|&)\s*$DAY)*\b""", ic)
    private val dayTokenRegex = Regex("""\b$DAY\b""", ic)
    private val tomorrowRegex = Regex("""\btomorrow\b""", ic)
    private val leadingFiller = Regex("""^(?:to|about|that|and|on|at)(?:\s+|$)""", ic)
    private val trailingFiller = Regex("""(?:^|\s+)(?:to|about|that|and|on|at|in|for)$""", ic)
    private val listRegex = Regex(
        """^\s*(?:(?:show|list|check|see|view)\s+(?:me\s+)?(?:all\s+)?)?(?:my\s+)?(?:tasks|reminders)\s*[?.!]?\s*$""",
        ic
    )

    // Calendar day numbers (Sunday = 1), matching what TaskStore saves.
    private val dayCodes = mapOf("mon" to 2, "tue" to 3, "wed" to 4, "thu" to 5, "fri" to 6, "sat" to 7, "sun" to 1)

    private class ClockMatch(val range: IntRange, val hour: Int, val minute: Int)

    // Time words are cut out of the sentence first, and whatever is left becomes the reminder text.
    fun parse(text: String): Command? {
        val start = startRegex.find(text) ?: return null
        val rest = text.substring(start.range.last + 1)

        val removals = mutableListOf<IntRange>()
        var repeat = TaskStore.REPEAT_NONE
        var days = emptyList<Int>()

        val weekly = weeklyRegex.find(rest)
        val daily = if (weekly == null) dailyRegex.find(rest) else null
        if (weekly != null) {
            repeat = TaskStore.REPEAT_WEEKLY
            days = dayTokenRegex.findAll(weekly.value)
                .mapNotNull { dayCodes[it.value.take(3).lowercase()] }
                .distinct().sorted().toList()
            removals.add(weekly.range)
        } else if (daily != null) {
            repeat = TaskStore.REPEAT_DAILY
            removals.add(daily.range)
        }

        var mode: String
        var minutes = 0
        var hour = 0
        var minute = 0
        val relative = relativeRegex.find(rest)
        if (relative != null && repeat == TaskStore.REPEAT_NONE) {
            val amount = relative.groupValues[1].toInt()
            val isHours = relative.groupValues[2].lowercase().startsWith("h")
            minutes = if (isHours) amount * 60 else amount
            if (minutes < 1 || minutes > MAX_IN_MINUTES) {
                return help("\"in\" works from 1 minute up to 7 days. For later, use a time like \"tomorrow at 9 am\".")
            }
            mode = "in"
            removals.add(relative.range)
        } else {
            val clock = findClock(rest)
                ?: return help("I could not read a time. Use \"in 10 minutes\" or \"at 9 pm\".")
            mode = "clock"
            hour = clock.hour
            minute = clock.minute
            removals.add(clock.range)
        }

        val tomorrowMatch = if (repeat == TaskStore.REPEAT_NONE && mode == "clock") tomorrowRegex.find(rest) else null
        if (tomorrowMatch != null) removals.add(tomorrowMatch.range)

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
                "tomorrow" to (tomorrowMatch != null).toString()
            )
        )
    }

    fun listCommand(text: String): Command? =
        if (listRegex.matches(text.trim())) Command("list_tasks") else null

    // Tries "at 9", then "9 pm", then "21:00", and skips impossible times like "at 25".
    private fun findClock(text: String): ClockMatch? {
        for (regex in listOf(clockAtRegex, clockMeridiemRegex, clockColonRegex)) {
            val m = regex.find(text) ?: continue
            val h = m.groupValues[1].toIntOrNull() ?: continue
            val min = m.groupValues[2].ifEmpty { "0" }.toIntOrNull() ?: continue
            val meridiem = if (m.groupValues.size > 3) m.groupValues[3].lowercase() else ""
            val hour24 = when (meridiem) {
                "am" -> if (h in 1..12) h % 12 else -1
                "pm" -> if (h in 1..12) h % 12 + 12 else -1
                else -> if (h in 0..23) h else -1
            }
            if (hour24 < 0 || min !in 0..59) continue
            return ClockMatch(m.range, hour24, min)
        }
        return null
    }

    // Deletes from the end backwards so earlier positions stay valid; overlapping pieces are skipped.
    private fun removeRanges(text: String, ranges: List<IntRange>): String {
        val sb = StringBuilder(text)
        var limit = Int.MAX_VALUE
        for (r in ranges.sortedByDescending { it.first }) {
            if (r.last >= limit) continue
            sb.delete(r.first, r.last + 1)
            limit = r.first
        }
        return sb.toString()
    }

    // Strips leftover glue words so "to study at" becomes just "study".
    private fun cleanTitle(raw: String): String {
        val edge = charArrayOf(' ', ',', '.', ';', ':', '-')
        var t = raw.replace(Regex("""\s+"""), " ").trim(*edge)
        while (true) {
            val next = t.replace(leadingFiller, "").replace(trailingFiller, "").trim(*edge)
            if (next == t) break
            t = next
        }
        return t.take(MAX_TITLE)
    }

    private fun help(reason: String) = Command("task_help", target = reason)
}

// Phase 4: Post-decision safety & permission gate. Never inside the model.
object SafetyGate {
    private val friendWhitelist = setOf("get_status", "battery_storage", "set_timer", "media_control")

    fun check(context: Context, command: Command, tier: SpeakerTier): String? {
        if (!Prefs.isEnabled(context)) {
            return "Assistant is currently switched off (kill switch active). Turn it on in Assistant settings."
        }
        return when (tier) {
            SpeakerTier.UNKNOWN -> "Blocked: unknown speaker has no access."
            SpeakerTier.FRIEND -> if (command.action in friendWhitelist) null else "Blocked: this action requires owner access."
            SpeakerTier.OWNER -> null
        }
    }
}

object ToolEngine {

    // Permanent label enforced by app code on every outgoing message (the model cannot remove it).
    private const val AI_LABEL = "\n\n— Sent by Haven AI"

    private fun withAiLabel(raw: String): String {
        val clean = raw.trim()
        return if (clean.endsWith("— Sent by Haven AI")) clean else "$clean$AI_LABEL"
    }

    private const val MAX_LISTED = 8
    private const val TASK_HELP =
        "Try:\n- remind me to drink water in 10 minutes\n- remind me to study at 9 pm\n" +
            "- remind me every day at 7 am to exercise\n" +
            "- remind me every Monday and Friday at 6 pm to go to the gym\n- show my tasks"

    // Same day order as the Tasks screen: Monday first, with Calendar numbers (Sunday = 1).
    private val dayOrder = listOf(2, 3, 4, 5, 6, 7, 1)
    private val dayNames = mapOf(2 to "Mon", 3 to "Tue", 4 to "Wed", 5 to "Thu", 6 to "Fri", 7 to "Sat", 1 to "Sun")

    fun handleInput(context: Context, input: String, tier: SpeakerTier = SpeakerTier.OWNER): ToolResult {
        val cmd = RulesRouter.parse(input)

        if (cmd.action == "unknown") {
            CommandLog.add(context, input, cmd.layer, "unknown", "no_rule_match")
            return ToolResult(
                ok = false,
                thinking = "1. Layer: ${cmd.layer}\n2. Result: No rule matched.\n3. Next: Handing off to on-device GGUF model if available.",
                answer = "I didn't recognize a built-in command for that yet. Select a .gguf model in Models to handle open-ended requests.\n\nTry: \"turn on flashlight\", \"is wifi on\", \"battery status\", \"open WhatsApp\", \"check messages\", or \"remind me to study at 9 pm\".",
                unknown = true
            )
        }

        val blockReason = SafetyGate.check(context, cmd, tier)
        if (blockReason != null) {
            CommandLog.add(context, input, cmd.layer, cmd.action, "blocked")
            return ToolResult(
                ok = false,
                thinking = "1. Layer: ${cmd.layer}\n2. Parsed: ${cmd.action} (${cmd.target})\n3. SafetyGate: $blockReason",
                answer = blockReason
            )
        }

        val result = dispatch(context, cmd, tier)
        CommandLog.add(context, input, cmd.layer, cmd.action, if (result.ok) "ok" else "failed")
        return result
    }

    fun executeConfirmedReply(context: Context, draft: DraftReply): ToolResult {
        if (!Prefs.isEnabled(context)) {
            return ToolResult(false, "SafetyGate: Assistant is switched off.", "Assistant is off. Reply was not sent.")
        }
        val labeledText = withAiLabel(draft.text)
        val (ok, msg) = if (draft.app.equals("sms", ignoreCase = true)) {
            DeviceTools.sendSms(context, draft.sender, labeledText)
        } else {
            HavenNotificationListener.sendReply(draft.sender, draft.app, labeledText)
        }
        CommandLog.add(context, "confirm_reply:${draft.sender}", "user_confirm", "reply_message", if (ok) "sent" else "failed")
        return ToolResult(
            ok = ok,
            thinking = "1. Action: reply_message (confirmed by user)\n2. Target: ${draft.sender} (${draft.app})\n3. Outcome: $msg",
            answer = msg
        )
    }

    private val knownActions = setOf(
        "flashlight", "get_status", "open_panel", "battery_storage",
        "set_volume", "set_timer", "open_app", "get_messages",
        "reply_message", "add_task", "list_tasks",
        "media_control", "set_brightness", "set_dnd", "set_rotation",
        "get_clipboard", "copy_clipboard", "open_camera", "open_recorder",
        "set_alarm", "open_maps", "web_search", "get_location",
        "search_contacts", "get_call_log", "get_sms", "send_sms",
        "get_calendar", "add_calendar_event"
    )

    // Parses a JSON tool call returned by a GGUF model and runs it through SafetyGate + dispatch.
    // Returns null if the reply is normal chat text (or "unknown").
    fun executeModelJson(
        context: Context,
        rawAnswer: String,
        userInput: String,
        tier: SpeakerTier = SpeakerTier.OWNER
    ): ToolResult? {
        val start = rawAnswer.indexOf('{')
        val end = rawAnswer.lastIndexOf('}')
        if (start < 0 || end <= start) return null

        val jsonText = rawAnswer.substring(start, end + 1)
        val obj = try {
            JSONObject(jsonText)
        } catch (_: Throwable) {
            return null
        }

        val action = obj.optString("action", "").trim().lowercase()
        if (action.isEmpty() || action == "unknown" || action !in knownActions) return null

        val target = obj.optString("target", "").trim()
        val paramsObj = obj.optJSONObject("params")
        val params = mutableMapOf<String, String>()
        if (paramsObj != null) {
            val keys = paramsObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = paramsObj.opt(k)
                if (v != null && v != JSONObject.NULL) {
                    params[k] = v.toString()
                }
            }
        }

        val cmd = Command(action = action, target = target, params = params, layer = "gguf")
        val blockReason = SafetyGate.check(context, cmd, tier)
        if (blockReason != null) {
            CommandLog.add(context, userInput, "gguf", action, "blocked")
            return ToolResult(
                ok = false,
                thinking = "1. Layer: gguf\n2. Parsed: $action ($target)\n3. SafetyGate: $blockReason",
                answer = blockReason,
                action = action,
                modelJson = jsonText,
                skipModelFollowup = true
            )
        }

        val result = dispatch(context, cmd, tier)
        CommandLog.add(context, userInput, "gguf", action, if (result.ok) "ok" else "failed")
        val skipFollowup = action == "reply_message" || action == "send_sms" || result.draftReply != null
        return result.copy(
            action = action,
            modelJson = jsonText,
            skipModelFollowup = skipFollowup
        )
    }

    private fun dispatch(context: Context, cmd: Command, tier: SpeakerTier): ToolResult {
        val baseThinking = "1. Layer: ${cmd.layer}\n2. Action: ${cmd.action}" +
            if (cmd.target.isNotEmpty()) " (target: ${cmd.target})" else ""

        return when (cmd.action) {
            "flashlight" -> {
                val on = cmd.params["on"] == "true"
                val (ok, msg) = DeviceTools.setFlashlight(context, on)
                ToolResult(ok, "$baseThinking\n3. DeviceTools: $msg", msg)
            }
            "get_status" -> {
                val msg = DeviceTools.getStatusSummary(context)
                ToolResult(true, "$baseThinking\n3. Read network, Bluetooth & airplane state.", msg)
            }
            "open_panel" -> {
                val (ok, msg) = DeviceTools.openPanel(context, cmd.target)
                ToolResult(ok, "$baseThinking\n3. Android 10+ restricts silent toggle; opening settings panel.", msg)
            }
            "battery_storage" -> {
                val msg = DeviceTools.getBatteryAndStorage(context)
                ToolResult(true, "$baseThinking\n3. Read BatteryManager & StatFs.", msg)
            }
            "set_volume" -> {
                val mode = cmd.params["mode"] ?: "up"
                val value = cmd.params["value"]?.toIntOrNull() ?: 50
                val (ok, msg) = DeviceTools.setVolume(context, mode, value)
                ToolResult(ok, "$baseThinking\n3. AudioManager: $msg", msg)
            }
            "set_timer" -> {
                val seconds = cmd.params["seconds"]?.toIntOrNull() ?: 0
                val (ok, msg) = DeviceTools.setTimer(context, seconds)
                ToolResult(ok, "$baseThinking\n3. AlarmClock intent (${seconds}s).", msg)
            }
            "open_app" -> {
                val (ok, msg) = DeviceTools.openApp(context, cmd.target)
                ToolResult(ok, "$baseThinking\n3. PackageManager lookup -> $msg", msg)
            }
            "get_messages" -> {
                val msg = HavenNotificationListener.formatRecentMessages(context, cmd.target)
                ToolResult(true, "$baseThinking\n3. Read NotificationListener cache.", msg)
            }
            "reply_message" -> {
                val rawText = cmd.params["text"].orEmpty().trim()
                val app = cmd.params["app"].orEmpty().trim().lowercase()
                if (rawText.isEmpty()) {
                    ToolResult(false, "$baseThinking\n3. Empty message text.", "What should I say to ${cmd.target}?")
                } else {
                    val labeledText = withAiLabel(rawText)
                    val match = HavenNotificationListener.findReplyTarget(cmd.target, app)
                    if (match != null) {
                        val (ok, msg) = HavenNotificationListener.sendReply(match.sender, match.appLabel, labeledText)
                        val out = if (ok) {
                            "Sent to ${match.sender} (${match.appLabel}):\n\"$labeledText\""
                        } else {
                            msg
                        }
                        ToolResult(ok, "$baseThinking\n3. Auto-sent via RemoteInput (permanent AI label added).", out)
                    } else {
                        // No active notification from this person: open pre-filled share/app intent
                        val pkg = when (app) {
                            "whatsapp" -> "com.whatsapp"
                            "telegram" -> "org.telegram.messenger"
                            "instagram" -> "com.instagram.android"
                            else -> ""
                        }
                        try {
                            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, labeledText)
                                if (pkg.isNotEmpty()) setPackage(pkg)
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            context.startActivity(sendIntent)
                            val targetName = cmd.target.ifEmpty { "recipient" }
                            ToolResult(
                                ok = true,
                                thinking = "$baseThinking\n3. No active notification for $targetName; opened pre-filled share intent with permanent AI label.",
                                answer = "Opened ${app.ifEmpty { "your messaging app" }} with your message ready:\n\"$labeledText\""
                            )
                        } catch (_: Throwable) {
                            val note = "Could not open ${app.ifEmpty { "messaging app" }} automatically (auto-sending without an active notification needs Accessibility)."
                            ToolResult(false, "$baseThinking\n3. Failed to launch share intent.", note)
                        }
                    }
                }
            }
            "media_control" -> {
                val mediaCmd = cmd.params["command"] ?: cmd.target.ifEmpty { "toggle" }
                val (ok, msg) = DeviceTools.mediaControl(context, mediaCmd)
                ToolResult(ok, "$baseThinking\n3. DeviceTools.mediaControl: $msg", msg)
            }
            "set_brightness" -> {
                val pct = cmd.params["percent"]?.toIntOrNull() ?: cmd.target.toIntOrNull() ?: 50
                val (ok, msg) = DeviceTools.setBrightness(context, pct)
                ToolResult(ok, "$baseThinking\n3. DeviceTools.setBrightness: $msg", msg)
            }
            "set_dnd" -> {
                val on = cmd.params["on"]?.equals("true", ignoreCase = true) ?: true
                val (ok, msg) = DeviceTools.setDnd(context, on)
                ToolResult(ok, "$baseThinking\n3. DeviceTools.setDnd: $msg", msg)
            }
            "set_rotation" -> {
                val auto = cmd.params["auto"]?.equals("true", ignoreCase = true) ?: true
                val (ok, msg) = DeviceTools.setRotation(context, auto)
                ToolResult(ok, "$baseThinking\n3. DeviceTools.setRotation: $msg", msg)
            }
            "get_clipboard" -> {
                val (ok, msg) = DeviceTools.getClipboard(context)
                ToolResult(ok, "$baseThinking\n3. DeviceTools.getClipboard.", msg)
            }
            "copy_clipboard" -> {
                val textToCopy = cmd.params["text"].orEmpty().ifEmpty { cmd.target }
                val (ok, msg) = DeviceTools.copyToClipboard(context, textToCopy)
                ToolResult(ok, "$baseThinking\n3. DeviceTools.copyToClipboard: $msg", msg)
            }
            "open_camera" -> {
                val (ok, msg) = DeviceTools.openCamera(context)
                ToolResult(ok, "$baseThinking\n3. DeviceTools.openCamera: $msg", msg)
            }
            "open_recorder" -> {
                val (ok, msg) = DeviceTools.openAudioRecorder(context)
                ToolResult(ok, "$baseThinking\n3. DeviceTools.openAudioRecorder: $msg", msg)
            }
            "set_alarm" -> {
                val h = cmd.params["hour"]?.toIntOrNull() ?: 7
                val m = cmd.params["minute"]?.toIntOrNull() ?: 0
                val (ok, msg) = DeviceTools.setAlarm(context, h, m, cmd.target)
                ToolResult(ok, "$baseThinking\n3. DeviceTools.setAlarm: $msg", msg)
            }
            "open_maps" -> {
                val (ok, msg) = DeviceTools.openMaps(context, cmd.target)
                ToolResult(ok, "$baseThinking\n3. DeviceTools.openMaps: $msg", msg)
            }
            "web_search" -> {
                val (ok, msg) = DeviceTools.openWebSearch(context, cmd.target)
                ToolResult(ok, "$baseThinking\n3. DeviceTools.openWebSearch: $msg", msg)
            }
            "get_location" -> {
                val (ok, msg) = DeviceTools.getLastLocation(context)
                ToolResult(ok, "$baseThinking\n3. DeviceTools.getLastLocation.", msg)
            }
            "search_contacts" -> {
                val (ok, msg) = DeviceTools.searchContacts(context, cmd.target)
                ToolResult(ok, "$baseThinking\n3. DeviceTools.searchContacts.", msg)
            }
            "get_call_log" -> {
                val limit = cmd.params["limit"]?.toIntOrNull() ?: 5
                val (ok, msg) = DeviceTools.getRecentCalls(context, limit)
                ToolResult(ok, "$baseThinking\n3. DeviceTools.getRecentCalls.", msg)
            }
            "get_sms" -> {
                val limit = cmd.params["limit"]?.toIntOrNull() ?: 5
                val (ok, msg) = DeviceTools.getRecentSms(context, limit)
                ToolResult(ok, "$baseThinking\n3. DeviceTools.getRecentSms (data only).", msg)
            }
            "send_sms" -> {
                val number = cmd.target.trim()
                val rawText = cmd.params["text"].orEmpty().trim()
                if (number.isEmpty() || rawText.isEmpty()) {
                    ToolResult(false, "$baseThinking\n3. Missing number or SMS text.", "Please give both the phone number and message text.")
                } else {
                    val labeled = withAiLabel(rawText)
                    val draft = DraftReply(app = "sms", sender = number, text = rawText)
                    ToolResult(
                        ok = true,
                        thinking = "$baseThinking\n3. Draft mode: waiting for owner confirmation before sending SMS.",
                        answer = "Ready to send SMS to $number:\n\"$labeled\"",
                        draftReply = draft,
                        skipModelFollowup = true
                    )
                }
            }
            "get_calendar" -> {
                val limit = cmd.params["limit"]?.toIntOrNull() ?: 5
                val (ok, msg) = DeviceTools.getUpcomingEvents(context, limit)
                ToolResult(ok, "$baseThinking\n3. DeviceTools.getUpcomingEvents.", msg)
            }
            "add_calendar_event" -> {
                val title = cmd.target.ifBlank { cmd.params["title"].orEmpty() }
                val startMs = cmd.params["start_millis"]?.toLongOrNull() ?: (System.currentTimeMillis() + 3_600_000L)
                val endMs = cmd.params["end_millis"]?.toLongOrNull() ?: (startMs + 3_600_000L)
                val (ok, msg) = DeviceTools.addCalendarEvent(context, title, startMs, endMs)
                ToolResult(ok, "$baseThinking\n3. DeviceTools.addCalendarEvent: $msg", msg)
            }
            "add_task" -> addTask(context, cmd, tier, baseThinking)
            "list_tasks" -> listTasks(context, baseThinking)
            "task_help" -> ToolResult(
                ok = false,
                thinking = "$baseThinking\n3. Could not read the reminder text or time.",
                answer = "${cmd.target}\n\n$TASK_HELP"
            )
            else -> ToolResult(false, baseThinking, "Unsupported action: ${cmd.action}")
        }
    }

    // hour and minute are read back from the final time, so they always match onceAtMillis.
    private fun addTask(context: Context, cmd: Command, tier: SpeakerTier, baseThinking: String): ToolResult {
        val p = cmd.params
        val repeat = p["repeat"] ?: TaskStore.REPEAT_NONE
        val now = System.currentTimeMillis()
        var hour = p["hour"]?.toIntOrNull() ?: 0
        var minute = p["minute"]?.toIntOrNull() ?: 0
        var onceAt = 0L

        if (repeat == TaskStore.REPEAT_NONE) {
            onceAt = if (p["mode"] == "in") {
                now + (p["minutes"]?.toLongOrNull() ?: 0L) * 60_000L
            } else {
                clockToMillis(hour, minute, p["tomorrow"] == "true", now)
            }
            val cal = Calendar.getInstance().apply { timeInMillis = onceAt }
            hour = cal.get(Calendar.HOUR_OF_DAY)
            minute = cal.get(Calendar.MINUTE)
        }

        val task = Task(
            id = TaskStore.newId(),
            title = p["title"].orEmpty(),
            hour = hour,
            minute = minute,
            repeat = repeat,
            days = if (repeat == TaskStore.REPEAT_WEEKLY) {
                p["days"].orEmpty().split(",").mapNotNull { it.toIntOrNull() }
            } else {
                emptyList()
            },
            onceAtMillis = onceAt,
            createdBy = tier.name.lowercase(Locale.ROOT)
        )
        TaskStore.save(context, task)
        val exact = TaskScheduler.schedule(context, task)

        val notes = StringBuilder()
        if (!exact) notes.append("\n\nNote: Android allowed only an approximate alarm, so it may be a little late.")
        if (!context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()) {
            notes.append("\n\nNote: notifications are off for Haven, so the reminder cannot show.")
        }
        return ToolResult(
            ok = true,
            thinking = "$baseThinking\n3. Saved the task and set an alarm (exact: $exact).",
            answer = "Okay, I will remind you: ${task.title}\n${repeatLine(context, task)} \u2022 ${statusLine(context, task, now)}$notes"
        )
    }

    private fun listTasks(context: Context, baseThinking: String): ToolResult {
        val now = System.currentTimeMillis()
        val tasks = TaskStore.all(context).sortedWith(
            compareBy<Task>(
                { rank(it, now) },
                { TaskScheduler.nextTriggerMillis(it, now) ?: it.createdAt }
            )
        )
        if (tasks.isEmpty()) {
            return ToolResult(
                ok = true,
                thinking = "$baseThinking\n3. Read tasks.json (empty).",
                answer = "You have no tasks yet. Try: \"remind me to drink water in 10 minutes\"."
            )
        }
        val shown = tasks.take(MAX_LISTED)
        val lines = shown.mapIndexed { i, t ->
            "${i + 1}. ${t.title.ifBlank { "Reminder" }}\n    ${repeatLine(context, t)} \u2022 ${statusLine(context, t, now)}"
        }
        val more = if (tasks.size > shown.size) {
            "\n\n...and ${tasks.size - shown.size} more. Open Settings > Tools > Tasks to see all."
        } else {
            ""
        }
        return ToolResult(
            ok = true,
            thinking = "$baseThinking\n3. Read ${tasks.size} task(s) from tasks.json.",
            answer = lines.joinToString("\n\n") + more
        )
    }

    // Active tasks first, then missed, then done, so the useful ones are never cut off by the limit.
    private fun rank(task: Task, now: Long): Int = when {
        task.done -> 2
        TaskScheduler.nextTriggerMillis(task, now) == null -> 1
        else -> 0
    }

    private fun clockToMillis(hour: Int, minute: Int, tomorrow: Boolean, now: Long): Long {
        val cal = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        if (tomorrow || cal.timeInMillis <= now) cal.add(Calendar.DAY_OF_YEAR, 1)
        return cal.timeInMillis
    }

    private fun repeatLine(context: Context, task: Task): String {
        val clock = clockText(context, task.hour, task.minute)
        return when (task.repeat) {
            TaskStore.REPEAT_DAILY -> "Every day at $clock"
            TaskStore.REPEAT_WEEKLY -> {
                val names = dayOrder.filter { it in task.days }.joinToString(", ") { dayNames.getValue(it) }
                "Every $names at $clock"
            }
            else -> "Once"
        }
    }

    private fun statusLine(context: Context, task: Task, now: Long): String {
        val next = TaskScheduler.nextTriggerMillis(task, now)
        return when {
            task.done -> "Done"
            next == null -> "Missed"
            else -> "Next: ${formatWhen(context, next, now)}"
        }
    }

    // These small time helpers repeat the ones in TasksActivity, which are private there.
    private fun clockText(context: Context, hour: Int, minute: Int): String {
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
        }
        return SimpleDateFormat(clockPattern(context), Locale.getDefault()).format(cal.time)
    }

    private fun clockPattern(context: Context): String =
        if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm a"

    private fun formatWhen(context: Context, millis: Long, now: Long): String {
        val clock = SimpleDateFormat(clockPattern(context), Locale.getDefault()).format(Date(millis))
        val dayDiff = ((startOfDay(millis) - startOfDay(now)) / 86_400_000.0).roundToInt()
        return when (dayDiff) {
            0 -> "Today $clock"
            1 -> "Tomorrow $clock"
            else -> SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(Date(millis)) + " $clock"
        }
    }

    private fun startOfDay(millis: Long): Long = Calendar.getInstance().apply {
        timeInMillis = millis
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis
}