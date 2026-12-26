package com.tml.pockethoster.ui.pixel

import androidx.compose.ui.graphics.toComposeImageBitmap
import java.util.concurrent.ConcurrentHashMap
import java.util.prefs.Preferences
import org.jetbrains.skia.Image

// The desktop app uses its own Pixel Worlds screens; these keep the shared iOS/Android pieces compiling there.

private val prefs: Preferences? = runCatching { Preferences.userRoot().node("com/tml/pockethoster/pixel") }.getOrNull()
private val memoryPrefs = ConcurrentHashMap<String, String>()

internal actual fun platformPrefGet(key: String): String? =
    prefs?.let { runCatching { it.get(key, null) }.getOrNull() } ?: memoryPrefs[key]

internal actual fun platformPrefPut(key: String, value: String?) {
    if (value == null) memoryPrefs.remove(key) else memoryPrefs[key] = value
    prefs?.let { p -> runCatching { if (value == null) p.remove(key) else p.put(key, value) } }
}

internal actual fun systemReducedMotion(): Boolean = false

/** The first frame only. */
internal actual fun decodeCoverFrames(bytes: ByteArray, animated: Boolean): CoverFrames? =
    runCatching { CoverFrames(listOf(Image.makeFromEncoded(bytes).toComposeImageBitmap()), listOf(0)) }.getOrNull()
