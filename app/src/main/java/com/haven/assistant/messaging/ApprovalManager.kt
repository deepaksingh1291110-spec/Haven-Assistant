package com.haven.assistant.messaging

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.haven.assistant.core.config.AppConstants

/**
 * Decides when a written reply is sent. Phone locked: at once. Phone in use: the user can
 * send or reject it, and silence sends it after a minute. Runs on the main thread.
 */
object ApprovalManager {

    private const val WAIT_MS = 60_000L
    private const val BLOCK_MS = 30 * 60 * 1000L
    private const val TICK_MS = 1_000L
    private const val PREFS = "haven_approval"

    class Draft(
        val id: String,
        val appKey: String,
        val appLabel: String,
        val sender: String,
        var incoming: String,
        var reply: String,
        var onResult: (sent: Boolean, note: String) -> Unit,
        val deadline: Long,
    )

    private val handler = Handler(Looper.getMainLooper())
    private val drafts = LinkedHashMap<String, Draft>()
    private var appContext: Context? = null

    private val tick = object : Runnable {
        override fun run() {
            val context = appContext ?: return
            val now = SystemClock.elapsedRealtime()
            drafts.values.toList().forEach { draft ->
                when {
                    ForegroundApp.isUserIn(context, draft.appKey) ->
                        finish(context, draft, false, "You opened ${draft.appLabel}.")
                    now >= draft.deadline -> expire(context, draft)
                }
            }
            refreshPopup(context)
            if (drafts.isNotEmpty()) handler.postDelayed(this, TICK_MS)
        }
    }

    private fun idOf(appKey: String, sender: String) = "$appKey|${sender.trim().lowercase()}"

    /** True if no new reply should even be written for this chat. */
    fun shouldHold(context: Context, appKey: String, sender: String): Boolean {
        if (!ForegroundApp.isPhoneInUse(context)) return false
        val until = prefs(context).getLong(idOf(appKey, sender), 0L)
        return System.currentTimeMillis() < until || ForegroundApp.isUserIn(context, appKey)
    }

    /** The messages a waiting draft answers, so a newer draft can answer them too. */
    fun pendingText(appKey: String, sender: String): String? = drafts[idOf(appKey, sender)]?.incoming

    fun submit(
        context: Context,
        appKey: String,
        appLabel: String,
        sender: String,
        incoming: String,
        reply: String,
        onResult: (sent: Boolean, note: String) -> Unit,
    ) {
        val app = context.applicationContext
        appContext = app
        val id = idOf(appKey, sender)
        if (shouldHold(app, appKey, sender)) {
            onResult(false, "Not sent, because you are handling this chat.")
            return
        }
        val old = drafts[id]
        // A newer draft keeps the first deadline, so a busy chat cannot delay it forever.
        val draft = old?.also {
            it.incoming = incoming
            it.reply = reply
            it.onResult = onResult
        } ?: Draft(
            id, appKey, appLabel, sender, incoming, reply, onResult,
            SystemClock.elapsedRealtime() + WAIT_MS,
        )
        if (!ForegroundApp.isPhoneInUse(app)) {
            send(app, draft)
            return
        }
        drafts[id] = draft
        val notified = ApprovalNotification.show(app, draft)
        refreshPopup(app)
        if (!notified && !ApprovalOverlay.isShowing) {
            // With no way to ask, nothing is sent.
            finish(app, draft, false, "Could not ask for approval. Allow notifications or pop-ups.")
            return
        }
        AutoReplyNotifier.stayAwake(app, "approval|$id", WAIT_MS + 15_000L)
        handler.removeCallbacks(tick)
        handler.postDelayed(tick, TICK_MS)
    }

    fun approve(context: Context, id: String) {
        val draft = drafts[id] ?: return
        send(context.applicationContext, draft)
    }

    fun reject(context: Context, id: String) {
        val draft = drafts[id] ?: return
        prefs(context).edit().putLong(id, System.currentTimeMillis() + BLOCK_MS).apply()
        finish(context.applicationContext, draft, false, "You rejected it.")
    }

    fun showAgain(context: Context, id: String) {
        val draft = drafts[id] ?: return
        ApprovalNotification.show(context.applicationContext, draft, quiet = true)
    }

    /** The user replied by hand. */
    fun cancel(context: Context, appKey: String, sender: String) {
        val draft = drafts[idOf(appKey, sender)] ?: return
        finish(context.applicationContext, draft, false, "You replied yourself.")
    }

    private fun expire(context: Context, draft: Draft) {
        // Without usage access we cannot tell which app is open, so silence is not a yes.
        if (ForegroundApp.isPhoneInUse(context) && !ForegroundApp.hasUsageAccess(context)) {
            finish(context, draft, false, "Not approved in time (usage access is off).")
        } else {
            send(context, draft)
        }
    }

    private fun send(context: Context, draft: Draft) {
        val target = NotificationReplyClient.findReplyTarget(draft.sender, draft.appLabel)
        val (sent, note) = if (target?.sender.equals(draft.sender, ignoreCase = true)) {
            NotificationReplyClient.sendReply(
                draft.sender, draft.appLabel, draft.reply + AppConstants.AI_LABEL,
            )
        } else {
            false to "The notification is no longer available."
        }
        finish(context, draft, sent, note)
    }

    private fun finish(context: Context, draft: Draft, sent: Boolean, note: String) {
        drafts.remove(draft.id)
        ApprovalNotification.cancel(context, draft.id)
        AutoReplyNotifier.release(context, "approval|${draft.id}")
        refreshPopup(context)
        draft.onResult(sent, note)
    }

    private fun refreshPopup(context: Context) {
        val draft = drafts.values.firstOrNull()
        if (draft == null || !ForegroundApp.isPhoneInUse(context)) {
            ApprovalOverlay.hide()
        } else {
            val seconds = (draft.deadline - SystemClock.elapsedRealtime()) / 1000L
            ApprovalOverlay.show(context, draft, seconds.coerceAtLeast(0L))
        }
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
