package com.haven.assistant.core.config

import android.content.Context
import android.content.SharedPreferences
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/**
 * Single source of truth for user settings.
 * The file name and key strings must not change, or saved data is lost.
 */
class AppSettings(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    // Compute
    var threads by int("threads", 3, 1..6)
    var contextTokens by int("context_tokens", 8192, 512..8192)
    var maxReplyLength by int("max_reply_len", 2048, 32..2048)
    var reasoningThinking by boolean("reasoning_thinking", true)

    // Sampling (stored as text)
    var customParams by boolean("custom_params", false)
    var temperature by string("temp", "0.3")
    var topK by string("top_k", "40")
    var topP by string("top_p", "0.95")
    var seed by string("seed", "Random")

    // Prompts
    var systemPrompt by string("system_prompt", DEFAULT_SYSTEM_PROMPT)
    var stopSequence by string("stop_sequence", DEFAULT_STOP_SEQUENCE)

    // Models and voice
    var mainModel by string("main_model", "")
    var mainSttModel by string("main_stt_model", "")
    var sttLanguage by string("stt_language", "en")
    var globalMicEnabled by boolean("global_mic_enabled", false)

    // Android's built-in voice typing. When off, the mic uses Whisper.
    var useSystemStt by boolean("use_system_stt", false)

    // Read the reply aloud when the message was spoken. Typed messages stay silent.
    var speakReplies by boolean("speak_replies", true)

    // Auto reply and reminders
    var autoReplyEnabled by boolean("auto_reply_enabled", false)
    var autoReplyWhitelist by string("auto_reply_whitelist", "")
    var vibrateSeconds by int("vibrate_seconds", 3)

    // Screen control. Empty means no app may be controlled.
    private var screenApps by string("screen_apps", "")
    var allowedScreenApps: Set<String>
        get() = screenApps.split(',').filter { it.isNotEmpty() }.toSet()
        set(value) {
            screenApps = value.sorted().joinToString(",")
        }

    // Saved by the old settings screen but never used
    var backend by string("backend", "GPU")
    var rulesEnabled by boolean("rules_enabled", true)
    var draftMode by boolean("draft_mode", true)

    private fun int(key: String, default: Int, range: IntRange? = null) = preference(
        read = { getInt(key, default).let { if (range == null) it else it.coerceIn(range) } },
        write = { putInt(key, it) },
    )

    private fun boolean(key: String, default: Boolean) = preference(
        read = { getBoolean(key, default) },
        write = { putBoolean(key, it) },
    )

    private fun string(key: String, default: String) = preference(
        read = { getString(key, default) ?: default },
        write = { putString(key, it) },
    )

    private fun <T> preference(
        read: SharedPreferences.() -> T,
        write: SharedPreferences.Editor.(T) -> Unit,
    ) = object : ReadWriteProperty<AppSettings, T> {
        override fun getValue(thisRef: AppSettings, property: KProperty<*>): T =
            prefs.read()

        override fun setValue(thisRef: AppSettings, property: KProperty<*>, value: T) {
            prefs.edit().apply { write(value) }.apply()
        }
    }

    companion object {
        private const val FILE_NAME = "haven_settings"

        const val DEFAULT_STOP_SEQUENCE = "<|endoftext|>"
        const val DEFAULT_SYSTEM_PROMPT =
            "You are Haven, a helpful assistant running on a mobile device.\n" +
                "- For normal conversation or questions, reply in short, plain text.\n" +
                "- Only output a JSON action object when the user asks to control a device feature or check messages."
    }
}
