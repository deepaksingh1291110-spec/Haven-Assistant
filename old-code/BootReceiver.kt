package com.haven.assistant

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

class BootReceiver : BroadcastReceiver() {

    // Alarms are set even when the assistant is off, because TaskReceiver checks the kill switch when they fire.
    override fun onReceive(context: Context, intent: Intent) {
        val expected = intent.action == Intent.ACTION_BOOT_COMPLETED ||
            intent.action == Intent.ACTION_MY_PACKAGE_REPLACED
        if (!expected) return

        try {
            TaskScheduler.rescheduleAll(context)
        } catch (e: Exception) {
            Log.w("Haven", "Could not set task alarms after boot", e)
        }
        if (Prefs.isEnabled(context)) AssistantService.start(context)
    }
}
