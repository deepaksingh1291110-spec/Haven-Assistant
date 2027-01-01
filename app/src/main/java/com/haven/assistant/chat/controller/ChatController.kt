package com.haven.assistant.chat.controller

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.haven.assistant.ai.llm.GgufEngine
import com.haven.assistant.ai.llm.PromptTemplates
import com.haven.assistant.ai.llm.ThinkingParser
import com.haven.assistant.ai.llm.ToolStep
import com.haven.assistant.ai.stt.SttEngine
import com.haven.assistant.chat.data.ChatSession
import com.haven.assistant.chat.data.ChatStore
import com.haven.assistant.core.config.AppSettings
import com.haven.assistant.core.config.AssistantPrefs
import com.haven.assistant.core.logging.CommandLog
import com.haven.assistant.core.logging.ModelStats
import com.haven.assistant.core.permissions.PermissionUtils
import com.haven.assistant.tools.ToolEngine
import com.haven.assistant.tools.model.Command
import com.haven.assistant.tools.model.DraftReply
import com.haven.assistant.tools.model.ToolResult
import com.haven.assistant.tools.parser.ModelToolCallParser
import com.haven.assistant.tools.safety.Place
import com.haven.assistant.tools.safety.ToolPolicy
import com.haven.assistant.voice.BackgroundVoiceListener
import com.haven.assistant.voice.SystemStt
import com.haven.assistant.voice.SystemTts
import com.haven.assistant.voice.VoiceRecorder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One bubble on screen. The screen redraws when a property changes. */
class ChatItem(val isUser: Boolean, text: String = "", thinking: String = "") {
    var text by mutableStateOf(text)
    var thinking by mutableStateOf(thinking)
    var thinkingExpanded by mutableStateOf(false)

    /** The small status or speed line under a model reply. */
    var meta by mutableStateOf("")

    /** A reply waiting for Send or Cancel. */
    var draft by mutableStateOf<DraftReply?>(null)

    /** True if Edit and Resend should be shown. */
    var canRetry by mutableStateOf(false)

    internal var chat: Conversation? = null
    internal var question: ChatItem? = null
    internal var userToggled = false

    /** Gives the model the outcome of a draft after Send or Cancel. */
    internal var followUp: ((result: String, ok: Boolean) -> Unit)? = null
}

/** Which saved chat a message belongs to, even after the user opens another one. */
internal class Conversation(
    val isAssistant: Boolean,
    var sessionId: String?,
    val isAutoReply: Boolean = false,
) {
    var erased = false

    fun isSameAs(other: Conversation): Boolean =
        this === other ||
            (isAssistant && other.isAssistant) ||
            (isAutoReply && other.isAutoReply) ||
            (sessionId != null && sessionId == other.sessionId)
}

/**
 * The logic of the chat screen: chats, sending, the model and tool loop, and the chat mic.
 * Call everything on the main thread.
 */
class ChatController(context: Context) {

    private val app = context.applicationContext
    private val settings = AppSettings(app)
    private var current by mutableStateOf(Conversation(isAssistant = true, sessionId = null))

    /** The chat the model is replying in, or null when idle. */
    private var running: Conversation? = null
    private var stopRequested = false

    val items = mutableStateListOf<ChatItem>()
    var sessions by mutableStateOf<List<ChatSession>>(emptyList())
        private set
    var input by mutableStateOf("")
    var status by mutableStateOf("")
        private set
    var assistantEnabled by mutableStateOf(true)
        private set
    var isGenerating by mutableStateOf(false)
        private set
    var isRecording by mutableStateOf(false)
        private set

    /** True while the model writes its answer, not while it is only thinking. */
    var isAnswering by mutableStateOf(false)
        private set

    /** Whether the current reply will be read aloud. */
    var readAloud by mutableStateOf(false)
        private set

    /** A short message to show once, such as a toast. */
    var notice by mutableStateOf<String?>(null)

    val currentSessionId: String? get() = current.sessionId
    val isAutoReplyOpen: Boolean get() = current.isAutoReply

    init {
        openAssistant()
        refreshStatus()
    }

    // ---- Chats ----

    fun openAssistant() {
        current = Conversation(isAssistant = true, sessionId = null)
        show(ChatStore.getAssistantHistory(app).map { it.role to it.text })
        if (items.isEmpty()) showWelcome()
    }

