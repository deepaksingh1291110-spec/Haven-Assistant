package com.haven.assistant.messaging

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.haven.assistant.core.permissions.PermissionUtils

/** The Send / Reject notification. */
object ApprovalNotification {

    private const val CHANNEL = "haven_reply_approval"
    const val ACTION_SEND = "com.haven.assistant.APPROVE_REPLY"
    const val ACTION_REJECT = "com.haven.assistant.REJECT_REPLY"
    const val EXTRA_ID = "draft_id"

    /** False if the user would not see it. */
    fun show(context: Context, draft: ApprovalManager.Draft): Boolean {
        if (!PermissionUtils.canPostNotifications(context)) return false
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Reply approval", NotificationManager.IMPORTANCE_HIGH),
        )
        if (manager.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) {
            return false
        }

        fun button(label: String, action: String): Notification.Action {
            val intent = Intent(context, ApprovalReceiver::class.java)
                .setAction(action)
                .putExtra(EXTRA_ID, draft.id)
            val pending = PendingIntent.getBroadcast(
                context, draft.id.hashCode(), intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            return Notification.Action.Builder(null, label, pending).build()
        }

        val body = "They said: ${draft.incoming}\n\nReply: ${draft.reply}"
        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_email)
            .setContentTitle("Reply to ${draft.sender}? (${draft.appLabel})")
            .setContentText(draft.reply)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .addAction(button("Send", ACTION_SEND))
            .addAction(button("Reject", ACTION_REJECT))
            .build()
        manager.notify(draft.id, 0, notification)
        return true
    }

    fun cancel(context: Context, id: String) {
        context.getSystemService(NotificationManager::class.java).cancel(id, 0)
    }
}

class ApprovalReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(ApprovalNotification.EXTRA_ID) ?: return
        when (intent.action) {
            ApprovalNotification.ACTION_SEND -> ApprovalManager.approve(context, id)
            ApprovalNotification.ACTION_REJECT -> ApprovalManager.reject(context, id)
        }
    }
}
