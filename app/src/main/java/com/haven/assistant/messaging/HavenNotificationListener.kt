package com.haven.assistant.messaging

import android.app.Notification
import android.app.Person
import android.os.Build
import android.os.Bundle
import android.os.Parcelable
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.haven.assistant.chat.data.ChatStore

/** Reads new one-to-one messages from WhatsApp, Telegram and Instagram notifications. */
class HavenNotificationListener : NotificationListenerService() {

    private data class Latest(val text: String, val time: Long, val hasExactTime: Boolean)

    // Set here, not by a screen, so auto replies are saved while the app is closed.
    override fun onCreate() {
        super.onCreate()
        AutoReplyManager.onExchange = { context, incoming, outcome ->
            ChatStore.appendAssistantHistory(context, "user", incoming)
            ChatStore.appendAssistantHistory(context, "assistant", outcome)
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val (appKey, appLabel) = SUPPORTED_APPS[sbn.packageName] ?: return
        // One unusual notification must not crash the listener.
        try {
            handle(sbn, appKey, appLabel)
        } catch (e: Exception) {
            Log.w("Haven", "Could not read a notification", e)
        }
    }

    private fun handle(sbn: StatusBarNotification, appKey: String, appLabel: String) {
        val notification = sbn.notification
        // Summaries and group chats are never read or answered.
        if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val extras = notification.extras
        if (extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false)) return

        // Some apps add a count to the name, such as "Anil (3 messages)".
        val sender = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
            .replace(MESSAGE_COUNT, "")
            .trim()
        if (sender.isEmpty()) return

        // Your own reply cancels a draft that is still waiting.
        val newest = messageArray(extras)?.lastOrNull() as? Bundle
        if (newest != null && isOwn(newest, extras)) {
            ApprovalManager.cancel(this, appKey, sender)
            return
        }

        val latest = latestMessage(extras, notification.`when`.takeIf { it > 0L } ?: sbn.postTime)
            ?: return
        val message = CapturedMessage(
            appKey = appKey,
            appLabel = appLabel,
            sender = sender,
            text = latest.text,
            timestamp = latest.time,
            replyAction = notification.actions?.firstOrNull { !it.remoteInputs.isNullOrEmpty() },
        )
        if (NotificationReplyClient.record(this, message, latest.hasExactTime)) {
            AutoReplyManager.onIncomingMessage(applicationContext, message)
        }
    }

    /** Null when there is nothing to read, or the newest message is your own. */
    private fun latestMessage(extras: Bundle, fallbackTime: Long): Latest? {
        val newest = messageArray(extras)?.lastOrNull() as? Bundle
        if (newest != null) {
            // Haven must never answer a message that you, or it, sent.
            if (isOwn(newest, extras)) return null
            val text = newest.getCharSequence("text")?.toString()?.trim().orEmpty()
            val time = newest.getLong("time", 0L)
            if (text.isNotEmpty() && time > 0L) return Latest(text, time, hasExactTime = true)
        }
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString()?.trim().orEmpty()
        return if (text.isEmpty()) null else Latest(text, fallbackTime, hasExactTime = false)
    }

    // Android marks your own message by leaving out the sender, or by naming you.
    private fun isOwn(message: Bundle, extras: Bundle): Boolean {
        val person = senderPerson(message, "sender_person")
        val name = person?.name ?: message.getCharSequence("sender")
        if (name == null) return true

        val user = senderPerson(extras, Notification.EXTRA_MESSAGING_PERSON)
        return person?.key != null && person.key == user?.key
    }

    @Suppress("DEPRECATION")
    private fun messageArray(extras: Bundle): Array<out Parcelable>? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            extras.getParcelableArray(Notification.EXTRA_MESSAGES, Parcelable::class.java)
        } else {
            extras.getParcelableArray(Notification.EXTRA_MESSAGES)
        }

    @Suppress("DEPRECATION")
    private fun senderPerson(bundle: Bundle, key: String): Person? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            bundle.getParcelable(key, Person::class.java)
        } else {
            bundle.getParcelable(key)
        }

    private companion object {
        val MESSAGE_COUNT = Regex("""\s*\(\d+ (new )?messages?\)\s*$""")

        /** Package name to the key and label Haven uses. */
        val SUPPORTED_APPS = mapOf(
            "com.whatsapp" to ("whatsapp" to "WhatsApp"),
            "com.whatsapp.w4b" to ("whatsapp" to "WhatsApp Business"),
            "org.telegram.messenger" to ("telegram" to "Telegram"),
            "org.telegram.messenger.web" to ("telegram" to "Telegram"),
            "com.instagram.android" to ("instagram" to "Instagram"),
        )
    }
}
