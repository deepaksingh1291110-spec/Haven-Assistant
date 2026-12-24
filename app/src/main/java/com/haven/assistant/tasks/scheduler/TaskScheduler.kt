package com.haven.assistant.tasks.scheduler

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import com.haven.assistant.core.config.AppConstants
import com.haven.assistant.core.logging.CommandLog
import com.haven.assistant.tasks.data.Task
import com.haven.assistant.tasks.data.TaskStore
import com.haven.assistant.tasks.receiver.TaskReceiver
import java.util.Calendar

/** Turns tasks into Android alarms that wake [TaskReceiver]. */
object TaskScheduler {

    private const val TAG = "Haven"

    /** A reminder missed longer ago than this is not shown late. */
    private const val CATCH_UP_WINDOW_MS = 24 * 60 * 60 * 1000L
    private const val CATCH_UP_DELAY_MS = 10_000L

    fun canScheduleExact(context: Context): Boolean =
        context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    /** The single rule for "when does this fire next", shared by alarms and screens. */
    fun nextTriggerMillis(task: Task, now: Long = System.currentTimeMillis()): Long? {
        if (task.done) return null
        val regular = when (task.repeat) {
            TaskStore.REPEAT_DAILY -> nextMatchingDay(task, now) { true }
            TaskStore.REPEAT_WEEKLY -> nextMatchingDay(task, now) { it in task.days }
            else -> task.onceAtMillis.takeIf { it > now }
        }
        val snooze = task.snoozeUntilMillis.takeIf { it > now }
        return listOfNotNull(regular, snooze).minOrNull()
    }

    /** Returns false when an exact alarm could not be set, so the caller can warn the user. */
    fun schedule(context: Context, task: Task): Boolean {
        val at = nextTriggerMillis(task)
        if (at == null) {
            cancel(context, task.id)
            return true
        }
        return setAlarm(context, task.id, at)
    }

    fun cancel(context: Context, taskId: String) {
        val pending = pendingIntent(context, taskId, PendingIntent.FLAG_NO_CREATE) ?: return
        context.getSystemService(AlarmManager::class.java).cancel(pending)
        pending.cancel()
    }

    /** Android forgets alarms on reboot, so every saved task is set again. */
    fun rescheduleAll(context: Context) {
        val tasks = TaskStore.all(context)
        val now = System.currentTimeMillis()
        tasks.forEach { task ->
            try {
                if (isMissed(task, now)) {
                    setAlarm(context, task.id, now + CATCH_UP_DELAY_MS)
                } else {
                    schedule(context, task)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Could not reschedule a task", e)
            }
        }
        CommandLog.add(context, "", "system", "reschedule tasks", "ok: ${tasks.size}")
    }

    // Tasks with a command are left out: running an action hours late could do harm.
    private fun isMissed(task: Task, now: Long): Boolean {
        if (task.done || task.actionCommand.isNotBlank()) return false
        val once = if (task.repeat == TaskStore.REPEAT_NONE) task.onceAtMillis else 0L
        val due = maxOf(once, task.snoozeUntilMillis)
        return due in (now - CATCH_UP_WINDOW_MS)..now
    }

    private fun setAlarm(context: Context, taskId: String, at: Long): Boolean {
        val pending = pendingIntent(context, taskId, PendingIntent.FLAG_UPDATE_CURRENT)
            ?: return false
        val alarms = context.getSystemService(AlarmManager::class.java)
        if (canScheduleExact(context)) {
            try {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
                return true
            } catch (e: SecurityException) {
                Log.w(TAG, "Exact alarm refused, using approximate", e)
            }
        }
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
        return false
    }

    // The task id is in the data URI, so every task gets its own alarm.
    private fun pendingIntent(context: Context, taskId: String, flag: Int): PendingIntent? {
        val intent = Intent(context, TaskReceiver::class.java)
            .setAction(AppConstants.Actions.TASK_FIRE)
            .setData(Uri.parse("haven://task/$taskId"))
            .putExtra(AppConstants.Extras.TASK_ID, taskId)
        return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or flag)
    }

    // The time is set again for each day, so a daylight saving change cannot shift it.
    private fun nextMatchingDay(task: Task, now: Long, matches: (Int) -> Boolean): Long? {
        val calendar = Calendar.getInstance()
        for (offset in 0..7) {
            calendar.timeInMillis = now
            calendar.add(Calendar.DAY_OF_YEAR, offset)
            calendar.set(Calendar.HOUR_OF_DAY, task.hour)
            calendar.set(Calendar.MINUTE, task.minute)
            calendar.set(Calendar.SECOND, 0)
            calendar.set(Calendar.MILLISECOND, 0)
            if (matches(calendar.get(Calendar.DAY_OF_WEEK)) && calendar.timeInMillis > now) {
                return calendar.timeInMillis
            }
        }
        return null
    }
}
