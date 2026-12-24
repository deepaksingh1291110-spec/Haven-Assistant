package com.haven.assistant.tools.safety

import android.content.Context
import com.haven.assistant.core.config.AssistantPrefs
import com.haven.assistant.tools.model.Command
import com.haven.assistant.tools.model.SpeakerTier

/**
 * The permission check every command must pass before it runs.
 * It lives in app code, so the model cannot change or skip it.
 */
object SafetyGate {

    /** The only actions a friend may use. */
    private val friendActions = setOf("get_status", "battery_storage", "set_timer", "media_control")

    /** Returns the reason the command is blocked, or null if it may run. */
    fun check(context: Context, command: Command, tier: SpeakerTier): String? {
        if (!AssistantPrefs(context).isEnabled) {
            return "Assistant is currently switched off (kill switch active). " +
                "Turn it on in Assistant settings."
        }
        return when (tier) {
            SpeakerTier.OWNER -> null
            SpeakerTier.FRIEND ->
                if (command.action in friendActions) null else "Blocked: this action requires owner access."
            SpeakerTier.UNKNOWN -> "Blocked: unknown speaker has no access."
        }
    }
}
