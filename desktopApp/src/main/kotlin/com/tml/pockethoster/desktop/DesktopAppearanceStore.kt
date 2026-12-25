package com.tml.pockethoster.desktop

import com.tml.pockethoster.ui.theme.AppAppearanceConfig
import com.tml.pockethoster.ui.theme.AppThemeMode
import com.tml.pockethoster.ui.theme.AppThemeStyle
import com.tml.pockethoster.ui.theme.GlassAccentPreset
import java.io.File
import java.util.Properties

/** Saves and loads the desktop appearance config, defaulting to Pixel Worlds (Dark · Mint). */
class DesktopAppearanceStore(private val file: File) {
    fun load(): AppAppearanceConfig {
        if (!file.isFile) {
            return defaultAppearance()
        }
        return runCatching {
            val props = Properties().apply { file.inputStream().use(::load) }
            AppAppearanceConfig(
                style = AppThemeStyle.fromKey(props.getProperty("style", AppThemeStyle.PIXEL.storageKey)),
                mode = AppThemeMode.fromKey(props.getProperty("mode", AppThemeMode.DARK.storageKey)),
                accent = GlassAccentPreset.fromKey(props.getProperty("accent", GlassAccentPreset.MINT.storageKey)),
                glassTransparency = props.getProperty("transparency")?.toIntOrNull()?.coerceIn(20, 85) ?: 55,
                flowSpeed = props.getProperty("flowSpeed")?.toIntOrNull()?.coerceIn(0, 200) ?: 100,
                animatedWorlds = props.getProperty("animatedWorlds", "true").toBooleanStrictOrNull() ?: true,
            )
        }.getOrElse {
            defaultAppearance()
        }
    }

    fun save(config: AppAppearanceConfig) {
        runCatching {
            file.parentFile?.mkdirs()
            val props = Properties().apply {
                setProperty("style", config.style.storageKey)
                setProperty("mode", config.mode.storageKey)
                setProperty("accent", config.accent.storageKey)
                setProperty("transparency", config.glassTransparency.coerceIn(20, 85).toString())
                setProperty("flowSpeed", config.flowSpeed.coerceIn(0, 200).toString())
                setProperty("animatedWorlds", config.animatedWorlds.toString())
            }
            file.outputStream().use { props.store(it, "tML Pocket Hoster PC Appearance") }
        }
    }

    private fun defaultAppearance(): AppAppearanceConfig = AppAppearanceConfig(
        style = AppThemeStyle.PIXEL,
        mode = AppThemeMode.DARK,
        accent = GlassAccentPreset.MINT,
        animatedWorlds = true,
    )
}