    fun openAutoReply() {
        current = Conversation(isAssistant = false, sessionId = null, isAutoReply = true)
        show(ChatStore.getAutoReplyHistory(app).map { it.role to it.text })
        if (items.isEmpty()) {
            items.add(ChatItem(isUser = false, text = "No auto-reply history yet."))
        }
    }

    fun openSession(sessionId: String) {
        val session = ChatStore.getSession(app, sessionId) ?: return
        current = Conversation(isAssistant = false, sessionId = session.id)
        show(session.messages.map { it.role to it.text })
    }

    fun newChat() {
        current = Conversation(isAssistant = false, sessionId = null)
        items.clear()
    }

    fun refreshSessions() {
        sessions = ChatStore.listSessions(app)
    }

    fun deleteSession(sessionId: String) {
        if (!ChatStore.deleteSession(app, sessionId)) return
        running?.let { if (it.sessionId == sessionId) it.erased = true }
        if (current.sessionId == sessionId) newChat()
        refreshSessions()
    }

    fun clearAllSessions() {
        ChatStore.clearSessions(app)
        running?.let { if (!it.isAssistant && !it.isAutoReply) it.erased = true }
        if (!current.isAssistant && !current.isAutoReply) newChat()
        refreshSessions()
    }

    // ---- Sending ----

    /** [fromVoice] is true for spoken messages. Only those are read aloud by default. */
    fun send(fromVoice: Boolean = false) {
        val text = input.trim()
        if (text.isEmpty()) return
        if (GgufEngine.isGenerating()) {
            // Only our own reply may be stopped, never an auto reply that is being written.
            if (isGenerating) {
                stop()
            } else {
                notice = "The model is busy with another reply. Try again soon."
            }
            return
        }
        input = ""
        SystemTts.stop()
        readAloud = fromVoice && settings.speakReplies
        if (isDeleteCommand(text)) {
            deleteCurrentChat()
            return
        }

        items.forEach { it.canRetry = false }
        val question = ChatItem(isUser = true, text = text)
        items.add(question)
        // Typed chat goes straight to the model. Without one, the rules answer.
        if (usesModel()) replyWithModel(question, current) else replyWithRules(text, current)
    }

    /** The speaker button: turns reading on or off for the reply being written. */
    fun toggleReadAloud() {
        readAloud = !readAloud
        if (!readAloud) SystemTts.stop()
    }

    fun stop() {
        SystemTts.stop()
        if (!isGenerating) return
        stopRequested = true
        GgufEngine.stop()
    }

    fun edit(reply: ChatItem) {
        val question = reply.question ?: return
        items.remove(reply)
        items.remove(question)
        input = question.text
    }

    fun resend(reply: ChatItem) {
        val question = reply.question ?: return
        val chat = reply.chat ?: return
        if (GgufEngine.isGenerating()) return
        items.remove(reply)
        readAloud = false
        replyWithModel(question, chat)
    }

    fun toggleThinking(item: ChatItem) {
        item.userToggled = true
        item.thinkingExpanded = !item.thinkingExpanded
    }

    fun confirmDraft(item: ChatItem) {
        val draft = item.draft ?: return
        val chat = item.chat ?: return
        // Cleared first, so a double tap cannot send twice.
        item.draft = null
        val result = ToolEngine.executeConfirmedReply(app, draft)
        finishDraft(item, chat, result.answer, result.ok)
    }

    fun cancelDraft(item: ChatItem) {
        val draft = item.draft ?: return
        item.draft = null
        val text = if (draft.app in ToolEngine.CHANGE_KINDS) {
            "Cancelled. \"${draft.sender}\" was not changed."
        } else {
            "Draft reply to ${draft.sender} cancelled."
        }
        val chat = item.chat
        if (chat == null) item.text = text else finishDraft(item, chat, text, ok = false)
    }

    // The action is already done or cancelled here, so nothing can run twice.
    private fun finishDraft(item: ChatItem, chat: Conversation, result: String, ok: Boolean) {
        val followUp = item.followUp
        item.followUp = null
        item.text = result
        if (followUp != null && !GgufEngine.isGenerating()) {
            followUp(result, ok)
            return
        }
        speak(result)
        val source = if (followUp != null) ChatStore.SOURCE_MODEL else ChatStore.SOURCE_RULES
        save(chat, "assistant", result, source)
    }

