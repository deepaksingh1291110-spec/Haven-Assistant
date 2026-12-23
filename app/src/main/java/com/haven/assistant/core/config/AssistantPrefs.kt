package com.haven.assistant.core.config

import android.content.Context

/**
 * The assistant's main on/off switch (kill switch).
 * Keeps the old "haven" file and "enabled" key so the saved state survives.
 */
class AssistantPrefs(context: Context) {

    private val prefs =
        context.applicationContext.getSharedPreferences("haven", Context.MODE_PRIVATE)

    var isEnabled: Boolean
        get() = prefs.getBoolean("enabled", false)
        set(value) {
            prefs.edit().putBoolean("enabled", value).apply()
        }
}
