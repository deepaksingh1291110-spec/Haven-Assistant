package com.haven.assistant

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

// days uses java.util.Calendar numbers (Sunday = 1 ... Saturday = 7); only used when repeat is weekly.
data class Task(
    val id: String,
    val title: String,
    val hour: Int,
    val minute: Int,
    val repeat: String = TaskStore.REPEAT_NONE,
    val days: List<Int> = emptyList(),
    val onceAtMillis: Long = 0L,
    val done: Boolean = false,
    val snoozeUntilMillis: Long = 0L,
    val createdBy: String = "owner",
    val createdAt: Long = System.currentTimeMillis(),
    // Stage 3: optional assistant command to run when fired (goes through SafetyGate), and trigger type.
    val actionCommand: String = "",
    val triggerType: String = TaskStore.TRIGGER_TIME
)

// Saves tasks as JSON in app-private storage so nothing leaves the phone.
object TaskStore {

    const val REPEAT_NONE = "none"
    const val REPEAT_DAILY = "daily"
    const val REPEAT_WEEKLY = "weekly"

    const val TRIGGER_TIME = "time"
    const val TRIGGER_CHARGING_ON = "charging_on"
    const val TRIGGER_CHARGING_OFF = "charging_off"
    const val TRIGGER_WIFI_ON = "wifi_on"
    const val TRIGGER_WIFI_OFF = "wifi_off"

    private const val FILE = "tasks.json"
    private const val TMP_FILE = "tasks.json.tmp"
    private const val BROKEN_FILE = "tasks_broken.json"

    fun newId(): String = UUID.randomUUID().toString()

    @Synchronized
    fun all(context: Context): List<Task> = readAll(context)

    @Synchronized
    fun get(context: Context, id: String): Task? = readAll(context).firstOrNull { it.id == id }

    // One method for add and edit, so callers never create duplicates by mistake.
    @Synchronized
    fun save(context: Context, task: Task) {
        val list = readAll(context).toMutableList()
        val index = list.indexOfFirst { it.id == task.id }
        if (index >= 0) list[index] = task else list.add(task)
        writeAll(context, list)
    }

    @Synchronized
    fun delete(context: Context, id: String) {
        writeAll(context, readAll(context).filter { it.id != id })
    }

    // An unreadable file is renamed, not ignored, so the next save cannot wipe the user's tasks.
    private fun readAll(context: Context): List<Task> {
        val file = File(context.filesDir, FILE)
        if (!file.exists()) return emptyList()
        return try {
            val arr = JSONArray(file.readText())
            buildList {
                for (i in 0 until arr.length()) add(fromJson(arr.getJSONObject(i)))
            }
        } catch (e: Exception) {
            Log.w("Haven", "Could not read tasks, keeping a backup copy", e)
            file.renameTo(File(context.filesDir, BROKEN_FILE))
            emptyList()
        }
    }

    // Writes to a temp file first so a crash mid-write cannot leave half a file.
    private fun writeAll(context: Context, tasks: List<Task>) {
        val arr = JSONArray()
        tasks.forEach { arr.put(toJson(it)) }
        try {
            val text = arr.toString()
            val tmp = File(context.filesDir, TMP_FILE)
            val target = File(context.filesDir, FILE)
            tmp.writeText(text)
            if (!tmp.renameTo(target)) {
                target.writeText(text)
                tmp.delete()
            }
        } catch (e: Exception) {
            Log.w("Haven", "Could not write tasks", e)
        }
    }

    // Missing fields fall back to defaults so older saved files keep loading after future changes.
    private fun fromJson(o: JSONObject): Task {
        val daysArr = o.optJSONArray("days") ?: JSONArray()
        val days = buildList {
            for (i in 0 until daysArr.length()) add(daysArr.getInt(i))
        }
        return Task(
            id = o.getString("id"),
            title = o.optString("title", ""),
            hour = o.optInt("hour", 0),
            minute = o.optInt("minute", 0),
            repeat = o.optString("repeat", REPEAT_NONE),
            days = days,
            onceAtMillis = o.optLong("onceAt", 0L),
            done = o.optBoolean("done", false),
            snoozeUntilMillis = o.optLong("snoozeUntil", 0L),
            createdBy = o.optString("createdBy", "owner"),
            createdAt = o.optLong("createdAt", 0L),
            actionCommand = o.optString("actionCommand", ""),
            triggerType = o.optString("triggerType", TRIGGER_TIME)
        )
    }

    private fun toJson(t: Task): JSONObject {
        val daysArr = JSONArray()
        t.days.forEach { daysArr.put(it) }
        return JSONObject()
            .put("id", t.id)
            .put("title", t.title)
            .put("hour", t.hour)
            .put("minute", t.minute)
            .put("repeat", t.repeat)
            .put("days", daysArr)
            .put("onceAt", t.onceAtMillis)
            .put("done", t.done)
            .put("snoozeUntil", t.snoozeUntilMillis)
            .put("createdBy", t.createdBy)
            .put("createdAt", t.createdAt)
            .put("actionCommand", t.actionCommand)
            .put("triggerType", t.triggerType)
    }
}