package com.haven.assistant

import android.content.ComponentCallbacks2
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.LogSeverity
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.MessageCallback
import com.google.ai.edge.litertlm.SamplerConfig
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

object LocalLlmEngine {

    enum class State { UNLOADED, LOADING, READY, ERROR }

    interface StreamListener {
        fun onThinking(fullThinking: String)
        fun onToken(fullAnswer: String)
        fun onDone(finalThinking: String, finalAnswer: String)
        fun onError(message: String)
    }

    private const val TAG = "HavenLlm"
    private const val IDLE_UNLOAD_MINUTES = 5L

    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "HavenLlmOwner").apply { isDaemon = true }
    }
    private val scheduler = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "HavenLlmIdle").apply { isDaemon = true }
    }

    @Volatile var state: State = State.UNLOADED
        private set
    @Volatile var statusText: String = "No model loaded"
        private set
    @Volatile var loadedModelName: String = ""
        private set
    @Volatile var loadedBackendName: String = ""
        private set

    private var engine: Engine? = null
    private var conversation: Conversation? = null
    private var activeSignature: String = ""
    private var idleUnloadTask: ScheduledFuture<*>? = null
    private val generationCancelled = AtomicBoolean(false)
    private val isGenerating = AtomicBoolean(false)

    private fun isPteSelected(context: Context): Boolean {
        val prefs = context.getSharedPreferences("haven_settings", Context.MODE_PRIVATE)
        val name = prefs.getString(ModelManagementActivity.KEY_MAIN_MODEL, "").orEmpty()
        return name.endsWith(".pte", ignoreCase = true)
    }

    fun loadModel(
        context: Context,
        onComplete: ((ok: Boolean, message: String) -> Unit)? = null
    ) {
        val appCtx = context.applicationContext
        if (isPteSelected(appCtx)) {
            unloadLiteRtOnly()
            state = State.LOADING
            statusText = "Loading QNN NPU model..."
            ExecuTorchQnnEngine.loadModel(appCtx) { ok, msg ->
                state = ExecuTorchQnnEngine.state
                statusText = msg
                loadedModelName = ExecuTorchQnnEngine.loadedModelName
                loadedBackendName = if (ok) "NPU" else ""
                onComplete?.invoke(ok, msg)
            }
            return
        }

        ExecuTorchQnnEngine.unload()
        executor.execute {
            val result = loadInternal(appCtx)
            onComplete?.let { cb ->
                mainHandler.post { cb(result.first, result.second) }
            }
        }
    }

    fun generateChatStream(
        context: Context,
        userPrompt: String,
        history: List<StoredMessage>,
        listener: StreamListener
    ) {
        val appCtx = context.applicationContext
        if (isPteSelected(appCtx)) {
            unloadLiteRtOnly()
            ExecuTorchQnnEngine.generateChatStream(appCtx, userPrompt, history, object : StreamListener {
                override fun onThinking(fullThinking: String) = listener.onThinking(fullThinking)
                override fun onToken(fullAnswer: String) = listener.onToken(fullAnswer)
                override fun onDone(finalThinking: String, finalAnswer: String) {
                    state = ExecuTorchQnnEngine.state
                    loadedModelName = ExecuTorchQnnEngine.loadedModelName
                    loadedBackendName = if (state == State.READY) "NPU" else ""
                    listener.onDone(finalThinking, finalAnswer)
                }
                override fun onError(message: String) {
                    state = ExecuTorchQnnEngine.state
                    listener.onError(message)
                }
            })
            return
        }

        generationCancelled.set(false)
        cancelIdleUnload()

        executor.execute {
            if (state != State.READY || engine == null) {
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

            val prefs = appCtx.getSharedPreferences("haven_settings", Context.MODE_PRIVATE)
            val systemPrompt = prefs.getString("system_prompt", "") ?: ""
            val maxReplyLen = prefs.getInt("max_reply_len", 2048).coerceAtLeast(64)
            val useReasoning = prefs.getBoolean("reasoning_thinking", true)
            val customParams = prefs.getBoolean("custom_params", false)

            val topK = if (customParams) prefs.getString("top_k", "40")?.toIntOrNull()?.coerceIn(1, 200) ?: 40 else 40
            val topP = if (customParams) prefs.getString("top_p", "0.95")?.toFloatOrNull()?.coerceIn(0.05f, 1.0f) ?: 0.95f else 0.95f
            val temp = if (customParams) prefs.getString("temp", "0.3")?.toFloatOrNull()?.coerceIn(0.0f, 2.0f) ?: 0.3f else 0.3f

            val initialMessages = history.takeLast(12).mapNotNull { msg ->
                val clean = msg.text.trim()
                if (clean.isEmpty()) null
                else if (msg.role == "user") Message.user(clean) else Message.model(clean)
            }

            val convConfig = ConversationConfig(
                systemInstruction = if (systemPrompt.isNotBlank()) Contents.of(systemPrompt) else null,
                initialMessages = initialMessages,
                samplerConfig = SamplerConfig(
                    topK = topK,
                    topP = topP.toDouble(),
                    temperature = temp.toDouble()
                )
            )

            val eng = engine
            if (eng == null) {
                mainHandler.post { listener.onError("Model engine is not initialized.") }
                return@execute
            }

            closeConversationSafely()
            val conv = try {
                eng.createConversation(convConfig)
            } catch (e: Exception) {
                Log.e(TAG, "createConversation failed", e)
                mainHandler.post { listener.onError("Conversation error: ${e.message ?: e.javaClass.simpleName}") }
                return@execute
            }
            conversation = conv
            isGenerating.set(true)

            val rawBuffer = StringBuilder()
            val latch = CountDownLatch(1)
            val errorHolder = arrayOfNulls<String>(1)

            try {
                conv.sendMessageAsync(
                    userPrompt,
                    object : MessageCallback {
                        override fun onMessage(message: Message) {
                            if (generationCancelled.get()) return
                            val chunk = message.toString()
                            if (chunk.isEmpty()) return
                            rawBuffer.append(chunk)

                            val (thinking, answer) = splitThinking(rawBuffer.toString(), useReasoning)
                            val cappedAnswer = if (answer.length > maxReplyLen * 5) {
                                answer.take(maxReplyLen * 5)
                            } else answer

                            mainHandler.post {
                                if (!generationCancelled.get()) {
                                    if (thinking.isNotEmpty()) listener.onThinking(thinking)
                                    if (cappedAnswer.isNotEmpty()) listener.onToken(cappedAnswer)
                                }
                            }
                        }

                        override fun onDone() {
                            latch.countDown()
                        }

                        override fun onError(throwable: Throwable) {
                            errorHolder[0] = throwable.message ?: throwable.javaClass.simpleName
                            latch.countDown()
                        }
                    }
                )
                latch.await(180, TimeUnit.SECONDS)
            } catch (e: Exception) {
                errorHolder[0] = e.message ?: e.javaClass.simpleName
            } finally {
                isGenerating.set(false)
                closeConversationSafely()
                scheduleIdleUnload(appCtx)
            }

            val err = errorHolder[0]
            if (err != null && !generationCancelled.get()) {
                mainHandler.post { listener.onError(err) }
            } else {
                val (finalThinking, finalAnswer) = splitThinking(rawBuffer.toString(), useReasoning)
                mainHandler.post { listener.onDone(finalThinking, finalAnswer.trim()) }
            }
        }
    }

    fun generateSingleTurnBlocking(
        context: Context,
        systemInstruction: String,
        prompt: String,
        timeoutSeconds: Long = 45L
    ): String? {
        val appCtx = context.applicationContext
        if (isPteSelected(appCtx)) {
            return ExecuTorchQnnEngine.generateSingleTurnBlocking(appCtx, systemInstruction, prompt, timeoutSeconds)
        }

        val latch = CountDownLatch(1)
        var result: String? = null

        executor.execute {
            try {
                if (state != State.READY || engine == null) {
                    val (ok, _) = loadInternal(appCtx)
                    if (!ok) {
                        latch.countDown()
                        return@execute
                    }
                }
                cancelIdleUnload()
                val eng = engine ?: run {
                    latch.countDown()
                    return@execute
                }
                closeConversationSafely()
                val conv = eng.createConversation(
                    ConversationConfig(
                        systemInstruction = Contents.of(systemInstruction),
                        samplerConfig = SamplerConfig(topK = 20, topP = 0.9, temperature = 0.1)
                    )
                )
                conversation = conv
                val response = conv.sendMessage(prompt)
                val (_, answer) = splitThinking(response.toString(), keepThinking = false)
                result = answer.trim()
            } catch (e: Exception) {
                Log.w(TAG, "Single-turn inference failed", e)
            } finally {
                closeConversationSafely()
                scheduleIdleUnload(appCtx)
                latch.countDown()
            }
        }

        latch.await(timeoutSeconds, TimeUnit.SECONDS)
        return result
    }

    fun stopGeneration() {
        generationCancelled.set(true)
        ExecuTorchQnnEngine.stopGeneration()
    }

    fun unload() {
        ExecuTorchQnnEngine.unload()
        unloadLiteRtOnly()
    }

    private fun unloadLiteRtOnly() {
        cancelIdleUnload()
        generationCancelled.set(true)
        executor.execute {
            closeConversationSafely()
            closeEngineSafely()
            if (ExecuTorchQnnEngine.state != State.READY) {
                state = State.UNLOADED
                statusText = "Unloaded"
                loadedModelName = ""
                loadedBackendName = ""
            }
            activeSignature = ""
        }
    }

    fun onTrimMemory(level: Int) {
        ExecuTorchQnnEngine.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW && !isGenerating.get()) {
            Log.i(TAG, "Low memory trim ($level); unloading LiteRT-LM engine")
            unloadLiteRtOnly()
        }
    }

    private fun loadInternal(context: Context): Pair<Boolean, String> {
        val prefs = context.getSharedPreferences("haven_settings", Context.MODE_PRIVATE)
        val modelName = prefs.getString(ModelManagementActivity.KEY_MAIN_MODEL, "").orEmpty()
        if (modelName.isEmpty()) {
            state = State.ERROR
            statusText = "No main model selected"
            return false to statusText
        }

        val modelFile = File(File(context.filesDir, "models"), modelName)
        if (!modelFile.exists()) {
            state = State.ERROR
            statusText = "Model file missing: $modelName"
            return false to statusText
        }

        if (!modelFile.name.endsWith(".litertlm", ignoreCase = true)) {
            state = State.ERROR
            statusText = "Unsupported format for LiteRT-LM: $modelName"
            return false to statusText
        }

        val backendChoice = prefs.getString("backend", "Auto") ?: "Auto"
        val contextTokens = prefs.getInt("context_tokens", 8192).coerceIn(1024, 32768)
        val newSig = "${modelFile.absolutePath}|$backendChoice|$contextTokens"

        if (state == State.READY && engine != null && activeSignature == newSig) {
            return true to "Loaded $modelName ($loadedBackendName)"
        }

        state = State.LOADING
        statusText = "Loading $modelName..."
        closeConversationSafely()
        closeEngineSafely()

        val candidates: List<Pair<String, Backend>> = when (backendChoice) {
            "NPU" -> listOf("NPU" to Backend.NPU(nativeLibraryDir = context.applicationInfo.nativeLibraryDir))
            "GPU" -> listOf("GPU" to Backend.GPU())
            "CPU" -> listOf("CPU" to Backend.CPU())
            else -> listOf("GPU" to Backend.GPU(), "CPU" to Backend.CPU())
        }

        try {
            Engine.setNativeMinLogSeverity(LogSeverity.ERROR)
        } catch (_: Exception) {
        }

        var lastError = "Unknown load error"
        for ((label, backend) in candidates) {
            var candidateEngine: Engine? = null
            try {
                val config = EngineConfig(
                    modelPath = modelFile.absolutePath,
                    backend = backend,
                    maxNumTokens = contextTokens,
                    cacheDir = context.cacheDir.absolutePath
                )
                candidateEngine = Engine(config)
                candidateEngine.initialize()

                engine = candidateEngine
                activeSignature = newSig
                loadedModelName = modelName
                loadedBackendName = label
                state = State.READY
                statusText = "Ready • $modelName ($label)"
                scheduleIdleUnload(context)
                return true to statusText
            } catch (e: Exception) {
                lastError = "$label failed: ${e.message ?: e.javaClass.simpleName}"
                Log.w(TAG, lastError, e)
                candidateEngine = null
            }
        }

        state = State.ERROR
        statusText = lastError
        loadedModelName = ""
        loadedBackendName = ""
        activeSignature = ""
        return false to lastError
    }

    private fun splitThinking(raw: String, keepThinking: Boolean): Pair<String, String> {
        val startTag = "<think>"
        val endTag = "</think>"
        val startIdx = raw.indexOf(startTag)
        if (startIdx == -1) return "" to raw

        val endIdx = raw.indexOf(endTag, startIdx + startTag.length)
        return if (endIdx == -1) {
            val thinking = if (keepThinking) raw.substring(startIdx + startTag.length).trim() else ""
            val before = raw.substring(0, startIdx).trim()
            thinking to before
        } else {
            val thinking = if (keepThinking) raw.substring(startIdx + startTag.length, endIdx).trim() else ""
            val answer = (raw.substring(0, startIdx) + raw.substring(endIdx + endTag.length)).trim()
            thinking to answer
        }
    }

    private fun closeConversationSafely() {
        val conv = conversation
        conversation = null
        if (conv != null) {
            try {
                conv.close()
            } catch (e: Exception) {
                Log.w(TAG, "Conversation close ignored", e)
            }
        }
    }

    private fun closeEngineSafely() {
        val eng = engine
        engine = null
        if (eng != null) {
            try {
                eng.close()
            } catch (e: Exception) {
                Log.w(TAG, "Engine close ignored", e)
            }
        }
    }

    private fun cancelIdleUnload() {
        idleUnloadTask?.cancel(false)
        idleUnloadTask = null
    }

    private fun scheduleIdleUnload(context: Context) {
        cancelIdleUnload()
        idleUnloadTask = scheduler.schedule({
            if (!isGenerating.get()) {
                Log.i(TAG, "Idle timeout reached; unloading LiteRT-LM to free RAM")
                unloadLiteRtOnly()
            }
        }, IDLE_UNLOAD_MINUTES, TimeUnit.MINUTES)
    }
}