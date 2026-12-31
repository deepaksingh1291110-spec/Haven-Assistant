package com.haven.assistant.ai.llm

import android.app.ActivityManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import com.haven.assistant.core.config.AppConstants
import com.haven.assistant.core.config.AppSettings
import com.haven.assistant.core.logging.ModelStats
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Loads the selected GGUF model and writes replies on a background thread. */
object GgufEngine {

    private const val MIN_FREE_RAM = 300L * 1024L * 1024L

    private class Outcome(val reply: String, val stats: ModelStats?, val error: String?)

    private data class Sampling(val temperature: Float, val topK: Int, val topP: Float, val seed: Long)

    private val mainHandler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { task -> Thread(task, "haven-gguf") }
    private val generating = AtomicBoolean(false)
    private val stopRequested = AtomicBoolean(false)
    private val prewarming = AtomicBoolean(false)

    @Volatile private var loadedFile: File? = null
    @Volatile private var loadedContextTokens = 0

    fun isNativeAvailable(): Boolean = GgufNative.isAvailable

    fun isGenerating(): Boolean = generating.get()

    /** Safe on the main thread: it does not call into C++. */
    fun getLoadedModelName(): String? = loadedFile?.name

    fun getMainModelFile(context: Context): File? {
        val name = AppSettings(context).mainModel.trim()
        if (name.isEmpty()) return null
        return File(File(context.filesDir, AppConstants.MODELS_DIR), name).takeIf { it.isFile }
    }

    fun isMainModelGguf(context: Context): Boolean =
        getMainModelFile(context)?.extension.equals("gguf", ignoreCase = true)

    fun getModelShortName(context: Context): String {
        val name = getMainModelFile(context)?.nameWithoutExtension ?: return "GGUF"
        if (PromptTemplates.isK2Horizon(name)) return "K2-Horizon"
        val known = listOf("Nemotron", "Qwen", "Gemma", "LFM", "Mamba", "Llama", "Phi")
        return known.firstOrNull { name.contains(it, ignoreCase = true) }
            ?: name.substringBefore("-").substringBefore("_").take(14).ifEmpty { "GGUF" }
    }

    fun stop() {
        if (!generating.get() && !prewarming.get()) return
        stopRequested.set(true)
        if (GgufNative.isAvailable) GgufNative.nativeStop()
    }

    /** Stops an idle-time KV cache prewarm immediately so a real user Send never waits. */
    fun cancelPrewarm() {
        if (!prewarming.get()) return
        stopRequested.set(true)
        if (GgufNative.isAvailable) GgufNative.nativeStop()
    }

    /**
     * Prewarms System + tools + [history] into RAM KV cache while the user is reading.
     * Safe to call after a reply finishes; does nothing if the model is unloaded or busy.
     */
    fun prewarmAsync(
        context: Context,
        history: List<Pair<String, String>>,
        systemPromptOverride: String? = null,
        includeTools: Boolean = true,
        timeContext: String = "",
    ) {
        if (!GgufNative.isAvailable || !GgufNative.nativeIsLoaded()) return
        if (generating.get() || !prewarming.compareAndSet(false, true)) return
        stopRequested.set(false)
        val appContext = context.applicationContext

        worker.execute {
            try {
                if (stopRequested.get() || generating.get()) return@execute
                val settings = AppSettings(appContext)
                val modelName = loadedFile?.name.orEmpty()
                if (modelName.isEmpty()) return@execute
                val system = (systemPromptOverride ?: settings.systemPrompt).trim()
                val prompt = PromptTemplates.build(
                    modelName = modelName,
                    systemPrompt = system,
                    history = history,
                    userText = "",
                    reasoningThinking = settings.reasoningThinking,
                    includeTools = includeTools,
                    timeContext = timeContext,
                )
                // Stop before the empty trailing user turn so the warmed prefix matches the next message.
                val prefillText = when {
                    PromptTemplates.isK2Horizon(modelName) ->
                        prompt.text.substringBeforeLast("<|ifm|im_start|>user\n")
                    else ->
                        prompt.text.substringBeforeLast("<|im_start|>user\n")
                }
                if (prefillText.isEmpty() || stopRequested.get()) return@execute
                val kvPrefix = prompt.kvPrefix
                val kvFile = if (kvPrefix.isEmpty()) "" else kvCacheFile(appContext, settings, kvPrefix)
                GgufNative.nativePrefill(prefillText, settings.threads, kvFile, kvPrefix)
            } catch (_: Throwable) {
                // Best-effort background optimization; ignore errors silently.
            } finally {
                prewarming.set(false)
            }
        }
    }

