package com.haven.assistant

import android.Manifest

import androidx.activity.ComponentActivity
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.sp
import com.haven.chat.ui.chat.MarkdownText
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.max

// Main chat interface wired to ToolEngine and ChatStore (persistent sessions + separate Haven Assistant history).
class ChatActivity : ComponentActivity() {

    private val screenColor = Color.rgb(10, 10, 10)
    private val titleColor = Color.rgb(236, 236, 240)
    private val softColor = Color.rgb(142, 142, 148)
    private val greenColor = Color.rgb(110, 220, 140)
    private val blueBubbleColor = Color.rgb(18, 100, 227)
    private val cardColor = Color.rgb(24, 24, 26)
    private val thinkingBoxColor = Color.rgb(17, 17, 19)
    private val inputBarColor = Color.rgb(28, 28, 30)

    private val match = ViewGroup.LayoutParams.MATCH_PARENT
    private val wrap = ViewGroup.LayoutParams.WRAP_CONTENT

    private lateinit var messagesScroll: ScrollView
    private lateinit var messagesColumn: LinearLayout
    private lateinit var statusPill: TextView
    private lateinit var inputField: EditText
    private lateinit var micButton: TextView
    private lateinit var sendButton: SendArrowButton
    private lateinit var drawer: SideMenuDrawer

    private var drawerOpen = false
    private var isAssistantMode = true
    private var currentSessionId: String? = null
    // Model-only memory: stores clean user prompts + model's actual JSON/final answers
    // (never <think>, never (stopped), never rule-based tool output strings).
    private val modelHistory = mutableListOf<Pair<String, String>>()
    private var pendingStoppedActions: View? = null

    private fun clearPendingStoppedActions() {
        pendingStoppedActions?.let { v ->
            (v.parent as? ViewGroup)?.removeView(v)
        }
        pendingStoppedActions = null
    }

    private fun appendModelHistory(role: String, content: String) {
        val clean = content.trim()
        if (clean.isEmpty() || clean.equals("(stopped)", ignoreCase = true)) return
        modelHistory.add(role to clean)
        // Keep only the last 10 model messages (never rule-based AI answers)
        while (modelHistory.size > ChatStore.DEFAULT_MODEL_HISTORY_LIMIT) {
            modelHistory.removeAt(0)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Chat area + top header overlay so scrolled messages fade out smoothly behind the header & status pill.
        val chatArea = FrameLayout(this)

        messagesColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipToPadding = false
            setPadding(dp(16), dp(108), dp(16), dp(16))
        }
        messagesScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(messagesColumn, FrameLayout.LayoutParams(match, wrap))
        }
        chatArea.addView(messagesScroll, FrameLayout.LayoutParams(match, match))

        // Smooth top fade scrim (#0A0A0A -> transparent) over scrolling chat, behind header/status pill.
        chatArea.addView(TopFadeScrim(this), FrameLayout.LayoutParams(match, dp(122), Gravity.TOP))

