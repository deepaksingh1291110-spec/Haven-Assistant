package com.haven.assistant.voice

import android.content.Context
import android.media.AudioRecord
import android.os.Handler
import android.os.Looper
import com.haven.assistant.core.permissions.PermissionUtils

/**
 * Records up to 30 seconds for the chat mic. Audio stays in memory only.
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
     */
    fun start(context: Context, onError: (String) -> Unit, onLimitReached: () -> Unit): Boolean {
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
        next.thread = Thread({ record(recorder, next, onLimitReached) }, "haven-recorder")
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

    private fun record(recorder: AudioRecord, current: Session, onLimitReached: () -> Unit) {
        val buffer = ShortArray(MAX_SAMPLES)
        var size = 0
        try {
            while (current.active && size < MAX_SAMPLES) {
                // Small reads let a stop request take effect quickly.
                val count = recorder.read(buffer, size, minOf(1024, MAX_SAMPLES - size))
                if (count < 0) break
                size += count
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
}
