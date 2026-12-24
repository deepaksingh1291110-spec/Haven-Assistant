package com.haven.assistant.messaging

import android.content.Context

/**
 * One limit for every reply Haven sends through a notification.
 * Sent times are saved, so restarting the app does not reset the limit.
 */
object ReplyRateLimiter {

    private const val MAX_PER_MINUTE = 2
    private const val MAX_PER_DAY_PER_APP = 25
    private const val MINUTE_MS = 60_000L
    private const val DAY_MS = 24 * 60 * 60 * 1000L

    private const val FILE = "haven_rate_limit"
    private const val KEY = "sent"

    private data class Sent(val appKey: String, val time: Long)

    /** Why a reply to this app may not be sent now, or null if it may. */
    @Synchronized
    fun blockedReason(context: Context, appKey: String, appLabel: String = appKey): String? {
        val now = System.currentTimeMillis()
        val sent = recent(context, now)
        return when {
            sent.count { now - it.time < MINUTE_MS } >= MAX_PER_MINUTE ->
                "Rate limit reached: max $MAX_PER_MINUTE replies per minute."
            sent.count { it.appKey == appKey } >= MAX_PER_DAY_PER_APP ->
                "Daily limit reached: max $MAX_PER_DAY_PER_APP replies per day for $appLabel."
            else -> null
        }
    }

    /** Call once after a reply is actually sent. */
    @Synchronized
    fun record(context: Context, appKey: String) {
        val now = System.currentTimeMillis()
        val sent = recent(context, now) + Sent(appKey, now)
        prefs(context).edit()
            .putString(KEY, sent.joinToString("\n") { "${it.appKey}|${it.time}" })
            .apply()
    }

    /** Replies sent in the last 24 hours. */
    private fun recent(context: Context, now: Long): List<Sent> =
        prefs(context).getString(KEY, "").orEmpty()
            .lineSequence()
            .mapNotNull { line ->
                val time = line.substringAfterLast('|').toLongOrNull() ?: return@mapNotNull null
                Sent(line.substringBeforeLast('|'), time)
            }
            // Times in the future mean the clock was set back, and would block replies.
            .filter { now - it.time in 0 until DAY_MS }
            .toList()

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}
