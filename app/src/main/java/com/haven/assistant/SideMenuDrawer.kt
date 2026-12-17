package com.haven.assistant

import android.content.Context
import android.content.Intent
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.SystemClock
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlin.math.cos
import kotlin.math.sin

// Full-height side menu drawer styled to match Haven Assistant, with permanent "Haven Assistant's history" and saved chat threads.
class SideMenuDrawer(context: Context) : FrameLayout(context) {

    var onClose: (() -> Unit)? = null
    var onNewChat: (() -> Unit)? = null
    var onSelectHavenHistory: (() -> Unit)? = null
    var onSelectSession: ((String) -> Unit)? = null
    var onOpenSettings: (() -> Unit)? = null
    var onOpenTasks: (() -> Unit)? = null
    var onClearCache: (() -> Unit)? = null

    private val bgColor = Color.rgb(10, 10, 10)
    private val cardColor = Color.rgb(22, 22, 24)
    private val badgeColor = Color.rgb(24, 24, 26)
    private val borderColor = Color.rgb(40, 40, 46)
    private val dividerColor = Color.rgb(31, 31, 36)
    private val titleColor = Color.rgb(236, 236, 240)
    private val softColor = Color.rgb(142, 142, 148)
    private val greenColor = Color.rgb(110, 220, 140)

    private val match = ViewGroup.LayoutParams.MATCH_PARENT
    private val wrap = ViewGroup.LayoutParams.WRAP_CONTENT

    private lateinit var shimmerHistoryTitle: GreenShimmerTextView
    private lateinit var historyListContainer: LinearLayout
    private lateinit var recentHeader: TextView
    private var sessionsList: List<ChatSession> = emptyList()
    private var activeSessionId: String? = null
    private var searchQuery: String = ""

    init {
        setBackgroundColor(bgColor)
        isClickable = true
        isFocusable = true
        buildUi()
    }

    fun setShimmerActive(active: Boolean) {
        shimmerHistoryTitle.setShimmerActive(active)
    }

    fun setSessions(sessions: List<ChatSession>, activeId: String? = null) {
        sessionsList = sessions
        activeSessionId = activeId
        renderHistoryItems()
    }

