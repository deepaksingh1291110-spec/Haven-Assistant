package com.haven.assistant.ui.components

import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import kotlinx.coroutines.delay
import kotlin.math.min
import android.graphics.Color as AndroidColor

/** The Haven robot with blinking eyes. [compact] draws only the head, for small logos. */
@Composable
fun RobotView(modifier: Modifier = Modifier, compact: Boolean = false) {
    val painter = remember(compact) { RobotPainter(compact) }
    val eyes = remember { Animatable(1f) }

    LaunchedEffect(Unit) {
        while (true) {
            eyes.animateTo(0f, tween(100, easing = LinearEasing))
            eyes.animateTo(1f, tween(100, easing = LinearEasing))
            delay(4000)
        }
    }

    ComposeCanvas(modifier.aspectRatio(painter.area.width() / painter.area.height())) {
        val area = painter.area
        val scale = min(size.width / area.width(), size.height / area.height())
        val dx = (size.width - area.width() * scale) / 2f - area.left * scale
        val dy = (size.height - area.height() * scale) / 2f - area.top * scale
        drawIntoCanvas {
            val canvas = it.nativeCanvas
            canvas.save()
            canvas.translate(dx, dy)
            canvas.scale(scale, scale)
            painter.draw(canvas, eyes.value)
            canvas.restore()
        }
    }
}

private fun rgb(r: Int, g: Int, b: Int) = AndroidColor.rgb(r, g, b)

private fun argb(a: Int, r: Int, g: Int, b: Int) = AndroidColor.argb(a, r, g, b)

private fun smooth(setup: Paint.() -> Unit = {}) =
    Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply(setup)

private fun linear(x0: Float, y0: Float, x1: Float, y1: Float, vararg colors: Int) =
    LinearGradient(x0, y0, x1, y1, colors, null, Shader.TileMode.CLAMP)

private fun radial(x: Float, y: Float, radius: Float, stops: FloatArray?, vararg colors: Int) =
    RadialGradient(x, y, radius, colors, stops, Shader.TileMode.CLAMP)

private fun blur(radius: Float) = BlurMaskFilter(radius, BlurMaskFilter.Blur.NORMAL)

/** Draws in a fixed 500 x 280 design space. */
private class RobotPainter(private val compact: Boolean) {

    val area = if (compact) RectF(98f, 10f, 402f, 250f) else RectF(0f, 0f, 500f, 280f)

    private val rect = RectF()
    private val path = Path()

    private val earColors = intArrayOf(rgb(120, 123, 130), rgb(74, 76, 82), rgb(42, 44, 48))
    private val leftEar = smooth { shader = linear(138f, 24f, 182f, 72f, *earColors) }
    private val rightEar = smooth { shader = linear(362f, 24f, 318f, 72f, *earColors) }
    private val cup = smooth {
        shader = linear(0f, 96f, 0f, 190f, rgb(244, 245, 248), rgb(212, 214, 220), rgb(144, 146, 154))
    }
    private val cupShadow = smooth { color = argb(95, 10, 10, 14) }
    private val shell = smooth {
        shader = radial(
            250f, 78f, 175f, floatArrayOf(0f, 0.45f, 0.80f, 1f),
            rgb(250, 251, 252), rgb(226, 228, 232), rgb(176, 179, 186), rgb(118, 121, 128),
        )
    }
    private val shellShadow = smooth {
        color = argb(120, 0, 0, 0)
        maskFilter = blur(14f)
    }
    private val visor = smooth {
        shader = radial(250f, 148f, 115f, null, rgb(14, 22, 17), rgb(9, 10, 11))
    }
    private val visorRim = smooth {
        style = Paint.Style.STROKE
        strokeWidth = 4.2f
        shader = linear(0f, 84f, 0f, 206f, rgb(102, 104, 112), rgb(42, 44, 48))
    }

    private val eyeCore = smooth { color = rgb(122, 234, 158) }
    private val eyeGlowMatrix = Matrix()
    private val eyeGlowShader = radial(
        0f, 0f, 1f, floatArrayOf(0f, 0.55f, 1f),
        argb(145, 110, 228, 148), argb(55, 110, 228, 148), argb(0, 110, 228, 148),
    )
    private val eyeGlow = smooth { shader = eyeGlowShader }
    private val mouthGlow = smooth {
        color = argb(95, 110, 228, 148)
        maskFilter = blur(7f)
    }
    private val sparkle = smooth { color = rgb(110, 220, 140) }

    private val pool = smooth {
        val gradient = radial(
            0f, 0f, 1f, floatArrayOf(0f, 0.6f, 1f),
            argb(52, 85, 210, 130), argb(20, 85, 210, 130), argb(0, 85, 210, 130),
        )
        gradient.setLocalMatrix(
            Matrix().apply {
                setScale(235f, 75f)
                postTranslate(250f, 215f)
            },
        )
        shader = gradient
    }
    private val ringShader = LinearGradient(
        0f, 128f, 0f, 266f,
        intArrayOf(argb(12, 110, 224, 144), argb(135, 110, 224, 144), argb(255, 122, 236, 156)),
        floatArrayOf(0f, 0.52f, 1f),
        Shader.TileMode.CLAMP,
    )
    private val ringLayers = listOf(
        ring(width = 14f, opacity = 70, softness = 11f),
        ring(width = 5.5f, opacity = 140, softness = 4f),
        ring(width = 2.6f, opacity = 255, softness = 0f),
    )

