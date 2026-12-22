package com.haven.assistant

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.VibrationEffect
import android.os.VibratorManager
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.sqrt

// Stage 4: Battery-safe background "Jarvis mode" listener.
// Uses a cheap double-clap math trigger so whisper.cpp stays asleep 99% of the time.
// Automatically pauses whenever the app is on screen so Chat Mic never conflicts.
object BackgroundVoiceListener {

    private const val PREFS_NAME = "haven_settings"
    const val KEY_GLOBAL_MIC = "global_mic_enabled"
    private const val NOTIF_CHANNEL = "jarvis_voice"
    private const val NOTIF_ID = 4201

    private const val SAMPLE_RATE = 16_000
    private const val FRAME_SAMPLES = 640 // 40 ms chunks
    private const val CLAP_PEAK_THRESHOLD = 0.55f
    private const val CLAP_RMS_THRESHOLD = 0.14f
    private const val CLAP_MIN_GAP_MS = 180L
    private const val CLAP_MAX_GAP_MS = 900L
    private const val CLAP_COOLDOWN_MS = 160L

    private const val SPEECH_RMS_THRESHOLD = 0.03f
    private const val SILENCE_STOP_MS = 1_200L
    private const val MAX_CMD_MS = 10_000L
    private const val NO_SPEECH_TIMEOUT_MS = 4_000L

    private val running = AtomicBoolean(false)
    @Volatile
    private var appInForeground = false
    @Volatile
    private var serviceContext: Context? = null
    private var loopThread: Thread? = null