    private fun buildUi() {
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(24))
        }

        content.addView(buildTopActionRow(), LinearLayout.LayoutParams(match, wrap))

        // Horizontal divider below the top action row.
        val divider = View(context).apply { setBackgroundColor(dividerColor) }
        val divParams = LinearLayout.LayoutParams(match, dp(1))
        divParams.topMargin = dp(14)
        divParams.bottomMargin = dp(14)
        content.addView(divider, divParams)

        // Permanent "Haven Assistant's history" row with moving green glow.
        content.addView(buildPermanentHistoryRow(), LinearLayout.LayoutParams(match, wrap))

        recentHeader = TextView(context).apply {
            text = "Recent"
            textSize = 14f
            setTextColor(softColor)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(4), dp(14), dp(4), dp(6))
        }
        content.addView(recentHeader, LinearLayout.LayoutParams(match, wrap))

        historyListContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        content.addView(historyListContainer, LinearLayout.LayoutParams(match, wrap))

        // Hardware Status card.
        val hwCard = buildHardwareCard()
        val hwParams = LinearLayout.LayoutParams(match, wrap)
        hwParams.topMargin = dp(14)
        content.addView(hwCard, hwParams)

        // Preferences section.
        val prefTitle = TextView(context).apply {
            text = "Preferences"
            textSize = 17f
            setTextColor(titleColor)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(4), dp(20), dp(4), dp(10))
        }
        content.addView(prefTitle, LinearLayout.LayoutParams(match, wrap))

        content.addView(buildPreferenceRow(PrefIconType.SETTINGS, "Settings") {
            onOpenSettings?.invoke()
        })
        content.addView(buildPreferenceRow(PrefIconType.TASKS, "Tasks") {
            onOpenTasks?.invoke()
        })
        content.addView(buildPreferenceRow(PrefIconType.MODEL, "Model management") {
            onClose?.invoke()
            context.startActivity(Intent(context, ModelManagementActivity::class.java))
        })
        content.addView(buildPreferenceRow(PrefIconType.PRIVACY, "Privacy & local data") {
            toast("100% on-device • Local storage only")
        })
        content.addView(buildPreferenceRow(PrefIconType.STORAGE, "Storage & cache") {
            onClearCache?.invoke()
            toast("Saved chats cleared")
        })
        content.addView(buildPreferenceRow(PrefIconType.ABOUT, "About Haven") {
            toast("Haven Assistant • On-device")
        })

        val scroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            addView(content, LayoutParams(match, wrap))
        }
        addView(scroll, LayoutParams(match, match))
    }

    private fun buildTopActionRow(): View {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val newChatPill = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(16), dp(10))
            background = pillDrawable(Color.rgb(234, 234, 240), Color.rgb(234, 234, 240), dp(999))
            setOnClickListener { onNewChat?.invoke() }
        }
        newChatPill.addView(PencilIcon(context), LinearLayout.LayoutParams(dp(16), dp(16)))
        val newChatLabel = TextView(context).apply {
            text = "New chat"
            textSize = 14.5f
            setTextColor(Color.rgb(12, 12, 14))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        val labelParams = LinearLayout.LayoutParams(wrap, wrap)
        labelParams.leftMargin = dp(8)
        newChatPill.addView(newChatLabel, labelParams)
        row.addView(newChatPill, LinearLayout.LayoutParams(wrap, wrap))

        val searchBox = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(4), dp(12), dp(4))
            background = pillDrawable(badgeColor, borderColor, dp(999))
        }
        searchBox.addView(SearchGlassIcon(context), LinearLayout.LayoutParams(dp(16), dp(16)))
        val searchField = EditText(context).apply {
            hint = "Search"
            setHintTextColor(softColor)
            setTextColor(titleColor)
            textSize = 14.5f
            background = null
            isSingleLine = true
            setPadding(dp(8), dp(6), dp(4), dp(6))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    searchQuery = s?.toString()?.trim().orEmpty()
                    renderHistoryItems()
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        searchBox.addView(searchField, LinearLayout.LayoutParams(0, wrap, 1f))
        val searchParams = LinearLayout.LayoutParams(0, wrap, 1f)
        searchParams.leftMargin = dp(10)
        searchParams.rightMargin = dp(6)
        row.addView(searchBox, searchParams)

        val closeBtn = CloseCrossIcon(context).apply {
            setOnClickListener { onClose?.invoke() }
        }
        row.addView(closeBtn, LinearLayout.LayoutParams(dp(40), dp(40)))
        return row
    }

    private fun buildPermanentHistoryRow(): View {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = pillDrawable(Color.rgb(18, 24, 20), Color.rgb(38, 62, 46), dp(14))
            setOnClickListener { onSelectHavenHistory?.invoke() }
        }

        val dot = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(greenColor)
            }
        }
        val dotParams = LinearLayout.LayoutParams(dp(8), dp(8))
        dotParams.rightMargin = dp(12)
        row.addView(dot, dotParams)

        shimmerHistoryTitle = GreenShimmerTextView(context, "Haven Assistant's history")
        row.addView(shimmerHistoryTitle, LinearLayout.LayoutParams(0, wrap, 1f))
        return row
    }

    private fun renderHistoryItems() {
        historyListContainer.removeAllViews()
        val filtered = if (searchQuery.isEmpty()) {
            sessionsList
        } else {
            sessionsList.filter { it.title.contains(searchQuery, ignoreCase = true) }
        }

        recentHeader.visibility = if (filtered.isEmpty()) View.GONE else View.VISIBLE
        for (session in filtered) {
            val isSelected = session.id == activeSessionId
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(10), dp(10), dp(10))
                if (isSelected) {
                    background = pillDrawable(Color.rgb(24, 24, 28), Color.rgb(46, 46, 54), dp(12))
                }
                setOnClickListener { onSelectSession?.invoke(session.id) }
            }
            val dot = View(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(if (isSelected) greenColor else Color.rgb(120, 148, 220))
                }
            }
            val dotParams = LinearLayout.LayoutParams(dp(7), dp(7))
            dotParams.rightMargin = dp(12)
            row.addView(dot, dotParams)

            val label = TextView(context).apply {
                text = session.title
                textSize = 15f
                setTextColor(titleColor)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            row.addView(label, LinearLayout.LayoutParams(0, wrap, 1f))
            historyListContainer.addView(row, LinearLayout.LayoutParams(match, wrap))
        }
    }

    private fun buildHardwareCard(): View {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = pillDrawable(cardColor, borderColor, dp(18))
        }

        val header = TextView(context).apply {
            text = "Hardware Status"
            textSize = 16f
            setTextColor(titleColor)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        val headerParams = LinearLayout.LayoutParams(match, wrap)
        headerParams.bottomMargin = dp(10)
        card.addView(header, headerParams)

        val soc = Build.SOC_MODEL.takeIf { it.isNotBlank() && it != Build.UNKNOWN } ?: Build.HARDWARE
        val abi = Build.SUPPORTED_ABIS.firstOrNull()?.uppercase() ?: "ARM64"
        val cores = "${Runtime.getRuntime().availableProcessors()} cores"

        card.addView(statusRow("CPU", soc))
        card.addView(statusRow("Instruction Set", abi))
        card.addView(statusRow("Threading", cores))
        return card
    }

    private fun statusRow(label: String, value: String): View {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(6))
        }
        val left = TextView(context).apply {
            text = label
            textSize = 14f
            setTextColor(softColor)
        }
        val right = TextView(context).apply {
            text = value
            textSize = 14f
            setTextColor(titleColor)
            gravity = Gravity.END
        }
        row.addView(left, LinearLayout.LayoutParams(0, wrap, 1f))
        row.addView(right, LinearLayout.LayoutParams(wrap, wrap))
        return row
    }

    private fun buildPreferenceRow(type: PrefIconType, label: String, onClick: () -> Unit): View {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(8), dp(4), dp(8))
            setOnClickListener { onClick() }
        }

        val badge = FrameLayout(context).apply {
            background = pillDrawable(badgeColor, borderColor, dp(12))
        }
        badge.addView(PrefVectorIcon(context, type), LayoutParams(dp(20), dp(20), Gravity.CENTER))
        val badgeParams = LinearLayout.LayoutParams(dp(40), dp(40))
        badgeParams.rightMargin = dp(14)
        row.addView(badge, badgeParams)

        val text = TextView(context).apply {
            text = label
            textSize = 15.5f
            setTextColor(titleColor)
        }
        row.addView(text, LinearLayout.LayoutParams(0, wrap, 1f))
        return row
    }

    private fun pillDrawable(fill: Int, stroke: Int, radiusPx: Int) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = radiusPx.toFloat()
        setStroke(dp(1), stroke)
    }

    private fun toast(message: String) {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()
}

