package com.tml.pockethoster.ui.ios

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// The app's lime-on-dark identity (same values as the Android app's ui/theme/Color.kt).
internal val Lime = Color(0xFFB4F04A)
internal val OnLime = Color(0xFF071105)
internal val Background = Color(0xFF070A07)
internal val SurfaceColor = Color(0xFF0F140F)
internal val SurfaceVariant = Color(0xFF1A2418)
internal val SurfaceContainer = Color(0xFF111811)
internal val SurfaceContainerHigh = Color(0xFF151D14)
internal val OnSurface = Color(0xFFE8EFE2)
internal val OnSurfaceVariant = Color(0xFF9EAD94)
internal val Outline = Color(0xFF303D2C)
internal val OutlineVariant = Color(0xFF222D20)
internal val ErrorRed = Color(0xFFFF8A80)

@Composable
fun PocketHosterTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Lime,
            onPrimary = OnLime,
            primaryContainer = Color(0xFF2C3F12),
            onPrimaryContainer = Color(0xFFD9FFA3),
            secondary = Lime,
            onSecondary = OnLime,
            background = Background,
            onBackground = OnSurface,
            surface = SurfaceColor,
            onSurface = OnSurface,
            surfaceVariant = SurfaceVariant,
            onSurfaceVariant = OnSurfaceVariant,
            surfaceContainer = SurfaceContainer,
            surfaceContainerHigh = SurfaceContainerHigh,
            outline = Outline,
            outlineVariant = OutlineVariant,
            error = ErrorRed,
        ),
        content = content,
    )
}
