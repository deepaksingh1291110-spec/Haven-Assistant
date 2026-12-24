package com.haven.assistant.tasks.data

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Saves tasks as JSON in app-private storage, so nothing leaves the phone. */
object TaskStore {

    const val REPEAT_NONE = "none"
    const val REPEAT_DAILY = "daily"
    const val REPEAT_WEEKLY = "weekly"

    const val TRIGGER_TIME = "time"
    const val TRIGGER_CHARGING_ON = "charging_on"
    const val TRIGGER_CHARGING_OFF = "charging_off"
    const val TRIGGER_WIFI_ON = "wifi_on"
    const val TRIGGER_WIFI_OFF = "wifi_off"

    private const val TAG = "Haven"
    private const val FILE = "tasks.json"
    private const val TMP_FILE = "tasks.json.tmp"
    private const val BROKEN_FILE = "tasks_broken.json"

    fun newId(): String = UUID.randomUUID().toString()

    @Synchronized
    fun all(context: Context): List<Task> = load(context).orEmpty()

    @Synchronized
    fun get(context: Context, id: String): Task? = all(context).firstOrNull { it.id == id }

    /** Adds the task, or replaces the one with the same id. Returns false if not saved. */
    @Synchronized
    fun save(context: Context, task: Task): Boolean {
        val tasks = load(context)?.toMutableList() ?: return false
        val index = tasks.indexOfFirst { it.id == task.id }
        if (index >= 0) tasks[index] = task else tasks.add(task)
        return write(context, tasks)
    }

    @Synchronized
    fun delete(context: Context, id: String): Boolean {
        val tasks = load(context) ?: return false
        return write(context, tasks.filter { it.id != id })
    }

    /** Null means the file could not be read safely, so it must not be overwritten. */
    private fun load(context: Context): List<Task>? {
        val file = File(context.filesDir, FILE)
        if (!file.exists()) return emptyList()

        val text = try {
            file.readText()
        } catch (e: Exception) {
            Log.w(TAG, "Could not read tasks", e)
            return null
        }

        var damaged = false
        val tasks = try {
            val array = JSONArray(text)
            (0 until array.length()).mapNotNull { i ->
                try {
                    fromJson(array.getJSONObject(i))
                } catch (e: Exception) {
                    Log.w(TAG, "Skipping a damaged task", e)
                    damaged = true
                    null
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Task file is damaged", e)
            damaged = true
            emptyList<Task>()
        }

        if (damaged && !backUp(file)) return null
        return tasks
    }

    /** Copies a damaged file aside without replacing an older, different backup. */
    private fun backUp(file: File): Boolean = try {
        var backup = File(file.parentFile, BROKEN_FILE)
        if (backup.exists() && backup.readText() != file.readText()) {
            backup = File(file.parentFile, "tasks_broken_${file.lastModified()}.json")
        }
        file.copyTo(backup, overwrite = true)
        true
    } catch (e: Exception) {
        Log.w(TAG, "Could not back up tasks", e)
        false
    }

    /** Writes a temp file first, so a crash cannot leave half a file. */
    private fun write(context: Context, tasks: List<Task>): Boolean = try {
        val array = JSONArray()
        tasks.forEach { array.put(toJson(it)) }
        val text = array.toString()
        val tmp = File(context.filesDir, TMP_FILE)
        val target = File(context.filesDir, FILE)
        tmp.writeText(text)
        if (!tmp.renameTo(target)) {
            target.writeText(text)
            tmp.delete()
        }
        true
    } catch (e: Exception) {
        Log.w(TAG, "Could not write tasks", e)
        false
    }

    // Missing fields use defaults, so older saved files keep loading.
    private fun fromJson(o: JSONObject): Task {
        val days = o.optJSONArray("days") ?: JSONArray()
        return Task(
            id = o.getString("id"),
            title = o.optString("title", ""),
            hour = o.optInt("hour", 0),
            minute = o.optInt("minute", 0),
            repeat = o.optString("repeat", REPEAT_NONE),
            days = (0 until days.length()).map { days.getInt(it) },
            onceAtMillis = o.optLong("onceAt", 0L),
            done = o.optBoolean("done", false),
            snoozeUntilMillis = o.optLong("snoozeUntil", 0L),
            createdBy = o.optString("createdBy", "owner"),
            createdAt = o.optLong("createdAt", 0L),
            actionCommand = o.optString("actionCommand", ""),
            triggerType = o.optString("triggerType", TRIGGER_TIME),
        )
    }

    private fun toJson(task: Task): JSONObject = JSONObject()
        .put("id", task.id)
        .put("title", task.title)
        .put("hour", task.hour)
        .put("minute", task.minute)
        .put("repeat", task.repeat)
        .put("days", JSONArray().apply { task.days.forEach { put(it) } })
        .put("onceAt", task.onceAtMillis)
        .put("done", task.done)
        .put("snoozeUntil", task.snoozeUntilMillis)
        .put("createdBy", task.createdBy)
        .put("createdAt", task.createdAt)
        .put("actionCommand", task.actionCommand)
        .put("triggerType", task.triggerType)
}
