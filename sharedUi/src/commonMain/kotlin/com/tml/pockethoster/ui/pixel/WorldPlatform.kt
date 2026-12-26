package com.tml.pockethoster.ui.pixel

import com.tml.pockethoster.ui.components.*
import com.tml.pockethoster.ui.navigation.*

import androidx.compose.ui.graphics.ImageBitmap

/**
 * Platform pieces of the Pixel Worlds look: a small key-value store (appearance and per-server
 * world covers), the system's reduce-motion setting and the GIF decoder for world covers.
 */

/** A value saved with [platformPrefPut], or null. */
internal expect fun platformPrefGet(key: String): String?

/** Saves [value] under [key]; null removes it. */
internal expect fun platformPrefPut(key: String, value: String?)

/** True when the system asks apps to reduce motion. */
internal expect fun systemReducedMotion(): Boolean

/** Decoded frames of a world cover and how long each one shows, in milliseconds. */
internal class CoverFrames(val frames: List<ImageBitmap>, val durationsMs: List<Int>)

/**
 * Decodes a cover GIF: every frame when [animated], otherwise only the first. Blocking; call it
 * off the main thread. Null when the bytes can't be decoded.
 */
internal expect fun decodeCoverFrames(bytes: ByteArray, animated: Boolean): CoverFrames?