    private fun replyWithRules(text: String, chat: Conversation) {
        val result = ToolEngine.handleInput(app, text)
        items.add(resultItem(result, chat))
        speak(result.answer)
        save(chat, "user", text)
        // A draft is saved only after it is sent.
        if (result.draftReply == null) save(chat, "assistant", result.answer)
    }

    // Keeps history append-only during rapid chats (30 -> 32 -> 40+) until idle prewarm resets to 30.
    private var anchoredChatKey: String? = null
    private var anchoredHistoryCount = 0

    private fun chatKey(chat: Conversation): String =
        if (chat.isAssistant) "assistant" else "session:${chat.sessionId.orEmpty()}"

    /** One message while the model works on it, over one or more passes. */
    private class ModelTurn(
        val chat: Conversation,
        val reply: ChatItem,
        val userText: String,
        val timeContext: String,
        val history: List<Pair<String, String>>,
    ) {
        val steps = mutableListOf<ToolStep>()
        /** Names of the tools already run, for ToolPolicy. */
        val used = mutableListOf<String>()
        /** Calls already made, so none is run twice. */
        val called = mutableSetOf<Command>()
        var thinking = ""
        /** Set when the model may only answer. */
        var answerOnly = false
        /** The app's own result, kept above the model's words so it cannot be misreported. */
        var realResult: String? = null
        /** True once the question and a draft preview are in the history. */
        var draftSaved = false
    }

    private fun replyWithModel(question: ChatItem, chat: Conversation) {
        GgufEngine.cancelPrewarm()
        val userText = question.text
        val timeContext = currentTimeLine()
        val key = chatKey(chat)
        val limit = if (anchoredChatKey == key && anchoredHistoryCount > 0) {
            // Grow past 30 while chatting rapidly so the KV cache stays append-only.
            anchoredHistoryCount + 2
        } else {
            ChatStore.DEFAULT_MODEL_HISTORY_LIMIT
        }
        val history = ChatStore.getModelHistory(app, chat.isAssistant, chat.sessionId, limit)
        anchoredChatKey = key
        anchoredHistoryCount = history.size
        val reply = ChatItem(isUser = false)
        reply.chat = chat
        reply.question = question
        reply.meta = "Starting the model..."
        reply.thinkingExpanded = true
        items.add(reply)
        stopRequested = false

        runPass(ModelTurn(chat, reply, userText, timeContext, history))
    }

    // Each pass answers or asks for a tool. A tool's result starts the next pass.
    private fun runPass(turn: ModelTurn) {
        val reply = turn.reply
        generate(
            userText = turn.userText,
            timeContext = turn.timeContext,
            history = turn.history,
            steps = turn.steps.toList(),
            chat = turn.chat,
            reply = reply,
            thinkingBefore = turn.thinking,
        ) { output, stats, error ->
            val parsed = ThinkingParser.parse(output)
            val stopped = stopRequested || stats?.stopped == true
            val first = turn.steps.isEmpty()
            val answer = parsed.answer.trim()
            reply.thinking = joinThinking(turn.thinking, parsed.thinking)

            if (error != null) {
                CommandLog.addGguf(app, turn.userText, "generate", "error", stats)
                if (first) {
                    reply.text = parsed.answer.ifEmpty { "GGUF error: $error" }
                    reply.meta = error
                } else {
                    showLastResult(turn, error)
                }
                return@generate
            }

            val commands = if (stopped || answer.isEmpty()) emptyList() else ModelToolCallParser.parseAll(answer)
            val action = when {
                commands.isNotEmpty() -> "tool_exec"
                first -> "generate"
                else -> "tool_followup"
            }
            CommandLog.addGguf(app, turn.userText, action, if (stopped) "stopped" else "ok", stats)
            val meta = metaLine(stats, stopped)

            if (commands.isNotEmpty() && turn.answerOnly) {
                showLastResult(turn, meta)
            } else if (commands.isNotEmpty()) {
                runTools(turn, commands, output, answer, meta)
            } else if (first) {
                reply.text = answer
                reply.meta = meta
                if (stopped) {
                    if (reply.text.isEmpty()) reply.text = "(stopped)"
                    reply.canRetry = true
                } else if (reply.text.isNotEmpty()) {
                    // Save full output (including <ifm|think>) so K2 history keeps reasoning.
                    finishReply(turn, answer, modelText = output)
                }
            } else {
                // Tools have already run, so a stopped answer shows the last result.
                val summary = if (stopped) "" else answer.substringBefore("<ifm|tool_call").trim()
                if (summary.isEmpty()) {
                    showLastResult(turn, meta, speakIt = !stopped)
                } else {
                    reply.meta = meta
                    val shown = listOfNotNull(turn.realResult, summary).joinToString("\n\n")
                    finishReply(turn, shown, modelText = output)
                }
            }
        }
    }

