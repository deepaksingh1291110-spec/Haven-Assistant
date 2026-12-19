package com.haven.assistant

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean

// Stage 4: Records 16 kHz mono 16-bit PCM directly into a FloatArray for whisper.cpp.
// No temp audio files are written to disk or sent anywhere.
object VoiceRecorder {

    const val SAMPLE_RATE = 16_000
    private const val MAX_RECORD_MS = 30_000L

    private val recording = AtomicBoolean(false)
    private var recordThread: Thread? = null
    @Volatile
    private var recordedSamples: FloatArray = FloatArray(0)

    fun isRecording(): Boolean = recording.get()

    fun hasMicPermission(context: Context): Boolean {
        return context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    }

    @SuppressLint("MissingPermission")
    fun start(context: Context, onError: (String) -> Unit): Boolean {
        if (!hasMicPermission(context)) {
            onError("Microphone permission is not granted.")
            return false
        }
        if (!recording.compareAndSet(false, true)) return true

        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            recording.set(false)
            onError("Could not initialize microphone buffer.")
            return false
        }

        val bufSize = (minBuf * 2).coerceAtLeast(SAMPLE_RATE * 2)
        val audioRecord = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufSize
            )
        } catch (e: Exception) {
            recording.set(false)
            onError("Microphone error: ${e.message ?: "unknown"}")
            return false
        }

        if (audioRecord.state != AudioRecord.STATE_INITIALIZED) {
            audioRecord.release()
            recording.set(false)
            onError("Microphone failed to initialize.")
            return false
        }

        recordedSamples = FloatArray(0)
        recordThread = Thread {
            val out = ByteArrayOutputStream()
            val readBuf = ByteArray(4096)
            val startMs = System.currentTimeMillis()
            try {
                audioRecord.startRecording()
                while (recording.get() && (System.currentTimeMillis() - startMs) < MAX_RECORD_MS) {
                    val read = audioRecord.read(readBuf, 0, readBuf.size)
                    if (read > 0) out.write(readBuf, 0, read)
                }
            } catch (_: Exception) {
            } finally {
                recording.set(false)
                try {
                    audioRecord.stop()
                } catch (_: Exception) {
                }
                audioRecord.release()
                recordedSamples = pcm16ToFloatArray(out.toByteArray())
            }
        }.also { it.start() }

        return true
    }

    fun stopAndGetSamples(): FloatArray {
        recording.set(false)
        try {
            recordThread?.join(1500)
        } catch (_: InterruptedException) {
        }
        recordThread = null
        val result = recordedSamples
        recordedSamples = FloatArray(0)
        return result
    }

    private fun pcm16ToFloatArray(bytes: ByteArray): FloatArray {
        val sampleCount = bytes.size / 2
        val shorts = ShortArray(sampleCount)
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(shorts)
        return FloatArray(sampleCount) { i -> shorts[i] / 32768.0f }
    }
}