package com.haven.assistant

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log

class AssistantService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            Prefs.setEnabled(this, false)
            TriggerMonitor.stop(this)
            BackgroundVoiceListener.stop()
            CommandLog.add(this, "", "system", "stop from notification", "ok")
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        val micReady = BackgroundVoiceListener.isEnabled(this) &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

        if (Build.VERSION.SDK_INT >= 34) {
            val fgsType = if (micReady) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            }
            startForeground(ID, notification(micReady), fgsType)
        } else {
            startForeground(ID, notification(micReady))
        }

        TriggerMonitor.start(this)
        if (micReady) {
            BackgroundVoiceListener.start(this)
        } else {
            BackgroundVoiceListener.stop()
        }

        if (!running) CommandLog.add(this, "", "system", "service start", "ok")
        running = true
        return START_STICKY
    }

    override fun onDestroy() {
        BackgroundVoiceListener.stop()
        TriggerMonitor.stop(this)
        running = false
        super.onDestroy()
    }

    private fun notification(micActive: Boolean): Notification {
        val channel = NotificationChannel(CHANNEL, "Assistant running", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)

        val openIntent = Intent(this, SettingsActivity::class.java)
            .putExtra(SettingsActivity.EXTRA_TAB, SettingsActivity.TAB_TOOLS)
        val open = PendingIntent.getActivity(
            this, 0, openIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, AssistantService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val title = if (micActive) "Haven Assistant (Jarvis Mic on)" else "Haven Assistant is on"
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(title)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
    }

    companion object {
        private const val CHANNEL = "assistant"
        private const val ID = 1
        private const val ACTION_STOP = "com.haven.assistant.STOP"

        @Volatile
        var running = false
            private set

        fun start(c: Context) {
            try {
                c.startForegroundService(Intent(c, AssistantService::class.java))
            } catch (e: Exception) {
                Log.w("Haven", "Could not start service", e)
                CommandLog.add(c, "", "system", "service start", "failed: ${e.javaClass.simpleName}")
            }
        }

        fun stop(c: Context) {
            c.stopService(Intent(c, AssistantService::class.java))
            running = false
        }
    }
}