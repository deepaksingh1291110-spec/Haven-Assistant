package com.haven.assistant.core.config

/** Constants shared across features. String values must not change. */
object AppConstants {

    /** Folder inside filesDir that holds GGUF and Whisper models. */
    const val MODELS_DIR = "models"

    /** Signature that marks a message as written by Haven. */
    const val AI_SIGNATURE = "— Sent by Haven AI"

    /** Signature as appended to an outgoing message. */
    const val AI_LABEL = "\n\n$AI_SIGNATURE"

    object Actions {
        const val TASK_FIRE = "com.haven.assistant.TASK_FIRE"
        const val TASK_DONE = "com.haven.assistant.TASK_DONE"
        const val TASK_SNOOZE = "com.haven.assistant.TASK_SNOOZE"
        const val TASK_DISMISS = "com.haven.assistant.TASK_DISMISS"
        const val STOP_ASSISTANT = "com.haven.assistant.STOP"
    }

    object Extras {
        const val TASK_ID = "task_id"
        const val SETTINGS_TAB = "extra_tab"
    }

    /** Values for [Extras.SETTINGS_TAB]. */
    object SettingsTabs {
        const val TOOLS = 1
    }
}
