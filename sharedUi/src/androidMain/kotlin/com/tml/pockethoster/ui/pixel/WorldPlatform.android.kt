package com.tml.pockethoster.ui.pixel

import com.tml.pockethoster.ui.components.*
import com.tml.pockethoster.ui.navigation.*

import android.animation.ValueAnimator
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.asImageBitmap
import java.util.concurrent.ConcurrentHashMap

// The Android app keeps its own screens (with SharedPreferences and android.graphics.Movie); the
// shared screens only need these to compile and work plainly there.

private val memoryPrefs = ConcurrentHashMap<String, String>()

internal actual fun platformPrefGet(key: String): String? = memoryPrefs[key]

internal actual fun platformPrefPut(key: String, value: String?) {
    if (value == null) memoryPrefs.remove(key) else memoryPrefs[key] = value
}

internal actual fun systemReducedMotion(): Boolean = !ValueAnimator.areAnimatorsEnabled()

/** The first frame only. */
internal actual fun decodeCoverFrames(bytes: ByteArray, animated: Boolean): CoverFrames? {
    val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
    return CoverFrames(listOf(bitmap.asImageBitmap()), listOf(0))
}
