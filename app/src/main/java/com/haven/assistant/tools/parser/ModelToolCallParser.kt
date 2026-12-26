package com.haven.assistant.tools.parser

import com.haven.assistant.ai.llm.ThinkingParser
import com.haven.assistant.tools.model.Command
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener

/** Reads the JSON action a model writes when it wants to use a tool. */
object ModelToolCallParser {

    private val knownActions = setOf(
        "flashlight", "get_status", "open_panel", "battery_storage",
        "set_volume", "set_timer", "open_app", "get_messages",
        "reply_message", "add_task", "list_tasks",
        "media_control", "set_brightness", "set_dnd", "set_rotation",
        "get_clipboard", "copy_clipboard", "open_camera", "open_recorder",
        "set_alarm", "open_maps", "web_search", "get_location",
        "search_contacts", "get_call_log", "get_sms", "send_sms",
        "get_calendar", "add_calendar_event",
        // Edits and deletes only make a draft that the user has to confirm.
        "edit_task", "delete_task", "edit_event", "delete_event",
        "next_alarm", "show_alarms",
        // Takes no arguments: the task is always the user's own message.
        "screen_task",
    )

    /** Wrappers that some models put around the JSON. */
    private val openingWrapper = Regex("""^\s*(?:```(?:json)?|<tool_call>)\s*""", RegexOption.IGNORE_CASE)

    /**
     * Returns null for normal chat text. The reply must begin with the JSON, so an example
     * shown in the middle of an explanation is never run.
     */
    fun parse(rawReply: String): Command? {
        val text = ThinkingParser.strip(rawReply).replaceFirst(openingWrapper, "").trim()
        if (text.startsWith("<ifm|tool_call")) return parseNative(text)
        if (!text.startsWith("{")) return null

        // Reads the first complete object and ignores anything after it.
        val json = try {
            JSONTokener(text).nextValue() as? JSONObject
        } catch (_: JSONException) {
            null
        } ?: return null

        val action = json.optString("action", "").trim().lowercase()
        if (action !in knownActions) return null

        return Command(
            action = action,
            target = json.optString("target", "").trim(),
            params = readParams(json.optJSONObject("params")),
            layer = "gguf",
        )
    }

    private val nativeCall = Regex(
        """<ifm\|tool_call>\s*(\w+)(.*?)</ifm\|tool_call>""",
        RegexOption.DOT_MATCHES_ALL,
    )
    private val nativeArgument = Regex(
        """<ifm\|arg_key>(.*?)</ifm\|arg_key>\s*<ifm\|arg_value>(.*?)</ifm\|arg_value>""",
        RegexOption.DOT_MATCHES_ALL,
    )

    /** K2 Horizon's own format. Only the first call is run. */
    private fun parseNative(text: String): Command? {
        val call = nativeCall.find(text) ?: return null
        val action = call.groupValues[1].lowercase()
        if (action !in knownActions) return null
        val arguments = nativeArgument.findAll(call.groupValues[2])
            .associate { it.groupValues[1].trim() to it.groupValues[2].trim() }
        return Command(
            action = action,
            target = arguments["target"].orEmpty(),
            params = arguments - "target",
            layer = "gguf",
        )
    }

    private fun readParams(json: JSONObject?): Map<String, String> {
        if (json == null) return emptyMap()
        val params = mutableMapOf<String, String>()
        for (key in json.keys()) {
            val value = json.opt(key)
            if (value == null || value == JSONObject.NULL) continue
            params[key] = asText(value)
        }
        return params
    }

    /** Writes 50.0 as "50", so number readers accept it. */
    private fun asText(value: Any): String =
        if (value is Double && value % 1.0 == 0.0) value.toLong().toString() else value.toString()
}