    private fun ring(width: Float, opacity: Int, softness: Float) = smooth {
        style = Paint.Style.STROKE
        strokeWidth = width
        shader = ringShader
        alpha = opacity
        if (softness > 0f) maskFilter = blur(softness)
    }

    /** [eyeOpen] is 1 for open eyes and 0 for closed. */
    fun draw(canvas: Canvas, eyeOpen: Float) {
        if (!compact) {
            drawRing(canvas)
            drawSparkles(canvas)
        }
        drawHead(canvas)
        drawFace(canvas, eyeOpen)
    }

    private fun drawRing(canvas: Canvas) {
        rect.set(15f, 140f, 485f, 280f)
        canvas.drawOval(rect, pool)
        rect.set(14f, 128f, 486f, 266f)
        for (layer in ringLayers) canvas.drawOval(rect, layer)
    }

    private fun drawSparkles(canvas: Canvas) {
        sparkle.alpha = 200
        drawStar(canvas, 50f, 72f, 9.5f)
        sparkle.alpha = 140
        drawStar(canvas, 452f, 68f, 7.5f)

        sparkle.alpha = 105
        canvas.drawCircle(78f, 114f, 1.8f, sparkle)
        canvas.drawCircle(64f, 176f, 1.5f, sparkle)
        canvas.drawCircle(424f, 108f, 1.6f, sparkle)
        canvas.drawCircle(436f, 174f, 1.5f, sparkle)
    }

    private fun drawStar(canvas: Canvas, x: Float, y: Float, r: Float) {
        path.reset()
        path.moveTo(x, y - r)
        path.quadTo(x, y, x + r, y)
        path.quadTo(x, y, x, y + r)
        path.quadTo(x, y, x - r, y)
        path.quadTo(x, y, x, y - r)
        path.close()
        canvas.drawPath(path, sparkle)
    }

    private fun drawHead(canvas: Canvas) {
        drawEar(canvas, mirrored = false, paint = leftEar)
        drawEar(canvas, mirrored = true, paint = rightEar)

        round(canvas, 112f, 98f, 144f, 186f, 16f, 22f, cup)
        round(canvas, 356f, 98f, 388f, 186f, 16f, 22f, cup)
        round(canvas, 131f, 96f, 145f, 188f, 6f, 6f, cupShadow)
        round(canvas, 355f, 96f, 369f, 188f, 6f, 6f, cupShadow)

        if (!compact) round(canvas, 140f, 36f, 360f, 246f, 92f, 86f, shellShadow)
        round(canvas, 134f, 26f, 366f, 238f, 92f, 86f, shell)
    }

    private fun drawEar(canvas: Canvas, mirrored: Boolean, paint: Paint) {
        fun x(value: Float) = if (mirrored) 500f - value else value
        path.reset()
        path.moveTo(x(142f), 76f)
        path.quadTo(x(138f), 44f, x(143f), 28f)
        path.quadTo(x(146f), 19f, x(155f), 25f)
        path.quadTo(x(172f), 36f, x(188f), 48f)
        path.close()
        canvas.drawPath(path, paint)
    }

    private fun drawFace(canvas: Canvas, eyeOpen: Float) {
        round(canvas, 154f, 84f, 346f, 204f, 56f, 56f, visor)
        round(canvas, 154f, 84f, 346f, 204f, 56f, 56f, visorRim)
        drawEye(canvas, 204f, eyeOpen)
        drawEye(canvas, 296f, eyeOpen)
        round(canvas, 237f, 166f, 263f, 172.5f, 3.25f, 3.25f, mouthGlow)
        round(canvas, 237f, 166f, 263f, 172.5f, 3.25f, 3.25f, eyeCore)
    }

    private fun drawEye(canvas: Canvas, x: Float, open: Float) {
        val y = 140f
        val r = 18.5f
        val h = maxOf(r * open, 2.2f)
        val spread = 15f * maxOf(open, 0.35f)

        eyeGlowMatrix.setScale(r + spread, h + spread)
        eyeGlowMatrix.postTranslate(x, y)
        eyeGlowShader.setLocalMatrix(eyeGlowMatrix)
        rect.set(x - r - spread, y - h - spread, x + r + spread, y + h + spread)
        canvas.drawOval(rect, eyeGlow)

        rect.set(x - r, y - h, x + r, y + h)
        canvas.drawOval(rect, eyeCore)
    }

    private fun round(
        canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float,
        rx: Float, ry: Float, paint: Paint,
    ) {
        rect.set(left, top, right, bottom)
        canvas.drawRoundRect(rect, rx, ry, paint)
    }
}
