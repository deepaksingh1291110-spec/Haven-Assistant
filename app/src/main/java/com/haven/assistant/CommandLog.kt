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
        appendLine(c, line)
    }

    @Synchronized
    fun addGguf(
        c: Context,
        input: String,
        action: String,
        result: String,
        stats: GgufEngine.Stats?
    ) {
        val line = JSONObject()
            .put("time", System.currentTimeMillis())
            .put("input", input)
            .put("layer", "gguf")
            .put("action", action)
            .put("result", result)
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
        appendLine(c, line)
    }

    private fun appendLine(c: Context, line: JSONObject) {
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
                val base = "${format.format(Date(o.getLong("time")))}  ${o.getString("layer")}: " +
                    "${o.getString("action")} (${o.getString("result")})"
                val tps = o.optDouble("tokens_per_sec", 0.0)
                if (tps > 0.0) {
                    val pms = o.optDouble("prompt_ms", 0.0)
                    val model = o.optString("model_name", "")
                    val tag = if (model.isNotEmpty()) " [$model]" else ""
                    "$base$tag \u2022 ${"%.0f".format(Locale.US, pms)}ms pp \u2022 ${"%.1f".format(Locale.US, tps)} tok/s"
                } else {
                    base
                }
            } catch (e: Exception) {
                null
            }
        }
    }
}