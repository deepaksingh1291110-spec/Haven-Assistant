package com.haven.assistant

import android.app.Notification
import android.app.RemoteInput
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Phase 8: Captures incoming WhatsApp, Telegram, and Instagram messages and sends confirmed RemoteInput replies.
class HavenNotificationListener : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        appContext = applicationContext
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        appContext = applicationContext

        val appInfo = supportedApps[sbn.packageName] ?: return
        val n = sbn.notification ?: return

        // Ignore summary headers and group chats (Phase 8 safety rule).
        if ((n.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
        val extras = n.extras ?: return
        if (extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false)) return

        val sender = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString()?.trim().orEmpty()
        if (sender.isEmpty() || text.isEmpty()) return

        val replyAction = n.actions?.firstOrNull { !it.remoteInputs.isNullOrEmpty() }
        val captured = CapturedMessage(
            appKey = appInfo.first,
            appLabel = appInfo.second,
            sender = sender,
            text = text,
            timestamp = sbn.postTime,
            replyAction = replyAction
        )
        recordMessage(captured)
        AutoReplyManager.onIncomingMessage(applicationContext, captured)
    }

    data class CapturedMessage(
        val appKey: String,
        val appLabel: String,
        val sender: String,
        val text: String,
        val timestamp: Long,
        val replyAction: Notification.Action?
    )

    companion object {
        private const val MAX_CACHE = 30
        private const val MAX_PER_MIN = 2
        private const val MAX_PER_DAY_PER_APP = 25

        @Volatile
        private var appContext: Context? = null

        private val messages = ArrayDeque<CapturedMessage>()
        private val replyTimestamps = mutableListOf<Pair<String, Long>>()

        private val supportedApps = mapOf(
            "com.whatsapp" to ("whatsapp" to "WhatsApp"),
            "com.whatsapp.w4b" to ("whatsapp" to "WhatsApp Business"),
            "org.telegram.messenger" to ("telegram" to "Telegram"),
            "org.telegram.messenger.web" to ("telegram" to "Telegram"),
            "com.instagram.android" to ("instagram" to "Instagram")
        )

        fun isPermissionGranted(context: Context): Boolean {
            val flat = ComponentName(context, HavenNotificationListener::class.java).flattenToString()
            val enabled = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
            return enabled?.split(":")?.any { it.equals(flat, ignoreCase = true) } == true
        }

        @Synchronized
        private fun recordMessage(msg: CapturedMessage) {
            val last = messages.firstOrNull()
            if (last != null && last.sender == msg.sender && last.text == msg.text && last.appKey == msg.appKey) {
                return
            }
            messages.addFirst(msg)
            while (messages.size > MAX_CACHE) {
                messages.removeLast()
            }
        }

        @Synchronized
        fun formatRecentMessages(context: Context, appFilter: String): String {
            if (!isPermissionGranted(context)) {
                return "Notification Access is not enabled yet. Open Assistant settings to allow Notification Access."
            }
            val list = if (appFilter.isEmpty()) {
                messages.toList()
            } else {
                messages.filter { it.appKey == appFilter }
            }
            if (list.isEmpty()) {
                val scope = if (appFilter.isEmpty()) "WhatsApp, Telegram, or Instagram" else appFilter.replaceFirstChar { it.uppercase() }
                return "No recent messages captured from $scope yet."
            }
            val fmt = SimpleDateFormat("HH:mm", Locale.US)
            return list.take(6).joinToString("\n\n") { m ->
                "[${m.appLabel} • ${fmt.format(Date(m.timestamp))}] ${m.sender}: ${m.text}"
            }
        }

        @Synchronized
        fun findReplyTarget(senderQuery: String, appFilter: String): CapturedMessage? {
            val q = senderQuery.trim().lowercase(Locale.ROOT)
            if (q.isEmpty()) return null
            return messages.firstOrNull { m ->
                val appMatches = appFilter.isEmpty() || m.appKey == appFilter
                val senderMatches = m.sender.lowercase(Locale.ROOT).contains(q)
                appMatches && senderMatches && m.replyAction != null
            }
        }

        @Synchronized
        fun sendReply(senderQuery: String, appLabelOrKey: String, replyText: String): Pair<Boolean, String> {
            val appFilter = when (appLabelOrKey.lowercase(Locale.ROOT)) {
                "whatsapp", "whatsapp business" -> "whatsapp"
                "telegram" -> "telegram"
                "instagram" -> "instagram"
                else -> ""
            }
            val target = findReplyTarget(senderQuery, appFilter)
                ?: return false to "Could not find an active replyable notification for \"$senderQuery\"."
            val action = target.replyAction
                ?: return false to "This notification does not support inline reply."
            val remoteInputs = action.remoteInputs
            if (remoteInputs.isNullOrEmpty()) {
                return false to "No RemoteInput field found on this notification."
            }

            val now = System.currentTimeMillis()
            replyTimestamps.removeAll { now - it.second > 86_400_000L }

            val recentMin = replyTimestamps.count { now - it.second <= 60_000L }
            if (recentMin >= MAX_PER_MIN) {
                return false to "Rate limit reached: max $MAX_PER_MIN replies per minute."
            }
            val appToday = replyTimestamps.count { it.first == target.appKey }
            if (appToday >= MAX_PER_DAY_PER_APP) {
                return false to "Daily limit reached: max $MAX_PER_DAY_PER_APP replies per day for ${target.appLabel}."
            }

            return try {
                val intent = Intent()
                val bundle = Bundle()
                for (ri in remoteInputs) {
                    bundle.putCharSequence(ri.resultKey, replyText)
                }
                RemoteInput.addResultsToIntent(remoteInputs, intent, bundle)
                action.actionIntent.send(appContext, 0, intent)
                replyTimestamps.add(target.appKey to now)
                true to "Reply sent to ${target.sender} on ${target.appLabel}."
            } catch (e: Exception) {
                false to "Could not send reply (notification may have expired): ${e.message ?: "error"}"
            }
        }
    }
}