    fun unload() {
        stop()
        if (!GgufNative.isAvailable) return
        worker.execute {
            GgufNative.nativeUnload()
            loadedFile = null
        }
    }

    fun unloadIfMatches(fileName: String) {
        if (loadedFile?.name == fileName) unload()
    }

    /** All callbacks arrive on the main thread. */
    fun generateAsync(
        context: Context,
        userText: String,
        history: List<Pair<String, String>> = emptyList(),
        systemPromptOverride: String? = null,
        toolSteps: List<ToolStep> = emptyList(),
        includeTools: Boolean = true,
        timeContext: String = "",
        onStatus: (String) -> Unit,
        onToken: (String) -> Unit,
        onComplete: (fullReply: String, stats: ModelStats?, error: String?) -> Unit,
    ) {
        cancelPrewarm()
        if (!generating.compareAndSet(false, true)) {
            mainHandler.post { onComplete("", null, "GGUF engine is busy") }
            return
        }
        stopRequested.set(false)
        val appContext = context.applicationContext

        worker.execute {
            val outcome = try {
                generate(
                    appContext, userText, history, systemPromptOverride, toolSteps,
                    includeTools, timeContext,
                    status = { text -> mainHandler.post { onStatus(text) } },
                    token = { text -> mainHandler.post { onToken(text) } },
                )
            } catch (t: Throwable) {
                Outcome("", null, t.message ?: "Unknown GGUF error")
            }
            // Free the engine first, so onComplete can start the next reply at once.
            generating.set(false)
            mainHandler.post { onComplete(outcome.reply, outcome.stats, outcome.error) }
        }
    }

    private fun generate(
        context: Context,
        userText: String,
        history: List<Pair<String, String>>,
        systemPromptOverride: String?,
        toolSteps: List<ToolStep>,
        includeTools: Boolean,
        timeContext: String,
        status: (String) -> Unit,
        token: (String) -> Unit,
    ): Outcome {
        val settings = AppSettings(context)
        val shortName = getModelShortName(context)
        status("$shortName \u2022 Loading...")
        ensureLoaded(context, settings)?.let { return Outcome("", null, it) }
        if (stopRequested.get()) return Outcome("", null, null)

        val modelName = loadedFile?.name.orEmpty()
        val system = (systemPromptOverride ?: settings.systemPrompt).trim()
        val prompt = PromptTemplates.build(
            modelName = modelName,
            systemPrompt = system,
            history = history,
            userText = userText,
            reasoningThinking = settings.reasoningThinking,
            toolSteps = toolSteps,
            includeTools = includeTools,
            timeContext = timeContext,
        )

        // Use PromptTemplates' exact static prefix (before live clock) so disk KV cache stays valid.
        val kvPrefix = prompt.kvPrefix.ifEmpty {
            val start = if (system.isEmpty()) -1 else prompt.text.indexOf(system)
            if (start < 0) "" else prompt.text.substring(0, start + system.length)
        }
        val kvFile = if (kvPrefix.isEmpty()) "" else kvCacheFile(context, settings, kvPrefix)

        val userStops = settings.stopSequence.split(",", "\n")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        val stops = (userStops + prompt.extraStops).distinct()
        val sampling = sampling(settings, modelName)

        status("$shortName \u2022 Reading...")

        val reply = StringBuilder()
        var sent = 0
        var replyStart = 0
        var started = false
        var hitStop = false
        var thinking: Boolean? = null

        val callback = object : GgufNative.TokenCallback {
            override fun onToken(piece: String) {
                if (stopRequested.get()) GgufNative.nativeStop()
                if (hitStop || stopRequested.get()) return

                if (!started) {
                    started = true
                    if (prompt.prefillThinkTag) {
                        reply.append(prompt.thinkOpener)
                        token(prompt.thinkOpener)
                        sent = reply.length
                        replyStart = reply.length
                    }
                }
                reply.append(piece)

                val cut = stops.map { reply.indexOf(it, replyStart) }.filter { it >= 0 }.minOrNull()
                if (cut != null) {
                    reply.setLength(cut)
                    hitStop = true
                    GgufNative.nativeStop()
                }

                // Hold back text that may be the beginning of a stop sequence.
                val safe = reply.length - if (hitStop) 0 else partialStopLength(reply, stops)
                if (safe > sent) {
                    token(reply.substring(sent, safe))
                    sent = safe
                }

                val nowThinking = ThinkingParser.isInsideThinking(reply.toString())
                if (nowThinking != thinking) {
                    thinking = nowThinking
                    val stage = if (nowThinking) "Thinking..." else "Answering..."
                    status("$shortName \u2022 $stage")
                }
            }
        }

        val ok = GgufNative.nativeGenerateStream(
            prompt.text,
            settings.maxReplyLength,
            sampling.temperature,
            sampling.topK,
            sampling.topP,
            sampling.seed,
            settings.threads,
            settings.threads <= 4,
            kvFile,
            kvPrefix,
            callback,
        )
        if (reply.length > sent) token(reply.substring(sent))

        return Outcome(
            reply = reply.toString().trim(),
            stats = readStats(modelName),
            error = if (ok) null else "Generation failed",
        )
    }

