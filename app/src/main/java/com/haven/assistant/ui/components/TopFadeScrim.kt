package com.haven.assistant.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.dp
import com.haven.assistant.ui.theme.HavenColors

/** Fades scrolling chat messages out behind the header. Place it at the top of the chat area. */
@Composable
fun TopFadeScrim(modifier: Modifier = Modifier) {
    val color = HavenColors.Background
    Box(
        modifier
            .fillMaxWidth()
            .height(122.dp)
            .background(
                Brush.verticalGradient(
                    0f to color,
                    0.52f to color.copy(alpha = 235f / 255f),
                    0.80f to color.copy(alpha = 145f / 255f),
                    1f to color.copy(alpha = 0f),
                ),
            ),
    )
}
