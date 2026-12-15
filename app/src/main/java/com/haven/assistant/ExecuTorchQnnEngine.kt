package com.haven.assistant

import android.content.ComponentCallbacks2
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.system.Os
import android.util.Log
import org.json.JSONObject
import org.pytorch.executorch.extension.llm.LlmCallback
import org.pytorch.executorch.extension.llm.LlmGenerationConfig
import org.pytorch.executorch.extension.llm.LlmModule
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

object ExecuTorchQnnEngine {

    private const val TAG = "HavenQnn"
    private const val IDLE_UNLOAD_MINUTES = 5L

    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "HavenQnnOwner").apply { isDaemon = true }
    }
    private val scheduler = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "HavenQnnIdle").apply { isDaemon = true }
    }

    @Volatile var state: LocalLlmEngine.State = LocalLlmEngine.State.UNLOADED
        private set
    @Volatile var statusText: String = "No QNN model loaded"
        private set
    @Volatile var loadedModelName: String = ""
        private set

    private var module: LlmModule? = null
    private var activeSignature: String = ""
    private var idleUnloadTask: ScheduledFuture<*>? = null
    private val generationCancelled = AtomicBoolean(false)
    private val isGenerating = AtomicBoolean(false)

    fun loadModel(
        context: Context,
        onComplete: ((ok: Boolean, message: String) -> Unit)? = null
    ) {
        val appCtx = context.applicationContext
        executor.execute {
            val (ok, msg) = loadInternal(appCtx)
            onComplete?.let { cb -> mainHandler.post { cb(ok, msg) } }
        }
    }

    fun generateChatStream(
        context: Context,
        userPrompt: String,
        history: List<StoredMessage>,
        listener: LocalLlmEngine.StreamListener
    ) {
        val appCtx = context.applicationContext
        generationCancelled.set(false)
        cancelIdleUnload()

        executor.execute {
            if (state != LocalLlmEngine.State.READY || module == null) {
                val (ok, msg) = loadInternal(appCtx)
                if (!ok) {
                    mainHandler.post { listener.onError(msg) }
                    return@execute
                }
            }
            if (generationCancelled.get()) {
                mainHandler.post { listener.onDone("", "") }
                return@execute
            }

            val mod = module ?: run {
                mainHandler.post { listener.onError("ExecuTorch QNN module is not loaded.") }
                return@execute
            }

            val prefs = appCtx.getSharedPreferences("haven_settings", Context.MODE_PRIVATE)
            val systemPrompt = prefs.getString("system_prompt", "") ?: ""
            val maxReplyLen = prefs.getInt("max_reply_len", 2048).coerceIn(64, 4096)
            val useReasoning = prefs.getBoolean("reasoning_thinking", true)
            val customParams = prefs.getBoolean("custom_params", false)
            val temp = if (customParams) prefs.getString("temp", "0.3")?.toFloatOrNull()?.coerceIn(0.0f, 2.0f) ?: 0.3f else 0.3f

            val formattedPrompt = buildChatPrompt(systemPrompt, history, userPrompt)
            val genConfig = LlmGenerationConfig.create()
                .maxNewTokens(maxReplyLen)
                .temperature(temp)
                .build()

            isGenerating.set(true)
            val rawBuffer = StringBuilder()
            val statsHolder = StringBuilder()

            try {
                mod.resetContext()
                mod.generate(
                    formattedPrompt,
                    genConfig,
                    object : LlmCallback {
                        override fun onResult(result: String) {
                            if (generationCancelled.get() || result.isEmpty()) return
                            rawBuffer.append(result)
                            val (thinking, answer) = splitThinking(rawBuffer.toString(), useReasoning)
                            mainHandler.post {
                                if (!generationCancelled.get()) {
                                    if (thinking.isNotEmpty()) listener.onThinking(thinking)
                                    if (answer.isNotEmpty()) listener.onToken(answer)
                                }
                            }
                        }

                        override fun onStats(stats: String) {
                            statsHolder.clear()
                            statsHolder.append(formatStatsSummary(stats))
                        }
                    }
                )
            } catch (e: Exception) {
                Log.e(TAG, "QNN generate failed", e)
                if (!generationCancelled.get()) {
                    mainHandler.post { listener.onError("NPU error: ${e.message ?: e.javaClass.simpleName}") }
                    isGenerating.set(false)
                    scheduleIdleUnload()
                    return@execute
                }
            } finally {
                isGenerating.set(false)
                scheduleIdleUnload()
            }

            val (finalThinking, finalAnswer) = splitThinking(rawBuffer.toString(), useReasoning)
            val combinedThinking = buildString {
                if (finalThinking.isNotEmpty()) append(finalThinking)
                if (statsHolder.isNotEmpty()) {
                    if (isNotEmpty()) append("\n\n")
                    append(statsHolder.toString())
                }
            }
            mainHandler.post { listener.onDone(combinedThinking, finalAnswer.trim()) }
        }
    }

    fun generateSingleTurnBlocking(
        context: Context,
        systemInstruction: String,
        prompt: String,
        timeoutSeconds: Long = 30L
    ): String? {
        val appCtx = context.applicationContext
        val latch = CountDownLatch(1)
        var out: String? = null

        executor.execute {
            try {
                if (state != LocalLlmEngine.State.READY || module == null) {
                    val (ok, _) = loadInternal(appCtx)
                    if (!ok) {
                        latch.countDown()
                        return@execute
                    }
                }
                cancelIdleUnload()
                val mod = module ?: run {
                    latch.countDown()
                    return@execute
                }
                mod.resetContext()
                val formatted = buildChatPrompt(systemInstruction, emptyList(), prompt)
                val genConfig = LlmGenerationConfig.create()
                    .maxNewTokens(256)
                    .temperature(0.1f)
                    .build()
                val buf = StringBuilder()
                mod.generate(formatted, genConfig, object : LlmCallback {
                    override fun onResult(result: String) {
                        buf.append(result)
                    }
                    override fun onStats(stats: String) {}
                })
                val (_, answer) = splitThinking(buf.toString(), keepThinking = false)
                out = answer.trim()
            } catch (e: Exception) {
                Log.w(TAG, "QNN single-turn failed", e)
            } finally {
                scheduleIdleUnload()
                latch.countDown()
            }
        }

        latch.await(timeoutSeconds, TimeUnit.SECONDS)
        return out
    }

    fun stopGeneration() {
        generationCancelled.set(true)
        try {
            module?.stop()
        } catch (_: Exception) {
        }
    }

    fun unload() {
        cancelIdleUnload()
        generationCancelled.set(true)
        try {
            module?.stop()
        } catch (_: Exception) {
        }
        executor.execute {
            try {
                module?.resetNative()
            } catch (_: Exception) {
            }
            module = null
            state = LocalLlmEngine.State.UNLOADED
            statusText = "Unloaded"
            loadedModelName = ""
            activeSignature = ""
        }
    }

    fun onTrimMemory(level: Int) {
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW && !isGenerating.get()) {
            Log.i(TAG, "Low memory trim ($level); unloading ExecuTorch QNN")
            unload()
        }
    }

    private fun loadInternal(context: Context): Pair<Boolean, String> {
        val prefs = context.getSharedPreferences("haven_settings", Context.MODE_PRIVATE)
        val modelName = prefs.getString(ModelManagementActivity.KEY_MAIN_MODEL, "").orEmpty()
        if (modelName.isEmpty()) {
            state = LocalLlmEngine.State.ERROR
            statusText = "No main model selected"
            return false to statusText
        }

        val modelsDir = File(context.filesDir, "models")
        val modelFile = File(modelsDir, modelName)
        if (!modelFile.exists()) {
            state = LocalLlmEngine.State.ERROR
            statusText = "Model missing: $modelName"
            return false to statusText
        }

        val tokenizerFile = resolveTokenizerFile(modelsDir, modelFile, prefs.getString(ModelManagementActivity.KEY_TOKENIZER, "").orEmpty())
        if (tokenizerFile == null || !tokenizerFile.exists()) {
            state = LocalLlmEngine.State.ERROR
            statusText = "Missing tokenizer (.bin or .json) in Settings -> Manage"
            return false to statusText
        }

        val sig = "${modelFile.absolutePath}|${tokenizerFile.absolutePath}"
        if (state == LocalLlmEngine.State.READY && module != null && activeSignature == sig) {
            return true to "Ready • $modelName (Hexagon HTP v73)"
        }

        state = LocalLlmEngine.State.LOADING
        statusText = "Loading $modelName on NPU..."
        try {
            module?.resetNative()
        } catch (_: Exception) {
        }
        module = null

        return try {
            val nativeDir = context.applicationInfo.nativeLibraryDir
            try {
                Os.setenv("ADSP_LIBRARY_PATH", nativeDir, true)
                Os.setenv("LD_LIBRARY_PATH", nativeDir, true)
            } catch (e: Exception) {
                Log.w(TAG, "Could not set ADSP_LIBRARY_PATH", e)
            }

            val candidate = LlmModule(modelFile.absolutePath, tokenizerFile.absolutePath, 0.3f)
            val status = candidate.load()
            if (status != 0) {
                state = LocalLlmEngine.State.ERROR
                statusText = "QNN load failed (code $status)"
                false to statusText
            } else {
                module = candidate
                activeSignature = sig
                loadedModelName = modelName
                state = LocalLlmEngine.State.READY
                statusText = "Ready • $modelName (NPU)"
                scheduleIdleUnload()
                true to statusText
            }
        } catch (e: Exception) {
            state = LocalLlmEngine.State.ERROR
            statusText = "QNN error: ${e.message ?: e.javaClass.simpleName}"
            Log.e(TAG, statusText, e)
            false to statusText
        }
    }

    private fun resolveTokenizerFile(modelsDir: File, modelFile: File, savedName: String): File? {
        if (savedName.isNotEmpty()) {
            val f = File(modelsDir, savedName)
            if (f.exists()) return f
        }
        val base = modelFile.nameWithoutExtension
        val candidates = listOf(
            File(modelsDir, "${base}_tokenizer.bin"),
            File(modelsDir, "${base}_tokenizer.json"),
            File(modelsDir, "tokenizer.bin"),
            File(modelsDir, "tokenizer.json")
        )
        return candidates.firstOrNull { it.exists() }
    }

    private fun buildChatPrompt(
        systemPrompt: String,
        history: List<StoredMessage>,
        userPrompt: String
    ): String {
        val sb = StringBuilder()
        if (systemPrompt.isNotBlank()) {
            sb.append("<|im_start|>system\n").append(systemPrompt.trim()).append("<|im_end|>\n")
        }
        for (msg in history.takeLast(8)) {
            val role = if (msg.role == "user") "user" else "assistant"
            val clean = msg.text.trim()
            if (clean.isNotEmpty()) {
                sb.append("<|im_start|>").append(role).append('\n').append(clean).append("<|im_end|>\n")
            }
        }
        sb.append("<|im_start|>user\n").append(userPrompt.trim()).append("<|im_end|>\n")
        sb.append("<|im_start|>assistant\n")
        return sb.toString()
    }

    private fun splitThinking(raw: String, keepThinking: Boolean): Pair<String, String> {
        val startTag = "<think>"
        val endTag = "</think>"
        val startIdx = raw.indexOf(startTag)
        if (startIdx == -1) return "" to raw
        val endIdx = raw.indexOf(endTag, startIdx + startTag.length)
        return if (endIdx == -1) {
            val thinking = if (keepThinking) raw.substring(startIdx + startTag.length).trim() else ""
            thinking to raw.substring(0, startIdx).trim()
        } else {
            val thinking = if (keepThinking) raw.substring(startIdx + startTag.length, endIdx).trim() else ""
            val answer = (raw.substring(0, startIdx) + raw.substring(endIdx + endTag.length)).trim()
            thinking to answer
        }
    }

    private fun formatStatsSummary(statsJson: String): String {
        return try {
            val obj = JSONObject(statsJson)
            val tps = obj.optDouble("tokens_per_sec", -1.0)
            val prefillMs = obj.optDouble("prefill_time_ms", -1.0)
            val genTokens = obj.optInt("num_generated_tokens", -1)
            val parts = mutableListOf<String>()
            if (tps > 0) parts.add(String.format("%.1f tok/s", tps))
            if (prefillMs > 0) parts.add(String.format("TTFT %.0f ms", prefillMs))
            if (genTokens > 0) parts.add("$genTokens tokens")
            if (parts.isEmpty()) "" else "NPU Stats: ${parts.joinToString(" • ")}"
        } catch (_: Exception) {
            ""
        }
    }

    private fun cancelIdleUnload() {
        idleUnloadTask?.cancel(false)
        idleUnloadTask = null
    }

    private fun scheduleIdleUnload() {
        cancelIdleUnload()
        idleUnloadTask = scheduler.schedule({
            if (!isGenerating.get()) {
                Log.i(TAG, "Idle timeout reached; unloading ExecuTorch QNN")
                unload()
            }
        }, IDLE_UNLOAD_MINUTES, TimeUnit.MINUTES)
    }
}