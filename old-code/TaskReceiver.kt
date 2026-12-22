package com.haven.assistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.net.Uri
import android.os.VibrationEffect
import android.os.VibratorManager
import android.util.Log

// Phase 6: Runs when a task alarm fires, or when Done / Snooze is tapped on its notification.
class TaskReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        // Swiping the notification away must stop the buzzing even if the task no longer exists.
        if (intent.action == ACTION_DISMISS) {
            stopVibration(context)
            return
        }
        val taskId = intent.getStringExtra(TaskScheduler.EXTRA_TASK_ID) ?: return
        val task = TaskStore.get(context, taskId)
        if (task == null) {
            TaskScheduler.cancel(context, taskId)
            return
        }
        when (intent.action) {
            TaskScheduler.ACTION_FIRE -> onFire(context, task)
            ACTION_DONE -> onDone(context, task)
            ACTION_SNOOZE -> onSnooze(context, task)
        }
    }

    // The next alarm is set even when nothing is shown, so repeating tasks never stop repeating.
    private fun onFire(context: Context, task: Task) {
        if (task.done) return
        val assistantOn = Prefs.isEnabled(context)
        val once = task.repeat == TaskStore.REPEAT_NONE
        val updated = task.copy(
            snoozeUntilMillis = 0L,
            done = if (assistantOn && once) true else task.done
        )
        TaskStore.save(context, updated)
        TaskScheduler.schedule(context, updated)

        if (!assistantOn) {
            CommandLog.add(context, "", "scheduler", "reminder: ${task.title}", "skipped: assistant off")
            return
        }
        val actionNote = runTaskAction(context, updated)
        val shown = showNotification(context, updated, actionNote)
        if (shown) startVibration(context)
        CommandLog.add(
            context, "", "scheduler", "reminder: ${task.title}",
            if (shown) (actionNote ?: "ok") else "failed: notifications off"
        )
    }

    // For repeating tasks Done only dismisses this round; the next repeat stays scheduled.
    private fun onDone(context: Context, task: Task) {
        stopVibration(context)
        cancelNotification(context, task.id)
        val updated = task.copy(
            snoozeUntilMillis = 0L,
            done = task.done || task.repeat == TaskStore.REPEAT_NONE
        )
        TaskStore.save(context, updated)
        TaskScheduler.schedule(context, updated)
        CommandLog.add(context, "", "scheduler", "done: ${task.title}", "ok")
    }

    // A one-off task was already marked done when it fired, so snooze must bring it back to life.
    private fun onSnooze(context: Context, task: Task) {
        stopVibration(context)
        cancelNotification(context, task.id)
        val updated = task.copy(
            done = false,
            snoozeUntilMillis = System.currentTimeMillis() + SNOOZE_MS
        )
        TaskStore.save(context, updated)
        TaskScheduler.schedule(context, updated)
        CommandLog.add(context, "", "scheduler", "snoozed: ${task.title}", "ok")
    }

    private fun showNotification(context: Context, task: Task, actionNote: String? = null): Boolean {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (!nm.areNotificationsEnabled()) return false

        // High importance is what makes the reminder pop up with a sound.
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Task reminders", NotificationManager.IMPORTANCE_HIGH)
        )
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, TasksActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(task.title.ifBlank { "Reminder" })
            .setContentText(actionNote?.take(120) ?: "Haven reminder")
            .setCategory(Notification.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(open)
            .setDeleteIntent(actionIntent(context, task.id, ACTION_DISMISS))
            .addAction(Notification.Action.Builder(null, "Done", actionIntent(context, task.id, ACTION_DONE)).build())
            .addAction(Notification.Action.Builder(null, "Snooze 10 min", actionIntent(context, task.id, ACTION_SNOOZE)).build())
            .build()
        nm.notify(notificationId(task.id), notification)
        return true
    }

    // The app (not the notification channel) controls the length, so it can also be cut short on Done or Snooze.
    @Suppress("DEPRECATION")
    private fun startVibration(context: Context) {
        val seconds = context.getSharedPreferences("haven_settings", Context.MODE_PRIVATE)
            .getInt(SettingsActivity.KEY_VIBRATE_SECONDS, SettingsActivity.DEFAULT_VIBRATE_SECONDS)
        if (seconds <= 0) return
        try {
            val vibrator = context.getSystemService(VibratorManager::class.java)?.defaultVibrator ?: return
            if (!vibrator.hasVibrator()) return
            val effect = VibrationEffect.createWaveform(pulseTimings(seconds), -1)
            val attributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .build()
            vibrator.vibrate(effect, attributes)
        } catch (e: Exception) {
            Log.w("Haven", "Could not vibrate", e)
        }
    }

    // Android wants "wait, buzz, pause, buzz, pause..." so the list starts with a zero wait.
    private fun pulseTimings(seconds: Int): LongArray {
        val cycles = (seconds * 1000L / (BUZZ_MS + PAUSE_MS)).toInt()
        val timings = LongArray(1 + cycles * 2)
        for (i in 0 until cycles) {
            timings[1 + i * 2] = BUZZ_MS
            timings[2 + i * 2] = PAUSE_MS
        }
        return timings
    }

    private fun cancelNotification(context: Context, taskId: String) {
        context.getSystemService(NotificationManager::class.java).cancel(notificationId(taskId))
    }

    // The action name in the intent keeps Done and Snooze as two separate buttons for the same task.
    private fun actionIntent(context: Context, taskId: String, action: String): PendingIntent {
        val intent = Intent(context, TaskReceiver::class.java)
            .setAction(action)
            .setData(Uri.parse("haven://task/$taskId"))
            .putExtra(TaskScheduler.EXTRA_TASK_ID, taskId)
        return PendingIntent.getBroadcast(
            context, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun notificationId(taskId: String): Int = taskId.hashCode()

    companion object {
        const val ACTION_DONE = "com.haven.assistant.TASK_DONE"
        const val ACTION_SNOOZE = "com.haven.assistant.TASK_SNOOZE"
        const val ACTION_DISMISS = "com.haven.assistant.TASK_DISMISS"
        private const val CHANNEL = "task_reminders"
        private const val SNOOZE_MS = 10 * 60 * 1000L
        private const val BUZZ_MS = 600L
        private const val PAUSE_MS = 400L

        // Public so TasksActivity can stop the buzzing when the user opens the Tasks screen.
        // Runs a task's optional assistant command through the exact same SafetyGate as voice/chat.
        fun runTaskAction(context: Context, task: Task): String? {
            val cmd = task.actionCommand.trim()
            if (cmd.isEmpty()) return null
            if (!Prefs.isEnabled(context)) return "Skipped: assistant is off."
            val tier = if (task.createdBy.equals("friend", ignoreCase = true)) SpeakerTier.FRIEND else SpeakerTier.OWNER
            val res = ToolEngine.handleInput(context, cmd, tier)
            return res.answer
        }

        fun stopVibration(context: Context) {
            try {
                context.getSystemService(VibratorManager::class.java)?.defaultVibrator?.cancel()
            } catch (e: Exception) {
                Log.w("Haven", "Could not stop vibration", e)
            }
        }
    }
}