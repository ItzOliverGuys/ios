package com.tml.pockethoster.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

private fun buildColorScheme(config: AppAppearanceConfig, dark: Boolean): ColorScheme {
    val accent = if (dark) config.accent.darkAccent else config.accent.lightAccent
    val onAccent = if (dark) Color(0xFF071105) else Color.White
    val transparencyRatio = (config.glassTransparency.coerceIn(20, 85) / 100f)

    return when (config.style) {
        AppThemeStyle.PIXEL -> {
            val base = buildColorScheme(config.copy(style = AppThemeStyle.DEFAULT), dark)
            base.copy(
                background = if (dark) Color(0xFF0E1222) else Color(0xFFF1F4FF),
                surface = if (dark) Color(0xFF14192C) else Color(0xFFF9FAFF),
                surfaceContainer = if (dark) Color(0xFF12182E) else Color(0xFFE8EEFC),
                surfaceContainerHigh = if (dark) Color(0xFF1B213A) else Color.White,
                surfaceVariant = if (dark) Color(0xFF292F4B) else Color(0xFFDFE6FA),
                onSurface = if (dark) Color(0xFFF6F7FF) else Color(0xFF181D33),
                onSurfaceVariant = if (dark) Color(0xFFB3BDDB) else Color(0xFF505B77),
                outlineVariant = if (dark) Color(0xFF353D5D) else Color(0xFFC6D1EC),
            )
        }

        AppThemeStyle.DEFAULT -> {
            if (dark) {
                darkColorScheme(
                    primary = accent,
                    onPrimary = onAccent,
                    primaryContainer = lerp(DarkSurfaceVariant, accent, 0.28f),
                    onPrimaryContainer = lerp(DarkOnSurface, accent, 0.35f),
                    secondary = accent,
                    onSecondary = onAccent,
                    secondaryContainer = lerp(DarkSurfaceVariant, accent, 0.22f),
                    onSecondaryContainer = DarkOnSurface,
                    background = DarkBackground,
                    onBackground = DarkOnSurface,
                    surface = DarkSurface,
                    onSurface = DarkOnSurface,
                    surfaceVariant = DarkSurfaceVariant,
                    onSurfaceVariant = DarkOnSurfaceVariant,
                    surfaceContainer = DarkSurfaceContainer,
                    surfaceContainerHigh = DarkSurfaceContainerHigh,
                    outline = DarkOutline,
                    outlineVariant = DarkOutlineVariant,
                )
            } else {
                lightColorScheme(
                    primary = accent,
                    onPrimary = onAccent,
                    primaryContainer = lerp(LightSurfaceVariant, accent, 0.25f),
                    onPrimaryContainer = LightOnSurface,
                    secondary = accent,
                    onSecondary = onAccent,
                    secondaryContainer = lerp(LightSurfaceVariant, accent, 0.20f),
                    onSecondaryContainer = LightOnSurface,
                    background = LightBackground,
                    onBackground = LightOnSurface,
                    surface = LightSurface,
                    onSurface = LightOnSurface,
                    surfaceVariant = LightSurfaceVariant,
                    onSurfaceVariant = LightOnSurfaceVariant,
                    surfaceContainer = LightSurfaceContainer,
                    surfaceContainerHigh = LightSurfaceContainerHigh,
                    outline = LightOutline,
                    outlineVariant = LightOutlineVariant,
                )
            }
        }

        AppThemeStyle.GLASS -> {
            val panelAlpha = (1f - transparencyRatio * 0.58f).coerceIn(0.32f, 0.85f)
            val highPanelAlpha = (panelAlpha + 0.10f).coerceIn(0.42f, 0.92f)
            if (dark) {
                darkColorScheme(
                    primary = accent,
                    onPrimary = onAccent,
                    primaryContainer = accent.copy(alpha = 0.24f),
                    onPrimaryContainer = Color(0xFFF1F6FF),
                    secondary = accent,
                    onSecondary = onAccent,
                    secondaryContainer = Color(0xFF1F2B3E).copy(alpha = highPanelAlpha),
                    onSecondaryContainer = Color(0xFFEAF1FC),
                    background = Color(0xFF070C16),
                    onBackground = Color(0xFFF0F4FC),
                    surface = Color(0xFF131D2E).copy(alpha = panelAlpha),
                    onSurface = Color(0xFFF0F4FC),
                    surfaceVariant = Color(0xFF1E2D45).copy(alpha = highPanelAlpha),
                    onSurfaceVariant = Color(0xFFA7B7D0),
                    surfaceContainer = Color(0xFF111B2B).copy(alpha = panelAlpha),
                    surfaceContainerHigh = Color(0xFF1A273D).copy(alpha = highPanelAlpha),
                    outline = Color.White.copy(alpha = 0.26f),
                    outlineVariant = Color.White.copy(alpha = 0.16f),
                )
            } else {
                lightColorScheme(
                    primary = accent,
                    onPrimary = Color.White,
                    primaryContainer = accent.copy(alpha = 0.18f),
                    onPrimaryContainer = Color(0xFF111927),
                    secondary = accent,
                    onSecondary = Color.White,
                    secondaryContainer = Color.White.copy(alpha = highPanelAlpha),
                    onSecondaryContainer = Color(0xFF111927),
                    background = Color(0xFFEAF0FA),
                    onBackground = Color(0xFF121A29),
                    surface = Color.White.copy(alpha = panelAlpha),
                    onSurface = Color(0xFF121A29),
                    surfaceVariant = Color(0xFFE2E9F7).copy(alpha = highPanelAlpha),
                    onSurfaceVariant = Color(0xFF4D5C75),
                    surfaceContainer = Color.White.copy(alpha = panelAlpha),
                    surfaceContainerHigh = Color.White.copy(alpha = highPanelAlpha),
                    outline = Color(0xFF94A7C7).copy(alpha = 0.55f),
                    outlineVariant = Color.White.copy(alpha = 0.72f),
                )
            }
        }

        AppThemeStyle.LIQUID_GLASS -> {
            // Luminous translucent glass panels over animated flowing liquid backdrop
            val baseAlpha = (1f - transparencyRatio * 0.68f).coerceIn(0.24f, 0.76f)
            val highAlpha = (baseAlpha + 0.11f).coerceIn(0.35f, 0.86f)
            if (dark) {
                darkColorScheme(
                    primary = accent,
                    onPrimary = onAccent,
                    primaryContainer = accent.copy(alpha = 0.28f),
                    onPrimaryContainer = Color(0xFFF7FAFF),
                    secondary = accent,
                    onSecondary = onAccent,
                    secondaryContainer = Color(0xFF1F2D49).copy(alpha = highAlpha),
                    onSecondaryContainer = Color(0xFFF0F6FF),
                    background = Color(0xFF080B14),
                    onBackground = Color(0xFFF3F6FF),
                    surface = Color(0xFF151C2E).copy(alpha = baseAlpha),
                    onSurface = Color(0xFFF3F6FF),
                    surfaceVariant = Color(0xFF212D48).copy(alpha = highAlpha),
                    onSurfaceVariant = Color(0xFFB3C0DC),
                    surfaceContainer = Color(0xFF141B2D).copy(alpha = baseAlpha),
                    surfaceContainerHigh = Color(0xFF1C2740).copy(alpha = highAlpha),
                    outline = Color.White.copy(alpha = 0.34f),
                    outlineVariant = Color.White.copy(alpha = 0.22f),
                )
            } else {
                lightColorScheme(
                    primary = accent,
                    onPrimary = Color.White,
                    primaryContainer = accent.copy(alpha = 0.22f),
                    onPrimaryContainer = Color(0xFF131929),
                    secondary = accent,
                    onSecondary = Color.White,
                    secondaryContainer = Color.White.copy(alpha = highAlpha),
                    onSecondaryContainer = Color(0xFF131929),
                    background = Color(0xFFEDF1FB),
                    onBackground = Color(0xFF131929),
                    surface = Color.White.copy(alpha = baseAlpha),
                    onSurface = Color(0xFF131929),
                    surfaceVariant = Color.White.copy(alpha = highAlpha),
                    onSurfaceVariant = Color(0xFF475572),
                    surfaceContainer = Color.White.copy(alpha = baseAlpha),
                    surfaceContainerHigh = Color.White.copy(alpha = highAlpha),
                    outline = Color.White.copy(alpha = 0.85f),
                    outlineVariant = Color.White.copy(alpha = 0.65f),
                )
            }
        }

        AppThemeStyle.TML_CLASSIC -> {
            // Matching tML-Pocket-Launcher's authentic "tml" sapphire palette
            val tmlAccent = if (config.accent == GlassAccentPreset.LIME) {
                if (dark) Color(0xFFA9C6FF) else Color(0xFF4369A6)
            } else {
                accent
            }
            if (dark) {
                darkColorScheme(
                    primary = tmlAccent,
                    onPrimary = Color(0xFF131B37),
                    primaryContainer = Color(0xFF34477E),
                    onPrimaryContainer = Color(0xFFF1F5FF),
                    secondary = tmlAccent,
                    onSecondary = Color(0xFF131B37),
                    secondaryContainer = Color(0xFF2B3B6B),
                    onSecondaryContainer = Color(0xFFF1F5FF),
                    background = Color(0xFF131B37),
                    onBackground = Color(0xFFF1F5FF),
                    surface = Color(0xFF1C2545),
                    onSurface = Color(0xFFF1F5FF),
                    surfaceVariant = Color(0xFF2B3B6B),
                    onSurfaceVariant = Color(0xFFBEC9EE),
                    surfaceContainer = Color(0xFF1B2444),
                    surfaceContainerHigh = Color(0xFF212B4F),
                    outline = Color(0xFF465889),
                    outlineVariant = Color(0xFF344472),
                )
            } else {
                lightColorScheme(
                    primary = tmlAccent,
                    onPrimary = Color.White,
                    primaryContainer = Color(0xFFDDE7F7),
                    onPrimaryContainer = Color(0xFF1D2A47),
                    secondary = tmlAccent,
                    onSecondary = Color.White,
                    secondaryContainer = Color(0xFFDDE7F7),
                    onSecondaryContainer = Color(0xFF1D2A47),
                    background = Color(0xFFE4ECF8),
                    onBackground = Color(0xFF1D2A47),
                    surface = Color(0xFFF6F9FF),
                    onSurface = Color(0xFF1D2A47),
                    surfaceVariant = Color(0xFFDDE7F7),
                    onSurfaceVariant = Color(0xFF53648A),
                    surfaceContainer = Color(0xFFEEF4FD),
                    surfaceContainerHigh = Color(0xFFF6F9FF),
                    outline = Color(0xFFB7C5DF),
                    outlineVariant = Color(0xFFC8D4E9),
                )
            }
        }
    }
}

@Composable
fun TMLPocketHosterTheme(
    appearance: AppAppearanceConfig = AppAppearanceConfig(),
    content: @Composable () -> Unit,
) {
    val dark = when (appearance.mode) {
        AppThemeMode.SYSTEM -> isSystemInDarkTheme()
        AppThemeMode.DARK -> true
        AppThemeMode.LIGHT -> false
    }
    val colors = buildColorScheme(appearance, dark)
    CompositionLocalProvider(LocalAppAppearance provides appearance) {
        MaterialTheme(
            colorScheme = colors,
            content = content,
        )
    }
}
