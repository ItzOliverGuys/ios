package com.tml.pockethoster.ui.rust

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.view.Choreographer
import android.view.SurfaceHolder
import android.view.SurfaceView
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Dedicated OpenGL ES 3.0 `SurfaceView` backed by the Rust `hoster-ui-rs` renderer.
 *
 * Runs all EGL/GLES rendering on a background `HandlerThread` so Liquid Glass, Frosted Glass,
 * and Pocket Grid render on the GPU with zero Compose recompositions and zero main-thread lag.
 * Identical configuration updates are deduplicated on the UI thread to avoid redundant GL passes.
 */
@SuppressLint("ViewConstructor")
class RustBackdropSurfaceView(context: Context) : SurfaceView(context), SurfaceHolder.Callback {
    private val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
    private val renderThread = HandlerThread("hoster-rust-ui").apply { start() }
    private val renderHandler = Handler(renderThread.looper)
    private val vsyncScheduled = AtomicBoolean(false)

    private var handle: Long = 0L
    private var surfaceReady = false
    private var lastFrameNanos = 0L
    private var choreographer: Choreographer? = null
    private var isAnimated = false

    // UI-thread deduplication cache so unrelated recompositions do zero JNI/handler work
    private var hasConfiguredUi = false
    private var lastUiStyle = 0
    private var lastUiDark = true
    private var lastUiFlowSpeed = 100
    private var lastUiBgArgb = 0
    private var lastUiAccentArgb = 0
    private var lastUiOutlineArgb = 0

    // Render-thread state
    private var pendingStyle = 0
    private var pendingDark = true
    private var pendingFlowSpeed = 100
    private var pendingBgArgb = 0xFF070A07.toInt()
    private var pendingAccentArgb = 0xFFB4F04A.toInt()
    private var pendingOutlineArgb = 0xFF303D2C.toInt()

    private val frameCallback = Choreographer.FrameCallback { nowNanos ->
        vsyncScheduled.set(false)
        if (!surfaceReady || handle == 0L) return@FrameCallback
        val dt = if (lastFrameNanos == 0L) {
            1f / 60f
        } else {
            ((nowNanos - lastFrameNanos).coerceIn(1_000_000L, 100_000_000L) / 1_000_000_000f)
        }
        lastFrameNanos = nowNanos
        RustBackdropBridge.nativeRenderFrame(handle, dt)
        if (isAnimated && surfaceReady) {
            scheduleNextFrame()
        }
    }

    init {
        holder.addCallback(this)
        renderHandler.post {
            choreographer = Choreographer.getInstance()
            handle = RustBackdropBridge.nativeCreate(density)
        }
    }

    fun updateAppearance(
        style: Int,
        dark: Boolean,
        flowSpeed: Int,
        bgArgb: Int,
        accentArgb: Int,
        outlineArgb: Int,
    ) {
        if (hasConfiguredUi &&
            lastUiStyle == style &&
            lastUiDark == dark &&
            lastUiFlowSpeed == flowSpeed &&
            lastUiBgArgb == bgArgb &&
            lastUiAccentArgb == accentArgb &&
            lastUiOutlineArgb == outlineArgb
        ) {
            return
        }
        hasConfiguredUi = true
        lastUiStyle = style
        lastUiDark = dark
        lastUiFlowSpeed = flowSpeed
        lastUiBgArgb = bgArgb
        lastUiAccentArgb = accentArgb
        lastUiOutlineArgb = outlineArgb

        renderHandler.post {
            pendingStyle = style
            pendingDark = dark
            pendingFlowSpeed = flowSpeed
            pendingBgArgb = bgArgb
            pendingAccentArgb = accentArgb
            pendingOutlineArgb = outlineArgb
            isAnimated = (style == 2 && flowSpeed > 0)
            if (handle != 0L) {
                RustBackdropBridge.nativeConfigure(
                    handle = handle,
                    style = style,
                    dark = dark,
                    flowSpeed = flowSpeed,
                    bgArgb = bgArgb,
                    accentArgb = accentArgb,
                    outlineArgb = outlineArgb,
                )
                if (surfaceReady) {
                    lastFrameNanos = 0L
                    scheduleNextFrame()
                }
            }
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        val surface = holder.surface
        renderHandler.post {
            if (handle == 0L) {
                handle = RustBackdropBridge.nativeCreate(density)
            }
            if (handle != 0L) {
                RustBackdropBridge.nativeConfigure(
                    handle = handle,
                    style = pendingStyle,
                    dark = pendingDark,
                    flowSpeed = pendingFlowSpeed,
                    bgArgb = pendingBgArgb,
                    accentArgb = pendingAccentArgb,
                    outlineArgb = pendingOutlineArgb,
                )
                surfaceReady = RustBackdropBridge.nativeSetSurface(handle, surface)
                lastFrameNanos = 0L
                if (surfaceReady) {
                    scheduleNextFrame()
                }
            }
        }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        renderHandler.post {
            if (handle != 0L && surfaceReady) {
                RustBackdropBridge.nativeResize(handle, width, height, density)
                scheduleNextFrame()
            }
        }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        renderHandler.post {
            surfaceReady = false
            vsyncScheduled.set(false)
            choreographer?.removeFrameCallback(frameCallback)
            if (handle != 0L) {
                RustBackdropBridge.nativeSetSurface(handle, null)
            }
        }
    }

    fun release() {
        holder.removeCallback(this)
        renderHandler.post {
            surfaceReady = false
            vsyncScheduled.set(false)
            choreographer?.removeFrameCallback(frameCallback)
            if (handle != 0L) {
                RustBackdropBridge.nativeDestroy(handle)
                handle = 0L
            }
            renderThread.quitSafely()
        }
    }

    private fun scheduleNextFrame() {
        val c = choreographer ?: return
        if (vsyncScheduled.compareAndSet(false, true)) {
            c.postFrameCallback(frameCallback)
        }
    }
}
