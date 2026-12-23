package com.haven.assistant.ui.components

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/** The soft hill behind the Welcome and Chat screens. */
@Composable
fun WaveBackground(modifier: Modifier = Modifier) {
    Spacer(
        modifier.fillMaxSize().drawWithCache {
            val w = size.width
            val h = size.height

            fun edgePath() = Path().apply {
                moveTo(0f, h * 0.89f)
                cubicTo(w * 0.36f, h * 0.855f, w * 0.72f, h * 0.768f, w * 1.02f, h * 0.786f)
            }

            val edge = edgePath()
            val hill = edgePath().apply {
                lineTo(w * 1.02f, h)
                lineTo(0f, h)
                close()
            }

            // Math.max guards against a zero radius before the first layout.
            val fill = Brush.radialGradient(
                0f to Color(0xFF18181A),
                0.42f to Color(0x96141416),
                0.76f to Color(0x280E0E10),
                1f to Color(0x000A0A0A),
                center = Offset(w * 0.84f, h * 0.88f),
                radius = maxOf(w * 0.85f, 1f),
            )
            val line = Brush.horizontalGradient(
                0f to Color(0x0038383C),
                0.75f to Color(0xB944444A),
                1f to Color(0x7838383C),
                startX = w * 0.18f,
                endX = w,
            )
            // A faint wide stroke under a thin one gives a soft edge.
            val glow = Stroke(3.dp.toPx())
            val core = Stroke(1.4.dp.toPx())

            onDrawBehind {
                drawPath(hill, fill)
                drawPath(edge, line, alpha = 0.25f, style = glow)
                drawPath(edge, line, style = core)
            }
        },
    )
}
