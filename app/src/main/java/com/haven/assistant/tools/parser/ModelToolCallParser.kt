package com.haven.assistant.tools.parser

import com.haven.assistant.ai.llm.ThinkingParser
import com.haven.assistant.tools.model.Command
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener

/**
 * Reads tool calls emitted by the model.
 *
 * Supports:
 * - K2-Horizon native XML (`<ifm|tool_calls>` with one or more `<ifm|tool_call>` blocks)
 * - K2-Horizon typed XML (optional `<ifm|arg_type>...</ifm|arg_type>` inside arguments)
 * - K2-Horizon JSON (`{"name": ..., "arguments": {...}}`)
 * - Legacy Haven JSON (`{"action": ..., "target": ..., "params": {...}}`)
 */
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

    /** Wrappers that some models put around JSON tool calls. */
    private val openingWrapper = Regex("""^\s*(?:```(?:json)?|<tool_call>)\s*""", RegexOption.IGNORE_CASE)

    private val nativeCall = Regex(
        """<ifm\|tool_call>\s*(\w+)(.*?)</ifm\|tool_call>""",
        RegexOption.DOT_MATCHES_ALL,
    )

    /** Matches both standard XML (`arg_key` + `arg_value`) and `xml_typed` (`arg_type`). */
    private val nativeArgument = Regex(
        """<ifm\|arg_key>(.*?)</ifm\|arg_key>\s*(?:<ifm\|arg_type>.*?</ifm\|arg_type>\s*)?<ifm\|arg_value>(.*?)</ifm\|arg_value>""",
        RegexOption.DOT_MATCHES_ALL,
    )

    /** Returns the first parsed tool call, or null for normal chat text. */
    fun parse(rawReply: String): Command? = parseAll(rawReply).firstOrNull()

    /**
     * Parses all tool calls in a single model reply (supports K2 parallel calls).
     * Returns an empty list for normal chat text so examples inside prose are never run.
     */
    fun parseAll(rawReply: String): List<Command> {
        val text = ThinkingParser.strip(rawReply).replaceFirst(openingWrapper, "").trim()
        if (text.startsWith("<ifm|tool_calls>") || text.startsWith("<ifm|tool_call>")) {
            return parseAllNative(text)
        }
        if (!text.startsWith("{")) return emptyList()

        val json = try {
            JSONTokener(text).nextValue() as? JSONObject
        } catch (_: JSONException) {
            null
        } ?: return emptyList()

        // K2 JSON format: {"name": "...", "arguments": {...}}
        val k2Name = json.optString("name", "").trim().lowercase()
        if (k2Name in knownActions) {
            val args = readParams(json.optJSONObject("arguments"))
            return listOf(
                Command(
                    action = k2Name,
                    target = args["target"].orEmpty(),
                    params = args - "target",
                    layer = "gguf",
                ),
            )
        }

        // Legacy Haven JSON format: {"action": "...", "target": "...", "params": {...}}
        val action = json.optString("action", "").trim().lowercase()
        if (action !in knownActions) return emptyList()

        return listOf(
            Command(
                action = action,
                target = json.optString("target", "").trim(),
                params = readParams(json.optJSONObject("params")),
                layer = "gguf",
            ),
        )
    }

    /** K2 Horizon's native XML format. Supports multiple calls inside `<ifm|tool_calls>`. */
    private fun parseAllNative(text: String): List<Command> {
        val body = text
            .substringAfter("<ifm|tool_calls>", text)
            .substringBefore("</ifm|tool_calls>")

        return nativeCall.findAll(body).mapNotNull { match ->
            val action = match.groupValues[1].trim().lowercase()
            if (action !in knownActions) return@mapNotNull null
            val arguments = nativeArgument.findAll(match.groupValues[2])
                .associate { it.groupValues[1].trim() to it.groupValues[2].trim() }
            Command(
                action = action,
                target = arguments["target"].orEmpty(),
                params = arguments - "target",
                layer = "gguf",
            )
        }.toList()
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