// Draws "Haven Assistant's history" with a glowing green highlight sweeping smoothly from H to y, matching GlowButton.
private class GreenShimmerTextView(context: Context, private val label: String) : View(context) {

    private val density = resources.displayMetrics.density
    private val loopMs = 2600L
    private var active = false

    private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(216, 220, 226)
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 15.5f, resources.displayMetrics)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val shimmerPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        textSize = basePaint.textSize
        typeface = basePaint.typeface
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        textSize = basePaint.textSize
        typeface = basePaint.typeface
        maskFilter = BlurMaskFilter(5f * density, BlurMaskFilter.Blur.NORMAL)
    }

    private var textWidth = 0f
    private var shimmerGradient: LinearGradient? = null
    private val shaderMatrix = Matrix()

    private val glowColors = intArrayOf(
        Color.argb(0, 110, 220, 140),
        Color.argb(145, 110, 220, 140),
        Color.argb(255, 130, 235, 160),
        Color.argb(145, 110, 220, 140),
        Color.argb(0, 110, 220, 140)
    )
    private val glowStops = floatArrayOf(0f, 0.30f, 0.50f, 0.70f, 1f)

    fun setShimmerActive(isActive: Boolean) {
        if (active == isActive) return
        active = isActive
        if (active) invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val fm = basePaint.fontMetrics
        val h = (fm.descent - fm.ascent + 6f * density).toInt()
        val w = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, h)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        textWidth = basePaint.measureText(label)
        val bandWidth = (textWidth * 0.42f).coerceAtLeast(48f * density)
        val grad = LinearGradient(0f, 0f, bandWidth, 0f, glowColors, glowStops, Shader.TileMode.CLAMP)
        shimmerGradient = grad
        shimmerPaint.shader = grad
        glowPaint.shader = grad
    }

    override fun onDraw(canvas: Canvas) {
        val fm = basePaint.fontMetrics
        val baseline = height / 2f - (fm.ascent + fm.descent) / 2f

        canvas.drawText(label, 0f, baseline, basePaint)

        val grad = shimmerGradient ?: return
        if (!active) return

        val bandWidth = (textWidth * 0.42f).coerceAtLeast(48f * density)
        val progress = (SystemClock.uptimeMillis() % loopMs) / loopMs.toFloat()
        val offsetX = -bandWidth + progress * (textWidth + bandWidth * 2f)
        shaderMatrix.setTranslate(offsetX, 0f)
        grad.setLocalMatrix(shaderMatrix)

        canvas.drawText(label, 0f, baseline, glowPaint)
        canvas.drawText(label, 0f, baseline, shimmerPaint)

        postInvalidateOnAnimation()
    }
}

private enum class PrefIconType { SETTINGS, TASKS, MODEL, PRIVACY, STORAGE, ABOUT }

