package com.tml.pockethoster.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color

/**
 * Desktop (Windows / Linux): uses GridBackground's Compose Skiko Canvas backdrop across all four
 * themes without requiring the Android-only GLES3 SurfaceView library.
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
