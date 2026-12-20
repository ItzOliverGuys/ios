package com.tml.pockethoster.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.tml.pockethoster.ui.rust.RustBackdropBridge
import com.tml.pockethoster.ui.rust.RustBackdropSurfaceView

/** Android: the Rust GLES3 backdrop (libhoster_ui.so, native/hoster-ui-rs) in a SurfaceView. */
internal actual fun platformAnimatedBackdropAvailable(): Boolean = RustBackdropBridge.isAvailable

@Composable
internal actual fun PlatformAnimatedBackdrop(
    style: Int,
    dark: Boolean,
    flowSpeed: Int,
    bgColor: Color,
    accentColor: Color,
    outlineColor: Color,
    modifier: Modifier,
) {
    val context = LocalContext.current
    val rustView = remember(context) { RustBackdropSurfaceView(context) }
    DisposableEffect(rustView) {
        onDispose { rustView.release() }
    }
    AndroidView(
        factory = { rustView },
        update = { view ->
            view.updateAppearance(
                style = style,
                dark = dark,
                flowSpeed = flowSpeed,
                bgArgb = bgColor.toArgb(),
                accentArgb = accentColor.toArgb(),
                outlineArgb = outlineColor.toArgb(),
            )
        },
        modifier = modifier,
    )
}
