package com.haven.assistant

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView

// Launcher screen: starts calm for 2s ("Starting Haven Assistant..."), then wakes up and routes to ChatActivity.
class WelcomeActivity : Activity() {

    private val screenColor = Color.rgb(10, 10, 10)
    private val titleColor = Color.rgb(236, 236, 240)
    private val softColor = Color.rgb(142, 142, 148)
    private val match = ViewGroup.LayoutParams.MATCH_PARENT
    private val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
    private var menuPopup: PopupWindow? = null

    private lateinit var subtitleView: TextView
    private lateinit var startButton: GlowButton
    private lateinit var menuButton: MenuIcon
    private val handler = Handler(Looper.getMainLooper())
    private var glowAnimator: ValueAnimator? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // The header is added last so it sits on top of the centre column and its taps are not blocked.
        val content = FrameLayout(this)
        content.addView(buildCenter(), FrameLayout.LayoutParams(match, match))
        content.addView(buildHeader(), FrameLayout.LayoutParams(match, wrap, Gravity.TOP))

        // The wave lives outside the padded content so it can reach the real screen edges.
        val root = FrameLayout(this)
        root.setBackgroundColor(screenColor)
        root.addView(WaveView(this), FrameLayout.LayoutParams(match, match))
        root.addView(content, FrameLayout.LayoutParams(match, match))

        // Same trick as MainActivity: Android 15 draws apps behind the system bars.
        root.setOnApplyWindowInsetsListener { _, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars())
            content.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        // Smooth fade-in from the black Theme.Splash cold-start window.
        root.alpha = 0f
        setContentView(root)
        root.animate().alpha(1f).setDuration(220L).start()

        scheduleWakeUp()
    }

    // A popup left open when the screen closes would leak its window.
    override fun onPause() {
        menuPopup?.dismiss()
        super.onPause()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        glowAnimator?.cancel()
        super.onDestroy()
    }

    private fun scheduleWakeUp() {
        handler.postDelayed({
            subtitleView.text = "100% on-device \u2022 Tap to start"
            startButton.label = "Start Haven Assistant"
            startButton.isEnabled = true
            menuButton.isEnabled = true
            menuButton.animate().alpha(1f).setDuration(300L).start()

            glowAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 450L
                addUpdateListener { startButton.glowAlpha = it.animatedValue as Float }
                start()
            }
        }, 2000L)
    }

    private fun buildHeader(): View {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(dp(20), dp(14), dp(10), dp(12))

        row.addView(RobotView(this, true), LinearLayout.LayoutParams(dp(46), wrap))

        val names = LinearLayout(this)
        names.orientation = LinearLayout.VERTICAL
        names.addView(label("Haven", 20f, titleColor))
        val sub = label("Assistant", 14f, softColor)
        sub.typeface = Typeface.DEFAULT
        names.addView(sub)
        val namesParams = LinearLayout.LayoutParams(0, wrap, 1f)
        namesParams.leftMargin = dp(12)
        row.addView(names, namesParams)

        menuButton = MenuIcon(this).apply {
            alpha = 0f
            isEnabled = false
            setOnClickListener { showMenu(this) }
        }
        row.addView(menuButton, LinearLayout.LayoutParams(dp(48), dp(48)))
        return row
    }

    private fun buildCenter(): View {
        val column = LinearLayout(this)
        column.orientation = LinearLayout.VERTICAL
        column.gravity = Gravity.CENTER
        // Top padding keeps the content clear of the header.
        column.setPadding(0, dp(64), 0, dp(72))

        val robotWidth = (resources.displayMetrics.widthPixels * 0.62f).toInt()
        column.addView(RobotView(this), LinearLayout.LayoutParams(robotWidth, wrap))

        val title = label("Start Haven\nAssistant", 34f, titleColor)
        title.gravity = Gravity.CENTER
        title.setLineSpacing(0f, 0.94f)
        val titleParams = LinearLayout.LayoutParams(wrap, wrap)
        titleParams.topMargin = dp(20)
        column.addView(title, titleParams)

        subtitleView = label("100% on-device", 15.5f, softColor).apply {
            typeface = Typeface.DEFAULT
            gravity = Gravity.CENTER
        }
        val subtitleParams = LinearLayout.LayoutParams(wrap, wrap)
        subtitleParams.topMargin = dp(12)
        column.addView(subtitleView, subtitleParams)

        // Starts in calm 2s intro mode before becoming clickable with the traveling green glow.
        startButton = GlowButton(this).apply {
            label = "Starting Haven Assistant..."
            isEnabled = false
            glowAlpha = 0f
            setOnClickListener { startAssistant() }
        }
        val startParams = LinearLayout.LayoutParams(match, wrap)
        startParams.topMargin = dp(16)
        startParams.leftMargin = dp(6)
        startParams.rightMargin = dp(6)
        column.addView(startButton, startParams)
        return column
    }

    // Start means start: it saves the ON setting, starts the service, and opens ChatActivity.
    private fun startAssistant() {
        Prefs.setEnabled(this, true)
        AssistantService.start(this)
        startActivity(Intent(this, ChatActivity::class.java))
        finish()
    }

    private fun openSettings() {
        startActivity(
            Intent(this, SettingsActivity::class.java)
                .putExtra(SettingsActivity.EXTRA_TAB, SettingsActivity.TAB_TOOLS)
        )
    }

    private fun showMenu(anchor: View) {
        val item = TextView(this)
        item.text = "Assistant settings"
        item.textSize = 16f
        item.setTextColor(titleColor)
        item.setPadding(dp(20), dp(14), dp(20), dp(14))
        item.setOnClickListener {
            menuPopup?.dismiss()
            openSettings()
        }

        val box = LinearLayout(this)
        val shape = GradientDrawable()
        shape.setColor(Color.rgb(30, 30, 32))
        shape.cornerRadius = dp(14).toFloat()
        shape.setStroke(dp(1), Color.rgb(62, 62, 62))
        box.background = shape
        box.addView(item)

        val popup = PopupWindow(box, wrap, wrap, true)
        popup.elevation = dp(8).toFloat()
        // A background must be set, or tapping outside will not close the popup.
        popup.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        popup.showAsDropDown(anchor, 0, 0, Gravity.END)
        menuPopup = popup
    }

    private fun label(value: String, size: Float, color: Int) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()
}

// Smooth dithered hill in the bottom-right corner, matching the atmospheric wave in the original design.
private class WaveView(context: Context) : View(context) {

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

// Three crisp horizontal lines; drawn by hand so no icon file is needed.
private class MenuIcon(context: Context) : View(context) {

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

    // The dimming on press needs a redraw, which View does not always trigger by itself.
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