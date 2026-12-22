package com.haven.assistant

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import java.util.Calendar

// Phase 6: Turns tasks into exact Android alarms that wake TaskReceiver.
object TaskScheduler {

    const val ACTION_FIRE = "com.haven.assistant.TASK_FIRE"
    const val EXTRA_TASK_ID = "task_id"

    fun canScheduleExact(context: Context): Boolean =
        context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    // One place decides "when does this fire next", so alarms and the list screen never disagree.
    fun nextTriggerMillis(task: Task, now: Long = System.currentTimeMillis()): Long? {
        if (task.done) return null
        val regular = when (task.repeat) {
            TaskStore.REPEAT_DAILY -> nextDaily(task, now)
            TaskStore.REPEAT_WEEKLY -> nextWeekly(task, now)
            else -> if (task.onceAtMillis > now) task.onceAtMillis else null
        }
        val snooze = if (task.snoozeUntilMillis > now) task.snoozeUntilMillis else null
        return listOfNotNull(regular, snooze).minOrNull()
    }

    // Returns false when Android only allowed an approximate alarm, so the screen can warn the user.
    fun schedule(context: Context, task: Task): Boolean {
        val at = nextTriggerMillis(task)
        if (at == null) {
            cancel(context, task.id)
            return true
        }
        val am = context.getSystemService(AlarmManager::class.java)
        val pi = pendingIntent(context, task.id, create = true) ?: return false
        return try {
            if (canScheduleExact(context)) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
                true
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
                false
            }
        } catch (e: SecurityException) {
            Log.w("Haven", "Exact alarm refused, using approximate", e)
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            false
        }
    }

    fun cancel(context: Context, taskId: String) {
        val pi = pendingIntent(context, taskId, create = false) ?: return
        context.getSystemService(AlarmManager::class.java).cancel(pi)
        pi.cancel()
    }

    // Android forgets all alarms on reboot, so every saved task is set again from the file.
    fun rescheduleAll(context: Context) {
        val tasks = TaskStore.all(context)
        tasks.forEach { schedule(context, it) }
        CommandLog.add(context, "", "system", "reschedule tasks", "ok: ${tasks.size}")
    }

    // The task id lives in the data URI so every task gets its own alarm with no id collisions.
    private fun pendingIntent(context: Context, taskId: String, create: Boolean): PendingIntent? {
        val intent = Intent(context, TaskReceiver::class.java)
            .setAction(ACTION_FIRE)
            .setData(Uri.parse("haven://task/$taskId"))
            .putExtra(EXTRA_TASK_ID, taskId)
        val mode = if (create) PendingIntent.FLAG_UPDATE_CURRENT else PendingIntent.FLAG_NO_CREATE
        return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or mode)
    }

    private fun nextDaily(task: Task, now: Long): Long {
        val cal = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, task.hour)
            set(Calendar.MINUTE, task.minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        if (cal.timeInMillis <= now) cal.add(Calendar.DAY_OF_YEAR, 1)
        return cal.timeInMillis
    }

    // Checks today plus the next 7 days so "same weekday next week" is always found.
    private fun nextWeekly(task: Task, now: Long): Long? {
        if (task.days.isEmpty()) return null
        val cal = Calendar.getInstance()
        for (offset in 0..7) {
            cal.timeInMillis = now
            cal.add(Calendar.DAY_OF_YEAR, offset)
            cal.set(Calendar.HOUR_OF_DAY, task.hour)
            cal.set(Calendar.MINUTE, task.minute)
            cal.set(Calendar.SECOND, 0)
            cal.set(Calendar.MILLISECOND, 0)
            if (cal.get(Calendar.DAY_OF_WEEK) in task.days && cal.timeInMillis > now) {
                return cal.timeInMillis
            }
        }
        return null
    }
}
