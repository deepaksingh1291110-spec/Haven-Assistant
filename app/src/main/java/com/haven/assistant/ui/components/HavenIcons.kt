package com.haven.assistant.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.haven.assistant.ui.theme.HavenColors
import kotlin.math.cos
import kotlin.math.sin

enum class HavenGlyph {
    Back, Menu, Close, Sliders, ChevronDown, ChevronUp, MoreVertical,
    Search, Pencil, Gear, Tasks, Model, Privacy, Storage, About,
}

@Composable
fun HavenIcon(
    glyph: HavenGlyph,
    modifier: Modifier = Modifier,
    tint: Color = HavenColors.Title,
    iconSize: Dp = 24.dp,
    description: String? = null,
) {
    val semantics = if (description == null) {
        Modifier
    } else {
        Modifier.semantics { contentDescription = description }
    }
    Canvas(modifier.size(iconSize).then(semantics)) { drawGlyph(glyph, tint) }
}

@Composable
fun HavenIconButton(
    glyph: HavenGlyph,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = HavenColors.Title,
) {
    IconButton(onClick = onClick, modifier = modifier) {
        HavenIcon(glyph, tint = tint, description = description)
    }
}

/** Round send button that turns into a stop button while a reply is being written. */
@Composable
fun SendButton(
    active: Boolean,
    isStop: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = if (isStop) "Stop" else "Send"
    IconButton(onClick = onClick, enabled = isStop || active, modifier = modifier) {
        Canvas(Modifier.size(40.dp).semantics { contentDescription = label }) {
            val background = when {
                isStop -> Color(0xFFC2D6FF)
                active -> HavenColors.UserBubble
                else -> Color(0xFF2C2C30)
            }
            drawCircle(background)
            if (isStop) {
                val half = 5.2.dp.toPx()
                drawRoundRect(
                    color = Color(0xFF0F3D82),
                    topLeft = center - Offset(half, half),
                    size = Size(half * 2, half * 2),
                    cornerRadius = CornerRadius(1.6.dp.toPx()),
                )
            } else {
                val color = if (active) Color.White else HavenColors.Soft
                val stem = 5.5.dp.toPx()
                val head = 4.2.dp.toPx()
                val tip = center.y - stem
                line(color, center.x, center.y + stem, center.x, tip, 2f)
                line(color, center.x - head, tip + head, center.x, tip, 2f)
                line(color, center.x, tip, center.x + head, tip + head, 2f)
            }
        }
    }
}

private fun DrawScope.line(color: Color, x1: Float, y1: Float, x2: Float, y2: Float, width: Float) {
    drawLine(color, Offset(x1, y1), Offset(x2, y2), width.dp.toPx(), StrokeCap.Round)
}

