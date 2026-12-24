package com.haven.assistant.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.haven.assistant.core.config.AssistantPrefs
import com.haven.assistant.tasks.scheduler.TaskScheduler

/** Sets task alarms again, and restarts the assistant after a reboot or an app update. */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val restart = when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> true
            // A new clock or time zone moves repeating alarms, but needs no restart.
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> false
            else -> return
        }

        // Alarms are set even when the assistant is off. The off switch is checked when they fire.
        try {
            TaskScheduler.rescheduleAll(context)
        } catch (e: Exception) {
            Log.w("Haven", "Could not set task alarms", e)
        }
        if (restart && AssistantPrefs(context).isEnabled) AssistantService.start(context)
    }
}
