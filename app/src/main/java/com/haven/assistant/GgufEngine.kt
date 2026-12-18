package com.haven.assistant

import android.app.ActivityManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

object GgufEngine {

    private const val PREFS_NAME = "haven_settings"
    private const val OS_HEADROOM_BYTES = 250L * 1024L * 1024L

    interface TokenCallback {
        fun onToken(piece: String)
    }

    data class Stats(
        val modelName: String = "",
        val modelDesc: String = "",
        val promptTokens: Int = 0,
        val promptMs: Double = 0.0,
        val promptTps: Double = 0.0,
        val genTokens: Int = 0,
        val genMs: Double = 0.0,
        val tokensPerSec: Double = 0.0,
        val stopped: Boolean = false
    )

    data class LoadResult(
        val ok: Boolean,
        val message: String
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "haven-gguf-cpu").apply { priority = Thread.NORM_PRIORITY + 1 }
    }

    @Volatile
    private var nativeAvailable = false

    @Volatile
    private var loadedModelPath: String? = null

    @Volatile
    private var loadedModelName: String? = null

    @Volatile
    private var loadedCtx: Int = 0

    private val generating = AtomicBoolean(false)

    init {
        nativeAvailable = try {
            System.loadLibrary("haven_gguf")
            true
        } catch (_: UnsatisfiedLinkError) {
            false
        }
    }

    fun isNativeAvailable(): Boolean = nativeAvailable

    fun isGenerating(): Boolean = generating.get()

    fun getLoadedModelName(): String? = if (nativeAvailable && nativeIsLoaded()) loadedModelName else null

    fun isMainModelGguf(context: Context): Boolean {
        val main = getMainModelFile(context) ?: return false
        return main.extension.equals("gguf", ignoreCase = true)
    }

    fun getMainModelFile(context: Context): File? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val name = prefs.getString(ModelManagementActivity.KEY_MAIN_MODEL, "").orEmpty().trim()
        if (name.isEmpty()) return null
        val file = File(File(context.filesDir, "models"), name)
        return if (file.exists() && file.isFile) file else null
    }

    fun getAvailableRamBytes(context: Context): Long {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return 0L
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        return info.availMem
    }

    fun canSafelyLoad(context: Context, modelFile: File, ctxTokens: Int): LoadResult {
        val avail = getAvailableRamBytes(context)
        if (avail <= 0L) return LoadResult(true, "RAM check skipped")
        // Rough estimate: model weights (mmap uses page cache) + KV/recurrent state + OS headroom
        val kvEstimate = (ctxTokens.coerceAtLeast(512).toLong() * 64L * 1024L)
        val needed = modelFile.length() + kvEstimate + OS_HEADROOM_BYTES
        return if (avail < needed) {
            val needMb = needed / (1024L * 1024L)
            val availMb = avail / (1024L * 1024L)
            LoadResult(false, "Low RAM: need ~${needMb} MB free, have ${availMb} MB")
        } else {
            LoadResult(true, "OK")
        }
    }

    fun ensureLoaded(context: Context): LoadResult {
        if (!nativeAvailable) {
            return LoadResult(false, "GGUF native library not built in this APK yet")
        }
        val modelFile = getMainModelFile(context)
            ?: return LoadResult(false, "No main model selected in Models")
        if (!modelFile.extension.equals("gguf", ignoreCase = true)) {
            return LoadResult(false, "Selected model is not a .gguf file")
        }

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val ctxTokens = prefs.getInt("context_tokens", 2048).coerceIn(512, 8192)
        val threads = prefs.getInt("threads", 4).coerceIn(1, 6)
        // Pin to fast Cortex-A720 cores when using 1..4 threads
        val pinBig = threads <= 4

        if (loadedModelPath == modelFile.absolutePath && loadedCtx == ctxTokens && nativeIsLoaded()) {
            return LoadResult(true, "Already loaded: ${modelFile.name}")
        }

        val ramCheck = canSafelyLoad(context, modelFile, ctxTokens)
        if (!ramCheck.ok) return ramCheck

        val ok = nativeLoad(modelFile.absolutePath, ctxTokens, threads, pinBig)
        return if (ok) {
            loadedModelPath = modelFile.absolutePath
            loadedModelName = modelFile.name
            loadedCtx = ctxTokens
            LoadResult(true, "Loaded ${modelFile.name}")
        } else {
            loadedModelPath = null
            loadedModelName = null
            loadedCtx = 0
            LoadResult(false, "Failed to load ${modelFile.name}")
        }
    }

    fun unloadIfMatches(fileName: String) {
        if (loadedModelName == fileName) {
            unload()
        }
    }

    fun unload() {
        stop()
        if (!nativeAvailable) return
        worker.execute {
            nativeUnload()
            loadedModelPath = null
            loadedModelName = null
            loadedCtx = 0
        }
    }

    fun stop() {
        if (nativeAvailable && generating.get()) {
            nativeStop()
        }
    }

    fun generateAsync(
        context: Context,
        userText: String,
        onStatus: (String) -> Unit,
        onToken: (String) -> Unit,
        onComplete: (fullReply: String, stats: Stats?, error: String?) -> Unit
    ) {
        if (!generating.compareAndSet(false, true)) {
            onComplete("", null, "GGUF engine is busy")
            return
        }

        val appCtx = context.applicationContext
        worker.execute {
            try {
                mainHandler.post { onStatus("GGUF \u2022 Loading model...") }
                val loadRes = ensureLoaded(appCtx)
                if (!loadRes.ok) {
                    mainHandler.post { onComplete("", null, loadRes.message) }
                    return@execute
                }

                val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val threads = prefs.getInt("threads", 4).coerceIn(1, 6)
                val pinBig = threads <= 4
                val maxReplyLen = prefs.getInt("max_reply_len", 512).coerceIn(32, 2048)

                val useCustom = prefs.getBoolean("custom_params", false)
                val temp = if (useCustom) {
                    prefs.getString("temp", "0.3")?.toFloatOrNull()?.coerceIn(0f, 2f) ?: 0.3f
                } else 0.3f
                val topK = if (useCustom) {
                    prefs.getString("top_k", "40")?.toIntOrNull()?.coerceIn(0, 200) ?: 40
                } else 40
                val topP = if (useCustom) {
                    prefs.getString("top_p", "0.95")?.toFloatOrNull()?.coerceIn(0.05f, 1f) ?: 0.95f
                } else 0.95f
                val seed = if (useCustom) {
                    prefs.getString("seed", "Random")?.trim()?.toLongOrNull() ?: -1L
                } else -1L

                val systemPrompt = prefs.getString("system_prompt", "")?.trim().orEmpty()
                val stopRaw = prefs.getString("stop_sequence", "")?.trim().orEmpty()
                val stopList = stopRaw.split(",", "\n")
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }

                val prompt = buildString {
                    if (systemPrompt.isNotEmpty()) {
                        append(systemPrompt).append("\n\n")
                    }
                    append("User: ").append(userText.trim()).append("\nAssistant: ")
                }

                val modelName = loadedModelName.orEmpty()
                mainHandler.post { onStatus("GGUF \u2022 Thinking...") }

                val sb = StringBuilder()
                var hitStop = false

                val ok = nativeGenerateStream(
                    prompt,
                    maxReplyLen,
                    temp,
                    topK,
                    topP,
                    seed,
                    threads,
                    pinBig,
                    object : TokenCallback {
                        override fun onToken(piece: String) {
                            if (hitStop) return
                            sb.append(piece)

                            for (seq in stopList) {
                                val idx = sb.indexOf(seq)
                                if (idx >= 0) {
                                    sb.setLength(idx)
                                    hitStop = true
                                    nativeStop()
                                    return
                                }
                            }

                            mainHandler.post { onToken(piece) }
                        }
                    }
                )

                val stats = parseStats(modelName, nativeGetModelDesc(), nativeGetLastStats())
                val reply = sb.toString().trim()

                if (!ok) {
                    mainHandler.post { onComplete(reply, stats, "Generation failed") }
                } else {
                    mainHandler.post { onComplete(reply, stats, null) }
                }
            } catch (t: Throwable) {
                mainHandler.post { onComplete("", null, t.message ?: "Unknown GGUF error") }
            } finally {
                generating.set(false)
            }
        }
    }

    private fun parseStats(modelName: String, modelDesc: String, rawJson: String): Stats {
        return try {
            val j = JSONObject(rawJson)
            Stats(
                modelName = modelName,
                modelDesc = modelDesc,
                promptTokens = j.optInt("prompt_tokens", 0),
                promptMs = j.optDouble("prompt_ms", 0.0),
                promptTps = j.optDouble("prompt_tps", 0.0),
                genTokens = j.optInt("gen_tokens", 0),
                genMs = j.optDouble("gen_ms", 0.0),
                tokensPerSec = j.optDouble("tokens_per_sec", 0.0),
                stopped = j.optBoolean("stopped", false)
            )
        } catch (_: Throwable) {
            Stats(modelName = modelName, modelDesc = modelDesc)
        }
    }

    private external fun nativeLoad(
        path: String,
        nCtx: Int,
        nThreads: Int,
        pinBig: Boolean
    ): Boolean

    private external fun nativeUnload()
    private external fun nativeStop()
    private external fun nativeIsLoaded(): Boolean
    private external fun nativeGetModelDesc(): String
    private external fun nativeGetLastStats(): String

    private external fun nativeGenerateStream(
        prompt: String,
        maxTokens: Int,
        temp: Float,
        topK: Int,
        topP: Float,
        seed: Long,
        nThreads: Int,
        pinBig: Boolean,
        callback: TokenCallback
    ): Boolean
}