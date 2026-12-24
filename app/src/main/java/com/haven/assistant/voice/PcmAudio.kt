package com.haven.assistant.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlin.math.abs
import kotlin.math.sqrt

/** Loudest point and average loudness of a piece of audio, both from 0 to 1. */
data class AudioLevels(val peak: Float, val rms: Float)

/** 16 kHz mono 16-bit audio, the format whisper.cpp needs. */
object PcmAudio {

    const val SAMPLE_RATE = 16_000

    private const val FULL_SCALE = 32_768f

    /** Returns a ready recorder, or null if the microphone cannot be opened. */
    @SuppressLint("MissingPermission") // A missing permission is caught and returns null.
    fun createRecorder(): AudioRecord? {
        val minimum = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minimum <= 0) return null

        val recorder = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minimum * 2, SAMPLE_RATE * 2),
            )
        } catch (_: Exception) {
            return null
        }
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            return null
        }
        return recorder
    }

    /** Converts the first [count] samples to the -1..1 range. */
    fun toFloats(samples: ShortArray, count: Int = samples.size): FloatArray =
        FloatArray(count) { samples[it] / FULL_SCALE }

    fun levels(samples: ShortArray, count: Int): AudioLevels {
        if (count <= 0) return AudioLevels(0f, 0f)
        var peak = 0f
        var sumOfSquares = 0.0
        for (i in 0 until count) {
            val value = samples[i] / FULL_SCALE
            peak = maxOf(peak, abs(value))
            sumOfSquares += (value * value).toDouble()
        }
        return AudioLevels(peak, sqrt(sumOfSquares / count).toFloat())
    }
}
