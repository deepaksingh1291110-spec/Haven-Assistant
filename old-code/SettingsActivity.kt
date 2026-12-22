package com.haven.assistant

import android.Manifest
import android.app.NotificationManager
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextUtils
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
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import kotlin.math.max

// Haven-themed Settings screen (Compute, Tools, Prompts) with tap-to-expand System Prompt.
class SettingsActivity : Activity() {

    private val bgColor = Color.rgb(10, 10, 10)
    private val cardColor = Color.rgb(22, 22, 24)
    private val innerColor = Color.rgb(16, 16, 18)
    private val borderColor = Color.rgb(42, 42, 48)
    private val titleColor = Color.rgb(236, 236, 240)
    private val softColor = Color.rgb(142, 142, 148)
    private val greenColor = Color.rgb(110, 220, 140)
    private val greenFillDark = Color.rgb(18, 34, 24)
    private val warnFill = Color.rgb(58, 24, 24)
    private val warnBorder = Color.rgb(112, 44, 44)
    private val warnText = Color.rgb(244, 184, 180)

    private val match = ViewGroup.LayoutParams.MATCH_PARENT
    private val wrap = ViewGroup.LayoutParams.WRAP_CONTENT

    private val prefs by lazy { getSharedPreferences("haven_settings", Context.MODE_PRIVATE) }

    // Editable state
    private var backend = "GPU"
    private var threads = 3
    private var contextTokens = 8192
    private var reasoningThinking = true
    private var maxReplyLen = 2048
    private var customParams = false
    private var tempVal = "0.3"
    private var topKVal = "40"
    private var topPVal = "0.95"
    private var seedVal = "Random"

    private var rulesEnabled = true
    private var draftModeEnabled = true
    private var autoReplyEnabled = false
    private var autoReplyWhitelist = "" 
    private var vibrateSeconds = DEFAULT_VIBRATE_SECONDS

    private var systemPrompt = DEFAULT_SYSTEM_PROMPT
    private var stopSequence = DEFAULT_STOP_SEQ
    private var promptExpanded = false
    private var activeTab = 0 // 0 = Compute, 1 = Tools, 2 = Prompts

    private lateinit var computeContainer: LinearLayout
    private lateinit var toolsContainer: LinearLayout
    private lateinit var promptsContainer: LinearLayout
    private lateinit var tabViews: List<TextView>

