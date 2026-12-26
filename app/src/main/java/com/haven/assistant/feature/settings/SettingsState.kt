package com.haven.assistant.feature.settings

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.haven.assistant.ai.llm.GgufEngine
import com.haven.assistant.core.config.AppSettings
import com.haven.assistant.core.config.AssistantPrefs
import com.haven.assistant.core.logging.CommandLog
import com.haven.assistant.core.permissions.PermissionUtils
import com.haven.assistant.service.AssistantService
import com.haven.assistant.voice.SystemTts

/**
 * What the settings screen shows. Switches that turn something on or off take effect at
 * once. Everything else is stored by [saveAndReload].
 */
class SettingsState(context: Context) {

    private val app = context.applicationContext
    private val settings = AppSettings(app)
    private val prefs = AssistantPrefs(app)

    // Compute
    var threads by mutableStateOf(settings.threads)
    var contextTokens by mutableStateOf(settings.contextTokens)
    var maxReplyLength by mutableStateOf(settings.maxReplyLength)
    var reasoningThinking by mutableStateOf(settings.reasoningThinking)
    var customParams by mutableStateOf(settings.customParams)
    var temperature by mutableStateOf(settings.temperature)
    var topK by mutableStateOf(settings.topK)
    var topP by mutableStateOf(settings.topP)
    var seed by mutableStateOf(settings.seed)

    // Prompts
    var systemPrompt by mutableStateOf(settings.systemPrompt)
    var stopSequence by mutableStateOf(settings.stopSequence)

    // Tools: typed values wait for Save
    var autoReplyWhitelist by mutableStateOf(settings.autoReplyWhitelist)
    var vibrateSeconds by mutableStateOf(settings.vibrateSeconds)

    // Tools: switches
    var assistantEnabled by mutableStateOf(prefs.isEnabled)
        private set
    var globalMicEnabled by mutableStateOf(false)
        private set
    var autoReplyEnabled by mutableStateOf(settings.autoReplyEnabled)
        private set

    // Voice: saved at once
    var useSystemStt by mutableStateOf(settings.useSystemStt)
        private set
    var speakReplies by mutableStateOf(settings.speakReplies)
        private set

    // Chosen on the model screen
    var mainModel by mutableStateOf("")
        private set
    var mainSttModel by mutableStateOf("")
        private set

    init {
        refresh()
    }

    /** Call on resume. These can change outside this screen. */
    fun refresh() {
        assistantEnabled = prefs.isEnabled
        // Shown as off if the permission was taken away in Android settings.
        globalMicEnabled = settings.globalMicEnabled && PermissionUtils.hasMicrophone(app)
        mainModel = settings.mainModel
        mainSttModel = settings.mainSttModel
    }

    fun setAssistant(on: Boolean) {
        prefs.isEnabled = on
        assistantEnabled = on
        if (on) AssistantService.start(app) else AssistantService.stop(app)
        CommandLog.add(app, "", "system", "assistant switch", if (on) "on" else "off")
    }

    /** Turns on only with microphone permission, which the screen asks for first. */
    fun setGlobalMic(on: Boolean) {
        val allowed = on && PermissionUtils.hasMicrophone(app)
        settings.globalMicEnabled = allowed
        globalMicEnabled = allowed
        // The running service picks up the change.
        if (prefs.isEnabled) AssistantService.start(app)
    }

    // Saved at once, so switching it off never waits for the Save button.
    fun setAutoReply(on: Boolean) {
        // The allowed names are stored first, so an unsaved list cannot mean "everyone".
        if (on) settings.autoReplyWhitelist = autoReplyWhitelist.trim()
        settings.autoReplyEnabled = on
        autoReplyEnabled = on
    }

    fun setSystemStt(on: Boolean) {
        settings.useSystemStt = on
        useSystemStt = on
    }

    fun setReadAloud(on: Boolean) {
        settings.speakReplies = on
        speakReplies = on
        if (!on) SystemTts.stop()
    }

    /** Puts the two prompt fields back to their defaults. Not stored until Save. */
    fun restoreDefaultPrompts() {
        systemPrompt = AppSettings.DEFAULT_SYSTEM_PROMPT
        stopSequence = AppSettings.DEFAULT_STOP_SEQUENCE
    }

    /** Stores the fields and unloads the model, so the next reply uses the new values. */
    fun saveAndReload() {
        // Values that cannot be used go back to the default, so the screen shows the truth.
        temperature = temperature.trim()
            .takeIf { text -> text.toFloatOrNull()?.let { it in 0f..2f } == true } ?: "0.3"
        topK = topK.trim()
            .takeIf { text -> text.toIntOrNull()?.let { it in 0..200 } == true } ?: "40"
        topP = topP.trim()
            .takeIf { text -> text.toFloatOrNull()?.let { it in 0.05f..1f } == true } ?: "0.95"
        seed = seed.trim().takeIf { it.toLongOrNull() != null } ?: "Random"
        // An empty prompt would stop the model from using any tool.
        if (systemPrompt.isBlank()) systemPrompt = AppSettings.DEFAULT_SYSTEM_PROMPT

        settings.threads = threads
        settings.contextTokens = contextTokens
        settings.maxReplyLength = maxReplyLength
        settings.reasoningThinking = reasoningThinking
        settings.customParams = customParams
        settings.temperature = temperature
        settings.topK = topK
        settings.topP = topP
        settings.seed = seed
        settings.systemPrompt = systemPrompt
        settings.stopSequence = stopSequence
        settings.autoReplyWhitelist = autoReplyWhitelist.trim()
        settings.vibrateSeconds = vibrateSeconds.coerceIn(0, 60)

        GgufEngine.unload()
    }
}
