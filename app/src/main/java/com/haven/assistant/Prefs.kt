package com.haven.assistant

import android.content.Context

object Prefs {
    private fun store(c: Context) = c.getSharedPreferences("haven", Context.MODE_PRIVATE)
    fun isEnabled(c: Context) = store(c).getBoolean("enabled", false)
    fun setEnabled(c: Context, value: Boolean) {
        store(c).edit().putBoolean("enabled", value).apply()
    }
}
