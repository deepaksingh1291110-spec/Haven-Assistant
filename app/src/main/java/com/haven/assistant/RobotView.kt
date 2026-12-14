package com.haven.assistant

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import kotlin.math.abs
import kotlin.math.min

// Draws the robot with shapes so the eyes can blink; compact = head only, for the small header logo.
class RobotView(context: Context, private val compact: Boolean = false) : View(context) {

    // Drawing coordinates are a fixed 500 x 280 design that gets scaled to fit the view.
    private val area = if (compact) RectF(108f, 12f, 392f, 248f) else RectF(0f, 0f, 500f, 280f)

    private val green = Color.rgb(110, 220, 140)
    private val blinkPeriod = 4200L
    private val blinkLength = 200L

    private val earPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL_AND_STROKE
        strokeWidth = 6f
        strokeJoin = Paint.Join.ROUND
        color = Color.rgb(72, 74, 78)
    }
    private val shellPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(
            0f, 25f, 0f, 241f,
            Color.rgb(238, 238, 240), Color.rgb(148, 148, 154), Shader.TileMode.CLAMP
        )
    }
    private val cupPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(
            0f, 100f, 0f, 185f,
            Color.rgb(224, 224, 226), Color.rgb(165, 165, 171), Shader.TileMode.CLAMP
        )
    }
    private val visorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(9, 9, 10) }
    private val visorRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 5f
        color = Color.rgb(84, 84, 90)
    }
    private val eyePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = green }
    private val sparklePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = green }

    // The ring fades toward its back edge so the robot looks like it floats above it.
    private val ringShader = LinearGradient(
        0f, 104f, 0f, 262f,
        intArrayOf(Color.argb(50, 110, 220, 140), Color.argb(220, 110, 220, 140), Color.argb(255, 110, 220, 140)),
        floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP
    )
    private val ringGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 11f
        shader = ringShader
        alpha = 45
    }
    private val ringLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f
        shader = ringShader
    }

    private val rect = RectF()
    private val path = Path()

    // Keeps the robot's shape the same on every screen width.
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = View.MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, (w * area.height() / area.width()).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        val s = min(width / area.width(), height / area.height())
        val dx = (width - area.width() * s) / 2f - area.left * s
        val dy = (height - area.height() * s) / 2f - area.top * s
        canvas.save()
        canvas.translate(dx, dy)
        canvas.scale(s, s)

        val now = SystemClock.uptimeMillis()
        if (!compact) {
            drawRing(canvas)
            drawSparkles(canvas)
        }
        drawBody(canvas)
        drawFace(canvas, eyeOpenness(now))

        canvas.restore()
        scheduleNextFrame(now)
    }

    // Redraw fast only during a blink and sleep otherwise, to save battery.
    private fun scheduleNextFrame(now: Long) {
        val p = now % blinkPeriod
        if (p < blinkLength) postInvalidateOnAnimation() else postInvalidateDelayed(blinkPeriod - p)
    }

    // 1 = eyes open, 0 = closed; one quick blink at the start of every period.
    private fun eyeOpenness(now: Long): Float {
        val p = (now % blinkPeriod).toFloat()
        val half = blinkLength / 2f
        return if (p < blinkLength) abs(p - half) / half else 1f
    }

    private fun drawRing(canvas: Canvas) {
        rect.set(3f, 104f, 497f, 262f)
        canvas.drawOval(rect, ringGlowPaint)
        canvas.drawOval(rect, ringLinePaint)
    }

    private fun drawSparkles(canvas: Canvas) {
        sparklePaint.alpha = 220
        drawSparkle(canvas, 47f, 78f, 9f)
        drawSparkle(canvas, 456f, 73f, 9f)
        sparklePaint.alpha = 120
        canvas.drawCircle(75f, 115f, 1.6f, sparklePaint)
        canvas.drawCircle(60f, 178f, 1.6f, sparklePaint)
        canvas.drawCircle(424f, 110f, 1.6f, sparklePaint)
        canvas.drawCircle(434f, 178f, 1.6f, sparklePaint)
    }

    // A four-point star made from straight lines is enough at this size.
    private fun drawSparkle(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        val k = r * 0.22f
        path.reset()
        path.moveTo(cx, cy - r)
        path.lineTo(cx + k, cy - k)
        path.lineTo(cx + r, cy)
        path.lineTo(cx + k, cy + k)
        path.lineTo(cx, cy + r)
        path.lineTo(cx - k, cy + k)
        path.lineTo(cx - r, cy)
        path.lineTo(cx - k, cy - k)
        path.close()
        canvas.drawPath(path, sparklePaint)
    }

    // Ears and headphones go first so the helmet overlaps their edges.
    private fun drawBody(canvas: Canvas) {
        drawEar(canvas, 142f, 72f, 147f, 24f, 186f, 46f)
        drawEar(canvas, 358f, 72f, 353f, 24f, 314f, 46f)

        rect.set(116f, 100f, 140f, 185f)
        canvas.drawRoundRect(rect, 12f, 12f, cupPaint)
        rect.set(360f, 100f, 384f, 185f)
        canvas.drawRoundRect(rect, 12f, 12f, cupPaint)

        rect.set(137f, 25f, 363f, 241f)
        canvas.drawRoundRect(rect, 88f, 88f, shellPaint)
    }

    private fun drawEar(canvas: Canvas, x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) {
        path.reset()
        path.moveTo(x1, y1)
        path.lineTo(x2, y2)
        path.lineTo(x3, y3)
        path.close()
        canvas.drawPath(path, earPaint)
    }

    private fun drawFace(canvas: Canvas, open: Float) {
        rect.set(155f, 85f, 345f, 205f)
        canvas.drawRoundRect(rect, 56f, 56f, visorPaint)
        canvas.drawRoundRect(rect, 56f, 56f, visorRimPaint)

        drawEye(canvas, 204f, open)
        drawEye(canvas, 296f, open)

        eyePaint.alpha = 255
        rect.set(236f, 168f, 264f, 174.5f)
        canvas.drawRoundRect(rect, 3.25f, 3.25f, eyePaint)
    }

    // The eye squashes vertically to blink, with a soft halo behind it.
    private fun drawEye(canvas: Canvas, cx: Float, open: Float) {
        val r = 17f
        val h = maxOf(r * open, 2f)
        val glow = 9f * maxOf(open, 0.25f)

        eyePaint.alpha = 45
        rect.set(cx - r - glow, 143f - h - glow, cx + r + glow, 143f + h + glow)
        canvas.drawOval(rect, eyePaint)

        eyePaint.alpha = 255
        rect.set(cx - r, 143f - h, cx + r, 143f + h)
        canvas.drawOval(rect, eyePaint)
    }
}