    private fun runTools(
        turn: ModelTurn,
        commands: List<Command>,
        output: String,
        answer: String,
        meta: String,
    ) {
        val later = turn.steps.isNotEmpty()
        if (later && turn.steps.size + 1 >= PromptTemplates.MAX_PASSES) {
            showLastResult(turn, meta)
            return
        }
        turn.thinking = joinThinking(turn.reply.thinking, "Tool call:\n```\n$answer\n```")

        val results = mutableListOf<String>()
        var anyOk = false

        for (command in commands) {
            if (later && command in turn.called) continue
            val isLater = turn.steps.isNotEmpty() || turn.used.isNotEmpty()
            if (isLater && command.action !in allowedTools(turn)) {
                turn.called += command
                results += "${command.action} is not allowed now."
                continue
            }

            val tool = ToolEngine.executeModelJson(app, commandToJson(command), turn.userText)
                ?: continue
            turn.called += command
            turn.used += command.action
            if (tool.ok) anyOk = true

            if (tool.skipModelFollowup) {
                turn.reply.draft = tool.draftReply
                turn.reply.meta = meta
                if (tool.draftReply != null) {
                    turn.reply.followUp = { result, ok -> reportDraft(turn, output, result, ok) }
                }
                finishReply(turn, tool.answer, modelText = output)
                return
            }
            if (tool.finalAnswer) {
                turn.answerOnly = true
                turn.realResult = tool.answer
            }
            results += tool.answer
        }

        if (results.isEmpty()) {
            showLastResult(turn, meta)
            return
        }
        nextPass(turn, output, results.joinToString("\n\n"), anyOk)
    }

    private fun commandToJson(command: Command): String = org.json.JSONObject()
        .put("action", command.action)
        .put("target", command.target)
        .put("params", org.json.JSONObject(command.params))
        .toString()

    /** One more pass, so the model can tell the user what happened to the draft. */
    private fun reportDraft(turn: ModelTurn, output: String, result: String, ok: Boolean) {
        turn.draftSaved = true
        turn.answerOnly = true
        turn.realResult = result
        stopRequested = false
        nextPass(turn, output, result, ok)
    }

    private fun nextPass(turn: ModelTurn, output: String, result: String, ok: Boolean) {
        val tools = if (turn.answerOnly) emptySet() else allowedTools(turn)
        turn.steps += ToolStep(output, result, ok, tools)
        turn.reply.thinking = turn.thinking
        turn.reply.text = ""
        turn.reply.meta = "Reading tool output..."
        runPass(turn)
    }

    private fun allowedTools(turn: ModelTurn): Set<String> =
        ToolPolicy.allowed(app, Place.CHAT, turn.userText, turn.used)

    /** Ends with what the last tool returned. There is no Resend, so no action runs twice. */
    private fun showLastResult(turn: ModelTurn, meta: String, speakIt: Boolean = true) {
        val result = turn.steps.lastOrNull()?.toolOutput.orEmpty()
            .ifEmpty { "I could not finish this." }
        turn.reply.meta = meta
        finishReply(turn, result, modelText = result, speakIt = speakIt)
    }

    private fun finishReply(
        turn: ModelTurn,
        shown: String,
        modelText: String,
        speakIt: Boolean = true,
    ) {
        turn.reply.text = shown
        collapse(turn.reply)
        if (speakIt) speak(shown)
        if (turn.draftSaved) {
            save(turn.chat, "assistant", shown, ChatStore.SOURCE_MODEL, modelText)
        } else {
            saveTurn(turn.chat, turn.userText, turn.userText, shown, modelText)
        }
        // Reset anchor to the latest 30 messages and prewarm KV cache while the user reads.
        val latest = ChatStore.getModelHistory(app, turn.chat.isAssistant, turn.chat.sessionId)
        anchoredChatKey = chatKey(turn.chat)
        anchoredHistoryCount = latest.size
        GgufEngine.prewarmAsync(
            context = app,
            history = latest,
            includeTools = true,
            timeContext = currentTimeLine(),
        )
    }

