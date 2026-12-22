package com.haven.assistant

import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import kotlin.math.abs
import kotlin.math.min

// Draws the 3D-shaded Haven robot with blinking eyes; compact = head only, for the small header logo.
class RobotView(context: Context, private val compact: Boolean = false) : View(context) {

    // Drawing coordinates are a fixed 500 x 280 design that gets scaled to fit the view.
    private val area = if (compact) RectF(98f, 10f, 402f, 250f) else RectF(0f, 0f, 500f, 280f)

    private val blinkPeriod = 4200L
    private val blinkLength = 200L

    private val leftEarPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        shader = LinearGradient(
            138f, 24f, 182f, 72f,
            intArrayOf(Color.rgb(120, 123, 130), Color.rgb(74, 76, 82), Color.rgb(42, 44, 48)),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
    }
    private val rightEarPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        shader = LinearGradient(
            362f, 24f, 318f, 72f,
            intArrayOf(Color.rgb(120, 123, 130), Color.rgb(74, 76, 82), Color.rgb(42, 44, 48)),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    private val cupPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        shader = LinearGradient(
            0f, 96f, 0f, 190f,
            intArrayOf(Color.rgb(244, 245, 248), Color.rgb(212, 214, 220), Color.rgb(144, 146, 154)),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
    }
    private val cupShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(95, 10, 10, 14)
    }

