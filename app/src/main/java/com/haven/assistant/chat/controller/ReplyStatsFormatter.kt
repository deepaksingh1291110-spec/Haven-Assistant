package com.haven.assistant.chat.controller

import com.haven.assistant.core.logging.ModelStats
import java.util.Locale

/** The small line under a model reply: model, prompt time and speed. */
object ReplyStatsFormatter {

    fun format(stats: ModelStats?): String {
        val stopped = stats?.stopped == true
        if (stats == null || stats.tokensPerSec <= 0.0) {
            return if (stopped) "Stopped" else "Done"
        }
        val speed = String.format(
            Locale.US,
            "%.0fms pp • %.1f tok/s",
            stats.promptMs,
            stats.tokensPerSec,
        )
        val line = listOf(stats.modelName, speed)
            .filter { it.isNotBlank() }
            .joinToString(" • ")
        return if (stopped) "$line (stopped)" else line
    }
}
