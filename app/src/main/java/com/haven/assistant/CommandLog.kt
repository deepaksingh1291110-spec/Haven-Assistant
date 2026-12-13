package com.haven.assistant

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One JSON object per line, kept only in the app's private storage. */
object CommandLog {
    private const val FILE = "command_log.jsonl"

    @Synchronized
    fun add(c: Context, input: String, layer: String, action: String, result: String) {
        val line = JSONObject()
            .put("time", System.currentTimeMillis())
            .put("input", input)
            .put("layer", layer)
            .put("action", action)
            .put("result", result)
        try {
            File(c.filesDir, FILE).appendText(line.toString() + "\n")
        } catch (e: Exception) {
            Log.w("Haven", "Could not write log", e)
        }
    }

    @Synchronized
    fun recent(c: Context, count: Int): List<String> {
        val file = File(c.filesDir, FILE)
        if (!file.exists()) return emptyList()
        val format = SimpleDateFormat("dd MMM HH:mm:ss", Locale.US)
        return file.readLines().takeLast(count).reversed().mapNotNull { line ->
            try {
                val o = JSONObject(line)
                "${format.format(Date(o.getLong("time")))}  ${o.getString("layer")}: " +
                    "${o.getString("action")} (${o.getString("result")})"
            } catch (e: Exception) {
                null
            }
        }
    }
}