    private fun generate(
        userText: String,
        timeContext: String,
        history: List<Pair<String, String>>,
        steps: List<ToolStep>,
        chat: Conversation,
        reply: ChatItem,
        thinkingBefore: String,
        onDone: (output: String, stats: ModelStats?, error: String?) -> Unit,
    ) {
        running = chat
        isGenerating = true
        isAnswering = false
        val live = StringBuilder()

        GgufEngine.generateAsync(
            context = app,
            userText = userText,
            history = history,
            toolSteps = steps,
            includeTools = true,
            timeContext = timeContext,
            onStatus = {
                status = it
                reply.meta = it
            },
            onToken = { piece ->
                live.append(piece)
                val parsed = ThinkingParser.parse(live.toString())
                reply.thinking = joinThinking(thinkingBefore, parsed.thinking)
                reply.text = parsed.answer
                // A tool call is not an answer, so it does not count.
                val start = parsed.answer.trimStart()
                isAnswering = start.isNotEmpty() && !start.startsWith("<") &&
                    !start.startsWith("{") && !start.startsWith("```json")
            },
            onComplete = { output, stats, error ->
                isGenerating = false
                isAnswering = false
                running = null
                refreshStatus()
                onDone(output, stats, error)
                // The user left and came back while the reply was being written.
                if (!isGenerating && reply !in items && current !== chat && chat.isSameAs(current)) {
                    reload()
                }
            },
        )
    }

    private fun currentTimeLine(): String {
        // English, so the model reads it the same way on every phone language.
        val now = SimpleDateFormat("EEE, d MMM yyyy, h:mm a", Locale.US).format(Date())
        return "[Current time: $now]"
    }

    private fun joinThinking(before: String, after: String): String =
        listOf(before, after).filter { it.isNotBlank() }.joinToString("\n\n")

    private fun collapse(item: ChatItem) {
        if (!item.userToggled) item.thinkingExpanded = false
    }

    private fun metaLine(stats: ModelStats?, stopped: Boolean): String =
        ReplyStatsFormatter.format(stats?.copy(stopped = stopped) ?: ModelStats(stopped = stopped))

    // ---- Saving ----

    private fun saveTurn(
        chat: Conversation,
        userText: String,
        timedText: String,
        shown: String,
        modelText: String,
    ) {
        save(chat, "user", userText, ChatStore.SOURCE_MODEL, timedText)
        save(chat, "assistant", shown, ChatStore.SOURCE_MODEL, modelText)
    }

    private fun save(
        chat: Conversation,
        role: String,
        text: String,
        source: String = ChatStore.SOURCE_RULES,
        modelText: String? = null,
    ) {
        if (chat.erased) return
        if (chat.isAssistant) {
            ChatStore.appendAssistantHistory(app, role, text, source, modelText)
            return
        }
        if (chat.isAutoReply) {
            ChatStore.appendAutoReplyHistory(app, role, text, source, modelText)
            return
        }
        val id = ChatStore.appendToSession(app, chat.sessionId, role, text, source, modelText)
        chat.sessionId = id.ifEmpty { null }
        refreshSessions()
    }

    private fun isDeleteCommand(text: String): Boolean =
        text.trimEnd('.', '!', '?')
            .replace(Regex("""\s+"""), " ")
            .lowercase(Locale.ROOT) == "delete all the history of this chat"

    private fun deleteCurrentChat() {
        anchoredChatKey = null
        anchoredHistoryCount = 0
        current.erased = true
        running?.let { if (it.isSameAs(current)) it.erased = true }
        items.clear()
        if (current.isAssistant) {
            ChatStore.clearAssistantHistory(app)
            current = Conversation(isAssistant = true, sessionId = null)
            items.add(ChatItem(isUser = false, text = "Haven Assistant's history has been cleared."))
        } else if (current.isAutoReply) {
            ChatStore.clearAutoReplyHistory(app)
            current = Conversation(isAssistant = false, sessionId = null, isAutoReply = true)
            items.add(ChatItem(isUser = false, text = "Auto-reply history has been cleared."))
        } else {
            current.sessionId?.let { ChatStore.deleteSession(app, it) }
            newChat()
            refreshSessions()
        }
    }

    // ---- What is on screen ----

    private fun reload() {
        val id = current.sessionId
        when {
            current.isAssistant -> openAssistant()
            current.isAutoReply -> openAutoReply()
            id != null -> openSession(id)
        }
    }