    fun isEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_GLOBAL_MIC, false)
    }

    fun setAppForeground(context: Context, inForeground: Boolean) {
        appInForeground = inForeground
        if (inForeground) {
            stopInternal()
        } else {
            val ctx = serviceContext ?: context.applicationContext
            if (Prefs.isEnabled(ctx) && isEnabled(ctx)) {
                start(ctx)
            }
        }
    }

    fun start(context: Context) {
        val appCtx = context.applicationContext
        serviceContext = appCtx
        if (appInForeground) return
        if (!Prefs.isEnabled(appCtx) || !isEnabled(appCtx)) return
        if (appCtx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            return
        }
        if (!running.compareAndSet(false, true)) return

        loopThread = Thread({ runLoop(appCtx) }, "HavenJarvisMic").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        serviceContext = null
        stopInternal()
    }

    private fun stopInternal() {
        running.set(false)
        try {
            loopThread?.join(600)
        } catch (_: InterruptedException) {
        }
        loopThread = null
    }

    @SuppressLint("MissingPermission")
    private fun runLoop(context: Context) {
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            running.set(false)
            return
        }

        val bufSize = (minBuf * 2).coerceAtLeast(SAMPLE_RATE * 2)
        val recorder = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufSize
            )
        } catch (_: Exception) {
            running.set(false)
            return
        }

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            running.set(false)
            return
        }

        val frameShorts = ShortArray(FRAME_SAMPLES)
        var firstClapMs = 0L
        var lastSpikeMs = 0L

        try {
            recorder.startRecording()
            while (running.get() && !appInForeground && Prefs.isEnabled(context) && isEnabled(context)) {
                val read = recorder.read(frameShorts, 0, frameShorts.size)
                if (read <= 0) continue

                val (peak, rms) = measureLevels(frameShorts, read)
                val now = System.currentTimeMillis()

                // Expire old first clap
                if (firstClapMs > 0L && now - firstClapMs > CLAP_MAX_GAP_MS) {
                    firstClapMs = 0L
                }

                val isClap = peak >= CLAP_PEAK_THRESHOLD && rms >= CLAP_RMS_THRESHOLD
                if (isClap && now - lastSpikeMs > CLAP_COOLDOWN_MS) {
                    lastSpikeMs = now
                    if (firstClapMs == 0L) {
                        firstClapMs = now
                    } else if (now - firstClapMs in CLAP_MIN_GAP_MS..CLAP_MAX_GAP_MS) {
                        firstClapMs = 0L
                        buzzShort(context)
                        val samples = recordCommand(recorder, context)
                        if (samples.isNotEmpty() && running.get() && !appInForeground) {
                            handleCommandAudio(context, samples)
                        }
                        lastSpikeMs = System.currentTimeMillis()
                    }
                }
            }
        } catch (_: Exception) {
        } finally {
            running.set(false)
            try {
                recorder.stop()
            } catch (_: Exception) {
            }
            recorder.release()
        }
    }

    private fun recordCommand(recorder: AudioRecord, context: Context): FloatArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(FRAME_SAMPLES * 2)
        val startMs = System.currentTimeMillis()
        var lastSpeechMs = 0L
        var heardSpeech = false

        while (running.get() && !appInForeground) {
            val now = System.currentTimeMillis()
            if (now - startMs > MAX_CMD_MS) break
            if (!heardSpeech && now - startMs > NO_SPEECH_TIMEOUT_MS) return FloatArray(0)

            val read = recorder.read(buf, 0, buf.size)
            if (read <= 0) continue
            out.write(buf, 0, read)

            val rms = measureRmsBytes(buf, read)
            if (rms >= SPEECH_RMS_THRESHOLD) {
                heardSpeech = true
                lastSpeechMs = now
            } else if (heardSpeech && now - lastSpeechMs >= SILENCE_STOP_MS) {
                break
            }
        }

        if (!heardSpeech) return FloatArray(0)
        val raw = out.toByteArray()
        val count = raw.size / 2
        val shorts = ShortArray(count)
        ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(shorts)
        return FloatArray(count) { i -> shorts[i] / 32768.0f }
    }

    private fun handleCommandAudio(context: Context, samples: FloatArray) {
        showNotif(context, "Jarvis heard double-clap", "Transcribing command...")
        SttEngine.transcribeAsync(context, samples) { text, error ->
            if (error != null) {
                CommandLog.add(context, "", "jarvis_stt", "error", error)
                showNotif(context, "Jarvis STT error", error)
                return@transcribeAsync
            }
            val clean = text.trim()
            if (clean.isEmpty()) {
                showNotif(context, "Jarvis", "Could not hear a command.")
                return@transcribeAsync
            }
            val res = ToolEngine.handleInput(context, clean, SpeakerTier.OWNER)
            CommandLog.add(context, clean, "jarvis_voice", if (res.unknown) "unknown" else "tool", res.answer)
            showNotif(context, "Heard: $clean", res.answer.take(140))
        }
    }

    private fun measureLevels(shorts: ShortArray, count: Int): Pair<Float, Float> {
        var peak = 0f
        var sumSq = 0.0
        for (i in 0 until count) {
            val v = shorts[i] / 32768.0f
            val a = abs(v)
            if (a > peak) peak = a
            sumSq += (v * v).toDouble()
        }
        return peak to sqrt(sumSq / count).toFloat()
    }

    private fun measureRmsBytes(bytes: ByteArray, count: Int): Float {
        val sampleCount = count / 2
        if (sampleCount <= 0) return 0f
        var sumSq = 0.0
        var i = 0
        while (i + 1 < count) {
            val s = ((bytes[i + 1].toInt() shl 8) or (bytes[i].toInt() and 0xFF)).toShort()
            val v = s / 32768.0f
            sumSq += (v * v).toDouble()
            i += 2
        }
        return sqrt(sumSq / sampleCount).toFloat()
    }

    private fun buzzShort(context: Context) {
        try {
            val vib = context.getSystemService(VibratorManager::class.java)?.defaultVibrator ?: return
            if (vib.hasVibrator()) {
                vib.vibrate(VibrationEffect.createOneShot(80L, VibrationEffect.DEFAULT_AMPLITUDE))
            }
        } catch (_: Exception) {
        }
    }

    private fun showNotif(context: Context, title: String, body: String) {
        try {
            val nm = context.getSystemService(NotificationManager::class.java)
            if (!nm.areNotificationsEnabled()) return
            nm.createNotificationChannel(
                NotificationChannel(NOTIF_CHANNEL, "Jarvis Voice Status", NotificationManager.IMPORTANCE_LOW)
            )
            val n = Notification.Builder(context, NOTIF_CHANNEL)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle(title)
                .setContentText(body)
                .setAutoCancel(true)
                .build()
            nm.notify(NOTIF_ID, n)
        } catch (_: Exception) {
        }
    }
}