package com.haven.assistant

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.util.TypedValue
import android.view.View

// Dark pill button with a green light that travels around its edge and glows onto the area around it.
class GlowButton(context: Context) : View(context) {

    var label: String = "Start Haven Assistant"
        set(value) {
            field = value
            contentDescription = value
            invalidate()
        }

    private val green = Color.rgb(110, 220, 140)
    private val loopMs = 3500L
    private val density = resources.displayMetrics.density
    private val buttonHeight = 56f * density
    // Empty room around the pill so the wide glow is not cut off at the view edge.
    private val margin = 18f * density

    // Wider layers are fainter; stacked together they look like a soft blur without the cost of a real blur.
    private val glowWidthsDp = floatArrayOf(8f, 14f, 22f, 32f)
    private val glowAlphas = intArrayOf(40, 26, 15, 8)

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
        color = Color.rgb(62, 62, 62)
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.BUTT
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(235, 235, 240)
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 17f, resources.displayMetrics)
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    private val pillRect = RectF()
    private val pillPath = Path()
    private val pathMeasure = PathMeasure()
    private var pathLength = 0f
    private val slice = Path()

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

    // The path must be rebuilt whenever the size changes, or the light would follow the old shape.
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        pillRect.set(margin, margin, w - margin, h - margin)
        val r = pillRect.height() / 2f
        pillPath.reset()
        pillPath.addRoundRect(pillRect, r, r, Path.Direction.CW)
        pathMeasure.setPath(pillPath, false)
        pathLength = pathMeasure.length
    }

    override fun onDraw(canvas: Canvas) {
        fillPaint.color = if (isPressed) Color.rgb(44, 44, 44) else Color.rgb(26, 26, 26)
        canvas.drawPath(pillPath, fillPaint)
        canvas.drawPath(pillPath, borderPaint)

        drawTravelingLine(canvas, (SystemClock.uptimeMillis() % loopMs) / loopMs.toFloat())

        val fm = textPaint.fontMetrics
        val baseline = pillRect.centerY() - (fm.ascent + fm.descent) / 2f
        canvas.drawText(label, pillRect.centerX(), baseline, textPaint)

        // Keeps the light moving while the screen is visible.
        postInvalidateOnAnimation()
    }

    // The tail is cut into slices so it can fade out; each slice gets the glow layers, then the bright core.
    private fun drawTravelingLine(canvas: Canvas, progress: Float) {
        if (pathLength <= 0f) return
        val tail = pathLength * 0.30f
        val head = progress * pathLength
        val slices = 16
        val sliceLen = tail / slices

        for (i in 0 until slices) {
            val from = head - tail + i * sliceLen
            val strength = (i + 1) / slices.toFloat()
            val p = slicePath(from, from + sliceLen)

            linePaint.color = green
            for (g in glowWidthsDp.indices) {
                linePaint.strokeWidth = glowWidthsDp[g] * density
                linePaint.alpha = (strength * glowAlphas[g]).toInt()
                canvas.drawPath(p, linePaint)
            }

            linePaint.strokeWidth = 3.5f * density
            linePaint.alpha = (strength * 110f).toInt()
            canvas.drawPath(p, linePaint)

            linePaint.strokeWidth = 1.8f * density
            linePaint.alpha = (strength * 255f).toInt()
            canvas.drawPath(p, linePaint)
        }
    }

    // Handles slices that cross the start of the path, where the position wraps around to the end.
    private fun slicePath(from: Float, to: Float): Path {
        slice.reset()
        var a = from
        var b = to
        if (b <= 0f) {
            a += pathLength
            b += pathLength
        }
        if (a < 0f) {
            pathMeasure.getSegment(a + pathLength, pathLength, slice, true)
            pathMeasure.getSegment(0f, b, slice, true)
        } else {
            pathMeasure.getSegment(a, b, slice, true)
        }
        return slice
    }
}