    private fun show(messages: List<Pair<String, String>>) {
        items.clear()
        messages.forEach { (role, text) ->
            if (role == "user") {
                items.add(ChatItem(isUser = true, text = text))
            } else {
                val parsed = ThinkingParser.parse(text)
                items.add(ChatItem(isUser = false, text = parsed.answer, thinking = parsed.thinking))
            }
        }
    }

    private fun showWelcome() {
        items.add(ChatItem(isUser = true, text = "What you can do"))
        items.add(
            ChatItem(
                isUser = false,
                text = "I can control your flashlight, volume, timers, open apps, check " +
                    "Wi-Fi/Bluetooth/internet status, and read or draft replies for " +
                    "WhatsApp, Telegram, and Instagram.",
            ),
        )
    }

    private fun resultItem(result: ToolResult, chat: Conversation): ChatItem {
        val item = ChatItem(isUser = false, text = result.answer, thinking = result.thinking)
        item.chat = chat
        item.draft = result.draftReply
        return item
    }

    private fun usesModel(): Boolean =
        GgufEngine.isMainModelGguf(app) && GgufEngine.isNativeAvailable()

    /** Call when the screen comes back, as settings may have changed. */
    fun refreshStatus() {
        assistantEnabled = AssistantPrefs(app).isEnabled
        if (isGenerating || isRecording) return
        status = when {
            !assistantEnabled -> "Assistant off • Tap sliders"
            usesModel() -> "${GgufEngine.getModelShortName(app)} • Ready"
            else -> "Rules engine • Ready"
        }
    }

    // ---- Chat mic ----

    /**
     * Starts or finishes listening. The screen asks for microphone permission first.
     * With [stopOnSilence], a Whisper recording ends when the user stops speaking.
     * Android voice typing always does that by itself.
     */
    fun toggleMic(stopOnSilence: Boolean = false) {
        if (isRecording) {
            // Android sends its result by itself after being told to stop.
            if (SystemStt.isListening()) SystemStt.stop() else finishRecording()
            return
        }
        val useSystem = settings.useSystemStt && SystemStt.isAvailable(app)
        if (GgufEngine.isGenerating() || (!useSystem && SttEngine.isBusy())) return

        // Otherwise the mic would hear the reply being read aloud.
        SystemTts.stop()
        // The background mic must let go of the microphone first.
        BackgroundVoiceListener.setAppForeground(app, true)
        if (useSystem) {
            startSystemStt()
            return
        }
        val started = VoiceRecorder.start(
            context = app,
            onError = { notice = it },
            onLimitReached = { finishRecording() },
            stopOnSilence = stopOnSilence,
        )
        if (started) {
            isRecording = true
            status = "Listening..."
        }
    }

    /** Throws the recording away, for when the screen is left. */
    fun cancelRecording() {
        if (!isRecording) return
        if (SystemStt.isListening()) SystemStt.cancel() else VoiceRecorder.stopAndGetSamples()
        isRecording = false
        refreshStatus()
    }

    private fun startSystemStt() {
        if (!PermissionUtils.hasMicrophone(app)) {
            notice = "Microphone permission is not granted."
            return
        }
        val chat = current
        isRecording = true
        status = "Listening..."
        SystemStt.start(
            context = app,
            language = settings.sttLanguage,
            onPartial = { status = it },
            onResult = { text ->
                isRecording = false
                refreshStatus()
                onHeard(text, chat)
            },
            onError = { error ->
                isRecording = false
                refreshStatus()
                notice = error
            },
        )
    }

    private fun finishRecording() {
        if (!isRecording) return
        isRecording = false
        val chat = current
        val samples = VoiceRecorder.stopAndGetSamples()
        status = "Transcribing..."
        SttEngine.transcribeAsync(app, samples) { text, error ->
            refreshStatus()
            val heard = text.trim()
            when {
                error != null -> notice = error
                heard.isEmpty() -> notice = "Could not hear speech"
                else -> onHeard(heard, chat)
            }
        }
    }

    /** Typed words are kept, and nothing is sent into a different chat. */
    private fun onHeard(heard: String, chat: Conversation) {
        val alone = input.isBlank()
        input = if (alone) heard else "${input.trim()} $heard"
        if (alone && current === chat && !GgufEngine.isGenerating()) send(fromVoice = true)
    }

    // ---- Reading aloud ----

    private fun speak(text: String) {
        // Never talk over an open microphone.
        if (readAloud && !isRecording) SystemTts.speak(app, text)
    }
}