package com.haven.assistant.ui.components

import android.graphics.BlurMaskFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.graphics.Color as AndroidColor

/** One line of text with a green highlight sweeping across it while [active]. */
@Composable
fun GreenShimmerText(
    label: String,
    active: Boolean,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val painter = remember(label, density) {
        with(density) { ShimmerPainter(label, 15.5.sp.toPx(), 1.dp.toPx()) }
    }
    val progress = remember { Animatable(0f) }

    LaunchedEffect(active) {
        if (active) {
            progress.snapTo(0f)
            progress.animateTo(1f, infiniteRepeatable(tween(2600, easing = LinearEasing)))
        }
    }

    Canvas(
        modifier
            .fillMaxWidth()
            .height(with(density) { painter.height.toDp() })
            .semantics { contentDescription = label },
    ) {
        drawIntoCanvas {
            painter.draw(it.nativeCanvas, size.height, if (active) progress.value else null)
        }
    }
}

private class ShimmerPainter(
    private val label: String,
    private val textPixels: Float,
    dp: Float,
) {
    private fun textPaint() = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        textSize = textPixels
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    private val base = textPaint().apply { color = AndroidColor.rgb(216, 220, 226) }
    private val textWidth = base.measureText(label)
    private val band = (textWidth * 0.42f).coerceAtLeast(48f * dp)
    private val matrix = Matrix()

    private val gradient = LinearGradient(
        0f, 0f, band, 0f,
        intArrayOf(
            AndroidColor.argb(0, 110, 220, 140),
            AndroidColor.argb(145, 110, 220, 140),
            AndroidColor.argb(255, 130, 235, 160),
            AndroidColor.argb(145, 110, 220, 140),
            AndroidColor.argb(0, 110, 220, 140),
        ),
        floatArrayOf(0f, 0.30f, 0.50f, 0.70f, 1f),
        Shader.TileMode.CLAMP,
    )
    private val shine = textPaint().apply { shader = gradient }
    private val glow = textPaint().apply {
        shader = gradient
        maskFilter = BlurMaskFilter(5f * dp, BlurMaskFilter.Blur.NORMAL)
    }

    val height = base.fontMetrics.run { descent - ascent } + 6f * dp

    /** [progress] runs from 0 to 1, or is null when the highlight is off. */
    fun draw(canvas: android.graphics.Canvas, viewHeight: Float, progress: Float?) {
        val metrics = base.fontMetrics
        val baseline = viewHeight / 2f - (metrics.ascent + metrics.descent) / 2f
        canvas.drawText(label, 0f, baseline, base)
        if (progress == null) return

        matrix.setTranslate(-band + progress * (textWidth + band * 2f), 0f)
        gradient.setLocalMatrix(matrix)
        canvas.drawText(label, 0f, baseline, glow)
        canvas.drawText(label, 0f, baseline, shine)
    }
}
