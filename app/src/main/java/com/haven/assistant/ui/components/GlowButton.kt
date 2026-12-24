package com.haven.assistant.ui.components

import android.graphics.BlurMaskFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.SweepGradient
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.graphics.Color as AndroidColor
import androidx.compose.ui.graphics.Path as ComposePath

private val TextColor = Color(0xFFEBEBF0)

/** Dark pill button with a green light travelling around its edge. */
@Composable
fun GlowButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    glowAlpha: Float = 1f,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val rotation = rememberInfiniteTransition(label = "glow").animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(3500, easing = LinearEasing)),
        label = "rotation",
    )
    val glow = glowAlpha.coerceIn(0f, 1f)

    // The extra 18 dp on every side leaves room for the blur.
    Box(
        modifier
            .fillMaxWidth()
            .height(92.dp)
            .drawWithCache {
                val margin = 18.dp.toPx()
                val rect = RectF(margin, margin, size.width - margin, size.height - margin)
                val radius = rect.height() / 2f
                val pill = Path().apply { addRoundRect(rect, radius, radius, Path.Direction.CW) }
                val shader = sweep(rect)
                val matrix = Matrix()
                // Stroke width, blur radius and peak opacity of each layer.
                val layers = listOf(
                    glowPaint(shader, 10.dp.toPx(), 12.dp.toPx()) to 95,
                    glowPaint(shader, 4.5.dp.toPx(), 5.dp.toPx()) to 160,
                    glowPaint(shader, 1.8.dp.toPx(), 0f) to 255,
                )

                onDrawBehind {
                    val topLeft = Offset(rect.left, rect.top)
                    val pillSize = Size(rect.width(), rect.height())
                    val corner = CornerRadius(radius)
                    val fill = if (enabled && pressed) Color(0xFF28282C) else Color(0xFF161618)
                    drawRoundRect(fill, topLeft, pillSize, corner)
                    drawRoundRect(Color(0xFF424246), topLeft, pillSize, corner, Stroke(1.25.dp.toPx()))

                    if (glow > 0.01f) {
                        matrix.setRotate(rotation.value, rect.centerX(), rect.centerY())
                        shader.setLocalMatrix(matrix)
                        drawIntoCanvas { canvas ->
                            for ((paint, peak) in layers) {
                                paint.alpha = (peak * glow).toInt()
                                canvas.nativeCanvas.drawPath(pill, paint)
                            }
                        }
                    }
                }
            },
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(18.dp)
                .clip(CircleShape)
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    enabled = enabled,
                    role = Role.Button,
                    onClick = onClick,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                modifier = Modifier.alpha(if (enabled) 1f else 0.65f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Canvas(Modifier.size(20.dp, 17.dp)) { drawChatBubble() }
                Text(label, color = TextColor, fontSize = 16.5.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}

private fun sweep(rect: RectF): SweepGradient {
    fun green(alpha: Int) = AndroidColor.argb(alpha, 110, 220, 140)
    val colors = intArrayOf(
        green(0), green(18), green(72), green(165), green(240),
        AndroidColor.argb(255, 130, 235, 160), green(90), green(0), green(0),
    )
    val stops = floatArrayOf(0f, 0.07f, 0.14f, 0.20f, 0.245f, 0.265f, 0.28f, 0.295f, 1f)
    return SweepGradient(rect.centerX(), rect.centerY(), colors, stops)
}

private fun glowPaint(gradient: SweepGradient, width: Float, blur: Float) =
    Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = width
        shader = gradient
        if (blur > 0f) maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL)
    }

private fun DrawScope.drawChatBubble() {
    val w = size.width
    val bottom = size.height * 0.78f
    val r = 3.5.dp.toPx()
    val bubble = ComposePath().apply {
        moveTo(r, 0f)
        lineTo(w - r, 0f)
        quadraticTo(w, 0f, w, r)
        lineTo(w, bottom - r)
        quadraticTo(w, bottom, w - r, bottom)
        lineTo(w * 0.36f, bottom)
        lineTo(w * 0.20f, size.height)
        lineTo(w * 0.22f, bottom)
        lineTo(r, bottom)
        quadraticTo(0f, bottom, 0f, bottom - r)
        lineTo(0f, r)
        quadraticTo(0f, 0f, r, 0f)
        close()
    }
    val stroke = Stroke(1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
    drawPath(bubble, TextColor, style = stroke)
    for (i in -1..1) {
        val dot = Offset(w / 2f + i * 4.4.dp.toPx(), bottom / 2f)
        drawCircle(TextColor, 1.25.dp.toPx(), dot)
    }
}
