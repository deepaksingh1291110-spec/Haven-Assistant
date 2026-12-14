package com.haven.assistant

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView

// First screen after the splash: robot, Start button and a small menu. Built in code like MainActivity.
class WelcomeActivity : Activity() {

    private val screenColor = Color.rgb(10, 10, 10)
    private val titleColor = Color.rgb(232, 232, 238)
    private val softColor = Color.rgb(142, 142, 148)
    private val match = ViewGroup.LayoutParams.MATCH_PARENT
    private val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
    private var menuPopup: PopupWindow? = null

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
        setContentView(root)
    }

    // A popup left open when the screen closes would leak its window.
    override fun onPause() {
        menuPopup?.dismiss()
        super.onPause()
    }

    private fun buildHeader(): View {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(dp(20), dp(12), dp(8), dp(12))

        row.addView(RobotView(this, true), LinearLayout.LayoutParams(dp(52), wrap))

        val names = LinearLayout(this)
        names.orientation = LinearLayout.VERTICAL
        names.addView(label("Haven", 22f, titleColor))
        names.addView(label("Assistant", 15f, softColor))
        val namesParams = LinearLayout.LayoutParams(0, wrap, 1f)
        namesParams.leftMargin = dp(12)
        row.addView(names, namesParams)

        val menu = MenuIcon(this)
        menu.setOnClickListener { showMenu(menu) }
        row.addView(menu, LinearLayout.LayoutParams(dp(48), dp(48)))
        return row
    }

    private fun buildCenter(): View {
        val column = LinearLayout(this)
        column.orientation = LinearLayout.VERTICAL
        column.gravity = Gravity.CENTER
        // Top padding keeps the content clear of the header.
        column.setPadding(0, dp(72), 0, dp(72))

        val robotWidth = (resources.displayMetrics.widthPixels * 0.66f).toInt()
        column.addView(RobotView(this), LinearLayout.LayoutParams(robotWidth, wrap))

        val title = label("Start Haven\nAssistant", 36f, titleColor)
        title.gravity = Gravity.CENTER
        val titleParams = LinearLayout.LayoutParams(wrap, wrap)
        titleParams.topMargin = dp(24)
        column.addView(title, titleParams)

        val subtitle = label("100% on-device \u2022 Tap to start", 16f, softColor)
        subtitle.typeface = Typeface.DEFAULT
        subtitle.gravity = Gravity.CENTER
        val subtitleParams = LinearLayout.LayoutParams(wrap, wrap)
        subtitleParams.topMargin = dp(12)
        column.addView(subtitle, subtitleParams)

        // The button view keeps an 18dp margin for its glow, so 6dp here puts the pill edge at 24dp.
        val start = GlowButton(this)
        start.setOnClickListener { startAssistant() }
        val startParams = LinearLayout.LayoutParams(match, wrap)
        startParams.topMargin = dp(10)
        startParams.leftMargin = dp(6)
        startParams.rightMargin = dp(6)
        column.addView(start, startParams)
        return column
    }

    // Start means start: it saves the ON setting and runs the service, the same as the switch on MainActivity.
    private fun startAssistant() {
        Prefs.setEnabled(this, true)
        AssistantService.start(this)
        openMain()
    }

    // Closes this screen so Back from MainActivity leaves the app instead of returning here.
    private fun openMain() {
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }

    private fun showMenu(anchor: View) {
        val item = TextView(this)
        item.text = "Assistant settings"
        item.textSize = 16f
        item.setTextColor(titleColor)
        item.setPadding(dp(20), dp(14), dp(20), dp(14))
        item.setOnClickListener {
            menuPopup?.dismiss()
            openMain()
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

// Faint curved hill in the bottom right corner, like the one in the original design.
private class WaveView(context: Context) : View(context) {

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * resources.displayMetrics.density
    }
    private val edge = Path()
    private val hill = Path()

    // The shape depends on the screen size, so it is rebuilt here; the left side fades in to avoid a hard start.
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val wf = w.toFloat()
        val hf = h.toFloat()

        edge.reset()
        edge.moveTo(wf * 0.28f, hf * 0.835f)
        edge.cubicTo(wf * 0.50f, hf * 0.800f, wf * 0.74f, hf * 0.762f, wf, hf * 0.782f)

        hill.set(edge)
        hill.lineTo(wf, hf)
        hill.lineTo(wf * 0.28f, hf)
        hill.close()

        fillPaint.shader = LinearGradient(
            wf * 0.28f, 0f, wf * 0.80f, 0f,
            Color.argb(0, 20, 20, 20), Color.argb(255, 20, 20, 20), Shader.TileMode.CLAMP
        )
        linePaint.shader = LinearGradient(
            wf * 0.28f, 0f, wf * 0.80f, 0f,
            Color.argb(0, 52, 52, 52), Color.argb(255, 52, 52, 52), Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawPath(hill, fillPaint)
        canvas.drawPath(edge, linePaint)
    }
}

// Three horizontal lines; drawn by hand so no icon file is needed.
private class MenuIcon(context: Context) : View(context) {

    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        strokeWidth = 2.5f * density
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
        val half = 11f * density
        val gap = 7f * density
        for (i in -1..1) {
            canvas.drawLine(cx - half, cy + i * gap, cx + half, cy + i * gap, paint)
        }
    }
}
