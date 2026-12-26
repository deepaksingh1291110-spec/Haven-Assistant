package com.haven.assistant.tools.safety

import android.app.KeyguardManager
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

    /**
     * Private data that needs an unlocked phone. Replies, SMS sending, notification
     * messages, calendar and tasks stay allowed, so the assistant works with the screen off.
     */
    private val unlockedActions = setOf(
        "search_contacts", "get_call_log", "get_sms", "get_clipboard", "get_location",
    )

    fun isLocked(context: Context): Boolean =
        context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true

    /** Returns the reason the command is blocked, or null if it may run. */
    fun check(context: Context, command: Command, tier: SpeakerTier): String? {
        if (!AssistantPrefs(context).isEnabled) {
            return "Assistant is currently switched off (kill switch active). " +
                "Turn it on in Assistant settings."
        }
        // Anyone holding a locked phone can start the assistant.
        if (command.action in unlockedActions && isLocked(context)) {
            return "Unlock your phone first to use this."
        }
        return when (tier) {
            SpeakerTier.OWNER -> null
            SpeakerTier.FRIEND ->
                if (command.action in friendActions) null else "Blocked: this action requires owner access."
            SpeakerTier.UNKNOWN -> "Blocked: unknown speaker has no access."
        }
    }
}
