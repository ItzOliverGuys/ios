package com.tml.pockethoster.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.tml.pockethoster.ui.theme.AppThemeMode
import com.tml.pockethoster.ui.theme.AppThemeStyle
import com.tml.pockethoster.ui.theme.LocalAppAppearance

/**
 * True when [MainScreen] has already mounted the single persistent root [GridBackground].
 * Any child screen or overlay calling [GridBackground] becomes a zero-cost no-op so
 * Android never tears down or allocates a duplicate SurfaceView / EGL context during navigation.
 */
val LocalHasRootBackdrop = staticCompositionLocalOf { false }

@Composable
fun GridBackground(
    modifier: Modifier = Modifier,
    isRoot: Boolean = false,
) {
    if (!isRoot && LocalHasRootBackdrop.current) {
        return
    }

    val appearance = LocalAppAppearance.current
    val dark = when (appearance.mode) {
        AppThemeMode.SYSTEM -> isSystemInDarkTheme()
        AppThemeMode.DARK -> true
        AppThemeMode.LIGHT -> false
    }
    val bgColor = MaterialTheme.colorScheme.background
    val accentColor = MaterialTheme.colorScheme.primary
    val outlineColor = MaterialTheme.colorScheme.outline

    val styleCode = when (appearance.style) {
        AppThemeStyle.PIXEL -> {
            Canvas(modifier) {
                val sky = if (dark) Color(0xFF1B1C3A) else Color(0xFFE5E6FF)
                drawRect(Brush.verticalGradient(listOf(sky, bgColor), endY = size.height * .65f))
                repeat(48) { i ->
                    drawRect(
                        outlineColor.copy(alpha = .28f),
                        topLeft = Offset(size.width * ((i * 173) % 227) / 227, size.height * ((i * 131) % 199) / 199),
                        size = androidx.compose.ui.geometry.Size(1.5.dp.toPx(), 1.5.dp.toPx()),
                    )
                }
            }
            return
        }
        AppThemeStyle.DEFAULT -> 0
        AppThemeStyle.GLASS -> 1
        AppThemeStyle.LIQUID_GLASS -> 2
        AppThemeStyle.TML_CLASSIC -> 3
    }

    // Android: the Rust GLES3 animated backdrop when libhoster_ui.so loads. iOS has no GLES, so it
    // (and Android without the library) draws the static backdrop below.
    if (platformAnimatedBackdropAvailable()) {
        PlatformAnimatedBackdrop(
            style = styleCode,
            dark = dark,
            flowSpeed = appearance.flowSpeed,
            bgColor = bgColor,
            accentColor = accentColor,
            outlineColor = outlineColor,
            modifier = modifier,
        )
        return
    }

    StaticFallbackBackdrop(
        style = appearance.style,
        dark = dark,
        bgColor = bgColor,
        accent = accentColor,
        lineColor = outlineColor.copy(alpha = 0.45f),
        modifier = modifier,
    )
}

@Composable
private fun StaticFallbackBackdrop(
    style: AppThemeStyle,
    dark: Boolean,
    bgColor: Color,
    accent: Color,
    lineColor: Color,
    modifier: Modifier,
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        if (style == AppThemeStyle.DEFAULT || style == AppThemeStyle.TML_CLASSIC) {
            drawRect(bgColor)
            val spacing = 24.dp.toPx()
            val fadeHeight = minOf(h, 260.dp.toPx())
            if (fadeHeight <= 0f) return@Canvas
            val verticalBrush = Brush.verticalGradient(
                colors = listOf(lineColor, Color.Transparent),
                startY = 0f,
                endY = fadeHeight,
            )
            var x = 0f
            while (x <= w) {
                drawLine(verticalBrush, Offset(x, 0f), Offset(x, fadeHeight), strokeWidth = 1.dp.toPx())
                x += spacing
            }
            var y = 0f
            while (y <= fadeHeight) {
                val alpha = (1f - y / fadeHeight).coerceIn(0f, 1f)
                drawLine(lineColor.copy(alpha = lineColor.alpha * alpha), Offset(0f, y), Offset(w, y), strokeWidth = 1.dp.toPx())
                y += spacing
            }
        } else {
            val base = if (dark) {
                Brush.linearGradient(listOf(Color(0xFF0A1222), Color(0xFF0F1930), Color(0xFF070B14)))
            } else {
                Brush.linearGradient(listOf(Color(0xFFE3ECFA), Color(0xFFF1F5FD), Color(0xFFE7EFFA)))
            }
            drawRect(base)
            drawRect(
                Brush.radialGradient(
                    colors = listOf(accent.copy(alpha = if (dark) 0.24f else 0.20f), Color.Transparent),
                    center = Offset(w * 0.25f, h * 0.20f),
                    radius = maxOf(w, h) * 0.65f,
                ),
            )
        }
    }
}

/** Whether the platform has an animated backdrop (Android: Rust GLES3 when it loads; iOS: never). */
internal expect fun platformAnimatedBackdropAvailable(): Boolean

/** The platform's animated backdrop; only called when [platformAnimatedBackdropAvailable]. */
@Composable
internal expect fun PlatformAnimatedBackdrop(
    style: Int,
    dark: Boolean,
    flowSpeed: Int,
    bgColor: Color,
    accentColor: Color,
    outlineColor: Color,
    modifier: Modifier,
)
