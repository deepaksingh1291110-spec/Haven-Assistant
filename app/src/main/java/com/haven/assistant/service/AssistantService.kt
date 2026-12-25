package com.haven.assistant.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import com.haven.assistant.core.config.AppConstants
import com.haven.assistant.core.config.AppSettings
import com.haven.assistant.core.config.AssistantPrefs
import com.haven.assistant.core.logging.CommandLog
import com.haven.assistant.core.permissions.PermissionUtils
import com.haven.assistant.tools.ToolEngine
import com.haven.assistant.tools.parser.RulesRouter
import com.haven.assistant.voice.BackgroundVoiceListener
import com.haven.assistant.voice.CommandReply

/** Keeps the assistant running for triggers and the background microphone. */
class AssistantService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        BackgroundVoiceListener.commandHandler = ::handleVoiceCommand
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == AppConstants.Actions.STOP_ASSISTANT) {
            AssistantPrefs(this).isEnabled = false
            CommandLog.add(this, "", "system", "stop from notification", "ok")
            shutDown()
            return START_NOT_STICKY
        }

        // The notification was swiped away, so put it back.
        if (intent?.action == ACTION_SHOW_AGAIN) {
            if (running && AssistantPrefs(this).isEnabled) {
                getSystemService(NotificationManager::class.java).notify(ID, notification(micShown))
                return START_STICKY
            }
            stopSelf()
            return START_NOT_STICKY
        }

        val wantsMic = AppSettings(this).globalMicEnabled && PermissionUtils.hasMicrophone(this)
        // Android can refuse the microphone to a service started in the background.
        var micReady = wantsMic && enterForeground(withMic = true)
        if (!micReady && !enterForeground(withMic = false)) {
            CommandLog.add(this, "", "system", "service start", "failed: refused by Android")
            shutDown()
            return START_NOT_STICKY
        }

        if (!AssistantPrefs(this).isEnabled) {
            shutDown()
            return START_NOT_STICKY
        }

        micShown = micReady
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
        BackgroundVoiceListener.commandHandler = null
        TriggerMonitor.stop(this)
        running = false
        super.onDestroy()
    }

    private fun shutDown() {
        BackgroundVoiceListener.stop()
        TriggerMonitor.stop(this)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun enterForeground(withMic: Boolean): Boolean = try {
        val notification = notification(withMic)
        if (Build.VERSION.SDK_INT >= 34) {
            var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            if (withMic) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            startForeground(ID, notification, type)
        } else {
            startForeground(ID, notification)
        }
        true
    } catch (e: Exception) {
        Log.w(TAG, "Could not enter the foreground, microphone: $withMic", e)
        false
    }

    private fun notification(micActive: Boolean): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Assistant running", NotificationManager.IMPORTANCE_LOW),
        )

        // Named by text, so this service does not depend on a screen.
        val settings = Intent()
            .setClassName(this, SETTINGS_SCREEN)
            .putExtra(AppConstants.Extras.SETTINGS_TAB, AppConstants.SettingsTabs.TOOLS)
        val open = PendingIntent.getActivity(
            this,
            0,
            settings,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this,
            1,
            Intent(this, AssistantService::class.java)
                .setAction(AppConstants.Actions.STOP_ASSISTANT),
            PendingIntent.FLAG_IMMUTABLE,
        )

        val swiped = PendingIntent.getService(
            this,
            2,
            Intent(this, AssistantService::class.java).setAction(ACTION_SHOW_AGAIN),
            PendingIntent.FLAG_IMMUTABLE,
        )

        val title = if (micActive) "Haven Assistant (Jarvis Mic on)" else "Haven Assistant is on"
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(title)
            .setContentIntent(open)
            .setOngoing(true)
            .setDeleteIntent(swiped)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
    }

    private var micShown = false

    // Voice commands arrive while the app is off screen, where Android may block screens silently.
    private fun handleVoiceCommand(context: Context, text: String): CommandReply {
        val result = ToolEngine.handleInput(context, text)
        val opensScreen = result.ok && RulesRouter.parse(text).action in SCREEN_ACTIONS
        val answer = if (opensScreen) {
            "${result.answer} If nothing opened, Android blocked it."
        } else {
            result.answer
        }
        return CommandReply(answer, understood = !result.unknown)
    }

    companion object {
        private const val TAG = "Haven"
        private const val CHANNEL = "assistant"
        private const val ID = 1
        private const val ACTION_SHOW_AGAIN = "com.haven.assistant.SHOW_NOTIFICATION_AGAIN"
        private const val SETTINGS_SCREEN = "com.haven.assistant.feature.settings.SettingsActivity"

        private val SCREEN_ACTIONS = setOf(
            "open_panel", "open_app", "open_camera", "open_recorder",
            "open_maps", "web_search", "set_timer", "set_alarm",
        )

        @Volatile
        var running = false
            private set

        fun start(context: Context) {
            try {
                context.startForegroundService(Intent(context, AssistantService::class.java))
            } catch (e: Exception) {
                Log.w(TAG, "Could not start service", e)
                val result = "failed: ${e.javaClass.simpleName}"
                CommandLog.add(context, "", "system", "service start", result)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, AssistantService::class.java))
            running = false
        }
    }
}
