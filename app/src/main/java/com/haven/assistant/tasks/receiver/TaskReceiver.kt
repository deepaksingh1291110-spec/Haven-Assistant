package com.haven.assistant.tasks.receiver

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.haven.assistant.core.config.AppConstants
import com.haven.assistant.core.config.AssistantPrefs
import com.haven.assistant.core.logging.CommandLog
import com.haven.assistant.tasks.data.Task
import com.haven.assistant.tasks.data.TaskStore
import com.haven.assistant.tasks.scheduler.TaskActionRunner
import com.haven.assistant.tasks.scheduler.TaskScheduler

/** Runs when a task alarm fires, or when its notification is answered. */
class TaskReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        // Swiping the notification away must stop the buzzing, even if the task is gone.
        if (intent.action == AppConstants.Actions.TASK_DISMISS) {
            TaskActionRunner.stopVibration(context)
            return
        }
        val taskId = intent.getStringExtra(AppConstants.Extras.TASK_ID) ?: return
        val task = TaskStore.get(context, taskId)
        if (task == null) {
            TaskActionRunner.stopVibration(context)
            cancelNotification(context, taskId)
            TaskScheduler.cancel(context, taskId)
            return
        }
        when (intent.action) {
            AppConstants.Actions.TASK_FIRE -> onFire(context, task)
            AppConstants.Actions.TASK_DONE -> onDone(context, task)
            AppConstants.Actions.TASK_SNOOZE -> onSnooze(context, task)
        }
    }

    // The next alarm is set even when nothing is shown, so repeating tasks keep repeating.
    private fun onFire(context: Context, task: Task) {
        if (task.done) return
        val enabled = AssistantPrefs(context).isEnabled
        val afterSnooze = task.snoozeUntilMillis in 1..System.currentTimeMillis()
        val updated = task.copy(
            snoozeUntilMillis = 0L,
            done = enabled && task.repeat == TaskStore.REPEAT_NONE,
        )
        TaskStore.save(context, updated)
        TaskScheduler.schedule(context, updated)

        if (!enabled) {
            log(context, "reminder: ${task.title}", "skipped: assistant off")
            return
        }
        // A snoozed reminder has already run its command once.
        val note = if (afterSnooze) null else TaskActionRunner.runAction(context, updated)
        val shown = showNotification(context, updated, note)
        if (shown) TaskActionRunner.startVibration(context)
        log(
            context,
            "reminder: ${task.title}",
            if (shown) note ?: "ok" else "failed: notifications off",
        )
    }

    // For a repeating task, Done ends this round only.
    private fun onDone(context: Context, task: Task) {
        clearAlert(context, task.id)
        val updated = task.copy(
            snoozeUntilMillis = 0L,
            done = task.done || task.repeat == TaskStore.REPEAT_NONE,
        )
        val saved = TaskStore.save(context, updated)
        TaskScheduler.schedule(context, updated)
        log(context, "done: ${task.title}", if (saved) "ok" else "failed: not saved")
    }

    // A one-time task is marked done when it fires, so snooze brings it back.
    private fun onSnooze(context: Context, task: Task) {
        clearAlert(context, task.id)
        val updated = task.copy(
            done = false,
            snoozeUntilMillis = System.currentTimeMillis() + SNOOZE_MS,
        )
        val saved = TaskStore.save(context, updated)
        TaskScheduler.schedule(context, updated)
        log(context, "snoozed: ${task.title}", if (saved) "ok" else "failed: not saved")
    }

    private fun showNotification(context: Context, task: Task, note: String?): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (!manager.areNotificationsEnabled()) return false

        // High importance makes the reminder pop up with a sound.
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Task reminders", NotificationManager.IMPORTANCE_HIGH),
        )
        // The user can switch off this one channel in Android settings.
        val channel = manager.getNotificationChannel(CHANNEL)
        if (channel?.importance == NotificationManager.IMPORTANCE_NONE) return false

        // Named by text, so this receiver does not depend on a screen.
        val open = PendingIntent.getActivity(
            context,
            0,
            Intent().setClassName(context, TASKS_SCREEN),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(task.title.ifBlank { "Reminder" })
            .setContentText(note?.take(120) ?: "Haven reminder")
            .setCategory(Notification.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(open)
            .setDeleteIntent(broadcast(context, task.id, AppConstants.Actions.TASK_DISMISS))
            .addAction(button(context, task.id, "Done", AppConstants.Actions.TASK_DONE))
            .addAction(button(context, task.id, "Snooze 10 min", AppConstants.Actions.TASK_SNOOZE))
            .build()
        manager.notify(task.id.hashCode(), notification)
        return true
    }

    private fun button(context: Context, taskId: String, label: String, action: String) =
        Notification.Action.Builder(null, label, broadcast(context, taskId, action)).build()

    // The action and the data URI keep every button of every task separate.
    private fun broadcast(context: Context, taskId: String, action: String): PendingIntent {
        val intent = Intent(context, TaskReceiver::class.java)
            .setAction(action)
            .setData(Uri.parse("haven://task/$taskId"))
            .putExtra(AppConstants.Extras.TASK_ID, taskId)
        return PendingIntent.getBroadcast(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun clearAlert(context: Context, taskId: String) {
        TaskActionRunner.stopVibration(context)
        cancelNotification(context, taskId)
    }

    private fun cancelNotification(context: Context, taskId: String) {
        context.getSystemService(NotificationManager::class.java).cancel(taskId.hashCode())
    }

    private fun log(context: Context, action: String, result: String) {
        CommandLog.add(context, "", "scheduler", action, result)
    }

    private companion object {
        const val CHANNEL = "task_reminders"
        const val SNOOZE_MS = 10 * 60 * 1000L
        const val TASKS_SCREEN = "com.haven.assistant.feature.tasks.TasksActivity"
    }
}
