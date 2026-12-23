package com.haven.assistant.core.logging

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Model performance numbers. Defined here so core does not depend on the AI layer. */
data class ModelStats(
    val modelName: String = "",
    val modelDesc: String = "",
    val promptTokens: Int = 0,
    val promptMs: Double = 0.0,
    val promptTps: Double = 0.0,
    val genTokens: Int = 0,
    val genMs: Double = 0.0,
    val tokensPerSec: Double = 0.0,
    val stopped: Boolean = false,
)

/** One JSON object per line, kept only in the app's private storage. */
object CommandLog {
    private const val FILE = "command_log.jsonl"
    private const val MAX_BYTES = 1024L * 1024L

    @Synchronized
    fun add(context: Context, input: String, layer: String, action: String, result: String) {
        append(context, entry(input, layer, action, result))
    }

    @Synchronized
    fun addGguf(context: Context, input: String, action: String, result: String, stats: ModelStats?) {
        val line = entry(input, "gguf", action, result)
        if (stats != null) {
            line.put("model_name", stats.modelName)
                .put("model_desc", stats.modelDesc)
                .put("prompt_tokens", stats.promptTokens)
                .put("prompt_ms", stats.promptMs)
                .put("prompt_tps", stats.promptTps)
                .put("gen_tokens", stats.genTokens)
                .put("gen_ms", stats.genMs)
                .put("tokens_per_sec", stats.tokensPerSec)
                .put("stopped", stats.stopped)
        }
        append(context, line)
    }

    /** Newest first. Damaged lines are skipped. */
    @Synchronized
    fun recent(context: Context, count: Int): List<String> {
        val format = SimpleDateFormat("dd MMM HH:mm:ss", Locale.US)
        return try {
            val file = File(context.filesDir, FILE)
            if (!file.exists()) return emptyList()
            file.readLines()
                .asReversed()
                .asSequence()
                .mapNotNull { describe(it, format) }
                .take(count.coerceAtLeast(0))
                .toList()
        } catch (e: Exception) {
            Log.w("Haven", "Could not read log", e)
            emptyList()
        }
    }

    private fun entry(input: String, layer: String, action: String, result: String) =
        JSONObject()
            .put("time", System.currentTimeMillis())
            .put("input", input)
            .put("layer", layer)
            .put("action", action)
            .put("result", result)

    private fun append(context: Context, line: JSONObject) {
        try {
            val file = File(context.filesDir, FILE)
            if (file.length() > MAX_BYTES) dropOldestHalf(file)
            file.appendText("$line\n")
        } catch (e: Exception) {
            Log.w("Haven", "Could not write log", e)
        }
    }

    private fun dropOldestHalf(file: File) {
        val lines = file.readLines()
        val temp = File(file.path + ".tmp")
        temp.writeText(lines.takeLast(lines.size / 2).joinToString("") { "$it\n" })
        if (!temp.renameTo(file)) Log.w("Haven", "Could not trim log")
    }

    private fun describe(line: String, format: SimpleDateFormat): String? =
        try {
            val o = JSONObject(line)
            val base = "${format.format(Date(o.getLong("time")))}  ${o.getString("layer")}: " +
                "${o.getString("action")} (${o.getString("result")})"
            val tps = o.optDouble("tokens_per_sec", 0.0)
            if (tps > 0.0) {
                val promptMs = o.optDouble("prompt_ms", 0.0)
                val model = o.optString("model_name", "")
                val tag = if (model.isNotEmpty()) " [$model]" else ""
                "$base$tag \u2022 ${"%.0f".format(Locale.US, promptMs)}ms pp" +
                    " \u2022 ${"%.1f".format(Locale.US, tps)} tok/s"
            } else {
                base
            }
        } catch (e: Exception) {
            null
        }
}