private class PrefVectorIcon(context: Context, private val type: PrefIconType) : View(context) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(220, 220, 226)
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()
    private val rect = RectF()

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = minOf(width, height) * 0.36f
        when (type) {
            PrefIconType.SETTINGS -> {
                canvas.drawCircle(cx, cy, r * 0.42f, paint)
                for (i in 0 until 6) {
                    val a = Math.toRadians((i * 60).toDouble())
                    canvas.drawLine(
                        cx + (r * 0.68f * cos(a)).toFloat(),
                        cy + (r * 0.68f * sin(a)).toFloat(),
                        cx + (r * 1.02f * cos(a)).toFloat(),
                        cy + (r * 1.02f * sin(a)).toFloat(),
                        paint
                    )
                }
            }
            PrefIconType.TASKS -> {
                rect.set(cx - r * 0.95f, cy - r * 0.95f, cx + r * 0.95f, cy + r * 0.95f)
                canvas.drawRoundRect(rect, 2.5f * density, 2.5f * density, paint)
                path.reset()
                path.moveTo(cx - r * 0.45f, cy + r * 0.02f)
                path.lineTo(cx - r * 0.1f, cy + r * 0.38f)
                path.lineTo(cx + r * 0.5f, cy - r * 0.38f)
                canvas.drawPath(path, paint)
            }
            PrefIconType.MODEL -> {
                rect.set(cx - r * 0.65f, cy - r * 0.65f, cx + r * 0.65f, cy + r * 0.65f)
                canvas.drawRoundRect(rect, 2.5f * density, 2.5f * density, paint)
                val p = r * 0.32f
                canvas.drawLine(cx - p, cy - r * 0.65f, cx - p, cy - r, paint)
                canvas.drawLine(cx + p, cy - r * 0.65f, cx + p, cy - r, paint)
                canvas.drawLine(cx - p, cy + r * 0.65f, cx - p, cy + r, paint)
                canvas.drawLine(cx + p, cy + r * 0.65f, cx + p, cy + r, paint)
                canvas.drawLine(cx - r * 0.65f, cy - p, cx - r, cy - p, paint)
                canvas.drawLine(cx - r * 0.65f, cy + p, cx - r, cy + p, paint)
                canvas.drawLine(cx + r * 0.65f, cy - p, cx + r, cy - p, paint)
                canvas.drawLine(cx + r * 0.65f, cy + p, cx + r, cy + p, paint)
            }
            PrefIconType.PRIVACY -> {
                path.reset()
                path.moveTo(cx, cy - r)
                path.lineTo(cx + r * 0.85f, cy - r * 0.55f)
                path.lineTo(cx + r * 0.85f, cy + r * 0.1f)
                path.quadTo(cx + r * 0.75f, cy + r * 0.75f, cx, cy + r)
                path.quadTo(cx - r * 0.75f, cy + r * 0.75f, cx - r * 0.85f, cy + r * 0.1f)
                path.lineTo(cx - r * 0.85f, cy - r * 0.55f)
                path.close()
                canvas.drawPath(path, paint)
            }
            PrefIconType.STORAGE -> {
                val w = r * 0.9f
                val h = r * 0.45f
                canvas.drawLine(cx - w, cy - h, cx + w, cy - h, paint)
                canvas.drawLine(cx - w, cy, cx + w, cy, paint)
                canvas.drawLine(cx - w, cy + h, cx + w, cy + h, paint)
            }
            PrefIconType.ABOUT -> {
                canvas.drawCircle(cx, cy, r * 0.95f, paint)
                canvas.drawLine(cx, cy - r * 0.1f, cx, cy + r * 0.45f, paint)
                canvas.drawPoint(cx, cy - r * 0.42f, paint)
            }
        }
    }
}

private class PencilIcon(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(16, 16, 18)
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        path.reset()
        path.moveTo(w * 0.2f, h * 0.8f)
        path.lineTo(w * 0.26f, h * 0.58f)
        path.lineTo(w * 0.72f, h * 0.14f)
        path.lineTo(w * 0.86f, h * 0.28f)
        path.lineTo(w * 0.40f, h * 0.74f)
        path.close()
        canvas.drawPath(path, paint)
    }
}

private class SearchGlassIcon(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(150, 150, 158)
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
        strokeCap = Paint.Cap.ROUND
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width * 0.43f
        val cy = height * 0.43f
        val r = minOf(width, height) * 0.27f
        canvas.drawCircle(cx, cy, r, paint)
        canvas.drawLine(cx + r * 0.72f, cy + r * 0.72f, width * 0.84f, height * 0.84f, paint)
    }
}

private class CloseCrossIcon(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(225, 225, 232)
        strokeWidth = 1.9f * density
        strokeCap = Paint.Cap.ROUND
    }

    init {
        isClickable = true
        isFocusable = true
        contentDescription = "Close menu"
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val d = 6.5f * density
        canvas.drawLine(cx - d, cy - d, cx + d, cy + d, paint)
        canvas.drawLine(cx + d, cy - d, cx - d, cy + d, paint)
    }
}
