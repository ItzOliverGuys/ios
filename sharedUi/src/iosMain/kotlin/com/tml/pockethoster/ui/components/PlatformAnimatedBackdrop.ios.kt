package com.tml.pockethoster.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color

/**
 * iOS: no animated backdrop. The Rust renderer draws with OpenGL ES 3, which iOS does not offer
 * to this app, so GridBackground draws its static grid instead (the same look, not animated).
 */
internal actual fun platformAnimatedBackdropAvailable(): Boolean = false

@Composable
internal actual fun PlatformAnimatedBackdrop(
    style: Int,
    dark: Boolean,
    flowSpeed: Int,
    bgColor: Color,
    accentColor: Color,
    outlineColor: Color,
    modifier: Modifier,
) = Unit
