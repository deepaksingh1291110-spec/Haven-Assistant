package com.haven.assistant.core.util

import java.util.Locale

/** Human-readable file and storage sizes (1 KB = 1024 bytes). */
object SizeFormatter {

    private const val KB = 1024.0
    private const val MB = KB * 1024
    private const val GB = MB * 1024

    fun format(bytes: Long): String {
        val size = bytes.coerceAtLeast(0L).toDouble()
        // Switch units before rounding could print "1024 KB" or "1024 MB".
        return when {
            size >= 1023.5 * MB -> String.format(Locale.US, "%.1f GB", size / GB)
            size >= 1023.5 * KB -> String.format(Locale.US, "%.0f MB", size / MB)
            else -> String.format(Locale.US, "%.0f KB", size / KB)
        }
    }
}
