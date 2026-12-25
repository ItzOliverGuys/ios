package com.tml.pockethoster.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

enum class AppThemeStyle(val storageKey: String, val label: String, val description: String) {
    PIXEL("pixel", "Pixel Worlds", "Starry skies, pixel icons and illustrated world covers"),
    DEFAULT("default", "Pocket Grid", "Crisp dark/light console with subtle grid backdrop"),
    GLASS("glass", "Frosted Glass", "Translucent frosted panels with luminous glass rims"),
    LIQUID_GLASS("liquid_glass", "Liquid Glass", "Animated flowing glass orbs & specular superellipse cards"),
    TML_CLASSIC("tml_classic", "tML Classic", "Deep Terraria / tModLoader sapphire blue interface");

    val isGlassLike: Boolean
        get() = this == GLASS || this == LIQUID_GLASS

    companion object {
        fun fromKey(key: String?): AppThemeStyle =
            entries.firstOrNull { it.storageKey == key } ?: DEFAULT
    }
}

enum class AppThemeMode(val storageKey: String, val label: String) {
    SYSTEM("system", "System"),
    DARK("dark", "Dark"),
    LIGHT("light", "Light");

    companion object {
        fun fromKey(key: String?): AppThemeMode =
            entries.firstOrNull { it.storageKey == key } ?: SYSTEM
    }
}

enum class GlassAccentPreset(
    val storageKey: String,
    val label: String,
    val darkAccent: Color,
    val lightAccent: Color,
) {
    MINT("mint", "Mint", Color(0xFF73F4AC), Color(0xFF086449)),
    LIME("lime", "Lime", Color(0xFFB4F04A), Color(0xFF5D9A08)),
    CYAN("cyan", "Ocean Cyan", Color(0xFF56CCF2), Color(0xFF0077B6)),
    VIOLET("violet", "Cosmic Violet", Color(0xFFC084FC), Color(0xFF7C3AED)),
    AMBER("amber", "Solar Gold", Color(0xFFFBBF24), Color(0xFFD97706)),
    ROSE("rose", "Rose Quartz", Color(0xFFFB7185), Color(0xFFE11D48));

    companion object {
        fun fromKey(key: String?): GlassAccentPreset =
            entries.firstOrNull { it.storageKey == key } ?: LIME
    }
}

@Immutable
data class AppAppearanceConfig(
    val style: AppThemeStyle = AppThemeStyle.DEFAULT,
    val mode: AppThemeMode = AppThemeMode.SYSTEM,
    val accent: GlassAccentPreset = GlassAccentPreset.LIME,
    val glassTransparency: Int = 55, // 20..85
    val flowSpeed: Int = 100,        // 0..200
    val animatedWorlds: Boolean = true,
)

val LocalAppAppearance = staticCompositionLocalOf { AppAppearanceConfig() }
