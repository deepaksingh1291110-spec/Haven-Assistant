package com.haven.assistant

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

// Stage 4: Plug-and-play offline STT engine backed by whisper.cpp (.bin GGML models).
// Reads ModelManagementActivity.KEY_MAIN_STT_MODEL so you can swap any supported .bin model anytime.
object SttEngine {

    private const val PREFS_NAME = "haven_settings"
    const val KEY_STT_LANGUAGE = "stt_language"
    const val DEFAULT_LANGUAGE = "en" // Required for Roman Hinglish output on Hindi2Hinglish-Swift

    private val worker = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val busy = AtomicBoolean(false)

    @Volatile
    private var nativeAvailable = false
    @Volatile
    private var loadedModelPath: String? = null

    init {
        nativeAvailable = try {
            System.loadLibrary("haven_whisper")
            true
        } catch (_: UnsatisfiedLinkError) {
            false
        }
    }

    private external fun nativeInit(modelPath: String): Boolean
    private external fun nativeFree()
    private external fun nativeTranscribe(samples: FloatArray, language: String, threads: Int): String

    fun isNativeAvailable(): Boolean = nativeAvailable

    fun isBusy(): Boolean = busy.get()

    fun getSelectedModelFile(context: Context): File? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val name = prefs.getString(ModelManagementActivity.KEY_MAIN_STT_MODEL, "").orEmpty()
        if (name.isEmpty()) return null
        val file = File(File(context.filesDir, "models"), name)
        return if (file.exists() && file.isFile) file else null
    }

    fun getLanguage(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_STT_LANGUAGE, DEFAULT_LANGUAGE)?.trim().orEmpty().ifEmpty { DEFAULT_LANGUAGE }
    }

    fun unload() {
        if (!nativeAvailable) return
        worker.execute {
            try {
                nativeFree()
            } catch (_: Throwable) {
            }
            loadedModelPath = null
        }
    }

    fun transcribeAsync(
        context: Context,
        samples: FloatArray,
        onComplete: (text: String, error: String?) -> Unit
    ) {
        if (samples.isEmpty()) {
            onComplete("", "No audio recorded.")
            return
        }
        if (!nativeAvailable) {
            onComplete("", "whisper.cpp native library is not built in this APK yet.")
            return
        }
        val modelFile = getSelectedModelFile(context)
        if (modelFile == null) {
            onComplete("", "No Main STT model selected. Go to Settings → Manage models.")
            return
        }
        if (!modelFile.name.lowercase(Locale.ROOT).endsWith(".bin")) {
            onComplete(
                "",
                "Selected STT file is .${modelFile.extension}. whisper.cpp runs .bin models (like ggml-hinglish-swift-q5_1.bin)."
            )
            return
        }
        if (!busy.compareAndSet(false, true)) {
            onComplete("", "STT engine is busy.")
            return
        }

        val appCtx = context.applicationContext
        val lang = getLanguage(appCtx)
        val threads = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt("threads", 4)
            .coerceIn(1, 6)

        worker.execute {
            try {
                if (loadedModelPath != modelFile.absolutePath) {
                    if (loadedModelPath != null) {
                        nativeFree()
                        loadedModelPath = null
                    }
                    val ok = nativeInit(modelFile.absolutePath)
                    if (!ok) {
                        mainHandler.post { onComplete("", "Could not load STT model: ${modelFile.name}") }
                        return@execute
                    }
                    loadedModelPath = modelFile.absolutePath
                }

                val text = nativeTranscribe(samples, lang, threads).trim()
                mainHandler.post { onComplete(text, null) }
            } catch (t: Throwable) {
                mainHandler.post { onComplete("", "STT error: ${t.message ?: "unknown"}") }
            } finally {
                busy.set(false)
            }
        }
    }
}