    // Soft 3D spherical shading on the helmet: bright top highlight, darker chin & side edges.
    private val shellPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        shader = RadialGradient(
            250f, 78f, 175f,
            intArrayOf(
                Color.rgb(250, 251, 252),
                Color.rgb(226, 228, 232),
                Color.rgb(176, 179, 186),
                Color.rgb(118, 121, 128)
            ),
            floatArrayOf(0f, 0.45f, 0.80f, 1f),
            Shader.TileMode.CLAMP
        )
    }
    private val shellShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(120, 0, 0, 0)
        maskFilter = BlurMaskFilter(14f, BlurMaskFilter.Blur.NORMAL)
    }

    private val visorPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        shader = RadialGradient(
            250f, 148f, 115f,
            intArrayOf(Color.rgb(14, 22, 17), Color.rgb(9, 10, 11)),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
    }
    private val visorRimPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4.2f
        shader = LinearGradient(
            0f, 84f, 0f, 206f,
            Color.rgb(102, 104, 112), Color.rgb(42, 44, 48), Shader.TileMode.CLAMP
        )
    }

    private val eyeCorePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        color = Color.rgb(122, 234, 158)
    }
    private val eyeGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private val glowMatrix = Matrix()
    private val baseEyeGlow = RadialGradient(
        0f, 0f, 1f,
        intArrayOf(
            Color.argb(145, 110, 228, 148),
            Color.argb(55, 110, 228, 148),
            Color.argb(0, 110, 228, 148)
        ),
        floatArrayOf(0f, 0.55f, 1f),
        Shader.TileMode.CLAMP
    )

    private val mouthGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        color = Color.argb(95, 110, 228, 148)
        maskFilter = BlurMaskFilter(7f, BlurMaskFilter.Blur.NORMAL)
    }

    private val sparklePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(110, 220, 140)
    }

    // Soft ambient green pool and blurred orbital ring beneath the robot.
    private val ringPoolPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        val m = Matrix()
        val grad = RadialGradient(
            0f, 0f, 1f,
            intArrayOf(
                Color.argb(52, 85, 210, 130),
                Color.argb(20, 85, 210, 130),
                Color.argb(0, 85, 210, 130)
            ),
            floatArrayOf(0f, 0.6f, 1f),
            Shader.TileMode.CLAMP
        )
        m.setScale(235f, 75f)
        m.postTranslate(250f, 215f)
        grad.setLocalMatrix(m)
        shader = grad
    }

    private val ringShader = LinearGradient(
        0f, 128f, 0f, 266f,
        intArrayOf(
            Color.argb(12, 110, 224, 144),
            Color.argb(135, 110, 224, 144),
            Color.argb(255, 122, 236, 156)
        ),
        floatArrayOf(0f, 0.52f, 1f),
        Shader.TileMode.CLAMP
    )
    private val ringOuterGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 14f
        shader = ringShader
        alpha = 70
        maskFilter = BlurMaskFilter(11f, BlurMaskFilter.Blur.NORMAL)
    }
    private val ringMidGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 5.5f
        shader = ringShader
        alpha = 140
        maskFilter = BlurMaskFilter(4f, BlurMaskFilter.Blur.NORMAL)
    }
    private val ringLinePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.6f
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
        rect.set(15f, 140f, 485f, 280f)
        canvas.drawOval(rect, ringPoolPaint)

        rect.set(14f, 128f, 486f, 266f)
        canvas.drawOval(rect, ringOuterGlowPaint)
        canvas.drawOval(rect, ringMidGlowPaint)
        canvas.drawOval(rect, ringLinePaint)
    }

    private fun drawSparkles(canvas: Canvas) {
        sparklePaint.alpha = 200
        drawSparkle(canvas, 50f, 72f, 9.5f)
        sparklePaint.alpha = 140
        drawSparkle(canvas, 452f, 68f, 7.5f)

        sparklePaint.alpha = 105
        canvas.drawCircle(78f, 114f, 1.8f, sparklePaint)
        canvas.drawCircle(64f, 176f, 1.5f, sparklePaint)
        canvas.drawCircle(424f, 108f, 1.6f, sparklePaint)
        canvas.drawCircle(436f, 174f, 1.5f, sparklePaint)
    }

    // Curved 4-point Bezier star matching the original UI sparkles.
    private fun drawSparkle(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        path.reset()
        path.moveTo(cx, cy - r)
        path.quadTo(cx, cy, cx + r, cy)
        path.quadTo(cx, cy, cx, cy + r)
        path.quadTo(cx, cy, cx - r, cy)
        path.quadTo(cx, cy, cx, cy - r)
        path.close()
        canvas.drawPath(path, sparklePaint)
    }

    private fun drawBody(canvas: Canvas) {
        // Rounded, tapered ears behind the helmet.
        drawRoundedEar(canvas, left = true, paint = leftEarPaint)
        drawRoundedEar(canvas, left = false, paint = rightEarPaint)

        // Curved headphone cups hugging the helmet sides.
        rect.set(112f, 98f, 144f, 186f)
        canvas.drawRoundRect(rect, 16f, 22f, cupPaint)
        rect.set(356f, 98f, 388f, 186f)
        canvas.drawRoundRect(rect, 16f, 22f, cupPaint)

        // Subtle shadow cast by the helmet onto the inner edge of the cups.
        rect.set(131f, 96f, 145f, 188f)
        canvas.drawRoundRect(rect, 6f, 6f, cupShadowPaint)
        rect.set(355f, 96f, 369f, 188f)
        canvas.drawRoundRect(rect, 6f, 6f, cupShadowPaint)

        // Soft drop shadow beneath the helmet chin (full hero view only).
        if (!compact) {
            rect.set(140f, 36f, 360f, 246f)
            canvas.drawRoundRect(rect, 92f, 86f, shellShadowPaint)
        }

        // Main 3D-shaded helmet shell.
        rect.set(134f, 26f, 366f, 238f)
        canvas.drawRoundRect(rect, 92f, 86f, shellPaint)
    }

    private fun drawRoundedEar(canvas: Canvas, left: Boolean, paint: Paint) {
        path.reset()
        if (left) {
            path.moveTo(142f, 76f)
            path.quadTo(138f, 44f, 143f, 28f)
            path.quadTo(146f, 19f, 155f, 25f)
            path.quadTo(172f, 36f, 188f, 48f)
            path.close()
        } else {
            path.moveTo(358f, 76f)
            path.quadTo(362f, 44f, 357f, 28f)
            path.quadTo(354f, 19f, 345f, 25f)
            path.quadTo(328f, 36f, 312f, 48f)
            path.close()
        }
        canvas.drawPath(path, paint)
    }

    private fun drawFace(canvas: Canvas, open: Float) {
        rect.set(154f, 84f, 346f, 204f)
        canvas.drawRoundRect(rect, 56f, 56f, visorPaint)
        canvas.drawRoundRect(rect, 56f, 56f, visorRimPaint)

        drawEye(canvas, 204f, open)
        drawEye(canvas, 296f, open)

        rect.set(237f, 166f, 263f, 172.5f)
        canvas.drawRoundRect(rect, 3.25f, 3.25f, mouthGlowPaint)
        eyeCorePaint.alpha = 255
        canvas.drawRoundRect(rect, 3.25f, 3.25f, eyeCorePaint)
    }

    // Soft radial halo behind each eye, squashing vertically during a blink.
    private fun drawEye(canvas: Canvas, cx: Float, open: Float) {
        val cy = 140f
        val r = 18.5f
        val h = maxOf(r * open, 2.2f)
        val glowR = r + 15f * maxOf(open, 0.35f)
        val glowH = h + 15f * maxOf(open, 0.35f)

        glowMatrix.setScale(glowR, glowH)
        glowMatrix.postTranslate(cx, cy)
        baseEyeGlow.setLocalMatrix(glowMatrix)
        eyeGlowPaint.shader = baseEyeGlow
        rect.set(cx - glowR, cy - glowH, cx + glowR, cy + glowH)
        canvas.drawOval(rect, eyeGlowPaint)

        eyeCorePaint.alpha = 255
        rect.set(cx - r, cy - h, cx + r, cy + h)
        canvas.drawOval(rect, eyeCorePaint)
    }
}