        val headerStack = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(buildTopBar(), LinearLayout.LayoutParams(match, wrap))
            addView(buildStatusRow(), LinearLayout.LayoutParams(match, wrap))
        }
        chatArea.addView(headerStack, FrameLayout.LayoutParams(match, wrap, Gravity.TOP))

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(chatArea, LinearLayout.LayoutParams(match, 0, 1f))
            addView(buildInputBar(), LinearLayout.LayoutParams(match, wrap))
        }

        drawer = buildDrawer()

        val root = FrameLayout(this)
        root.setBackgroundColor(screenColor)
        root.addView(ChatWaveView(this), FrameLayout.LayoutParams(match, match))
        root.addView(content, FrameLayout.LayoutParams(match, match))
        root.addView(drawer, FrameLayout.LayoutParams(match, match))

        root.setOnApplyWindowInsetsListener { _, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars())
            val ime = insets.getInsets(WindowInsets.Type.ime())
            content.setPadding(bars.left, bars.top, bars.right, max(bars.bottom, ime.bottom))
            drawer.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        setContentView(root)

        loadAssistantHistory()
    }

    override fun onResume() {
        super.onResume()
        BackgroundVoiceListener.setAppForeground(this, true)
        refreshStatusPill()
    }

    override fun onPause() {
        if (VoiceRecorder.isRecording()) {
            VoiceRecorder.stopAndGetSamples()
            updateMicButtonUi(false)
        }
        BackgroundVoiceListener.setAppForeground(this, false)
        super.onPause()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (drawerOpen) {
            closeDrawer()
        } else {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }

    private fun refreshStatusPill() {
        val enabled = Prefs.isEnabled(this)
        if (!enabled) {
            statusPill.text = "Assistant off \u2022 Tap sliders"
            statusPill.setTextColor(softColor)
        } else {
            statusPill.text = readyStatusLabel()
            statusPill.setTextColor(greenColor)
        }
    }

    private fun buildDrawer(): SideMenuDrawer {
        return SideMenuDrawer(this).apply {
            visibility = View.GONE
            onClose = { closeDrawer() }
            onNewChat = {
                isAssistantMode = false
                currentSessionId = null
                modelHistory.clear()
                pendingStoppedActions = null
                messagesColumn.removeAllViews()
                closeDrawer()
            }
            onSelectHavenHistory = {
                loadAssistantHistory()
                closeDrawer()
            }
            onSelectSession = { sessionId ->
                loadSession(sessionId)
                closeDrawer()
            }
            onOpenSettings = {
                closeDrawer()
                startActivity(Intent(this@ChatActivity, SettingsActivity::class.java))
            }
            onOpenTasks = {
                closeDrawer()
                startActivity(Intent(this@ChatActivity, TasksActivity::class.java))
            }
            onClearCache = {
                ChatStore.clearSessions(this@ChatActivity)
                if (!isAssistantMode) {
                    currentSessionId = null
                    messagesColumn.removeAllViews()
                }
                setSessions(emptyList(), null)
            }
        }
    }

    private fun loadAssistantHistory() {
        isAssistantMode = true
        currentSessionId = null
        modelHistory.clear()
        modelHistory.addAll(ChatStore.getModelHistory(this, isAssistantMode = true, sessionId = null))
        pendingStoppedActions = null
        messagesColumn.removeAllViews()

        val saved = ChatStore.getAssistantHistory(this)
        if (saved.isEmpty()) {
            seedPreviewConversation()
        } else {
            for (msg in saved) {
                if (msg.role == "user") {
                    addUserBubble(msg.text)
                } else {
                    addStoredAssistantBubble(msg.text)
                }
            }
            scrollToBottom()
        }
    }

    private fun loadSession(sessionId: String) {
        val session = ChatStore.getSession(this, sessionId) ?: return
        isAssistantMode = false
        currentSessionId = session.id
        modelHistory.clear()
        modelHistory.addAll(ChatStore.getModelHistory(this, isAssistantMode = false, sessionId = session.id))
        pendingStoppedActions = null
        messagesColumn.removeAllViews()

        for (msg in session.messages) {
            if (msg.role == "user") {
                addUserBubble(msg.text)
            } else {
                addStoredAssistantBubble(msg.text)
            }
        }
        scrollToBottom()
    }

    private fun openDrawer() {
        if (drawerOpen) return
        drawerOpen = true
        hideKeyboard()
        drawer.setSessions(ChatStore.listSessions(this), currentSessionId)
        drawer.visibility = View.VISIBLE
        drawer.translationX = -resources.displayMetrics.widthPixels.toFloat()
        drawer.setShimmerActive(true)
        drawer.animate()
            .translationX(0f)
            .setDuration(240L)
            .withEndAction(null)
            .start()
    }

    private fun closeDrawer() {
        if (!drawerOpen) return
        drawerOpen = false
        drawer.setShimmerActive(false)
        drawer.animate()
            .translationX(-resources.displayMetrics.widthPixels.toFloat())
            .setDuration(210L)
            .withEndAction {
                if (!drawerOpen) drawer.visibility = View.GONE
            }
            .start()
    }

    private fun hideKeyboard() {
        val imm = getSystemService(InputMethodManager::class.java)
        imm?.hideSoftInputFromWindow(inputField.windowToken, 0)
    }

    private fun buildTopBar(): View {
        val bar = FrameLayout(this)
        bar.setPadding(dp(10), dp(10), dp(10), dp(6))

        val menu = ChatMenuIcon(this)
        menu.setOnClickListener { openDrawer() }
        bar.addView(menu, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.START or Gravity.CENTER_VERTICAL))

        val title = TextView(this).apply {
            text = "Haven Assistant"
            textSize = 20f
            setTextColor(titleColor)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
        }
        bar.addView(title, FrameLayout.LayoutParams(wrap, wrap, Gravity.CENTER))
        return bar
    }

    private fun buildStatusRow(): View {
        val row = FrameLayout(this)
        row.setPadding(dp(16), dp(2), dp(16), dp(8))

        statusPill = TextView(this).apply {
            text = readyStatusLabel()
            textSize = 13.5f
            setTextColor(greenColor)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(16), dp(6), dp(16), dp(6))
            background = pillDrawable(Color.rgb(18, 18, 20), Color.rgb(62, 62, 68), dp(999))
        }
        row.addView(statusPill, FrameLayout.LayoutParams(wrap, wrap, Gravity.CENTER))
        return row
    }

    private fun buildInputBar(): View {
        val outer = FrameLayout(this)
        outer.setPadding(dp(16), dp(6), dp(16), dp(12))

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = pillDrawable(inputBarColor, Color.rgb(46, 46, 52), dp(28))
        }

        val sliders = SlidersIcon(this)
        sliders.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        bar.addView(sliders, LinearLayout.LayoutParams(dp(40), dp(40)))

        inputField = EditText(this).apply {
            hint = "Message Haven..."
            setHintTextColor(softColor)
            setTextColor(titleColor)
            textSize = 16f
            background = null
            maxLines = 4
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        bar.addView(inputField, LinearLayout.LayoutParams(0, wrap, 1f))

        sendButton = SendArrowButton(this).apply {
            isEnabled = false
            setOnClickListener {
                if (GgufEngine.isGenerating()) {
                    GgufEngine.stop()
                } else {
                    sendCurrentMessage()
                }
            }
        }
        inputField.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (!GgufEngine.isGenerating()) {
                    val hasText = !s.isNullOrBlank()
                    sendButton.isEnabled = hasText
                    sendButton.setActive(hasText)
                }
            }
            override fun afterTextChanged(s: Editable?) {}
        })
        micButton = TextView(this).apply {
            text = "Mic"
            textSize = 12f
            gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(titleColor)
            background = pillDrawable(Color.rgb(34, 34, 40), Color.rgb(62, 62, 70), dp(999))
            setOnClickListener { handleChatMicTap() }
        }
        bar.addView(micButton, LinearLayout.LayoutParams(dp(44), dp(36)).apply { rightMargin = dp(6) })
        bar.addView(sendButton, LinearLayout.LayoutParams(dp(40), dp(40)))

        outer.addView(bar, FrameLayout.LayoutParams(match, wrap))
        return outer
    }

    private fun updateMicButtonUi(recording: Boolean) {
        if (!::micButton.isInitialized) return
        if (recording) {
            micButton.text = "■"
            micButton.setTextColor(Color.WHITE)
            micButton.background = pillDrawable(Color.rgb(200, 56, 56), Color.rgb(240, 96, 96), dp(999))
        } else {
            micButton.text = "Mic"
            micButton.setTextColor(titleColor)
            micButton.background = pillDrawable(Color.rgb(34, 34, 40), Color.rgb(62, 62, 70), dp(999))
        }
    }

    private fun handleChatMicTap() {
        if (GgufEngine.isGenerating() || SttEngine.isBusy()) return

        if (VoiceRecorder.isRecording()) {
            updateMicButtonUi(false)
            statusPill.text = "Transcribing..."
            val samples = VoiceRecorder.stopAndGetSamples()
            SttEngine.transcribeAsync(this, samples) { text, error ->
                statusPill.text = readyStatusLabel()
                if (error != null) {
                    android.widget.Toast.makeText(this, error, android.widget.Toast.LENGTH_LONG).show()
                    return@transcribeAsync
                }
                val clean = text.trim()
                if (clean.isEmpty()) {
                    android.widget.Toast.makeText(this, "Could not hear speech", android.widget.Toast.LENGTH_SHORT).show()
                    return@transcribeAsync
                }
                inputField.setText(clean)
                inputField.setSelection(clean.length)
                sendCurrentMessage()
            }
            return
        }

        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 204)
            return
        }

        // Ensure background Jarvis mic is completely released before starting Chat Mic.
        BackgroundVoiceListener.setAppForeground(this, true)
        val started = VoiceRecorder.start(this) { err ->
            runOnUiThread {
                updateMicButtonUi(false)
                statusPill.text = readyStatusLabel()
                android.widget.Toast.makeText(this, err, android.widget.Toast.LENGTH_LONG).show()
            }
        }
        if (started) {
            updateMicButtonUi(true)
            statusPill.text = "Listening..."
        }
    }

    private fun seedPreviewConversation() {
        addUserBubble("What you can do")
        addAssistantCard(
            ToolResult(
                ok = true,
                thinking = "1. Layer: rules (preview)\n2. Tools ready: flashlight, Wi-Fi/Bluetooth status & panels, volume, timer, open app, battery/storage, and WhatsApp/Telegram/Instagram messages.",
                answer = "I can control your flashlight, volume, timers, open apps, check Wi-Fi/Bluetooth/internet status, and read or draft replies for WhatsApp, Telegram, and Instagram."
            )
        )
    }

    private fun sendCurrentMessage() {
        val text = inputField.text.toString().trim()
        if (text.isEmpty()) return
        if (GgufEngine.isGenerating()) {
            GgufEngine.stop()
            return
        }
        inputField.setText("")

        // Special command: delete all the history of this chat
        if (isDeleteChatCommand(text)) {
            handleDeleteCurrentChat()
            return
        }

        // Sending a new message immediately removes Edit/Resend from any previous stopped reply
        clearPendingStoppedActions()
        val userBubbleView = addUserBubble(text)

        // Messages typed inside ChatActivity go straight to the GGUF model (bypassing rule-based AI).
        if (GgufEngine.isMainModelGguf(this) && GgufEngine.isNativeAvailable()) {
            runGgufReply(text, userBubbleView)
            return
        }

        val result = ToolEngine.handleInput(this, text)

        addAssistantCard(result)
        scrollToBottom()

        // Persist rule-based AI turns tagged as SOURCE_RULES (shown in History, never fed to the GGUF model).
        if (isAssistantMode) {
            ChatStore.appendAssistantHistory(this, "user", text, source = ChatStore.SOURCE_RULES)
            if (result.draftReply == null) {
                ChatStore.appendAssistantHistory(this, "assistant", result.answer, source = ChatStore.SOURCE_RULES)
            }
        } else {
            currentSessionId = ChatStore.appendToSession(this, currentSessionId, "user", text, source = ChatStore.SOURCE_RULES)
            if (result.draftReply == null) {
                currentSessionId = ChatStore.appendToSession(this, currentSessionId, "assistant", result.answer, source = ChatStore.SOURCE_RULES)
            }
        }
    }

    private fun isDeleteChatCommand(text: String): Boolean {
        val normalized = text.trim().trimEnd('.', '!', '?').replace(Regex("""\s+"""), " ").lowercase(java.util.Locale.ROOT)
        return normalized == "delete all the history of this chat"
    }

    private fun handleDeleteCurrentChat() {
        clearPendingStoppedActions()
        modelHistory.clear()
        messagesColumn.removeAllViews()

        if (isAssistantMode) {
            // Stay in Haven Assistant's History — simply clear all history without opening a new chat.
            ChatStore.clearAssistantHistory(this)
            addStoredAssistantBubble("Haven Assistant's history has been cleared.")
        } else {
            // Delete the user-created chat completely and drop the user into a fresh New chat.
            currentSessionId?.let { id ->
                ChatStore.deleteSession(this, id)
            }
            currentSessionId = null
            drawer.setSessions(ChatStore.listSessions(this), null)
        }
        scrollToBottom()
    }

    private data class SplitReply(
        val thinking: String,
        val answer: String,
        val hasThinking: Boolean,
        val insideThinking: Boolean
    )

    private val thinkTagPairs = listOf(
        "<ifm|think_faster>" to "</ifm|think_faster>",
        "<ifm|think_fast>" to "</ifm|think_fast>",
        "<ifm|think>" to "</ifm|think>",
        "<think_faster>" to "</think_faster>",
        "<think_fast>" to "</think_fast>",
        "<think>" to "</think>"
    )

    private fun splitThinking(raw: String): SplitReply {
        var openIdx = -1
        var openTag = ""
        var closeTag = ""
        for ((openCandidate, closeCandidate) in thinkTagPairs) {
            val idx = raw.indexOf(openCandidate, ignoreCase = true)
            if (idx >= 0 && (openIdx < 0 || idx < openIdx)) {
                openIdx = idx
                openTag = openCandidate
                closeTag = closeCandidate
            }
        }
        if (openIdx < 0) {
            return SplitReply(thinking = "", answer = raw, hasThinking = false, insideThinking = false)
        }
        val before = raw.substring(0, openIdx).trim()
        val afterOpen = raw.substring(openIdx + openTag.length)
        val closeIdx = afterOpen.indexOf(closeTag, ignoreCase = true)
        if (closeIdx < 0) {
            return SplitReply(
                thinking = afterOpen.trimStart(),
                answer = before,
                hasThinking = true,
                insideThinking = true
            )
        }
        val thought = afterOpen.substring(0, closeIdx).trim()
        val rest = afterOpen.substring(closeIdx + closeTag.length).trim()
        val combinedAnswer = if (before.isNotEmpty() && rest.isNotEmpty()) "$before\n\n$rest" else (rest.ifEmpty { before })
        return SplitReply(
            thinking = thought,
            answer = combinedAnswer,
            hasThinking = thought.isNotEmpty(),
            insideThinking = false
        )
    }

    private val havenDarkColors = darkColorScheme(
        primary = ComposeColor(0xFF6EDC8C),
        background = ComposeColor(0xFF0A0A0A),
        surface = ComposeColor(0xFF161618),
        surfaceVariant = ComposeColor(0xFF1F1F24),
        onSurface = ComposeColor(0xFFEEEEEE),
        onSurfaceVariant = ComposeColor(0xFFA8A8B2),
        outline = ComposeColor(0xFF2E2E36),
        outlineVariant = ComposeColor(0xFF28282E)
    )

    private fun createMarkdownView(
        state: MutableState<String>,
        textColor: Int,
        fontSizeSp: Float,
        lineHeightSp: Float
    ): ComposeView = ComposeView(this).apply {
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
        setContent {
            MaterialTheme(colorScheme = havenDarkColors) {
                SelectionContainer {
                    MarkdownText(
                        text = state.value,
                        color = ComposeColor(textColor),
                        style = MaterialTheme.typography.bodyLarge.copy(
                            fontSize = fontSizeSp.sp,
                            lineHeight = lineHeightSp.sp
                        )
                    )
                }
            }
        }
    }

    private fun readyStatusLabel(): String {
        return if (GgufEngine.isMainModelGguf(this) && GgufEngine.isNativeAvailable()) {
            "${GgufEngine.getModelShortName(this)} • Ready"
        } else {
            "Rules engine • Ready"
        }
    }

    private fun setGeneratingUi(active: Boolean) {
        sendButton.setStopMode(active)
        if (active) {
            sendButton.isEnabled = true
        } else {
            val hasText = !inputField.text.isNullOrBlank()
            sendButton.isEnabled = hasText
            sendButton.setActive(hasText)
        }
    }

    private fun runGgufReply(userText: String, userBubbleView: View) {
        clearPendingStoppedActions()
        val maxW = (resources.displayMetrics.widthPixels * 0.88f).toInt()
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = pillDrawable(cardColor, Color.rgb(38, 38, 42), dp(20))
        }

        val thinkingState = mutableStateOf("")
        val answerState = mutableStateOf("")

        // Collapsible thinking box (hidden automatically when a reply has no <think> block)
        val thinkingContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = pillDrawable(thinkingBoxColor, Color.rgb(42, 42, 48), dp(14))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val headerTitle = TextView(this).apply {
            text = "Thinking process"
            textSize = 14.5f
            setTextColor(titleColor)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        val chevron = ChevronIcon(this, expanded = true)
        header.addView(headerTitle, LinearLayout.LayoutParams(0, wrap, 1f))
        header.addView(chevron, LinearLayout.LayoutParams(dp(24), dp(24)))

        val thinkingBody = createMarkdownView(thinkingState, softColor, 13.5f, 18.5f).apply {
            setPadding(0, dp(8), 0, dp(2))
        }
        thinkingContainer.addView(header, LinearLayout.LayoutParams(match, wrap))
        thinkingContainer.addView(thinkingBody, LinearLayout.LayoutParams(match, wrap))

        val thinkParams = LinearLayout.LayoutParams(match, wrap).apply {
            bottomMargin = dp(12)
        }
        card.addView(thinkingContainer, thinkParams)

        val answerView = createMarkdownView(answerState, titleColor, 15.5f, 22f).apply {
            visibility = View.GONE
        }
        card.addView(answerView, LinearLayout.LayoutParams(match, wrap))

        val metaText = TextView(this).apply {
            text = "Starting GGUF CPU engine..."
            textSize = 12f
            setTextColor(softColor)
            setPadding(0, dp(8), 0, 0)
        }
        card.addView(metaText, LinearLayout.LayoutParams(match, wrap))

        val cardParams = LinearLayout.LayoutParams(maxW, wrap)
        cardParams.bottomMargin = dp(16)
        messagesColumn.addView(card, cardParams)
        scrollToBottom()

        val liveText = StringBuilder()
        var userToggledCollapse = false
        header.setOnClickListener {
            userToggledCollapse = true
            val expand = thinkingBody.visibility != View.VISIBLE
            thinkingBody.visibility = if (expand) View.VISIBLE else View.GONE
            chevron.setExpanded(expand)
        }

        setGeneratingUi(true)

        // Snapshot of clean prior turns (user + model's actual JSON/answer)
        val priorHistory = modelHistory.toList()

        GgufEngine.generateAsync(
            context = this,
            userText = userText,
            history = priorHistory,
            onStatus = { status ->
                statusPill.text = status
                metaText.text = status
            },
            onToken = { piece ->
                liveText.append(piece)
                val parsed = splitThinking(liveText.toString())

                if (parsed.hasThinking) {
                    thinkingContainer.visibility = View.VISIBLE
                    thinkingState.value = parsed.thinking
                }

                if (parsed.answer.isNotEmpty()) {
                    answerView.visibility = View.VISIBLE
                    answerState.value = parsed.answer
                } else if (!parsed.hasThinking && liveText.isNotEmpty()) {
                    answerView.visibility = View.VISIBLE
                    answerState.value = liveText.toString()
                }
                scrollToBottom()
            },
            onComplete = { fullReply, stats, error ->
                setGeneratingUi(false)
                statusPill.text = readyStatusLabel()

                val parsed = splitThinking(fullReply)
                val stopped = stats?.stopped == true

                if (error != null) {
                    answerView.visibility = View.VISIBLE
                    answerState.value = if (parsed.answer.isEmpty()) {
                        "GGUF error: $error"
                    } else {
                        parsed.answer
                    }
                    metaText.text = error
                    CommandLog.addGguf(this, userText, "generate", "error", stats)
                    scrollToBottom()
                    return@generateAsync
                }

                if (parsed.hasThinking) {
                    thinkingContainer.visibility = View.VISIBLE
                    thinkingState.value = parsed.thinking
                    if (!stopped && parsed.answer.isNotEmpty() && !userToggledCollapse) {
                        thinkingBody.visibility = View.GONE
                        chevron.setExpanded(false)
                    }
                } else {
                    thinkingContainer.visibility = View.GONE
                }

                val cleanAnswer = parsed.answer.trim()
                val toolResult = if (!stopped && cleanAnswer.isNotEmpty()) {
                    ToolEngine.executeModelJson(this, cleanAnswer, userText)
                } else {
                    null
                }

                // Pass 2: feed tool output back to the model in the SAME bubble (skipped for reply_message / blocked / drafts).
                if (!stopped && toolResult != null && !toolResult.skipModelFollowup) {
                    val toolJsonDisplay = toolResult.modelJson.ifEmpty { cleanAnswer }
                    val pass1ThinkingBlock = buildString {
                        if (parsed.hasThinking && parsed.thinking.isNotBlank()) {
                            append(parsed.thinking.trim())
                            append("\n\n")
                        }
                        append("Tool call:\n```json\n")
                        append(toolJsonDisplay)
                        append("\n```")
                    }

                    thinkingContainer.visibility = View.VISIBLE
                    thinkingState.value = pass1ThinkingBlock
                    answerView.visibility = View.GONE
                    answerState.value = ""

                    val pass2Live = StringBuilder()
                    setGeneratingUi(true)
                    metaText.text = "Reading tool output..."

                    GgufEngine.generateAsync(
                        context = this,
                        userText = userText,
                        history = priorHistory,
                        toolFollowup = GgufEngine.ToolFollowup(
                            pass1RawReply = fullReply,
                            toolOutput = toolResult.answer
                        ),
                        onStatus = { status ->
                            statusPill.text = status
                            metaText.text = status
                        },
                        onToken = { piece ->
                            pass2Live.append(piece)
                            val p2 = splitThinking(pass2Live.toString())
                            if (p2.hasThinking && p2.thinking.isNotBlank()) {
                                thinkingState.value = "$pass1ThinkingBlock\n\n${p2.thinking}"
                            }
                            if (p2.answer.isNotEmpty()) {
                                answerView.visibility = View.VISIBLE
                                answerState.value = p2.answer
                            } else if (!p2.hasThinking && pass2Live.isNotEmpty()) {
                                answerView.visibility = View.VISIBLE
                                answerState.value = pass2Live.toString()
                            }
                            scrollToBottom()
                        },
                        onComplete = { fullReply2, stats2, error2 ->
                            setGeneratingUi(false)
                            statusPill.text = readyStatusLabel()

                            val p2 = splitThinking(fullReply2)
                            val stopped2 = stats2?.stopped == true

                            if (error2 != null) {
                                thinkingState.value = pass1ThinkingBlock
                                if (!userToggledCollapse) {
                                    thinkingBody.visibility = View.GONE
                                    chevron.setExpanded(false)
                                }
                                answerView.visibility = View.VISIBLE
                                answerState.value = toolResult.answer
                                metaText.text = error2
                                CommandLog.addGguf(this, userText, "tool_followup", "error", stats2)
                                scrollToBottom()
                                return@generateAsync
                            }

                            thinkingState.value = if (p2.hasThinking && p2.thinking.isNotBlank()) {
                                "$pass1ThinkingBlock\n\n${p2.thinking}"
                            } else {
                                pass1ThinkingBlock
                            }

                            val cleanAnswer2 = p2.answer.trim()
                            val finalAnswer2 = when {
                                cleanAnswer2.isNotEmpty() -> cleanAnswer2
                                stopped2 -> ""
                                else -> toolResult.answer
                            }

                            if (!stopped2 && finalAnswer2.isNotEmpty() && !userToggledCollapse) {
                                thinkingBody.visibility = View.GONE
                                chevron.setExpanded(false)
                            }

                            if (finalAnswer2.isNotEmpty()) {
                                answerView.visibility = View.VISIBLE
                                answerState.value = finalAnswer2
                            } else if (stopped2) {
                                answerView.visibility = View.VISIBLE
                                answerState.value = "(stopped)"
                            }

                            if (stats2 != null && stats2.tokensPerSec > 0.0) {
                                val pp = String.format(java.util.Locale.US, "%.0f", stats2.promptMs)
                                val tps = String.format(java.util.Locale.US, "%.1f", stats2.tokensPerSec)
                                val stateTag = if (stopped2) " (stopped)" else ""
                                metaText.text = "${stats2.modelName} • ${pp}ms pp • ${tps} tok/s$stateTag"
                            } else if (stopped2) {
                                metaText.text = "Stopped"
                            } else {
                                metaText.text = "Done"
                            }

                            CommandLog.addGguf(
                                this,
                                userText,
                                "tool_followup",
                                if (stopped2) "stopped" else "ok",
                                stats2
                            )

                            if (stopped2) {
                                val actionsRow = LinearLayout(this).apply {
                                    orientation = LinearLayout.HORIZONTAL
                                    setPadding(0, dp(10), 0, 0)
                                }
                                val editBtn = TextView(this).apply {
                                    text = "Edit"
                                    textSize = 13f
                                    setTextColor(titleColor)
                                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                                    setPadding(dp(16), dp(7), dp(16), dp(7))
                                    background = pillDrawable(Color.rgb(34, 34, 40), Color.rgb(66, 66, 74), dp(16))
                                    setOnClickListener {
                                        clearPendingStoppedActions()
                                        messagesColumn.removeView(card)
                                        messagesColumn.removeView(userBubbleView)
                                        inputField.setText(userText)
                                        inputField.setSelection(userText.length)
                                        inputField.requestFocus()
                                        val imm = getSystemService(InputMethodManager::class.java)
                                        imm?.showSoftInput(inputField, InputMethodManager.SHOW_IMPLICIT)
                                    }
                                }
                                val resendBtn = TextView(this).apply {
                                    text = "Resend"
                                    textSize = 13f
                                    setTextColor(Color.BLACK)
                                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                                    setPadding(dp(16), dp(7), dp(16), dp(7))
                                    background = pillDrawable(Color.rgb(110, 220, 140), Color.rgb(110, 220, 140), dp(16))
                                    setOnClickListener {
                                        clearPendingStoppedActions()
                                        messagesColumn.removeView(card)
                                        runGgufReply(userText, userBubbleView)
                                    }
                                }
                                actionsRow.addView(editBtn, LinearLayout.LayoutParams(wrap, wrap).apply { rightMargin = dp(8) })
                                actionsRow.addView(resendBtn, LinearLayout.LayoutParams(wrap, wrap))
                                card.addView(actionsRow, LinearLayout.LayoutParams(wrap, wrap))
                                pendingStoppedActions = actionsRow
                            } else if (finalAnswer2.isNotEmpty()) {
                                // Save ONLY question + final answer (skip <think> and skip Pass 1 JSON).
                                if (isAssistantMode) {
                                    ChatStore.appendAssistantHistory(
                                        this,
                                        "user",
                                        userText,
                                        source = ChatStore.SOURCE_MODEL,
                                        modelText = userText
                                    )
                                    ChatStore.appendAssistantHistory(
                                        this,
                                        "assistant",
                                        finalAnswer2,
                                        source = ChatStore.SOURCE_MODEL,
                                        modelText = finalAnswer2
                                    )
                                } else {
                                    currentSessionId = ChatStore.appendToSession(
                                        this,
                                        currentSessionId,
                                        "user",
                                        userText,
                                        source = ChatStore.SOURCE_MODEL,
                                        modelText = userText
                                    )
                                    currentSessionId = ChatStore.appendToSession(
                                        this,
                                        currentSessionId,
                                        "assistant",
                                        finalAnswer2,
                                        source = ChatStore.SOURCE_MODEL,
                                        modelText = finalAnswer2
                                    )
                                }
                                appendModelHistory("user", userText)
                                appendModelHistory("assistant", finalAnswer2)
                            }
                            scrollToBottom()
                        }
                    )
                    scrollToBottom()
                    return@generateAsync
                }

                val finalDisplay = toolResult?.answer ?: cleanAnswer

                if (finalDisplay.isNotEmpty()) {
                    answerView.visibility = View.VISIBLE
                    answerState.value = finalDisplay
                } else if (stopped) {
                    answerView.visibility = View.VISIBLE
                    answerState.value = "(stopped)"
                }

                if (stats != null && stats.tokensPerSec > 0.0) {
                    val pp = String.format(java.util.Locale.US, "%.0f", stats.promptMs)
                    val tps = String.format(java.util.Locale.US, "%.1f", stats.tokensPerSec)
                    val stateTag = if (stopped) " (stopped)" else ""
                    metaText.text = "${stats.modelName} • ${pp}ms pp • ${tps} tok/s$stateTag"
                } else if (stopped) {
                    metaText.text = "Stopped"
                } else {
                    metaText.text = "Done"
                }

                CommandLog.addGguf(
                    this,
                    userText,
                    if (toolResult != null) "tool_exec" else "generate",
                    if (stopped) "stopped" else "ok",
                    stats
                )

                if (stopped) {
                    // Show Edit + Resend ONLY on the latest stopped message
                    val actionsRow = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        setPadding(0, dp(10), 0, 0)
                    }
                    val editBtn = TextView(this).apply {
                        text = "Edit"
                        textSize = 13f
                        setTextColor(titleColor)
                        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                        setPadding(dp(16), dp(7), dp(16), dp(7))
                        background = pillDrawable(Color.rgb(34, 34, 40), Color.rgb(66, 66, 74), dp(16))
                        setOnClickListener {
                            clearPendingStoppedActions()
                            messagesColumn.removeView(card)
                            messagesColumn.removeView(userBubbleView)
                            inputField.setText(userText)
                            inputField.setSelection(userText.length)
                            inputField.requestFocus()
                            val imm = getSystemService(InputMethodManager::class.java)
                            imm?.showSoftInput(inputField, InputMethodManager.SHOW_IMPLICIT)
                        }
                    }
                    val resendBtn = TextView(this).apply {
                        text = "Resend"
                        textSize = 13f
                        setTextColor(Color.BLACK)
                        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                        setPadding(dp(16), dp(7), dp(16), dp(7))
                        background = pillDrawable(Color.rgb(110, 220, 140), Color.rgb(110, 220, 140), dp(16))
                        setOnClickListener {
                            clearPendingStoppedActions()
                            messagesColumn.removeView(card)
                            runGgufReply(userText, userBubbleView)
                        }
                    }
                    actionsRow.addView(editBtn, LinearLayout.LayoutParams(wrap, wrap).apply { rightMargin = dp(8) })
                    actionsRow.addView(resendBtn, LinearLayout.LayoutParams(wrap, wrap))
                    card.addView(actionsRow, LinearLayout.LayoutParams(wrap, wrap))
                    pendingStoppedActions = actionsRow
                } else if (finalDisplay.isNotEmpty()) {
                    // Save ONLY completed turns:
                    // 1. Screen history (ChatStore) stores the human-readable result.
                    if (isAssistantMode) {
                        ChatStore.appendAssistantHistory(
                            this,
                            "user",
                            userText,
                            source = ChatStore.SOURCE_MODEL,
                            modelText = userText
                        )
                        ChatStore.appendAssistantHistory(
                            this,
                            "assistant",
                            finalDisplay,
                            source = ChatStore.SOURCE_MODEL,
                            modelText = cleanAnswer
                        )
                    } else {
                        currentSessionId = ChatStore.appendToSession(
                            this,
                            currentSessionId,
                            "user",
                            userText,
                            source = ChatStore.SOURCE_MODEL,
                            modelText = userText
                        )
                        currentSessionId = ChatStore.appendToSession(
                            this,
                            currentSessionId,
                            "assistant",
                            finalDisplay,
                            source = ChatStore.SOURCE_MODEL,
                            modelText = cleanAnswer
                        )
                    }
                    // 2. Model memory (modelHistory) stores the model's ACTUAL JSON / final answer
                    //    (never <think>, never (stopped), never rule-based output strings).
                    appendModelHistory("user", userText)
                    appendModelHistory("assistant", cleanAnswer)
                }
                scrollToBottom()
            }
        )
    }

    private fun addUserBubble(text: String): View {
        val row = FrameLayout(this)
        val maxW = (resources.displayMetrics.widthPixels * 0.78f).toInt()
        val bubble = TextView(this).apply {
            this.text = text
            textSize = 15.5f
            setTextColor(Color.WHITE)
            maxWidth = maxW
            setPadding(dp(18), dp(11), dp(18), dp(11))
            background = pillDrawable(blueBubbleColor, blueBubbleColor, dp(22))
        }
        val params = FrameLayout.LayoutParams(wrap, wrap, Gravity.END)
        params.bottomMargin = dp(14)
        row.addView(bubble, params)
        messagesColumn.addView(row, LinearLayout.LayoutParams(match, wrap))
        return row
    }

    // Renders stored assistant replies; if a saved message contains <think>...</think>,
    // shows it inside the collapsible Thinking process box (collapsed by default).
    private fun addStoredAssistantBubble(answer: String) {
        val maxW = (resources.displayMetrics.widthPixels * 0.88f).toInt()
        val parsed = splitThinking(answer)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = pillDrawable(cardColor, Color.rgb(38, 38, 42), dp(20))
        }

        if (parsed.hasThinking) {
            val thinkingContainer = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
                background = pillDrawable(thinkingBoxColor, Color.rgb(42, 42, 48), dp(14))
            }
            val header = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val headerTitle = TextView(this).apply {
                text = "Thinking process"
                textSize = 14.5f
                setTextColor(titleColor)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            }
            val chevron = ChevronIcon(this, expanded = false)
            header.addView(headerTitle, LinearLayout.LayoutParams(0, wrap, 1f))
            header.addView(chevron, LinearLayout.LayoutParams(dp(24), dp(24)))

            val thinkingBody = createMarkdownView(mutableStateOf(parsed.thinking), softColor, 13.5f, 18.5f).apply {
                visibility = View.GONE
                setPadding(0, dp(8), 0, dp(2))
            }
            header.setOnClickListener {
                val expand = thinkingBody.visibility != View.VISIBLE
                thinkingBody.visibility = if (expand) View.VISIBLE else View.GONE
                chevron.setExpanded(expand)
            }

            thinkingContainer.addView(header, LinearLayout.LayoutParams(match, wrap))
            thinkingContainer.addView(thinkingBody, LinearLayout.LayoutParams(match, wrap))

            val thinkParams = LinearLayout.LayoutParams(match, wrap).apply {
                if (parsed.answer.isNotEmpty()) bottomMargin = dp(12)
            }
            card.addView(thinkingContainer, thinkParams)
        }

        val displayAnswer = parsed.answer.ifEmpty { if (parsed.hasThinking) "" else answer }
        if (displayAnswer.isNotEmpty()) {
            val answerView = createMarkdownView(mutableStateOf(displayAnswer), titleColor, 15.5f, 22f)
            card.addView(answerView, LinearLayout.LayoutParams(match, wrap))
        }

        val cardParams = LinearLayout.LayoutParams(maxW, wrap)
        cardParams.bottomMargin = dp(16)
        messagesColumn.addView(card, cardParams)
    }

    private fun addAssistantCard(result: ToolResult) {
        val maxW = (resources.displayMetrics.widthPixels * 0.88f).toInt()
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = pillDrawable(cardColor, Color.rgb(38, 38, 42), dp(20))
        }

        // Collapsible thinking box.
        val thinkingContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = pillDrawable(thinkingBoxColor, Color.rgb(42, 42, 48), dp(14))
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val headerTitle = TextView(this).apply {
            text = "Thinking process"
            textSize = 14.5f
            setTextColor(titleColor)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        val chevron = ChevronIcon(this, expanded = true)
        header.addView(headerTitle, LinearLayout.LayoutParams(0, wrap, 1f))
        header.addView(chevron, LinearLayout.LayoutParams(dp(24), dp(24)))

        val thinkingBody = TextView(this).apply {
            text = result.thinking
            textSize = 13.5f
            setTextColor(softColor)
            setLineSpacing(0f, 1.2f)
            setPadding(0, dp(8), 0, dp(2))
        }

        header.setOnClickListener {
            val expand = thinkingBody.visibility != View.VISIBLE
            thinkingBody.visibility = if (expand) View.VISIBLE else View.GONE
            chevron.setExpanded(expand)
        }

        thinkingContainer.addView(header, LinearLayout.LayoutParams(match, wrap))
        thinkingContainer.addView(thinkingBody, LinearLayout.LayoutParams(match, wrap))
        card.addView(thinkingContainer, LinearLayout.LayoutParams(match, wrap))

        val answerView = TextView(this).apply {
            text = result.answer
            textSize = 15.5f
            setTextColor(titleColor)
            setLineSpacing(0f, 1.22f)
        }
        val answerParams = LinearLayout.LayoutParams(match, wrap)
        answerParams.topMargin = dp(12)
        card.addView(answerView, answerParams)

        // Phase 8 Draft Mode confirmation buttons for WhatsApp / Telegram / Instagram replies.
        val draft = result.draftReply
        if (draft != null) {
            val actionsRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(12), 0, 0)
            }

            val sendBtn = TextView(this).apply {
                text = "Send Reply"
                textSize = 14f
                setTextColor(Color.rgb(10, 14, 12))
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setPadding(dp(16), dp(9), dp(16), dp(9))
                background = pillDrawable(greenColor, greenColor, dp(999))
            }
            val cancelBtn = TextView(this).apply {
                text = "Cancel"
                textSize = 14f
                setTextColor(titleColor)
                setPadding(dp(16), dp(9), dp(16), dp(9))
                background = pillDrawable(Color.rgb(32, 32, 36), Color.rgb(62, 62, 68), dp(999))
            }

            sendBtn.setOnClickListener {
                actionsRow.visibility = View.GONE
                val sentResult = ToolEngine.executeConfirmedReply(this, draft)
                if (isAssistantMode) {
                    ChatStore.appendAssistantHistory(this, "assistant", sentResult.answer)
                } else {
                    currentSessionId = ChatStore.appendToSession(this, currentSessionId, "assistant", sentResult.answer)
                }
                addAssistantCard(sentResult)
                scrollToBottom()
            }
            cancelBtn.setOnClickListener {
                actionsRow.visibility = View.GONE
                answerView.text = "Draft reply to ${draft.sender} cancelled."
            }

            val sendParams = LinearLayout.LayoutParams(wrap, wrap)
            sendParams.rightMargin = dp(10)
            actionsRow.addView(sendBtn, sendParams)
            actionsRow.addView(cancelBtn, LinearLayout.LayoutParams(wrap, wrap))
            card.addView(actionsRow, LinearLayout.LayoutParams(match, wrap))
        }

        val cardParams = LinearLayout.LayoutParams(maxW, wrap)
        cardParams.bottomMargin = dp(16)
        messagesColumn.addView(card, cardParams)
    }

    private fun scrollToBottom() {
        messagesScroll.post { messagesScroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun pillDrawable(fill: Int, stroke: Int, radiusPx: Int) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = radiusPx.toFloat()
        setStroke(dp(1), stroke)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()
}

// Smooth dithered gradient at the top of the chat area so scrolled messages fade out gently behind the header.
private class TopFadeScrim(context: Context) : View(context) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (h <= 0) return
        paint.shader = LinearGradient(
            0f, 0f, 0f, h.toFloat(),
            intArrayOf(
                Color.argb(255, 10, 10, 10),
                Color.argb(235, 10, 10, 10),
                Color.argb(145, 10, 10, 10),
                Color.argb(0, 10, 10, 10)
            ),
            floatArrayOf(0f, 0.52f, 0.80f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
    }
}

// Smooth dithered hill in the bottom-right corner behind the chat.
private class ChatWaveView(context: Context) : View(context) {

    private val density = resources.displayMetrics.density
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
        maskFilter = BlurMaskFilter(1.2f * density, BlurMaskFilter.Blur.NORMAL)
    }
    private val edge = Path()
    private val hill = Path()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        val wf = w.toFloat()
        val hf = h.toFloat()

        edge.reset()
        edge.moveTo(0f, hf * 0.89f)
        edge.cubicTo(wf * 0.36f, hf * 0.855f, wf * 0.72f, hf * 0.768f, wf * 1.02f, hf * 0.786f)

        hill.set(edge)
        hill.lineTo(wf * 1.02f, hf)
        hill.lineTo(0f, hf)
        hill.close()

        fillPaint.shader = RadialGradient(
            wf * 0.84f, hf * 0.88f, wf * 0.85f,
            intArrayOf(
                Color.argb(255, 24, 24, 26),
                Color.argb(150, 20, 20, 22),
                Color.argb(40, 14, 14, 16),
                Color.argb(0, 10, 10, 10)
            ),
            floatArrayOf(0f, 0.42f, 0.76f, 1f),
            Shader.TileMode.CLAMP
        )
        linePaint.shader = LinearGradient(
            wf * 0.18f, 0f, wf, 0f,
            intArrayOf(
                Color.argb(0, 56, 56, 60),
                Color.argb(185, 68, 68, 74),
                Color.argb(120, 56, 56, 60)
            ),
            floatArrayOf(0f, 0.75f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawPath(hill, fillPaint)
        canvas.drawPath(edge, linePaint)
    }
}

private class ChatMenuIcon(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        strokeWidth = 1.8f * density
        strokeCap = Paint.Cap.ROUND
    }

    init {
        isClickable = true
        isFocusable = true
        contentDescription = "Menu"
    }

    override fun setPressed(pressed: Boolean) {
        super.setPressed(pressed)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        paint.alpha = if (isPressed) 120 else 255
        val cx = width / 2f
        val cy = height / 2f
        val half = 9.5f * density
        val gap = 5.8f * density
        for (i in -1..1) {
            canvas.drawLine(cx - half, cy + i * gap, cx + half, cy + i * gap, paint)
        }
    }
}

