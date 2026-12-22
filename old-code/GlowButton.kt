package com.haven.assistant

import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.os.SystemClock
import android.util.TypedValue
import android.view.View

// Dark pill button with a smooth traveling green edge glow and a centered chat-bubble icon + label.
class GlowButton(context: Context) : View(context) {

    var label: String = "Start Haven Assistant"
        set(value) {
            field = value
            contentDescription = value
            invalidate()
        }

    // Allows WelcomeActivity to keep the glow hidden during the 2s intro and fade it in smoothly.
    var glowAlpha: Float = 1f
        set(value) {
            field = value.coerceIn(0f, 1f)
            invalidate()
        }

    private val loopMs = 3500L
    private val density = resources.displayMetrics.density
    private val buttonHeight = 56f * density
    // Empty room around the pill so the outer blur glow is not clipped at the view edge.
    private val margin = 18f * density

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.25f * density
        color = Color.rgb(66, 66, 70)
    }

    private val outerGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 10f * density
        maskFilter = BlurMaskFilter(12f * density, BlurMaskFilter.Blur.NORMAL)
    }
    private val midGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4.5f * density
        maskFilter = BlurMaskFilter(5f * density, BlurMaskFilter.Blur.NORMAL)
    }
    private val coreLinePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.8f * density
    }

    private val textColor = Color.rgb(235, 235, 240)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textColor
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 16.5f, resources.displayMetrics)
        textAlign = Paint.Align.LEFT
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val iconStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textColor
        style = Paint.Style.STROKE
        strokeWidth = 1.8f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val iconDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textColor
        style = Paint.Style.FILL
    }

    private val pillRect = RectF()
    private val pillPath = Path()
    private val iconPath = Path()
    private val shaderMatrix = Matrix()
    private var sweepShader: SweepGradient? = null

    private val glowColors = intArrayOf(
        Color.argb(0, 110, 220, 140),
        Color.argb(18, 110, 220, 140),
        Color.argb(72, 110, 220, 140),
        Color.argb(165, 110, 220, 140),
        Color.argb(240, 110, 220, 140),
        Color.argb(255, 130, 235, 160),
        Color.argb(90, 110, 220, 140),
        Color.argb(0, 110, 220, 140),
        Color.argb(0, 110, 220, 140)
    )
    private val glowPositions = floatArrayOf(
        0.00f, 0.07f, 0.14f, 0.20f, 0.245f, 0.265f, 0.28f, 0.295f, 1.00f
    )

    init {
        // Makes it behave like a real button: taps, pressed state, and screen readers.
        isClickable = true
        isFocusable = true
        contentDescription = label
    }

    // Fixed height so the pill looks the same on every phone; width comes from the layout.
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = View.MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, (buttonHeight + 2f * margin).toInt())
    }

    // The path and gradient must be rebuilt whenever the size changes.
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        pillRect.set(margin, margin, w - margin, h - margin)
        val r = pillRect.height() / 2f
        pillPath.reset()
        pillPath.addRoundRect(pillRect, r, r, Path.Direction.CW)

        val shader = SweepGradient(pillRect.centerX(), pillRect.centerY(), glowColors, glowPositions)
        sweepShader = shader
        outerGlowPaint.shader = shader
        midGlowPaint.shader = shader
        coreLinePaint.shader = shader
    }

    override fun onDraw(canvas: Canvas) {
        fillPaint.color = if (isEnabled && isPressed) Color.rgb(40, 40, 44) else Color.rgb(22, 22, 24)
        canvas.drawPath(pillPath, fillPaint)
        canvas.drawPath(pillPath, borderPaint)

        if (glowAlpha > 0.01f) {
            drawTravelingGlow(canvas, (SystemClock.uptimeMillis() % loopMs) / loopMs.toFloat())
            postInvalidateOnAnimation()
        }
        drawIconAndLabel(canvas)
    }

    private fun drawTravelingGlow(canvas: Canvas, progress: Float) {
        val shader = sweepShader ?: return
        shaderMatrix.setRotate(progress * 360f, pillRect.centerX(), pillRect.centerY())
        shader.setLocalMatrix(shaderMatrix)

        outerGlowPaint.alpha = (95 * glowAlpha).toInt()
        canvas.drawPath(pillPath, outerGlowPaint)

        midGlowPaint.alpha = (160 * glowAlpha).toInt()
        canvas.drawPath(pillPath, midGlowPaint)

        coreLinePaint.alpha = (255 * glowAlpha).toInt()
        canvas.drawPath(pillPath, coreLinePaint)
    }

    private fun drawIconAndLabel(canvas: Canvas) {
        val contentAlpha = if (isEnabled) 255 else 165
        textPaint.alpha = contentAlpha
        iconStrokePaint.alpha = contentAlpha
        iconDotPaint.alpha = contentAlpha

        val iconW = 20f * density
        val iconH = 17f * density
        val gap = 10f * density
        val textW = textPaint.measureText(label)
        val totalW = iconW + gap + textW

        val startX = pillRect.centerX() - totalW / 2f
        val cy = pillRect.centerY()

        drawChatIcon(canvas, startX, cy - iconH / 2f, iconW, iconH)

        val fm = textPaint.fontMetrics
        val baseline = cy - (fm.ascent + fm.descent) / 2f
        canvas.drawText(label, startX + iconW + gap, baseline, textPaint)
    }

    private fun drawChatIcon(canvas: Canvas, left: Float, top: Float, w: Float, h: Float) {
        val bodyH = h * 0.78f
        val r = 3.5f * density
        val right = left + w
        val bottom = top + bodyH
        val tailTipX = left + w * 0.20f
        val tailTipY = top + h
        val tailStartX = left + w * 0.36f
        val tailEndX = left + w * 0.22f

        iconPath.reset()
        iconPath.moveTo(left + r, top)
        iconPath.lineTo(right - r, top)
        iconPath.quadTo(right, top, right, top + r)
        iconPath.lineTo(right, bottom - r)
        iconPath.quadTo(right, bottom, right - r, bottom)
        iconPath.lineTo(tailStartX, bottom)
        iconPath.lineTo(tailTipX, tailTipY)
        iconPath.lineTo(tailEndX, bottom)
        iconPath.lineTo(left + r, bottom)
        iconPath.quadTo(left, bottom, left, bottom - r)
        iconPath.lineTo(left, top + r)
        iconPath.quadTo(left, top, left + r, top)
        iconPath.close()
        canvas.drawPath(iconPath, iconStrokePaint)

        val dotY = top + bodyH / 2f
        val dotR = 1.25f * density
        val cx = left + w / 2f
        val dotSpacing = 4.4f * density
        canvas.drawCircle(cx - dotSpacing, dotY, dotR, iconDotPaint)
        canvas.drawCircle(cx, dotY, dotR, iconDotPaint)
        canvas.drawCircle(cx + dotSpacing, dotY, dotR, iconDotPaint)
    }
}