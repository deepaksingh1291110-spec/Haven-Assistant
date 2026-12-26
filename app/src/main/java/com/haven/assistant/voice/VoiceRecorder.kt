package com.haven.assistant.voice

import android.content.Context
import android.media.AudioRecord
import android.os.Handler
import android.os.Looper
import com.haven.assistant.core.permissions.PermissionUtils
import kotlin.math.sqrt

/**
 * Records up to 30 seconds for the chat mic and the assistant screen. Audio stays in memory only.
 * Call [start] and [stopAndGetSamples] from the main thread.
 */
object VoiceRecorder {

    private const val MAX_SAMPLES = PcmAudio.SAMPLE_RATE * 30

    private class Session {
        @Volatile var active = true
        @Volatile var samples = FloatArray(0)
        lateinit var thread: Thread
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var session: Session? = null

    fun isRecording(): Boolean = session?.active == true

    /**
     * Returns false and calls [onError] if recording cannot start.
     * [onLimitReached] runs on the main thread if recording ends without being stopped.
     * With [stopOnSilence], recording also ends that way when the user stops speaking.
     */
    fun start(
        context: Context,
        onError: (String) -> Unit,
        onLimitReached: () -> Unit,
        stopOnSilence: Boolean = false
    ): Boolean {
        if (isRecording()) return true
        if (!PermissionUtils.hasMicrophone(context)) {
            onError("Microphone permission is not granted.")
            return false
        }
        val recorder = PcmAudio.createRecorder()
        if (recorder == null) {
            onError("Microphone failed to initialize.")
            return false
        }
        try {
            recorder.startRecording()
        } catch (_: IllegalStateException) {
            // Checked through recordingState below.
        }
        if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            recorder.release()
            onError("Microphone is busy or unavailable.")
            return false
        }

        val next = Session()
        next.thread = Thread({ record(recorder, next, onLimitReached, stopOnSilence) }, "haven-recorder")
        session = next
        next.thread.start()
        return true
    }

    fun stopAndGetSamples(): FloatArray {
        val current = session ?: return FloatArray(0)
        session = null
        current.active = false
        try {
            current.thread.join(1500)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        return current.samples
    }

    private fun record(
        recorder: AudioRecord,
        current: Session,
        onLimitReached: () -> Unit,
        stopOnSilence: Boolean
    ) {
        val buffer = ShortArray(MAX_SAMPLES)
        var size = 0
        val silence = if (stopOnSilence) SilenceDetector() else null
        try {
            while (current.active && size < MAX_SAMPLES) {
                // Small reads let a stop request take effect quickly.
                val count = recorder.read(buffer, size, minOf(1024, MAX_SAMPLES - size))
                if (count < 0) break
                val done = silence?.shouldStop(buffer, size, count) == true
                size += count
                if (done) break
            }
        } finally {
            try {
                recorder.stop()
            } catch (_: IllegalStateException) {
                // Already stopped.
            }
            recorder.release()
            current.samples = PcmAudio.toFloats(buffer, size)

            val endedByItself = current.active
            current.active = false
            if (endedByItself) {
                mainHandler.post {
                    // Skip if the caller has collected the audio in the meantime.
                    if (session === current) onLimitReached()
                }
            }
        }
    }

    /** Decides from the loudness when the user has finished speaking. */
    private class SilenceDetector {
        private var total = 0
        private var noise = Float.MAX_VALUE
        private var loudest = 0f
        private var loudRun = 0
        private var quietRun = 0
        private var heardSpeech = false

        fun shouldStop(buffer: ShortArray, offset: Int, count: Int): Boolean {
            if (count <= 0) return false
            total += count
            // The first moments after the microphone opens are not reliable.
            if (total <= WARM_UP) return false

            var sum = 0.0
            for (i in offset until offset + count) {
                val value = buffer[i] / 32_768f
                sum += (value * value).toDouble()
            }
            val rms = sqrt(sum / count).toFloat()
            noise = minOf(noise, rms)

            // Louder than the room, and not tiny next to the loudest speech so far.
            val threshold = maxOf(MIN_LEVEL, noise * 2.5f, loudest * 0.15f)
            if (rms > threshold) {
                loudRun += count
                quietRun = 0
                if (loudRun >= SPEECH_LENGTH) {
                    heardSpeech = true
                    loudest = maxOf(loudest, rms)
                }
            } else {
                loudRun = 0
                quietRun += count
            }

            return if (heardSpeech) quietRun >= END_PAUSE else total >= NO_SPEECH_LIMIT
        }

        private companion object {
            const val MIN_LEVEL = 0.012f
            const val WARM_UP = PcmAudio.SAMPLE_RATE / 5
            const val SPEECH_LENGTH = PcmAudio.SAMPLE_RATE / 6
            const val END_PAUSE = PcmAudio.SAMPLE_RATE * 3 / 2
            const val NO_SPEECH_LIMIT = PcmAudio.SAMPLE_RATE * 6
        }
    }
}