private class ChevronIcon(context: Context, private var expanded: Boolean) : View(context) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(210, 210, 216)
        style = Paint.Style.STROKE
        strokeWidth = 1.8f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()

    fun setExpanded(isExpanded: Boolean) {
        expanded = isExpanded
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val dx = 4.5f * density
        val dy = 2.6f * density
        path.reset()
        if (expanded) {
            path.moveTo(cx - dx, cy + dy)
            path.lineTo(cx, cy - dy)
            path.lineTo(cx + dx, cy + dy)
        } else {
            path.moveTo(cx - dx, cy - dy)
            path.lineTo(cx, cy + dy)
            path.lineTo(cx + dx, cy - dy)
        }
        canvas.drawPath(path, paint)
    }
}

private class SlidersIcon(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(215, 215, 222)
        style = Paint.Style.STROKE
        strokeWidth = 1.7f * density
        strokeCap = Paint.Cap.ROUND
    }

    init {
        isClickable = true
        isFocusable = true
        contentDescription = "Settings"
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val half = 8.5f * density
        val gap = 5.5f * density
        val knobH = 2.4f * density

        val offsets = floatArrayOf(-3f * density, 3f * density, -1.5f * density)
        for (i in -1..1) {
            val y = cy + i * gap
            val kx = cx + offsets[i + 1]
            canvas.drawLine(cx - half, y, kx - 2.5f * density, y, paint)
            canvas.drawLine(kx + 2.5f * density, y, cx + half, y, paint)
            canvas.drawLine(kx, y - knobH, kx, y + knobH, paint)
        }
    }
}