    /** A new name whenever the model, its file, the context size or the static prefix changes. */
    private fun kvCacheFile(context: Context, settings: AppSettings, prefix: String): String {
        val model = loadedFile ?: return ""
        val key = "${model.name}|${model.length()}|${model.lastModified()}|" +
            "${settings.contextTokens}|$prefix"
        val hash = MessageDigest.getInstance("SHA-256").digest(key.toByteArray())
            .joinToString("") { "%02x".format(it) }
        val folder = File(context.cacheDir, "kv").apply { mkdirs() }
        val file = File(folder, "$hash.bin")
        // Keep a few cache files (Chat + Auto-Reply + recent prompt changes).
        folder.listFiles().orEmpty()
            .filter { it != file }
            .sortedByDescending { it.lastModified() }
            .drop(3)
            .forEach { it.delete() }
        return file.absolutePath
    }

    /** Returns an error message, or null when the model is ready. */
    private fun ensureLoaded(context: Context, settings: AppSettings): String? {
        if (!GgufNative.isAvailable) return "GGUF native library not built in this APK yet"
        val file = getMainModelFile(context) ?: return "No main model selected in Models"
        if (!file.extension.equals("gguf", ignoreCase = true)) return "Selected model is not a .gguf file"

        val contextTokens = settings.contextTokens
        val unchanged = loadedFile == file && loadedContextTokens == contextTokens
        if (unchanged && GgufNative.nativeIsLoaded()) return null

        val freeRam = freeRam(context)
        if (freeRam in 1 until MIN_FREE_RAM) {
            return "Critically low RAM: only ${freeRam / (1024 * 1024)} MB free"
        }

        loadedFile = null
        val threads = settings.threads
        if (!GgufNative.nativeLoad(file.absolutePath, contextTokens, threads, threads <= 4)) {
            return "Failed to load ${file.name}"
        }
        loadedFile = file
        loadedContextTokens = contextTokens
        return null
    }

    private fun freeRam(context: Context): Long {
        val manager = context.getSystemService(ActivityManager::class.java) ?: return 0L
        return ActivityManager.MemoryInfo().also { manager.getMemoryInfo(it) }.availMem
    }

    private fun sampling(settings: AppSettings, modelName: String): Sampling {
        if (!settings.customParams) {
            val temperature = if (PromptTemplates.isK2Horizon(modelName)) 0.6f else 0.3f
            return Sampling(temperature, 40, 0.95f, -1L)
        }
        return Sampling(
            temperature = settings.temperature.toFloatOrNull()?.coerceIn(0f, 2f) ?: 0.3f,
            topK = settings.topK.toIntOrNull()?.coerceIn(0, 200) ?: 40,
            topP = settings.topP.toFloatOrNull()?.coerceIn(0.05f, 1f) ?: 0.95f,
            seed = settings.seed.trim().toLongOrNull() ?: -1L,
        )
    }

    private fun partialStopLength(text: CharSequence, stops: List<String>): Int =
        stops.maxOfOrNull { stop ->
            (minOf(stop.length - 1, text.length) downTo 1)
                .firstOrNull { text.endsWith(stop.substring(0, it)) } ?: 0
        } ?: 0

    private fun readStats(modelName: String): ModelStats {
        val description = GgufNative.nativeGetModelDesc()
        return try {
            val json = JSONObject(GgufNative.nativeGetLastStats())
            ModelStats(
                modelName = modelName,
                modelDesc = description,
                promptTokens = json.optInt("prompt_tokens", 0),
                promptMs = json.optDouble("prompt_ms", 0.0),
                promptTps = json.optDouble("prompt_tps", 0.0),
                genTokens = json.optInt("gen_tokens", 0),
                genMs = json.optDouble("gen_ms", 0.0),
                tokensPerSec = json.optDouble("tokens_per_sec", 0.0),
                stopped = json.optBoolean("stopped", false),
            )
        } catch (_: Exception) {
            ModelStats(modelName = modelName, modelDesc = description)
        }
    }
}