private fun DrawScope.outline(color: Color, width: Float, build: Path.() -> Unit) {
    val style = Stroke(width.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
    drawPath(Path().apply(build), color, style = style)
}

private fun DrawScope.drawGlyph(glyph: HavenGlyph, c: Color) {
    val x = center.x
    val y = center.y
    val u = 1.dp.toPx()
    val r = size.minDimension * 0.36f

    fun box(half: Float) {
        drawRoundRect(
            color = c,
            topLeft = Offset(x - half, y - half),
            size = Size(half * 2, half * 2),
            cornerRadius = CornerRadius(2.5f * u),
            style = Stroke(1.6f * u),
        )
    }

    when (glyph) {
        HavenGlyph.Back -> outline(c, 2f) {
            moveTo(x + 6.5f * u, y)
            lineTo(x - 6.5f * u, y)
            moveTo(x - 2f * u, y - 4.5f * u)
            lineTo(x - 6.5f * u, y)
            lineTo(x - 2f * u, y + 4.5f * u)
        }
        HavenGlyph.Menu -> for (i in -1..1) {
            val lineY = y + i * 5.8f * u
            line(c, x - 9.5f * u, lineY, x + 9.5f * u, lineY, 1.8f)
        }
        HavenGlyph.Close -> {
            val d = 6.5f * u
            line(c, x - d, y - d, x + d, y + d, 1.9f)
            line(c, x + d, y - d, x - d, y + d, 1.9f)
        }
        HavenGlyph.Sliders -> listOf(-3f, 3f, -1.5f).forEachIndexed { i, offset ->
            val lineY = y + (i - 1) * 5.5f * u
            val knob = x + offset * u
            line(c, x - 8.5f * u, lineY, knob - 2.5f * u, lineY, 1.7f)
            line(c, knob + 2.5f * u, lineY, x + 8.5f * u, lineY, 1.7f)
            line(c, knob, lineY - 2.4f * u, knob, lineY + 2.4f * u, 1.7f)
        }
        HavenGlyph.ChevronDown, HavenGlyph.ChevronUp -> {
            val dy = if (glyph == HavenGlyph.ChevronDown) 2.6f * u else -2.6f * u
            outline(c, 1.8f) {
                moveTo(x - 4.5f * u, y - dy)
                lineTo(x, y + dy)
                lineTo(x + 4.5f * u, y - dy)
            }
        }
        HavenGlyph.MoreVertical -> for (i in -1..1) {
            drawCircle(c, 2f * u, Offset(x, y + i * 6f * u))
        }
        HavenGlyph.Search -> {
            val lens = Offset(size.width * 0.43f, size.height * 0.43f)
            val radius = size.minDimension * 0.27f
            drawCircle(c, radius, lens, style = Stroke(1.6f * u))
            val start = radius * 0.72f
            line(c, lens.x + start, lens.y + start, size.width * 0.84f, size.height * 0.84f, 1.6f)
        }
        HavenGlyph.Pencil -> outline(c, 1.6f) {
            val w = size.width
            val h = size.height
            moveTo(w * 0.2f, h * 0.8f)
            lineTo(w * 0.26f, h * 0.58f)
            lineTo(w * 0.72f, h * 0.14f)
            lineTo(w * 0.86f, h * 0.28f)
            lineTo(w * 0.40f, h * 0.74f)
            close()
        }
        HavenGlyph.Gear -> {
            drawCircle(c, r * 0.42f, center, style = Stroke(1.6f * u))
            for (i in 0 until 6) {
                val angle = Math.toRadians(i * 60.0)
                val dx = cos(angle).toFloat()
                val dy = sin(angle).toFloat()
                line(c, x + r * 0.68f * dx, y + r * 0.68f * dy, x + r * 1.02f * dx, y + r * 1.02f * dy, 1.6f)
            }
        }
        HavenGlyph.Tasks -> {
            box(r * 0.95f)
            outline(c, 1.6f) {
                moveTo(x - r * 0.45f, y + r * 0.02f)
                lineTo(x - r * 0.1f, y + r * 0.38f)
                lineTo(x + r * 0.5f, y - r * 0.38f)
            }
        }
        HavenGlyph.Model -> {
            val edge = r * 0.65f
            box(edge)
            for (p in listOf(-r * 0.32f, r * 0.32f)) {
                line(c, x + p, y - edge, x + p, y - r, 1.6f)
                line(c, x + p, y + edge, x + p, y + r, 1.6f)
                line(c, x - edge, y + p, x - r, y + p, 1.6f)
                line(c, x + edge, y + p, x + r, y + p, 1.6f)
            }
        }
        HavenGlyph.Privacy -> outline(c, 1.6f) {
            moveTo(x, y - r)
            lineTo(x + r * 0.85f, y - r * 0.55f)
            lineTo(x + r * 0.85f, y + r * 0.1f)
            quadraticTo(x + r * 0.75f, y + r * 0.75f, x, y + r)
            quadraticTo(x - r * 0.75f, y + r * 0.75f, x - r * 0.85f, y + r * 0.1f)
            lineTo(x - r * 0.85f, y - r * 0.55f)
            close()
        }
        HavenGlyph.Storage -> for (i in -1..1) {
            val lineY = y + i * r * 0.45f
            line(c, x - r * 0.9f, lineY, x + r * 0.9f, lineY, 1.6f)
        }
        HavenGlyph.About -> {
            drawCircle(c, r * 0.95f, center, style = Stroke(1.6f * u))
            line(c, x, y - r * 0.1f, x, y + r * 0.45f, 1.6f)
            drawCircle(c, 0.9f * u, Offset(x, y - r * 0.42f))
        }
    }
}
