package com.tml.pockethoster.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.dp
import com.tml.pockethoster.ui.theme.AppThemeMode
import com.tml.pockethoster.ui.theme.AppThemeStyle
import com.tml.pockethoster.ui.theme.LocalAppAppearance
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private const val GLASS_FLOW_PERIOD_NANOS = 28_000_000_000L

@Composable
fun GridBackground(modifier: Modifier = Modifier) {
    val appearance = LocalAppAppearance.current
    val dark = when (appearance.mode) {
        AppThemeMode.SYSTEM -> isSystemInDarkTheme()
        AppThemeMode.DARK -> true
        AppThemeMode.LIGHT -> false
    }

    when (appearance.style) {
        AppThemeStyle.DEFAULT, AppThemeStyle.TML_CLASSIC -> {
            ClassicGridCanvas(modifier = modifier)
        }
        AppThemeStyle.GLASS -> {
            FrostedGlassBackdropCanvas(
                dark = dark,
                accent = MaterialTheme.colorScheme.primary,
                modifier = modifier,
            )
        }
        AppThemeStyle.LIQUID_GLASS -> {
            LiquidGlassFlowCanvas(
                dark = dark,
                flowSpeed = appearance.flowSpeed,
                accent = MaterialTheme.colorScheme.primary,
                modifier = modifier,
            )
        }
    }
}

@Composable
private fun ClassicGridCanvas(modifier: Modifier) {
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

@Composable
private fun FrostedGlassBackdropCanvas(
    dark: Boolean,
    accent: Color,
    modifier: Modifier,
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        val baseGradient = if (dark) {
            Brush.linearGradient(
                colors = listOf(Color(0xFF0A1222), Color(0xFF0F1930), Color(0xFF070B14)),
                start = Offset.Zero,
                end = Offset(w, h),
            )
        } else {
            Brush.linearGradient(
                colors = listOf(Color(0xFFE3ECFA), Color(0xFFF1F5FD), Color(0xFFE7EFFA)),
                start = Offset.Zero,
                end = Offset(w, h),
            )
        }
        drawRect(baseGradient)

        // Two static soft atmospheric light pools
        val topOrb = Brush.radialGradient(
            colors = listOf(accent.copy(alpha = if (dark) 0.24f else 0.20f), Color.Transparent),
            center = Offset(w * 0.22f, h * 0.16f),
            radius = maxOf(w, h) * 0.62f,
        )
        drawRect(topOrb)

        val secondaryHue = if (dark) Color(0xFF6B46C1) else Color(0xFF93C5FD)
        val bottomOrb = Brush.radialGradient(
            colors = listOf(secondaryHue.copy(alpha = if (dark) 0.22f else 0.24f), Color.Transparent),
            center = Offset(w * 0.84f, h * 0.78f),
            radius = maxOf(w, h) * 0.65f,
        )
        drawRect(bottomOrb)
    }
}

@Composable
private fun LiquidGlassFlowCanvas(
    dark: Boolean,
    flowSpeed: Int,
    accent: Color,
    modifier: Modifier,
) {
    var elapsed by remember { mutableLongStateOf(0L) }

    LaunchedEffect(flowSpeed) {
        if (flowSpeed <= 0) return@LaunchedEffect
        var lastNanos = 0L
        while (true) {
            withFrameNanos { now ->
                if (lastNanos != 0L) {
                    val delta = (now - lastNanos).coerceIn(0L, 100_000_000L)
                    elapsed = (elapsed + delta * flowSpeed.coerceIn(0, 200) / 100L) % GLASS_FLOW_PERIOD_NANOS
                }
                lastNanos = now
            }
        }
    }

    val base = if (dark) Color(0xFF0A1020) else Color(0xFFEDF1FB)
    val orbColors = remember(dark, accent) {
        if (dark) {
            listOf(
                Color(0xB8368099),
                Color(0xAF82468F),
                accent.copy(alpha = 0.56f),
                Color(0x908C6659),
            )
        } else {
            listOf(
                Color(0xB182D8E6),
                Color(0xB1E5ABDB),
                accent.copy(alpha = 0.45f),
                Color(0xB3FFD39F),
            )
        }
    }
    val brushes = remember(orbColors) {
        orbColors.map { c ->
            Brush.radialGradient(
                colors = listOf(c, c.copy(alpha = c.alpha * 0.55f), Color.Transparent),
                center = Offset.Zero,
                radius = 1f,
            )
        }
    }

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        drawRect(base)
        val angle = 2.0 * PI * (elapsed % GLASS_FLOW_PERIOD_NANOS) / GLASS_FLOW_PERIOD_NANOS
        brushes.forEachIndexed { idx, brush ->
            val phase = idx * PI / 2.0
            val cx = (0.5 + 0.36 * cos(angle + phase) + 0.09 * sin(2.0 * angle - phase)).toFloat()
            val cy = (0.5 + 0.38 * sin(angle + phase) + 0.07 * cos(2.0 * angle + phase)).toFloat()
            withTransform({
                translate(w * cx, h * cy)
                scale(w * 0.85f, h * 0.72f, Offset.Zero)
            }) {
                drawCircle(brush = brush, radius = 1f, center = Offset.Zero)
            }
        }
    }
}