    private lateinit var modelSelectorText: TextView
    private lateinit var serviceSwitch: Switch
    private lateinit var globalMicSwitch: Switch
    private lateinit var messageAccessRow: TextView
    private lateinit var notifRow: TextView
    private lateinit var batteryRow: TextView
    private lateinit var tasksRow: TextView
    private lateinit var writeSettingsRow: TextView
    private lateinit var dndAccessRow: TextView
    private lateinit var dataPermsRow: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        loadSavedSettings()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bgColor)
        }
        root.addView(buildTopBar(), LinearLayout.LayoutParams(match, wrap))

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(6), dp(16), dp(24))
        }
        body.addView(buildModelCard(), LinearLayout.LayoutParams(match, wrap))
        body.addView(buildTabBar(), LinearLayout.LayoutParams(match, wrap).apply {
            topMargin = dp(16)
            bottomMargin = dp(14)
        })

        computeContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        toolsContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        promptsContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        buildComputeTab()
        buildToolsTab()
        buildPromptsTab()

        body.addView(computeContainer, LinearLayout.LayoutParams(match, wrap))
        body.addView(toolsContainer, LinearLayout.LayoutParams(match, wrap))
        body.addView(promptsContainer, LinearLayout.LayoutParams(match, wrap))
        selectTab(intent.getIntExtra(EXTRA_TAB, 0).coerceIn(0, 2))

        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(body, FrameLayout.LayoutParams(match, wrap))
        }
        root.addView(scroll, LinearLayout.LayoutParams(match, 0, 1f))

        root.setOnApplyWindowInsetsListener { v, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars())
            val ime = insets.getInsets(WindowInsets.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, max(bars.bottom, ime.bottom))
            insets
        }
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        refreshToolStatuses()
    }

    private fun loadSavedSettings() {
        backend = prefs.getString("backend", "GPU") ?: "GPU"
        threads = prefs.getInt("threads", 3).coerceIn(1, 6)
        contextTokens = prefs.getInt("context_tokens", 8192)
        reasoningThinking = prefs.getBoolean("reasoning_thinking", true)
        maxReplyLen = prefs.getInt("max_reply_len", 2048)
        customParams = prefs.getBoolean("custom_params", false)
        tempVal = prefs.getString("temp", "0.3") ?: "0.3"
        topKVal = prefs.getString("top_k", "40") ?: "40"
        topPVal = prefs.getString("top_p", "0.95") ?: "0.95"
        seedVal = prefs.getString("seed", "Random") ?: "Random"
        rulesEnabled = prefs.getBoolean("rules_enabled", true)
        draftModeEnabled = prefs.getBoolean("draft_mode", true)
        autoReplyEnabled = prefs.getBoolean(AutoReplyManager.KEY_AUTO_REPLY_ENABLED, false)
        autoReplyWhitelist = prefs.getString(AutoReplyManager.KEY_AUTO_REPLY_WHITELIST, "") ?: "" 
        vibrateSeconds = prefs.getInt(KEY_VIBRATE_SECONDS, DEFAULT_VIBRATE_SECONDS)
        systemPrompt = prefs.getString("system_prompt", DEFAULT_SYSTEM_PROMPT) ?: DEFAULT_SYSTEM_PROMPT
        stopSequence = prefs.getString("stop_sequence", DEFAULT_STOP_SEQ) ?: DEFAULT_STOP_SEQ
    }

    private fun saveAndReload() {
        prefs.edit()
            .putString("backend", backend)
            .putInt("threads", threads)
            .putInt("context_tokens", contextTokens)
            .putBoolean("reasoning_thinking", reasoningThinking)
            .putInt("max_reply_len", maxReplyLen)
            .putBoolean("custom_params", customParams)
            .putString("temp", tempVal)
            .putString("top_k", topKVal)
            .putString("top_p", topPVal)
            .putString("seed", seedVal)
            .putBoolean("rules_enabled", rulesEnabled)
            .putBoolean("draft_mode", draftModeEnabled)
            .putBoolean(AutoReplyManager.KEY_AUTO_REPLY_ENABLED, autoReplyEnabled)
            .putString(AutoReplyManager.KEY_AUTO_REPLY_WHITELIST, autoReplyWhitelist.trim())
            .putInt(KEY_VIBRATE_SECONDS, vibrateSeconds)
            .putString("system_prompt", systemPrompt)
            .putString("stop_sequence", stopSequence)
            .apply()
        // Reload GGUF context on next chat so new threads/context_tokens apply cleanly
        GgufEngine.unload()
        Toast.makeText(this, "Settings saved", Toast.LENGTH_SHORT).show()
        finish()
    }

    private fun buildTopBar(): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(10), dp(16), dp(10))
        }

        val back = BackArrowIcon(this).apply {
            setOnClickListener { finish() }
        }
        bar.addView(back, LinearLayout.LayoutParams(dp(44), dp(44)))

        val title = TextView(this).apply {
            text = "Settings"
            textSize = 22f
            setTextColor(titleColor)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        val titleParams = LinearLayout.LayoutParams(0, wrap, 1f)
        titleParams.leftMargin = dp(6)
        bar.addView(title, titleParams)

        val saveBtn = TextView(this).apply {
            text = "\u21BB  Save & Reload"
            textSize = 14f
            setTextColor(Color.rgb(10, 14, 12))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(16), dp(10), dp(16), dp(10))
            background = pillDrawable(greenColor, greenColor, dp(999))
            setOnClickListener { saveAndReload() }
        }
        bar.addView(saveBtn, LinearLayout.LayoutParams(wrap, wrap))
        return bar
    }

    private fun buildModelCard(): View {
        val card = cardLayout()

        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val modelTitle = label("Main model", 16f, titleColor, bold = true)
        val statusBadge = TextView(this).apply {
            text = "Not loaded"
            textSize = 12.5f
            setTextColor(softColor)
            setPadding(dp(12), dp(4), dp(12), dp(4))
            background = pillDrawable(innerColor, borderColor, dp(999))
        }
        topRow.addView(modelTitle, LinearLayout.LayoutParams(0, wrap, 1f))
        topRow.addView(statusBadge, LinearLayout.LayoutParams(wrap, wrap))
        card.addView(topRow, LinearLayout.LayoutParams(match, wrap))

        modelSelectorText = TextView(this).apply {
            text = "No model selected (Tap Manage)"
            textSize = 14.5f
            setTextColor(titleColor)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = pillDrawable(innerColor, borderColor, dp(14))
            setOnClickListener { startActivity(Intent(this@SettingsActivity, ModelManagementActivity::class.java)) }
        }
        card.addView(modelSelectorText, LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(12) })

        card.addView(label("LiteRT-LM backend", 14.5f, softColor).apply {
            setPadding(0, dp(14), 0, dp(8))
        })

        val backendRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val options = listOf("Auto", "GPU", "CPU")
        val pills = mutableListOf<TextView>()
        for ((idx, opt) in options.withIndex()) {
            val pill = TextView(this).apply {
                text = opt
                textSize = 14.5f
                gravity = Gravity.CENTER
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setPadding(0, dp(10), 0, dp(10))
                setOnClickListener {
                    backend = opt
                    pills.forEachIndexed { i, tv -> styleSelectPill(tv, options[i] == backend) }
                }
            }
            styleSelectPill(pill, opt == backend)
            pills.add(pill)
            val lp = LinearLayout.LayoutParams(0, wrap, 1f)
            if (idx < options.lastIndex) lp.rightMargin = dp(8)
            backendRow.addView(pill, lp)
        }
        card.addView(backendRow, LinearLayout.LayoutParams(match, wrap))

        card.addView(label("Auto tries the GPU first and falls back to the CPU. Choose GPU for GPU-only .litertlm models.", 12.5f, softColor).apply {
            setPadding(0, dp(10), 0, dp(12))
        })

        val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val manageBtn = TextView(this).apply {
            text = "Manage"
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(titleColor)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(0, dp(13), 0, dp(13))
            background = pillDrawable(innerColor, borderColor, dp(999))
            setOnClickListener { startActivity(Intent(this@SettingsActivity, ModelManagementActivity::class.java)) }
        }
        val loadBtn = TextView(this).apply {
            text = "\u25B6  Load model"
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(10, 14, 12))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(0, dp(13), 0, dp(13))
            background = pillDrawable(greenColor, greenColor, dp(999))
            setOnClickListener { Toast.makeText(this@SettingsActivity, "Connect GGUF / LiteRT-LM engine to load", Toast.LENGTH_SHORT).show() }
        }
        btnRow.addView(manageBtn, LinearLayout.LayoutParams(0, wrap, 1f).apply { rightMargin = dp(10) })
        btnRow.addView(loadBtn, LinearLayout.LayoutParams(0, wrap, 1f))
        card.addView(btnRow, LinearLayout.LayoutParams(match, wrap))

        card.addView(label("Unsaved edits are lost when you leave Settings.", 12f, softColor).apply {
            setPadding(0, dp(10), 0, 0)
        })
        return card
    }

    private fun buildTabBar(): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = pillDrawable(cardColor, borderColor, dp(999))
        }
        val names = listOf("Compute", "Tools", "Prompts")
        tabViews = names.mapIndexed { idx, name ->
            TextView(this).apply {
                text = name
                textSize = 14.5f
                gravity = Gravity.CENTER
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setPadding(0, dp(10), 0, dp(10))
                setOnClickListener { selectTab(idx) }
            }
        }
        tabViews.forEach { bar.addView(it, LinearLayout.LayoutParams(0, wrap, 1f)) }
        return bar
    }

    private fun selectTab(index: Int) {
        activeTab = index
        computeContainer.visibility = if (index == 0) View.VISIBLE else View.GONE
        toolsContainer.visibility = if (index == 1) View.VISIBLE else View.GONE
        promptsContainer.visibility = if (index == 2) View.VISIBLE else View.GONE

        tabViews.forEachIndexed { i, tv ->
            if (i == index) {
                tv.setTextColor(Color.rgb(10, 14, 12))
                tv.background = pillDrawable(greenColor, greenColor, dp(999))
            } else {
                tv.setTextColor(softColor)
                tv.background = null
            }
        }
    }

    private fun buildComputeTab() {
        val cfg = cardLayout()
        cfg.addView(label("Model configuration", 17f, titleColor, bold = true).apply {
            setPadding(0, 0, 0, dp(12))
        })

        val threadRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val threadBadge = TextView(this).apply {
            text = threads.toString()
            textSize = 13.5f
            setTextColor(greenColor)
            setPadding(dp(12), dp(4), dp(12), dp(4))
            background = pillDrawable(greenFillDark, Color.rgb(42, 78, 54), dp(999))
        }
        threadRow.addView(label("Threads", 15f, titleColor), LinearLayout.LayoutParams(0, wrap, 1f))
        threadRow.addView(threadBadge, LinearLayout.LayoutParams(wrap, wrap))
        cfg.addView(threadRow, LinearLayout.LayoutParams(match, wrap))

        val seek = SeekBar(this).apply {
            max = 5
            progress = threads - 1
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    threads = p + 1
                    threadBadge.text = threads.toString()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        cfg.addView(seek, LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(8) })

        val ctxHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(14), 0, dp(8))
        }
        ctxHeader.addView(label("Context window", 15f, titleColor), LinearLayout.LayoutParams(0, wrap, 1f))
        ctxHeader.addView(label("tokens", 13f, softColor))
        cfg.addView(ctxHeader, LinearLayout.LayoutParams(match, wrap))

        val warnBanner = TextView(this).apply {
            textSize = 13f
            setTextColor(warnText)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = pillDrawable(warnFill, warnBorder, dp(12))
        }
        fun updateWarn() {
            if (contextTokens >= 8192) {
                warnBanner.visibility = View.VISIBLE
                warnBanner.text = "\u26A0  $contextTokens tokens uses much more RAM. Android may close the app in the background."
            } else {
                warnBanner.visibility = View.GONE
            }
        }
        updateWarn()

        val ctxOptions = listOf("2K" to 2048, "4K" to 4096, "8K" to 8192, "16K" to 16384, "32K" to 32768)
        val ctxRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val ctxPills = mutableListOf<TextView>()
        for ((idx, pair) in ctxOptions.withIndex()) {
            val pill = TextView(this).apply {
                text = pair.first
                textSize = 14f
                gravity = Gravity.CENTER
                setPadding(0, dp(10), 0, dp(10))
                setOnClickListener {
                    contextTokens = pair.second
                    ctxPills.forEachIndexed { i, tv -> styleSelectPill(tv, ctxOptions[i].second == contextTokens) }
                    updateWarn()
                }
            }
            styleSelectPill(pill, pair.second == contextTokens)
            ctxPills.add(pill)
            val lp = LinearLayout.LayoutParams(0, wrap, 1f)
            if (idx < ctxOptions.lastIndex) lp.rightMargin = dp(6)
            ctxRow.addView(pill, lp)
        }
        cfg.addView(ctxRow, LinearLayout.LayoutParams(match, wrap))
        cfg.addView(warnBanner, LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(10) })

        cfg.addView(label("Reasoning", 15f, titleColor).apply { setPadding(0, dp(16), 0, dp(8)) })
        val reasonRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        lateinit var thinkPill: TextView
        lateinit var stdPill: TextView
        thinkPill = TextView(this).apply {
            text = "Thinking ON"
            textSize = 14.5f
            gravity = Gravity.CENTER
            setPadding(0, dp(11), 0, dp(11))
            setOnClickListener {
                reasoningThinking = true
                styleSelectPill(thinkPill, true)
                styleSelectPill(stdPill, false)
            }
        }
        stdPill = TextView(this).apply {
            text = "Standard"
            textSize = 14.5f
            gravity = Gravity.CENTER
            setPadding(0, dp(11), 0, dp(11))
            setOnClickListener {
                reasoningThinking = false
                styleSelectPill(thinkPill, false)
                styleSelectPill(stdPill, true)
            }
        }
        styleSelectPill(thinkPill, reasoningThinking)
        styleSelectPill(stdPill, !reasoningThinking)
        reasonRow.addView(thinkPill, LinearLayout.LayoutParams(0, wrap, 1f).apply { rightMargin = dp(8) })
        reasonRow.addView(stdPill, LinearLayout.LayoutParams(0, wrap, 1f))
        cfg.addView(reasonRow, LinearLayout.LayoutParams(match, wrap))

        val replyRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(16), 0, 0)
        }
        val replyBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = pillDrawable(innerColor, borderColor, dp(14))
        }
        val replyEdit = EditText(this).apply {
            setText(maxReplyLen.toString())
            setTextColor(titleColor)
            textSize = 15f
            background = null
            inputType = InputType.TYPE_CLASS_NUMBER
            addTextChangedListener(simpleWatcher { maxReplyLen = it.toIntOrNull() ?: 2048 })
        }
        replyBox.addView(replyEdit, LinearLayout.LayoutParams(dp(64), wrap))
        replyBox.addView(label("tok", 13.5f, softColor))
        replyRow.addView(label("Max reply length", 15f, titleColor), LinearLayout.LayoutParams(0, wrap, 1f))
        replyRow.addView(replyBox, LinearLayout.LayoutParams(wrap, wrap))
        cfg.addView(replyRow, LinearLayout.LayoutParams(match, wrap))

        computeContainer.addView(cfg, LinearLayout.LayoutParams(match, wrap))

        val inf = cardLayout()
        inf.addView(label("Inference parameters", 17f, titleColor, bold = true))
        inf.addView(label("Load a model to read its embedded defaults.", 13f, softColor).apply {
            setPadding(0, dp(4), 0, dp(12))
        })

        val customRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val customLeft = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        customLeft.addView(label("Use my own values", 15f, titleColor))
        customLeft.addView(label("OFF uses the model's recommended values.", 12.5f, softColor))
        val paramInputs = mutableListOf<Pair<View, EditText>>()
        fun applyCustomEnabled(enabled: Boolean) {
            paramInputs.forEach { (box, edit) ->
                box.alpha = if (enabled) 1f else 0.45f
                edit.isEnabled = enabled
                edit.isFocusable = enabled
                edit.isFocusableInTouchMode = enabled
                if (!enabled && edit.hasFocus()) {
                    edit.clearFocus()
                    getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(edit.windowToken, 0)
                }
            }
        }

        val customSwitch = Switch(this).apply {
            isChecked = customParams
            setOnCheckedChangeListener { _, checked ->
                customParams = checked
                applyCustomEnabled(checked)
            }
        }
        customRow.addView(customLeft, LinearLayout.LayoutParams(0, wrap, 1f))
        customRow.addView(customSwitch, LinearLayout.LayoutParams(wrap, wrap))
        inf.addView(customRow, LinearLayout.LayoutParams(match, wrap))

        val gridRow1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(12), 0, 0)
        }
        val tempCell = paramCell("Temp", tempVal) { tempVal = it }.also { paramInputs.add(it) }
        val topKCell = paramCell("Top-K", topKVal) { topKVal = it }.also { paramInputs.add(it) }
        val topPCell = paramCell("Top-P", topPVal) { topPVal = it }.also { paramInputs.add(it) }
        gridRow1.addView(tempCell.first, LinearLayout.LayoutParams(0, wrap, 1f).apply { rightMargin = dp(8) })
        gridRow1.addView(topKCell.first, LinearLayout.LayoutParams(0, wrap, 1f).apply { rightMargin = dp(8) })
        gridRow1.addView(topPCell.first, LinearLayout.LayoutParams(0, wrap, 1f))
        inf.addView(gridRow1, LinearLayout.LayoutParams(match, wrap))

        val gridRow2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        val seedCell = paramCell("Seed", seedVal) { seedVal = it }.also { paramInputs.add(it) }
        gridRow2.addView(seedCell.first, LinearLayout.LayoutParams(0, wrap, 1f))
        gridRow2.addView(View(this), LinearLayout.LayoutParams(0, 0, 2f))
        inf.addView(gridRow2, LinearLayout.LayoutParams(match, wrap))
        applyCustomEnabled(customParams)

        computeContainer.addView(inf, LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(14) })
    }

    private fun buildToolsTab() {
        val card = cardLayout()
        card.addView(label("Tools & agentic permissions", 17f, titleColor, bold = true).apply {
            setPadding(0, 0, 0, dp(12))
        })

        // 1. Master Assistant Service switch
        val svcRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(12))
        }
        val svcText = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        svcText.addView(label("Assistant service", 15f, titleColor))
        svcText.addView(label("Global kill switch & background foreground service.", 12.5f, softColor))
        serviceSwitch = Switch(this).apply {
            isChecked = Prefs.isEnabled(this@SettingsActivity)
            setOnCheckedChangeListener { _, on ->
                Prefs.setEnabled(this@SettingsActivity, on)
                if (on) AssistantService.start(this@SettingsActivity) else AssistantService.stop(this@SettingsActivity)
            }
        }
        svcRow.addView(svcText, LinearLayout.LayoutParams(0, wrap, 1f))
        svcRow.addView(serviceSwitch, LinearLayout.LayoutParams(wrap, wrap))
        card.addView(svcRow, LinearLayout.LayoutParams(match, wrap))
        card.addView(thinDivider())

        // 1b. Global Mic (Jarvis mode) right below Assistant service
        val micRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, dp(12))
        }
        val micText = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        micText.addView(label("Global Mic (Jarvis mode)", 15f, titleColor))
        micText.addView(label("Double-clap trigger in background. Pauses when app is open.", 12.5f, softColor))
        globalMicSwitch = Switch(this).apply {
            isChecked = BackgroundVoiceListener.isEnabled(this@SettingsActivity)
            setOnCheckedChangeListener { _, on ->
                if (on && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    prefs.edit().putBoolean(BackgroundVoiceListener.KEY_GLOBAL_MIC, true).apply()
                    requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 203)
                    return@setOnCheckedChangeListener
                }
                prefs.edit().putBoolean(BackgroundVoiceListener.KEY_GLOBAL_MIC, on).apply()
                if (Prefs.isEnabled(this@SettingsActivity)) {
                    AssistantService.start(this@SettingsActivity)
                }
                if (!on) {
                    BackgroundVoiceListener.stop()
                }
            }
        }
        micRow.addView(micText, LinearLayout.LayoutParams(0, wrap, 1f))
        micRow.addView(globalMicSwitch, LinearLayout.LayoutParams(wrap, wrap))
        card.addView(micRow, LinearLayout.LayoutParams(match, wrap))
        card.addView(thinDivider())

        // 2. Rules layer toggle
        card.addView(toggleRow(
            "Rules layer",
            "Fast built-in tools (flashlight, status, volume, timer, open app).",
            rulesEnabled
        ) { rulesEnabled = it })
        card.addView(thinDivider())

        // 3. Draft Mode toggle
        card.addView(toggleRow(
            "Draft mode for replies",
            "Ask confirmation before sending WhatsApp, Telegram, or Instagram replies.",
            draftModeEnabled
        ) { draftModeEnabled = it })
        card.addView(thinDivider())

        // 3a. Hands-free Auto-Reply for incoming notifications
        card.addView(toggleRow(
            "Auto-reply incoming messages",
            "Feeds whitelisted 1-on-1 WhatsApp/Telegram/Insta messages to your GGUF model (6s debounce, 2/min, permanent AI label).",
            autoReplyEnabled
        ) { autoReplyEnabled = it })
        card.addView(label("Auto-reply whitelist (comma-separated names)", 13f, softColor).apply {
            setPadding(0, dp(4), 0, dp(6))
        })
        val whitelistInput = EditText(this).apply {
            setText(autoReplyWhitelist)
            hint = "Example: prince, rakesh"
            setHintTextColor(Color.rgb(110, 110, 118))
            setTextColor(titleColor)
            textSize = 14f
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = pillDrawable(Color.rgb(26, 26, 30), Color.rgb(52, 52, 60), dp(12))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    autoReplyWhitelist = s?.toString().orEmpty()
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        card.addView(whitelistInput, LinearLayout.LayoutParams(match, wrap).apply { bottomMargin = dp(10) })
        card.addView(thinDivider())

        // 3b. How long a task reminder vibrates
        card.addView(buildVibrationRow())
        card.addView(thinDivider())

        // 4. Tasks shortcut and permissions & device setup rows
        tasksRow = actionStatusRow("Tasks & reminders") {
            startActivity(Intent(this@SettingsActivity, TasksActivity::class.java))
        }
        messageAccessRow = actionStatusRow("Message access (WhatsApp / Telegram / Insta)") {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        notifRow = actionStatusRow("Post notifications") {
            startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        }
        batteryRow = actionStatusRow("Battery optimization") {
            val exempt = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
            if (exempt) {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } else {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            }
        }
        val appInfoRow = actionStatusRow("App info (Realme / restricted settings)") {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }

        writeSettingsRow = actionStatusRow("Brightness / rotation access") {
            startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName")))
        }
        dndAccessRow = actionStatusRow("Do Not Disturb access") {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
        }
        dataPermsRow = actionStatusRow("Device & data permissions") {
            val needed = arrayOf(
                Manifest.permission.ACCESS_COARSE_LOCATION,
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.READ_CONTACTS,
                Manifest.permission.READ_CALL_LOG,
                Manifest.permission.READ_SMS,
                Manifest.permission.SEND_SMS,
                Manifest.permission.READ_CALENDAR,
                Manifest.permission.WRITE_CALENDAR
            ).filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
            if (needed.isNotEmpty()) {
                requestPermissions(needed.toTypedArray(), 202)
            } else {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            }
        }

        card.addView(tasksRow)
        card.addView(messageAccessRow)
        card.addView(notifRow)
        card.addView(batteryRow)
        card.addView(writeSettingsRow)
        card.addView(dndAccessRow)
        card.addView(dataPermsRow)
        card.addView(appInfoRow)

        toolsContainer.addView(card, LinearLayout.LayoutParams(match, wrap))
    }

    // The pills only change vibrateSeconds; it is saved with Save & Reload like the other settings.
    private fun buildVibrationRow(): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(12), 0, dp(12))
        }
        box.addView(label("Reminder vibration", 15f, titleColor))
        box.addView(label("How long a task reminder buzzes when it appears.", 12.5f, softColor))

        val options = listOf("Off" to 0, "3 s" to 3, "15 s" to 15, "1 min" to 60)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, 0)
        }
        val pills = mutableListOf<TextView>()
        for ((idx, pair) in options.withIndex()) {
            val pill = TextView(this).apply {
                text = pair.first
                textSize = 14f
                gravity = Gravity.CENTER
                setPadding(0, dp(10), 0, dp(10))
                setOnClickListener {
                    vibrateSeconds = pair.second
                    pills.forEachIndexed { i, tv -> styleSelectPill(tv, options[i].second == vibrateSeconds) }
                }
            }
            styleSelectPill(pill, pair.second == vibrateSeconds)
            pills.add(pill)
            val lp = LinearLayout.LayoutParams(0, wrap, 1f)
            if (idx < options.lastIndex) lp.rightMargin = dp(8)
            row.addView(pill, lp)
        }
        box.addView(row, LinearLayout.LayoutParams(match, wrap))
        return box
    }

    private fun buildPromptsTab() {
        val card = cardLayout()

        val promptHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val promptCount = label("${systemPrompt.length} / 2000", 13f, softColor)
        promptHeader.addView(label("System prompt", 16f, titleColor, bold = true), LinearLayout.LayoutParams(0, wrap, 1f))
        promptHeader.addView(promptCount, LinearLayout.LayoutParams(wrap, wrap))
        card.addView(promptHeader, LinearLayout.LayoutParams(match, wrap))

        val promptHint = label("Tap box to expand and edit full prompt", 12.5f, greenColor).apply {
            setPadding(0, dp(4), 0, dp(8))
        }
        card.addView(promptHint, LinearLayout.LayoutParams(match, wrap))

        // Collapsed preview (limited lines) until tapped; expands smoothly to fit prompt size for editing.
        val promptPreview = TextView(this).apply {
            text = systemPrompt
            textSize = 14f
            setTextColor(titleColor)
            maxLines = 4
            ellipsize = TextUtils.TruncateAt.END
            setLineSpacing(0f, 1.2f)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = pillDrawable(innerColor, borderColor, dp(14))
        }

        val promptEditorBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = pillDrawable(innerColor, greenColor, dp(14))
        }
        val promptEditor = EditText(this).apply {
            setText(systemPrompt)
            textSize = 14f
            setTextColor(titleColor)
            setLineSpacing(0f, 1.2f)
            background = null
            filters = arrayOf(InputFilter.LengthFilter(2000))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            addTextChangedListener(simpleWatcher { s ->
                systemPrompt = s
                promptCount.text = "${s.length} / 2000"
                promptPreview.text = s
            })
        }
        val collapseBtn = TextView(this).apply {
            text = "Done"
            textSize = 13.5f
            setTextColor(greenColor)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.END
            setPadding(dp(8), dp(8), dp(4), dp(2))
        }
        promptEditorBox.addView(promptEditor, LinearLayout.LayoutParams(match, wrap))
        promptEditorBox.addView(collapseBtn, LinearLayout.LayoutParams(match, wrap))

        promptPreview.setOnClickListener {
            promptExpanded = true
            promptPreview.visibility = View.GONE
            promptEditorBox.visibility = View.VISIBLE
            promptHint.text = "Editing full system prompt"
            promptEditor.requestFocus()
            promptEditor.setSelection(promptEditor.text.length)
            getSystemService(InputMethodManager::class.java)?.showSoftInput(promptEditor, InputMethodManager.SHOW_IMPLICIT)
        }
        collapseBtn.setOnClickListener {
            promptExpanded = false
            promptEditorBox.visibility = View.GONE
            promptPreview.visibility = View.VISIBLE
            promptHint.text = "Tap box to expand and edit full prompt"
            getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(promptEditor.windowToken, 0)
        }

        card.addView(promptPreview, LinearLayout.LayoutParams(match, wrap))
        card.addView(promptEditorBox, LinearLayout.LayoutParams(match, wrap))
        card.addView(label("Sent at the start of the context window.", 12.5f, softColor).apply {
            setPadding(0, dp(8), 0, dp(18))
        })

        // Stop sequence
        val stopHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val stopCount = label("${stopSequence.length} / 100", 13f, softColor)
        stopHeader.addView(label("Stop sequence", 16f, titleColor, bold = true), LinearLayout.LayoutParams(0, wrap, 1f))
        stopHeader.addView(stopCount, LinearLayout.LayoutParams(wrap, wrap))
        card.addView(stopHeader, LinearLayout.LayoutParams(match, wrap))

        val stopEdit = EditText(this).apply {
            setText(stopSequence)
            textSize = 14.5f
            setTextColor(titleColor)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = pillDrawable(innerColor, borderColor, dp(14))
            filters = arrayOf(InputFilter.LengthFilter(100))
            isSingleLine = true
            addTextChangedListener(simpleWatcher { s ->
                stopSequence = s
                stopCount.text = "${s.length} / 100"
            })
        }
        card.addView(stopEdit, LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(8) })
        card.addView(label("The answer ends when the model writes this text. Empty = none.", 12.5f, softColor).apply {
            setPadding(0, dp(8), 0, dp(14))
        })

        val resetBtn = TextView(this).apply {
            text = "Reset to default"
            textSize = 14.5f
            setTextColor(greenColor)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.END
            setPadding(dp(8), dp(6), dp(4), dp(4))
            setOnClickListener {
                systemPrompt = DEFAULT_SYSTEM_PROMPT
                stopSequence = DEFAULT_STOP_SEQ
                promptEditor.setText(systemPrompt)
                promptPreview.text = systemPrompt
                stopEdit.setText(stopSequence)
                Toast.makeText(this@SettingsActivity, "Prompts reset to default", Toast.LENGTH_SHORT).show()
            }
        }
        card.addView(resetBtn, LinearLayout.LayoutParams(match, wrap))

        promptsContainer.addView(card, LinearLayout.LayoutParams(match, wrap))
    }

    private fun refreshToolStatuses() {
        val selectedModel = prefs.getString(ModelManagementActivity.KEY_MAIN_MODEL, "").orEmpty()
        val selectedStt = prefs.getString(ModelManagementActivity.KEY_MAIN_STT_MODEL, "").orEmpty()
        val chatLine = if (selectedModel.isEmpty()) {
            "Chat: None (Tap Manage)"
        } else {
            "Chat: " + selectedModel.substringBeforeLast('.')
        }
        val sttLine = if (selectedStt.isEmpty()) {
            "STT: None"
        } else {
            "STT: " + selectedStt.substringBeforeLast('.')
        }
        modelSelectorText.text = "$chatLine\n$sttLine"
        serviceSwitch.isChecked = Prefs.isEnabled(this)
        globalMicSwitch.isChecked = BackgroundVoiceListener.isEnabled(this)
        val msgOk = HavenNotificationListener.isPermissionGranted(this)
        messageAccessRow.text = "Message access: " + if (msgOk) "Allowed" else "Tap to allow"
        messageAccessRow.setTextColor(if (msgOk) greenColor else titleColor)

        val notifOk = Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        notifRow.text = "Notifications: " + if (notifOk) "Allowed" else "Tap to allow"
        notifRow.setTextColor(if (notifOk) greenColor else titleColor)

        val batOk = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        batteryRow.text = "Battery limit: " + if (batOk) "Removed" else "Tap to remove"
        batteryRow.setTextColor(if (batOk) greenColor else titleColor)

        // Counts only tasks that still have a future alarm, so done and missed ones do not inflate it.
        val activeTasks = TaskStore.all(this).count { TaskScheduler.nextTriggerMillis(it) != null }
        tasksRow.text = "Tasks & reminders: $activeTasks active"
        tasksRow.setTextColor(if (activeTasks > 0) greenColor else titleColor)

        val wsOk = Settings.System.canWrite(this)
        writeSettingsRow.text = "Brightness / rotation: " + if (wsOk) "Allowed" else "Tap to allow"
        writeSettingsRow.setTextColor(if (wsOk) greenColor else titleColor)

        val dndOk = getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted
        dndAccessRow.text = "Do Not Disturb access: " + if (dndOk) "Allowed" else "Tap to allow"
        dndAccessRow.setTextColor(if (dndOk) greenColor else titleColor)

        val dataPerms = arrayOf(
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.READ_CALL_LOG,
            Manifest.permission.READ_SMS,
            Manifest.permission.SEND_SMS,
            Manifest.permission.READ_CALENDAR,
            Manifest.permission.WRITE_CALENDAR
        )
        val grantedCount = dataPerms.count { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
        dataPermsRow.text = "Data permissions (Contacts/SMS/Cal/Loc): $grantedCount/${dataPerms.size}"
        dataPermsRow.setTextColor(if (grantedCount == dataPerms.size) greenColor else titleColor)
    }

    private fun paramCell(name: String, initial: String, onChange: (String) -> Unit): Pair<View, EditText> {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = pillDrawable(innerColor, borderColor, dp(14))
        }
        box.addView(label(name, 12.5f, softColor))
        val edit = EditText(this).apply {
            setText(initial)
            setTextColor(greenColor)
            textSize = 15f
            background = null
            isSingleLine = true
            setPadding(0, dp(4), 0, 0)
            addTextChangedListener(simpleWatcher(onChange))
        }
        box.addView(edit, LinearLayout.LayoutParams(match, wrap))
        return box to edit
    }

    private fun toggleRow(title: String, desc: String, initial: Boolean, onToggle: (Boolean) -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, dp(12))
        }
        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        left.addView(label(title, 15f, titleColor))
        left.addView(label(desc, 12.5f, softColor))
        val sw = Switch(this).apply {
            isChecked = initial
            setOnCheckedChangeListener { _, checked -> onToggle(checked) }
        }
        row.addView(left, LinearLayout.LayoutParams(0, wrap, 1f))
        row.addView(sw, LinearLayout.LayoutParams(wrap, wrap))
        return row
    }

    private fun actionStatusRow(initial: String, onClick: () -> Unit) = TextView(this).apply {
        text = initial
        textSize = 14.5f
        setTextColor(titleColor)
        setPadding(dp(14), dp(12), dp(14), dp(12))
        background = pillDrawable(innerColor, borderColor, dp(12))
        layoutParams = LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(10) }
        setOnClickListener { onClick() }
    }

    private fun styleSelectPill(tv: TextView, selected: Boolean) {
        if (selected) {
            tv.setTextColor(greenColor)
            tv.background = pillDrawable(greenFillDark, greenColor, dp(14))
        } else {
            tv.setTextColor(titleColor)
            tv.background = pillDrawable(innerColor, borderColor, dp(14))
        }
    }

    private fun cardLayout() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(16), dp(16), dp(16))
        background = pillDrawable(cardColor, borderColor, dp(20))
    }

    private fun thinDivider() = View(this).apply {
        setBackgroundColor(Color.rgb(32, 32, 36))
        layoutParams = LinearLayout.LayoutParams(match, dp(1))
    }

    private fun label(text: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        this.text = text
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    private fun pillDrawable(fill: Int, stroke: Int, radiusPx: Int) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = radiusPx.toFloat()
        setStroke(dp(1), stroke)
    }

    private fun simpleWatcher(onChanged: (String) -> Unit) = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
            onChanged(s?.toString() ?: "")
        }
        override fun afterTextChanged(s: Editable?) {}
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    companion object {
        const val EXTRA_TAB = "extra_tab"
        const val TAB_TOOLS = 1
        const val KEY_VIBRATE_SECONDS = "vibrate_seconds"
        const val DEFAULT_VIBRATE_SECONDS = 3

        private const val DEFAULT_SYSTEM_PROMPT =
            "You are Haven, a helpful assistant running on a mobile device.\n" +
                "- For normal conversation or questions, reply in short, plain text.\n" +
                "- Only output a JSON action object when the user asks to control a device feature or check messages."
        private const val DEFAULT_STOP_SEQ = "<|endoftext|>"
    }
}

private class BackArrowIcon(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(236, 236, 240)
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()

    init {
        isClickable = true
        isFocusable = true
        contentDescription = "Back"
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val arm = 6.5f * density
        path.reset()
        path.moveTo(cx + arm, cy)
        path.lineTo(cx - arm, cy)
        path.moveTo(cx - arm + 4.5f * density, cy - 4.5f * density)
        path.lineTo(cx - arm, cy)
        path.lineTo(cx - arm + 4.5f * density, cy + 4.5f * density)
        canvas.drawPath(path, paint)
    }
}