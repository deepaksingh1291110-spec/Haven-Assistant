package com.haven.assistant.ai.stt

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.haven.assistant.core.config.AppConstants
import com.haven.assistant.core.config.AppSettings
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Offline speech-to-text using a whisper.cpp .bin model. */
object SttEngine {

    private const val DEFAULT_LANGUAGE = "en"

    private class Outcome(val text: String, val error: String?)

    /** Changes when a model is replaced, even if the name stays the same. */
    private data class ModelKey(val path: String, val size: Long, val modified: Long)

    private val worker = Executors.newSingleThreadExecutor { task -> Thread(task, "haven-stt") }
    private val mainHandler = Handler(Looper.getMainLooper())
    private val busy = AtomicBoolean(false)

    // Only touched on the worker thread.
    private var loadedModel: ModelKey? = null

    fun isNativeAvailable(): Boolean = SttNative.isAvailable

    fun isBusy(): Boolean = busy.get()

    fun getSelectedModelFile(context: Context): File? {
        val name = AppSettings(context).mainSttModel.trim()
        if (name.isEmpty()) return null
        return File(File(context.filesDir, AppConstants.MODELS_DIR), name).takeIf { it.isFile }
    }

    fun getLanguage(context: Context): String =
        AppSettings(context).sttLanguage.trim().ifEmpty { DEFAULT_LANGUAGE }

    fun unload() {
        if (!SttNative.isAvailable) return
        worker.execute {
            SttNative.nativeFree()
            loadedModel = null
        }
    }

    /** [onComplete] is always called later, on the main thread. */
    fun transcribeAsync(
        context: Context,
        samples: FloatArray,
        onComplete: (text: String, error: String?) -> Unit,
    ) {
        fun fail(message: String) {
            mainHandler.post { onComplete("", message) }
        }

        if (samples.isEmpty()) return fail("No audio recorded.")
        if (!SttNative.isAvailable) return fail("whisper.cpp native library is not built in this APK yet.")

        val model = getSelectedModelFile(context)
            ?: return fail("No Main STT model selected. Go to Settings → Manage models.")
        if (!model.extension.equals("bin", ignoreCase = true)) {
            return fail(
                "Selected STT file is .${model.extension}. " +
                    "whisper.cpp runs .bin models (like ggml-hinglish-swift-q5_1.bin).",
            )
        }
        if (!busy.compareAndSet(false, true)) return fail("STT engine is busy.")

        val language = getLanguage(context)
        val threads = AppSettings(context).threads

        worker.execute {
            val outcome = try {
                transcribe(model, samples, language, threads)
            } catch (t: Throwable) {
                Outcome("", "STT error: ${t.message ?: "unknown"}")
            }
            // Free the engine first, so the callback can start a new recording.
            busy.set(false)
            mainHandler.post { onComplete(outcome.text, outcome.error) }
        }
    }

    private fun transcribe(model: File, samples: FloatArray, language: String, threads: Int): Outcome {
        val key = ModelKey(model.absolutePath, model.length(), model.lastModified())
        if (loadedModel != key) {
            // nativeInit frees the previous model itself.
            loadedModel = null
            if (!SttNative.nativeInit(model.absolutePath)) {
                return Outcome("", "Could not load STT model: ${model.name}")
            }
            loadedModel = key
        }
        return Outcome(SttNative.nativeTranscribe(samples, language, threads).trim(), null)
    }
}
