package com.haven.assistant.tasks.scheduler

import android.content.Context
import android.media.AudioAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import com.haven.assistant.core.config.AppSettings
import com.haven.assistant.core.config.AssistantPrefs
import com.haven.assistant.tasks.data.Task
import com.haven.assistant.tools.ToolEngine
import com.haven.assistant.tools.model.SpeakerTier

/** What happens when a task fires, apart from its notification. */
object TaskActionRunner {

    private const val TAG = "Haven"
    private const val BUZZ_MS = 600L
    private const val PAUSE_MS = 400L

    /**
     * Runs the task's command through the same safety gate as voice and chat.
     * Returns the answer to show, or null if the task has no command.
     */
    fun runAction(context: Context, task: Task): String? {
        val command = task.actionCommand.trim()
        if (command.isEmpty()) return null
        if (!AssistantPrefs(context).isEnabled) return "Skipped: assistant is off."

        // An unrecognised creator gets no access.
        val tier = when (task.createdBy.lowercase()) {
            "owner" -> SpeakerTier.OWNER
            "friend" -> SpeakerTier.FRIEND
            else -> SpeakerTier.UNKNOWN
        }
        // A failing action must not stop the reminder itself from showing.
        return try {
            ToolEngine.handleInput(context, command, tier).answer
        } catch (e: Exception) {
            Log.w(TAG, "Task action failed", e)
            "Could not run the task action."
        }
    }

    /** Buzzes for the length chosen in Settings. The app times it, so it can be cut short. */
    @Suppress("DEPRECATION")
    fun startVibration(context: Context) {
        val seconds = AppSettings(context).vibrateSeconds
        if (seconds <= 0) return
        try {
            val vibrator = vibrator(context) ?: return
            if (!vibrator.hasVibrator()) return
            val attributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .build()
            vibrator.vibrate(VibrationEffect.createWaveform(pulseTimings(seconds), -1), attributes)
        } catch (e: Exception) {
            Log.w(TAG, "Could not vibrate", e)
        }
    }

    fun stopVibration(context: Context) {
        try {
            vibrator(context)?.cancel()
        } catch (e: Exception) {
            Log.w(TAG, "Could not stop vibration", e)
        }
    }

    private fun vibrator(context: Context): Vibrator? =
        context.getSystemService(VibratorManager::class.java)?.defaultVibrator

    // Android reads the list as wait, buzz, pause, buzz, pause, so it starts with a zero wait.
    private fun pulseTimings(seconds: Int): LongArray {
        val cycles = (seconds * 1000L / (BUZZ_MS + PAUSE_MS)).toInt()
        val timings = LongArray(1 + cycles * 2)
        for (i in 0 until cycles) {
            timings[1 + i * 2] = BUZZ_MS
            timings[2 + i * 2] = PAUSE_MS
        }
        return timings
    }
}
