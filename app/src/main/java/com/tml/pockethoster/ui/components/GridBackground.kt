package com.tml.pockethoster.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Composable
fun GridBackground(modifier: Modifier = Modifier) {
    val lineColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)

    Canvas(modifier = modifier) {
        val spacing = 24.dp.toPx()
        val fadeHeight = minOf(size.height, 260.dp.toPx())
        if (fadeHeight <= 0f) return@Canvas

        val verticalBrush = Brush.verticalGradient(
            colors = listOf(lineColor, Color.Transparent),
            startY = 0f,
            endY = fadeHeight,
        )

        var x = 0f
        while (x <= size.width) {
            drawLine(
                brush = verticalBrush,
                start = Offset(x, 0f),
                end = Offset(x, fadeHeight),
                strokeWidth = 1.dp.toPx(),
            )
            x += spacing
        }

        var y = 0f
        while (y <= fadeHeight) {
            val alpha = (1f - y / fadeHeight).coerceIn(0f, 1f)
            drawLine(
                color = lineColor.copy(alpha = lineColor.alpha * alpha),
                start = Offset(0f, y),
                end = Offset(size.width, y),
                strokeWidth = 1.dp.toPx(),
            )
            y += spacing
        }
    }
}
