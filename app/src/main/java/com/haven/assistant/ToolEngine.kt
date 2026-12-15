package com.haven.assistant

import android.content.Context
import org.json.JSONObject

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
    val useChatFallback: Boolean = false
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

// Phase 4: Post-decision safety & permission gate. Never inside the model.
object SafetyGate {
    private val friendWhitelist = setOf("get_status", "battery_storage", "set_timer")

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

    private val validModelActions = setOf(
        "flashlight", "get_status", "open_panel", "battery_storage",
        "set_volume", "set_timer", "open_app", "get_messages", "reply_message"
    )

    private const val ROUTER_SYSTEM_PROMPT = """You are a strict JSON command router for an Android assistant.
Return ONLY one JSON object, no markdown or extra text:
{"action":"<action>","target":"<target>","params":{}}

Valid actions:
- flashlight: params {"on":"true"} or {"on":"false"}
- get_status: check wifi/bluetooth/internet
- open_panel: target "wifi" or "bluetooth"
- battery_storage: battery and storage info
- set_volume: params {"mode":"up|down|mute|percent","value":"0-100"}
- set_timer: params {"seconds":"<int>"}
- open_app: target "<app name>"
- get_messages: target "whatsapp|telegram|instagram|"
- reply_message: target "<sender>", params {"app":"","text":"<reply>"}
- chat: if the user is asking a general question or chatting, not a phone command."""

    fun handleInput(context: Context, input: String, tier: SpeakerTier = SpeakerTier.OWNER): ToolResult {
        val prefs = context.getSharedPreferences("haven_settings", Context.MODE_PRIVATE)
        val rulesEnabled = prefs.getBoolean("rules_enabled", true)

        var cmd = if (rulesEnabled) RulesRouter.parse(input) else Command("unknown", target = input)

        if (cmd.action == "unknown") {
            val selectedModel = prefs.getString(ModelManagementActivity.KEY_MAIN_MODEL, "").orEmpty()
            val supportedModel = selectedModel.endsWith(".litertlm", ignoreCase = true) ||
                selectedModel.endsWith(".pte", ignoreCase = true)
            if (supportedModel) {
                val engineTag = if (selectedModel.endsWith(".pte", ignoreCase = true)) "qnn-npu" else "litert-lm"
                val routed = routeWithModel(context, input, engineTag)
                if (routed != null && routed.action in validModelActions) {
                    cmd = routed
                } else {
                    CommandLog.add(context, input, engineTag, "chat", "stream_fallback")
                    return ToolResult(
                        ok = true,
                        thinking = "1. Rules: no match.\n2. Router: handing off to $selectedModel ($engineTag).",
                        answer = "",
                        useChatFallback = true
                    )
                }
            } else {
                CommandLog.add(context, input, cmd.layer, "unknown", "no_rule_match")
                return ToolResult(
                    ok = false,
                    thinking = "1. Layer: ${cmd.layer}\n2. Result: No rule matched.\n3. Next: Select a .litertlm or .pte model in Settings -> Manage.",
                    answer = "I didn't recognize a built-in command for that yet. Select a .litertlm or .pte model in Settings -> Manage to handle open-ended requests.\n\nTry: \"turn on flashlight\", \"is wifi on\", \"battery status\", \"open WhatsApp\", or \"check messages\"."
                )
            }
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

        val result = dispatch(context, cmd)
        CommandLog.add(context, input, cmd.layer, cmd.action, if (result.ok) "ok" else "failed")
        return result
    }

    private fun routeWithModel(context: Context, input: String, engineTag: String): Command? {
        val raw = LocalLlmEngine.generateSingleTurnBlocking(
            context = context,
            systemInstruction = ROUTER_SYSTEM_PROMPT,
            prompt = input,
            timeoutSeconds = 30L
        ) ?: return null

        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start == -1 || end <= start) return null

        return try {
            val json = JSONObject(raw.substring(start, end + 1))
            val action = json.optString("action", "").trim()
            if (action.isEmpty() || action == "chat") return null
            val target = json.optString("target", "").trim()
            val paramsObj = json.optJSONObject("params")
            val params = mutableMapOf<String, String>()
            if (paramsObj != null) {
                val keys = paramsObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    params[k] = paramsObj.optString(k, "")
                }
            }
            Command(action = action, target = target, params = params, layer = engineTag)
        } catch (_: Exception) {
            null
        }
    }

    fun executeConfirmedReply(context: Context, draft: DraftReply): ToolResult {
        if (!Prefs.isEnabled(context)) {
            return ToolResult(false, "SafetyGate: Assistant is switched off.", "Assistant is off. Reply was not sent.")
        }
        val (ok, msg) = HavenNotificationListener.sendReply(draft.sender, draft.app, draft.text)
        CommandLog.add(context, "confirm_reply:${draft.sender}", "user_confirm", "reply_message", if (ok) "sent" else "failed")
        return ToolResult(
            ok = ok,
            thinking = "1. Action: reply_message (confirmed by user)\n2. Target: ${draft.sender} (${draft.app})\n3. Outcome: $msg",
            answer = msg
        )
    }

    private fun dispatch(context: Context, cmd: Command): ToolResult {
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
                val text = cmd.params["text"].orEmpty()
                val app = cmd.params["app"].orEmpty()
                val match = HavenNotificationListener.findReplyTarget(cmd.target, app)
                if (match == null) {
                    val hint = if (!HavenNotificationListener.isPermissionGranted(context)) {
                        "Notification Access is not enabled yet. Enable it in Assistant settings first."
                    } else {
                        "No recent replyable notification found from \"${cmd.target}\"."
                    }
                    ToolResult(false, "$baseThinking\n3. No RemoteInput target found.", hint)
                } else {
                    val draft = DraftReply(match.appLabel, match.sender, text)
                    ToolResult(
                        ok = true,
                        thinking = "$baseThinking\n3. Draft Mode active: waiting for your confirmation before sending via RemoteInput.",
                        answer = "Draft reply to ${match.sender} (${match.appLabel}):\n\"$text\"\n\nTap Send Reply to confirm.",
                        draftReply = draft
                    )
                }
            }
            else -> ToolResult(false, baseThinking, "Unsupported action: ${cmd.action}")
        }
    }
}