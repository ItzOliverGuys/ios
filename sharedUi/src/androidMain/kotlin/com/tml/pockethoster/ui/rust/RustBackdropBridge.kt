package com.tml.pockethoster.ui.rust

import android.view.Surface

/**
 * JNI bridge to `libhoster_ui.so` (`native/hoster-ui-rs/`).
 * Fails safely to [isAvailable] = false on JVM tests or builds without the native `.so`.
 */
object RustBackdropBridge {
    val isAvailable: Boolean by lazy {
        runCatching {
            System.loadLibrary("hoster_ui")
            true
        }.getOrDefault(false)
    }

    @JvmStatic
    external fun nativeCreate(density: Float): Long

    @JvmStatic
    external fun nativeDestroy(handle: Long)

    @JvmStatic
    external fun nativeSetSurface(handle: Long, surface: Surface?): Boolean

    @JvmStatic
    external fun nativeResize(handle: Long, width: Int, height: Int, density: Float)

    @JvmStatic
    external fun nativeConfigure(
        handle: Long,
        style: Int,
        dark: Boolean,
        flowSpeed: Int,
        bgArgb: Int,
        accentArgb: Int,
        outlineArgb: Int,
    )

    @JvmStatic
    external fun nativeRenderFrame(handle: Long, dtSecs: Float): Boolean
}
