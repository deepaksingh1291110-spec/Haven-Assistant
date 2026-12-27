package com.haven.assistant.messaging

import android.app.Notification
import android.app.RemoteInput
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.haven.assistant.core.permissions.PermissionUtils
import com.haven.assistant.core.util.TimeFormatter
import java.util.Locale

/** One incoming message, taken from a notification. */
data class CapturedMessage(
    val appKey: String,
    val appLabel: String,
    val sender: String,
    val text: String,
    val timestamp: Long,
    val replyAction: Notification.Action?,
)

/** Remembers recent messages, and replies through their notifications. */
object NotificationReplyClient {

    private const val MAX_CACHE = 30
    private const val MAX_SEEN = 120
    private const val REPOST_WINDOW_MS = 2_500L
    private const val SHOWN = 6

    private var appContext: Context? = null
    /** Names listed by the last "which one?" question. */
    private var offered: Set<String> = emptySet()
    private val messages = ArrayDeque<CapturedMessage>()
    private val seen = LinkedHashSet<String>()
    private val lastUntimed = LinkedHashMap<String, Long>()

    /** Returns true for a new message, false for a notification that was only posted again. */
    @Synchronized
    fun record(context: Context, message: CapturedMessage, hasExactTime: Boolean): Boolean {
        appContext = context.applicationContext
        val content = "${message.appLabel}|${message.sender.lowercase(Locale.ROOT)}|${message.text}"
        val fingerprint = "$content|${message.timestamp}"

        var repost = fingerprint in seen
        if (!hasExactTime) {
            // Without a message time, only a quick second post counts as the same message.
            val now = System.currentTimeMillis()
            val previous = lastUntimed[content]
            if (previous != null && now - previous < REPOST_WINDOW_MS) repost = true
            lastUntimed.remove(content)
            lastUntimed[content] = now
            if (lastUntimed.size > MAX_SEEN) lastUntimed.remove(lastUntimed.keys.first())
        }
        if (repost) {
            refreshReplyAction(message)
            return false
        }

        seen.add(fingerprint)
        if (seen.size > MAX_SEEN) seen.remove(seen.first())
        messages.addFirst(message)
        if (messages.size > MAX_CACHE) messages.removeLast()
        return true
    }

    @Synchronized
    fun formatRecentMessages(context: Context, app: String): String {
        val listener = ComponentName(context, HavenNotificationListener::class.java)
        if (!PermissionUtils.hasNotificationListenerAccess(context, listener)) {
            return "Notification Access is not enabled yet. " +
                "Open Assistant settings to allow Notification Access."
        }
        val key = app.trim().lowercase(Locale.ROOT)
        val list = messages.filter { key.isEmpty() || it.appKey == key }
        if (list.isEmpty()) {
            val scope = key.replaceFirstChar { it.uppercase() }
                .ifEmpty { "WhatsApp, Telegram, or Instagram" }
            return "No recent messages captured from $scope yet."
        }
        return list.take(SHOWN).joinToString("\n\n") {
            val time = TimeFormatter.formatWhen(context, it.timestamp)
            "[${it.appLabel} • $time] ${it.sender}: ${it.text}"
        }
    }

    /**
     * Returns a question listing the names when [name] fits several people, or null when
     * there is no doubt. Asking again with a listed full name is taken as the choice,
     * so "Rahul" can be picked over "Rahul Sharma".
     */
    @Synchronized
    fun whichPerson(name: String, app: String): String? {
        val query = name.trim().lowercase(Locale.ROOT)
        if (query.isEmpty()) return null

        val people = messages
            .filter {
                it.replyAction != null && (app.isEmpty() || it.appKey == app || it.appLabel == app)
            }
            .map { it.sender }
            .filter { " ${it.lowercase(Locale.ROOT)}".contains(" $query") }
            .distinctBy { it.lowercase(Locale.ROOT) }
        if (people.size < 2) return null

        if (query in offered) {
            offered = emptySet()
            return null
        }
        offered = people.map { it.lowercase(Locale.ROOT) }.toSet()
        val list = people.mapIndexed { index, person -> "${index + 1}. $person" }
        return "I found ${people.size} people:\n${list.joinToString("\n")}\n" +
            "Say it again with the full name."
    }

    /**
     * The newest message that can be replied to. A full name wins over part of a name,
     * and part of a name that fits several people matches nobody.
     *
     * [app] is empty, a key such as "whatsapp", or an exact label such as "WhatsApp Business".
     */
    @Synchronized
    fun findReplyTarget(sender: String, app: String): CapturedMessage? {
        val query = sender.trim().lowercase(Locale.ROOT)
        if (query.isEmpty()) return null

        val replyable = messages.filter {
            it.replyAction != null && (app.isEmpty() || it.appKey == app || it.appLabel == app)
        }
        replyable.firstOrNull { it.sender.lowercase(Locale.ROOT) == query }?.let { return it }

        // Matches from the start of a word, so "an" finds "Anil" but not "Ryan".
        val partial = replyable.filter { " ${it.sender.lowercase(Locale.ROOT)}".contains(" $query") }
        val people = partial.map { it.sender.lowercase(Locale.ROOT) }.distinct()
        return if (people.size == 1) partial.first() else null
    }

    @Synchronized
    fun sendReply(sender: String, app: String, text: String): Pair<Boolean, String> {
        val context = appContext
        val target = findReplyTarget(sender, app)
        val action = target?.replyAction
        val inputs = action?.remoteInputs
        if (context == null || target == null || action == null || inputs.isNullOrEmpty()) {
            return false to "Could not find one replyable notification for \"$sender\". " +
                "Try the full name."
        }

        val blocked = ReplyRateLimiter.blockedReason(context, target.appKey, target.appLabel)
        if (blocked != null) return false to blocked

        return try {
            val results = Bundle()
            inputs.forEach { results.putCharSequence(it.resultKey, text) }
            val intent = Intent()
            RemoteInput.addResultsToIntent(inputs, intent, results)
            action.actionIntent.send(context, 0, intent)
            ReplyRateLimiter.record(context, target.appKey)
            true to "Reply sent to ${target.sender} on ${target.appLabel}."
        } catch (e: Exception) {
            false to "Could not send reply (notification may have expired): ${e.message ?: "error"}"
        }
    }

    // A later post carries a newer reply button, and the older one may stop working.
    private fun refreshReplyAction(message: CapturedMessage) {
        if (message.replyAction == null) return
        val index = messages.indexOfFirst {
            it.appLabel == message.appLabel &&
                it.sender.equals(message.sender, ignoreCase = true) &&
                it.text == message.text
        }
        if (index >= 0) messages[index] = messages[index].copy(replyAction = message.replyAction)
    }
}
