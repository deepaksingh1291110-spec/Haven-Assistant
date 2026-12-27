package com.haven.assistant.tools.safety

import android.content.Context
import com.haven.assistant.tools.model.Command
import com.haven.assistant.tools.model.SpeakerTier

/** Where the model is working. Only the chat gives it tools. */
enum class Place { CHAT, SCREEN, AUTO_REPLY }

/**
 * Picks the tools the model may use next, from the user's words, the place and what has
 * already been read. It lives in app code, so outside text cannot unlock a tool.
 */
object ToolPolicy {

    /** Their results hold text that other people may have written. */
    private val outsideSources = setOf(
        "get_messages", "get_sms", "get_call_log", "get_clipboard",
        "get_calendar", "search_contacts",
    )

    /** These only read, so they stay available after outside text. */
    private val readTools = outsideSources + setOf(
        "get_status", "battery_storage", "get_location", "list_tasks", "next_alarm",
    )

    /**
     * Every other tool, with the words that ask for it. After outside text is read, a tool
     * here needs one of these words from the user. screen_task is left out on purpose.
     */
    private val askWords: Map<String, List<String>> = mapOf(
        "flashlight" to listOf("flashlight", "torch", "light", "टॉर्च"),
        "open_panel" to listOf("wifi", "wi fi", "bluetooth"),
        "set_volume" to listOf("volume", "mute", "unmute", "louder", "quieter", "awaaz", "आवाज़"),
        "set_timer" to listOf("timer", "टाइमर"),
        "open_app" to listOf("open", "launch", "kholo", "khol", "खोलो"),
        "reply_message" to listOf("reply", "send", "tell", "answer", "bhejo", "bhej", "bolo", "batao", "भेजो", "बोलो"),
        "send_sms" to listOf("sms", "send", "text", "bhejo", "bhej", "भेजो"),
        "add_task" to listOf("remind", "reminder", "task", "yaad", "याद"),
        "media_control" to listOf("play", "pause", "music", "song", "skip", "gana", "गाना"),
        "set_brightness" to listOf("brightness", "roshni"),
        "set_dnd" to listOf("dnd", "do not disturb", "silent"),
        "set_rotation" to listOf("rotate", "rotation"),
        "copy_clipboard" to listOf("copy", "कॉपी"),
        "open_camera" to listOf("camera", "photo", "selfie", "कैमरा"),
        "open_recorder" to listOf("record", "recorder"),
        "set_alarm" to listOf("alarm", "wake", "jagao", "अलार्म"),
        "show_alarms" to listOf("alarm", "alarms", "अलार्म"),
        "open_maps" to listOf("map", "maps", "navigate", "directions", "rasta", "रास्ता"),
        "web_search" to listOf("search", "google", "look up", "dhundo", "खोजो"),
        "add_calendar_event" to listOf("calendar", "event", "meeting", "schedule"),
        "edit_task" to listOf("edit", "change", "move", "rename", "badlo", "बदलो"),
        "delete_task" to listOf("delete", "remove", "cancel", "hatao", "हटाओ"),
        "edit_event" to listOf("edit", "change", "move", "rename", "badlo", "बदलो"),
        "delete_event" to listOf("delete", "remove", "cancel", "hatao", "हटाओ"),
    )

    private val notWord = Regex("[^\\p{L}\\p{M}\\p{N}]+")

    /**
     * [userText] is the user's own words, without the time line. [used] holds the tools
     * already run for this message. The result is empty when no tool is allowed.
     */
    fun allowed(
        context: Context,
        place: Place,
        userText: String,
        used: List<String>,
        tier: SpeakerTier = SpeakerTier.OWNER,
    ): Set<String> {
        if (place != Place.CHAT) return emptySet()

        val tools = if (used.none { it in outsideSources }) {
            // Nothing from outside has been read, so the model may choose freely.
            readTools + askWords.keys + "screen_task"
        } else {
            val said = " " + normalize(userText) + " "
            readTools + askWords.filterValues { words ->
                words.any { " ${normalize(it)} " in said }
            }.keys
        }
        // Drops what a locked phone, the off switch or this speaker does not permit.
        return tools.filterTo(sortedSetOf()) {
            SafetyGate.check(context, Command(it), tier) == null
        }
    }

    /** The line added to a tool result, so the model knows its options. */
    fun line(tools: Set<String>): String =
        "tools: " + tools.sorted().joinToString(", ").ifEmpty { "none" }

    private fun normalize(text: String): String =
        text.lowercase().replace(notWord, " ").trim()
}
