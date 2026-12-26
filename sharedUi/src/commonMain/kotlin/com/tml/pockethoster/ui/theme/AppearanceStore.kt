package com.tml.pockethoster.ui.theme

import com.tml.pockethoster.ui.components.platformPrefGet
import com.tml.pockethoster.ui.components.platformPrefPut

/**
 * The shared app's appearance, saved on the device (NSUserDefaults on iOS). With nothing saved yet,
 * a fresh install starts in Pixel Worlds, dark, with the mint accent, as the Android app does.
 */
internal object AppearanceStore {
    private const val KEY_STYLE = "appearance/theme_style"
    private const val KEY_MODE = "appearance/theme_mode"
    private const val KEY_ACCENT = "appearance/accent_preset"
    private const val KEY_WORLD_MOTION = "appearance/animated_worlds"
    private const val KEY_TRANSPARENCY = "appearance/glass_transparency"
    private const val KEY_FLOW_SPEED = "appearance/flow_speed"

    fun load(): AppAppearanceConfig = try {
        AppAppearanceConfig(
            style = AppThemeStyle.fromKey(platformPrefGet(KEY_STYLE) ?: AppThemeStyle.PIXEL.storageKey),
            mode = AppThemeMode.fromKey(platformPrefGet(KEY_MODE) ?: AppThemeMode.DARK.storageKey),
            accent = GlassAccentPreset.fromKey(platformPrefGet(KEY_ACCENT) ?: GlassAccentPreset.MINT.storageKey),
            animatedWorlds = platformPrefGet(KEY_WORLD_MOTION)?.toBooleanStrictOrNull() ?: true,
            glassTransparency = (platformPrefGet(KEY_TRANSPARENCY)?.toIntOrNull() ?: 55).coerceIn(20, 85),
            flowSpeed = (platformPrefGet(KEY_FLOW_SPEED)?.toIntOrNull() ?: 100).coerceIn(0, 200),
        )
    } catch (e: Exception) {
        AppAppearanceConfig(style = AppThemeStyle.PIXEL, mode = AppThemeMode.DARK, accent = GlassAccentPreset.MINT)
    }

    fun save(config: AppAppearanceConfig) {
        try {
            platformPrefPut(KEY_STYLE, config.style.storageKey)
            platformPrefPut(KEY_MODE, config.mode.storageKey)
            platformPrefPut(KEY_ACCENT, config.accent.storageKey)
            platformPrefPut(KEY_WORLD_MOTION, config.animatedWorlds.toString())
            platformPrefPut(KEY_TRANSPARENCY, config.glassTransparency.coerceIn(20, 85).toString())
            platformPrefPut(KEY_FLOW_SPEED, config.flowSpeed.coerceIn(0, 200).toString())
        } catch (e: Exception) {
            // Not saved: the choice still applies until the app restarts.
        }
    }
}
