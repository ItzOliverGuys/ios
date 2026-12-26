package com.tml.pockethoster.ui.pixel

import com.tml.pockethoster.ui.components.*
import com.tml.pockethoster.ui.navigation.*

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Codec
import org.jetbrains.skia.Data
import platform.Foundation.NSUserDefaults
import platform.UIKit.UIAccessibilityIsReduceMotionEnabled

internal actual fun platformPrefGet(key: String): String? =
    NSUserDefaults.standardUserDefaults.stringForKey(key)

internal actual fun platformPrefPut(key: String, value: String?) {
    val defaults = NSUserDefaults.standardUserDefaults
    if (value == null) defaults.removeObjectForKey(key) else defaults.setObject(value, forKey = key)
}

internal actual fun systemReducedMotion(): Boolean = UIAccessibilityIsReduceMotionEnabled()

/**
 * Skia's codec decodes the GIF frame by frame into one working bitmap (each frame builds on the
 * one before it, so the previous frame is passed as the prior frame), and each frame is cloned
 * into its own immutable image. A 224×120 cover is about 105 KiB per frame.
 */
internal actual fun decodeCoverFrames(bytes: ByteArray, animated: Boolean): CoverFrames? {
    val codec = Codec.makeFromData(Data.makeFromBytes(bytes))
    try {
        val info = codec.imageInfo
        if (info.width <= 0 || info.height <= 0) return null
        val count = if (animated) codec.frameCount.coerceAtLeast(1) else 1
        val durations = if (count > 1) codec.framesInfo.map { it.duration } else listOf(0)
        val work = Bitmap()
        try {
            work.allocPixels(info)
            val frames = ArrayList<ImageBitmap>(count)
            for (i in 0 until count) {
                if (i == 0) {
                    codec.readPixels(work, 0)
                } else {
                    // Reuse the previous frame already in the bitmap; fall back to a full decode.
                    try {
                        codec.readPixels(work, i, i - 1)
                    } catch (e: Exception) {
                        codec.readPixels(work, i)
                    }
                }
                val copy = work.makeClone()
                copy.setImmutable()
                frames.add(copy.asComposeImageBitmap())
            }
            return CoverFrames(frames, List(frames.size) { durations.getOrElse(it) { 100 } })
        } finally {
            work.close()
        }
    } catch (e: Exception) {
        return null
    } finally {
        codec.close()
    }
}
