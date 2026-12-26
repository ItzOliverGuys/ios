package com.tml.pockethoster.ui.theme

import android.content.Context

/** Saves the appearance chosen in Settings (Android SharedPreferences); the config itself is shared UI. */
class AppearancePreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): AppAppearanceConfig = AppAppearanceConfig(
        style = AppThemeStyle.fromKey(prefs.getString(KEY_STYLE, AppThemeStyle.PIXEL.storageKey)),
        mode = AppThemeMode.fromKey(prefs.getString(KEY_MODE, AppThemeMode.DARK.storageKey)),
        accent = GlassAccentPreset.fromKey(prefs.getString(KEY_ACCENT, GlassAccentPreset.MINT.storageKey)),
        animatedWorlds = prefs.getBoolean(KEY_WORLD_MOTION, true),
        glassTransparency = prefs.getInt(KEY_TRANSPARENCY, 55).coerceIn(20, 85),
        flowSpeed = prefs.getInt(KEY_FLOW_SPEED, 100).coerceIn(0, 200),
    )

    fun save(config: AppAppearanceConfig) {
        prefs.edit()
            .putString(KEY_STYLE, config.style.storageKey)
            .putString(KEY_MODE, config.mode.storageKey)
            .putString(KEY_ACCENT, config.accent.storageKey)
            .putBoolean(KEY_WORLD_MOTION, config.animatedWorlds)
            .putInt(KEY_TRANSPARENCY, config.glassTransparency.coerceIn(20, 85))
            .putInt(KEY_FLOW_SPEED, config.flowSpeed.coerceIn(0, 200))
            .apply()
    }

    private companion object {
        const val PREFS_NAME = "pockethoster_appearance"
        const val KEY_STYLE = "theme_style"
        const val KEY_MODE = "theme_mode"
        const val KEY_ACCENT = "accent_preset"
        const val KEY_TRANSPARENCY = "glass_transparency"
        const val KEY_FLOW_SPEED = "flow_speed"
        const val KEY_WORLD_MOTION = "animated_worlds"
    }
}