private class SendArrowButton(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private var active = false
    private var stopMode = false
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val iconFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()

    init {
        isClickable = true
        isFocusable = true
        contentDescription = "Send"
    }

    fun setActive(isActive: Boolean) {
        active = isActive
        invalidate()
    }

    fun setStopMode(isStop: Boolean) {
        stopMode = isStop
        contentDescription = if (isStop) "Stop" else "Send"
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = (minOf(width, height) / 2f) - 2f * density

        if (stopMode) {
            bgPaint.color = Color.rgb(194, 214, 255)
            canvas.drawCircle(cx, cy, r, bgPaint)
            iconFillPaint.color = Color.rgb(15, 61, 130)
            val half = 5.2f * density
            val cr = 1.6f * density
            canvas.drawRoundRect(cx - half, cy - half, cx + half, cy + half, cr, cr, iconFillPaint)
            return
        }

        bgPaint.color = if (active) Color.rgb(18, 100, 227) else Color.rgb(44, 44, 48)
        canvas.drawCircle(cx, cy, r, bgPaint)

        arrowPaint.color = if (active) Color.WHITE else Color.rgb(142, 142, 148)
        val stem = 5.5f * density
        val head = 4.2f * density
        path.reset()
        path.moveTo(cx, cy + stem)
        path.lineTo(cx, cy - stem)
        path.moveTo(cx - head, cy - stem + head)
        path.lineTo(cx, cy - stem)
        path.lineTo(cx + head, cy - stem + head)
        canvas.drawPath(path, arrowPaint)
    }
}