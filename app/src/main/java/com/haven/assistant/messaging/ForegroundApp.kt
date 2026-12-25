package com.haven.assistant.messaging

import android.app.AppOpsManager
import android.app.KeyguardManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.PowerManager
import android.os.Process

/** What the user is doing with the phone right now. */
object ForegroundApp {

    private const val LOOK_BACK_MS = 12 * 60 * 60 * 1000L

    private val packages = mapOf(
        "whatsapp" to setOf("com.whatsapp", "com.whatsapp.w4b"),
        "telegram" to setOf("org.telegram.messenger", "org.telegram.messenger.web"),
        "instagram" to setOf("com.instagram.android"),
    )

    /** Screen on and not locked. */
    fun isPhoneInUse(context: Context): Boolean =
        context.getSystemService(PowerManager::class.java).isInteractive &&
            !context.getSystemService(KeyguardManager::class.java).isKeyguardLocked

    @Suppress("DEPRECATION")
    fun hasUsageAccess(context: Context): Boolean =
        context.getSystemService(AppOpsManager::class.java).checkOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName,
        ) == AppOpsManager.MODE_ALLOWED

    /** False when the phone is locked, or when usage access is off. */
    @Suppress("DEPRECATION")
    fun isUserIn(context: Context, appKey: String): Boolean {
        if (!isPhoneInUse(context) || !hasUsageAccess(context)) return false
        val now = System.currentTimeMillis()
        val events = context.getSystemService(UsageStatsManager::class.java)
            .queryEvents(now - LOOK_BACK_MS, now)
        val event = UsageEvents.Event()
        var current = ""
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            if (event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND) current = event.packageName
        }
        return current in packages[appKey].orEmpty()
    }
}
