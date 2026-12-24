package com.haven.assistant.voice

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.media.AudioRecord
import android.os.VibrationEffect
import android.os.VibratorManager
import com.haven.assistant.ai.stt.SttEngine
import com.haven.assistant.core.config.AppSettings
import com.haven.assistant.core.config.AssistantPrefs
import com.haven.assistant.core.logging.CommandLog
import com.haven.assistant.core.permissions.PermissionUtils

/** What happened to a spoken command. */
data class CommandReply(val answer: String, val understood: Boolean)

/**
 * Listens for a double clap while the app is off screen, then records one command.
 * The speech model only runs after the clap, which saves battery.
 */
object BackgroundVoiceListener {

    private const val NOTIFICATION_CHANNEL = "jarvis_voice"
    private const val NOTIFICATION_ID = 4201

    private const val FRAME_SAMPLES = 640 // 40 ms
    private const val CLAP_PEAK = 0.55f
    private const val CLAP_RMS = 0.14f
    private const val CLAP_COOLDOWN_MS = 160L
    private const val CLAP_MIN_GAP_MS = 180L
    private const val CLAP_MAX_GAP_MS = 900L

    private const val SPEECH_RMS = 0.03f
    private const val SILENCE_STOP_MS = 1_200L
    private const val NO_SPEECH_TIMEOUT_MS = 4_000L
    private const val MAX_COMMAND_SAMPLES = PcmAudio.SAMPLE_RATE * 10

    /** One run of the loop. Each run has its own stop flag. */
    private class Session {
        @Volatile var active = true
        lateinit var thread: Thread
    }

    /** Runs the spoken text. Set this before calling [start]. Called on the main thread. */
    @Volatile var commandHandler: ((Context, String) -> CommandReply)? = null

    @Volatile private var appInForeground = false
    private var session: Session? = null

    fun setAppForeground(context: Context, inForeground: Boolean) {
        appInForeground = inForeground
        if (inForeground) stop() else start(context)
    }

    fun start(context: Context) {
        val appContext = context.applicationContext
        if (session?.active == true) return
        if (commandHandler == null || !shouldListen(appContext)) return
        if (!PermissionUtils.hasMicrophone(appContext)) return

        val next = Session()
        next.thread = Thread({ listen(appContext, next) }, "haven-clap-listener").apply {
            isDaemon = true
        }
        session = next
        next.thread.start()
    }

    fun stop() {
        val current = session ?: return
        session = null
        current.active = false
        // Wait briefly, so the chat mic can open the microphone.
        try {
            current.thread.join(600)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun shouldListen(context: Context): Boolean =
        !appInForeground &&
            AssistantPrefs(context).isEnabled &&
            AppSettings(context).globalMicEnabled

    private fun listen(context: Context, current: Session) {
        var recorder: AudioRecord? = null
        try {
            val mic = PcmAudio.createRecorder() ?: return
            recorder = mic
            mic.startRecording()

            val frame = ShortArray(FRAME_SAMPLES)
            var firstClap = 0L
            var lastSpike = 0L

            while (current.active && shouldListen(context)) {
                val count = mic.read(frame, 0, frame.size)
                if (count < 0) break

                val now = System.currentTimeMillis()
                if (now - firstClap > CLAP_MAX_GAP_MS) firstClap = 0L

                val levels = PcmAudio.levels(frame, count)
                val isClap = levels.peak >= CLAP_PEAK && levels.rms >= CLAP_RMS
                if (!isClap || now - lastSpike <= CLAP_COOLDOWN_MS) continue
                lastSpike = now

                if (firstClap == 0L) {
                    firstClap = now
                } else if (now - firstClap >= CLAP_MIN_GAP_MS) {
                    firstClap = 0L
                    buzz(context)
                    val samples = recordCommand(mic, current)
                    if (samples.isNotEmpty() && current.active) transcribe(context, samples)
                    lastSpike = System.currentTimeMillis()
                }
            }
        } catch (e: Exception) {
            CommandLog.add(context, "", "jarvis_voice", "error", e.message ?: "Microphone error")
        } finally {
            current.active = false
            recorder?.release()
        }
    }

    /** Records until a pause in speech. Returns an empty array if nothing was said. */
    private fun recordCommand(recorder: AudioRecord, current: Session): FloatArray {
        val audio = ShortArray(MAX_COMMAND_SAMPLES)
        val frame = ShortArray(FRAME_SAMPLES)
        var size = 0
        var heardSpeech = false
        var lastSpeech = 0L
        val start = System.currentTimeMillis()

        while (current.active && size < audio.size) {
            val count = recorder.read(frame, 0, minOf(frame.size, audio.size - size))
            if (count < 0) break
            frame.copyInto(audio, size, 0, count)
            size += count

            val now = System.currentTimeMillis()
            if (PcmAudio.levels(frame, count).rms >= SPEECH_RMS) {
                heardSpeech = true
                lastSpeech = now
            } else if (heardSpeech && now - lastSpeech >= SILENCE_STOP_MS) {
                break
            } else if (!heardSpeech && now - start > NO_SPEECH_TIMEOUT_MS) {
                break
            }
        }
        return if (heardSpeech) PcmAudio.toFloats(audio, size) else FloatArray(0)
    }

    private fun transcribe(context: Context, samples: FloatArray) {
        notify(context, "Jarvis heard double-clap", "Transcribing command...")
        SttEngine.transcribeAsync(context, samples) { text, error ->
            val command = text.trim()
            when {
                error != null -> {
                    CommandLog.add(context, "", "jarvis_stt", "error", error)
                    notify(context, "Jarvis STT error", error)
                }
                command.isEmpty() -> notify(context, "Jarvis", "Could not hear a command.")
                else -> runCommand(context, command)
            }
        }
    }

    private fun runCommand(context: Context, command: String) {
        val handler = commandHandler ?: return
        // The switches may have been turned off while the model was working.
        if (!AssistantPrefs(context).isEnabled || !AppSettings(context).globalMicEnabled) return

        val reply = handler(context, command)
        val action = if (reply.understood) "tool" else "unknown"
        CommandLog.add(context, command, "jarvis_voice", action, reply.answer)
        notify(context, "Heard: $command", reply.answer.take(140))
    }

    private fun buzz(context: Context) {
        try {
            val vibrator = context.getSystemService(VibratorManager::class.java)?.defaultVibrator
            if (vibrator?.hasVibrator() == true) {
                vibrator.vibrate(VibrationEffect.createOneShot(80L, VibrationEffect.DEFAULT_AMPLITUDE))
            }
        } catch (_: Exception) {
            // Vibration is only a hint.
        }
    }

    private fun notify(context: Context, title: String, body: String) {
        if (!PermissionUtils.canPostNotifications(context)) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                NOTIFICATION_CHANNEL,
                "Jarvis Voice Status",
                NotificationManager.IMPORTANCE_LOW,
            ),
        )
        val notification = Notification.Builder(context, NOTIFICATION_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(title)
            .setContentText(body)
            .setAutoCancel(true)
            .build()
        manager.notify(NOTIFICATION_ID, notification)
    }
}
