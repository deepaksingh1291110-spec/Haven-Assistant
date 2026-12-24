package com.haven.assistant.messaging

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log

/** Shows what auto reply is doing, and keeps the phone awake while it works. */
object AutoReplyNotifier {

    private const val TAG = "Haven"
    private const val CHANNEL = "haven_model_status"
    private const val ID = 9042
    private const val WAKE_TAG = "HavenAssistant:AutoReplyWake"

    /** A "working" notice is removed after this long, so it can never stay stuck. */
    private const val STUCK_TIMEOUT_MS = 2 * 60 * 1000L

    private const val CHAT_SCREEN = "com.haven.assistant.feature.chat.ChatActivity"

    /** For each chat still working, when its need to stay awake ends. */
    private val deadlines = mutableMapOf<String, Long>()
    private var wakeLock: PowerManager.WakeLock? = null

    fun show(context: Context, title: String, text: String, working: Boolean) {
        try {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Model Activity", NotificationManager.IMPORTANCE_LOW)
                    .apply {
                        description = "Shows when Haven's local model is working on a reply."
                        setShowBadge(false)
                    },
            )
            // Named by text, so messaging does not depend on a screen.
            val chat = Intent()
                .setClassName(context, CHAT_SCREEN)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val open = PendingIntent.getActivity(
                context,
                ID,
                chat,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val builder = Notification.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_info_details)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(open)
                .setOnlyAlertOnce(true)
                .setOngoing(working)
                .setAutoCancel(!working)
            if (working) builder.setTimeoutAfter(STUCK_TIMEOUT_MS)
            manager.notify(ID, builder.build())
        } catch (e: Exception) {
            Log.w(TAG, "Could not show the auto reply status", e)
        }
    }

    fun clear(context: Context) {
        context.getSystemService(NotificationManager::class.java).cancel(ID)
    }

    /** Keeps the phone awake for [chat] until [release] is called or the time runs out. */
    @Synchronized
    fun stayAwake(context: Context, chat: String, timeoutMs: Long) {
        deadlines[chat] = SystemClock.elapsedRealtime() + timeoutMs
        updateWakeLock(context)
    }

    /** Ends one chat's need. The phone stays awake while another chat still needs it. */
    @Synchronized
    fun release(context: Context, chat: String) {
        deadlines.remove(chat)
        updateWakeLock(context)
    }

    private fun updateWakeLock(context: Context) {
        try {
            val now = SystemClock.elapsedRealtime()
            deadlines.values.removeAll { it <= now }
            val lock = wakeLock ?: context.getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_TAG)
                .apply { setReferenceCounted(false) }
                .also { wakeLock = it }
            val latest = deadlines.values.maxOrNull()
            if (latest != null) {
                lock.acquire(latest - now)
            } else if (lock.isHeld) {
                lock.release()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Wake lock failed", e)
        }
    }
}
