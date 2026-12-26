package com.tml.pockethoster.desktop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.FrameWindowScope
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowState
import com.tml.pockethoster.engine.EngineRunState
import com.tml.pockethoster.engine.EngineState
import com.tml.pockethoster.ui.app.PixelIcon
import com.tml.pockethoster.ui.app.pixelTitleFontFamily
import com.tml.pockethoster.ui.res.Res
import com.tml.pockethoster.ui.res.ic_brand_logo
import com.tml.pockethoster.ui.res.pixel_isle
import com.tml.pockethoster.ui.theme.AppAppearanceConfig
import com.tml.pockethoster.ui.theme.AppThemeMode
import com.tml.pockethoster.ui.theme.AppThemeStyle
import com.tml.pockethoster.ui.theme.TMLPocketHosterTheme
import java.awt.Color as AwtColor
import java.awt.Cursor
import java.awt.Dimension
import java.awt.Frame
import java.awt.Insets
import java.awt.MouseInfo
import java.awt.Point
import java.awt.Rectangle
import java.awt.Toolkit
import org.jetbrains.compose.resources.painterResource

/** Edge or corner being dragged to resize an undecorated desktop window. */
enum class WindowResizeEdge(val awtCursorType: Int) {
    LEFT(Cursor.W_RESIZE_CURSOR),
    RIGHT(Cursor.E_RESIZE_CURSOR),
    TOP(Cursor.N_RESIZE_CURSOR),
    BOTTOM(Cursor.S_RESIZE_CURSOR),
    TOP_LEFT(Cursor.NW_RESIZE_CURSOR),
    TOP_RIGHT(Cursor.NE_RESIZE_CURSOR),
    BOTTOM_LEFT(Cursor.SW_RESIZE_CURSOR),
    BOTTOM_RIGHT(Cursor.SE_RESIZE_CURSOR),
}

/**
 * Pure-Kotlin geometry and chrome helpers for the undecorated Compose Desktop window:
 * - Taskbar-safe maximize bounds on Windows 10/11 & Linux
 * - 8-direction edge/corner resize clamping
 * - Theme-matched AWT backdrop color (prevents white flashes during resize)
 */
object DesktopWindowChrome {
    const val MIN_WINDOW_WIDTH = 760
    const val MIN_WINDOW_HEIGHT = 540

    /** Computes the screen's usable work area excluding taskbar/dock insets. */
    fun computeWorkAreaBounds(screenBounds: Rectangle, insets: Insets): Rectangle = Rectangle(
        screenBounds.x + insets.left,
        screenBounds.y + insets.top,
        (screenBounds.width - insets.left - insets.right).coerceAtLeast(MIN_WINDOW_WIDTH),
        (screenBounds.height - insets.top - insets.bottom).coerceAtLeast(MIN_WINDOW_HEIGHT),
    )

    /** Ensures `WindowPlacement.Maximized` on an undecorated Frame never covers the Windows taskbar. */
    fun applyTaskbarSafeMaximizedBounds(frame: Frame) {
        runCatching {
            val gc = frame.graphicsConfiguration ?: return
            val insets = Toolkit.getDefaultToolkit().getScreenInsets(gc)
            frame.maximizedBounds = computeWorkAreaBounds(gc.bounds, insets)
            frame.minimumSize = Dimension(MIN_WINDOW_WIDTH, MIN_WINDOW_HEIGHT)
        }
    }

    /** Computes new window bounds for an edge/corner drag while enforcing minimum dimensions. */
    fun computeResizedBounds(
        start: Rectangle,
        edge: WindowResizeEdge,
        dx: Int,
        dy: Int,
        minWidth: Int = MIN_WINDOW_WIDTH,
        minHeight: Int = MIN_WINDOW_HEIGHT,
    ): Rectangle {
        var x = start.x
        var y = start.y
        var w = start.width
        var h = start.height

        when (edge) {
            WindowResizeEdge.RIGHT, WindowResizeEdge.TOP_RIGHT, WindowResizeEdge.BOTTOM_RIGHT -> {
                w = (start.width + dx).coerceAtLeast(minWidth)
            }
            WindowResizeEdge.LEFT, WindowResizeEdge.TOP_LEFT, WindowResizeEdge.BOTTOM_LEFT -> {
                val newW = (start.width - dx).coerceAtLeast(minWidth)
                x = start.x + (start.width - newW)
                w = newW
            }
            else -> Unit
        }

        when (edge) {
            WindowResizeEdge.BOTTOM, WindowResizeEdge.BOTTOM_LEFT, WindowResizeEdge.BOTTOM_RIGHT -> {
                h = (start.height + dy).coerceAtLeast(minHeight)
            }
            WindowResizeEdge.TOP, WindowResizeEdge.TOP_LEFT, WindowResizeEdge.TOP_RIGHT -> {
                val newH = (start.height - dy).coerceAtLeast(minHeight)
                y = start.y + (start.height - newH)
                h = newH
            }
            else -> Unit
        }

        return Rectangle(x, y, w, h)
    }

    /** Matches the underlying AWT Frame background to the active theme so resize never flashes white. */
    fun backdropRgb(appearance: AppAppearanceConfig, dark: Boolean): Int = when (appearance.style) {
        AppThemeStyle.PIXEL -> if (dark) 0x0E1222 else 0xF1F4FF
        AppThemeStyle.DEFAULT -> if (dark) 0x070A07 else 0xF5F8EF
        AppThemeStyle.GLASS -> if (dark) 0x070C16 else 0xEAF0FA
        AppThemeStyle.LIQUID_GLASS -> if (dark) 0x080B14 else 0xEDF1FB
        AppThemeStyle.TML_CLASSIC -> if (dark) 0x131B37 else 0xE4ECF8
    }

    fun applyAwtBackdrop(frame: Frame, appearance: AppAppearanceConfig, dark: Boolean) {
        runCatching {
            frame.background = AwtColor(backdropRgb(appearance, dark))
        }
    }
}

/**
 * Wraps the entire app inside a custom-styled, theme-reactive desktop window frame:
 * - Styled title bar adapting live to Pixel Worlds, tML Classic, Pocket Grid, Frosted & Liquid Glass
 * - Native drag-to-move, double-click to maximize/restore, taskbar-safe maximize
 * - 8-direction invisible edge & corner resize handles when floating
 */
@Composable
fun FrameWindowScope.DesktopThemedWindowFrame(
    osDisplayName: String,
    appearance: AppAppearanceConfig,
    engineState: EngineState,
    windowState: WindowState,
    onCloseRequest: () -> Unit,
    content: @Composable () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val dark = when (appearance.mode) {
        AppThemeMode.SYSTEM -> systemDark
        AppThemeMode.DARK -> true
        AppThemeMode.LIGHT -> false
    }
    val isMaximized = windowState.placement == WindowPlacement.Maximized

    fun toggleMaximize() {
        DesktopWindowChrome.applyTaskbarSafeMaximizedBounds(window)
        windowState.placement = if (isMaximized) WindowPlacement.Floating else WindowPlacement.Maximized
    }

    TMLPocketHosterTheme(appearance = appearance) {
        val colors = MaterialTheme.colorScheme
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.background)
                .then(
                    if (!isMaximized) {
                        Modifier.border(1.dp, colors.outlineVariant.copy(alpha = 0.85f))
                    } else {
                        Modifier
                    },
                ),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                ThemedCustomTitleBar(
                    osDisplayName = osDisplayName,
                    appearance = appearance,
                    dark = dark,
                    engineState = engineState,
                    isMaximized = isMaximized,
                    onMinimize = { windowState.isMinimized = true },
                    onToggleMaximize = ::toggleMaximize,
                    onClose = onCloseRequest,
                )
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    content()
                }
            }

            // Invisible edge & corner resize zones while floating
            if (!isMaximized) {
                WindowResizeHandles(window = window)
            }
        }
    }
}

@Composable
private fun FrameWindowScope.ThemedCustomTitleBar(
    osDisplayName: String,
    appearance: AppAppearanceConfig,
    dark: Boolean,
    engineState: EngineState,
    isMaximized: Boolean,
    onMinimize: () -> Unit,
    onToggleMaximize: () -> Unit,
    onClose: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val pixel = appearance.style == AppThemeStyle.PIXEL
    val isGlass = appearance.style.isGlassLike
    val serverActive = engineState.runState == EngineRunState.STARTING ||
        engineState.runState == EngineRunState.RUNNING ||
        engineState.runState == EngineRunState.STOPPING

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(38.dp),
    ) {
        // Theme-specific title bar backdrop artwork
        Canvas(modifier = Modifier.matchParentSize()) {
            val w = size.width
            val h = size.height
            when (appearance.style) {
                AppThemeStyle.PIXEL -> {
                    val top = if (dark) Color(0xFF1B1C3A) else Color(0xFFE5E6FF)
                    val bottom = if (dark) Color(0xFF12182E) else Color(0xFFE8EEFC)
                    drawRect(Brush.verticalGradient(listOf(top, bottom)))
                    // Subtle pixel stars matching GridBackground's night sky
                    repeat(18) { i ->
                        val sx = w * ((i * 173 + 29) % 227) / 227f
                        val sy = h * ((i * 71 + 11) % 89) / 89f
                        drawRect(
                            color = colors.outline.copy(alpha = if (dark) 0.36f else 0.28f),
                            topLeft = Offset(sx, sy),
                            size = Size(1.5.dp.toPx(), 1.5.dp.toPx()),
                        )
                    }
                }
                AppThemeStyle.DEFAULT -> {
                    drawRect(colors.surfaceContainer)
                    // Subtle console grid ticks along the bar
                    val spacing = 24.dp.toPx()
                    var x = spacing
                    val tickColor = colors.outlineVariant.copy(alpha = 0.45f)
                    while (x < w) {
                        drawLine(tickColor, Offset(x, 0f), Offset(x, h), strokeWidth = 1.dp.toPx())
                        x += spacing
                    }
                }
                AppThemeStyle.TML_CLASSIC -> {
                    val left = if (dark) Color(0xFF1B2444) else Color(0xFFEEF4FD)
                    val right = if (dark) Color(0xFF162040) else Color(0xFFE4ECF8)
                    drawRect(Brush.horizontalGradient(listOf(left, right)))
                    // Subtle top sapphire bevel highlight
                    drawLine(
                        color = colors.primary.copy(alpha = if (dark) 0.22f else 0.16f),
                        start = Offset(0f, 0.5f),
                        end = Offset(w, 0.5f),
                        strokeWidth = 1.dp.toPx(),
                    )
                }
                AppThemeStyle.GLASS -> {
                    val base = if (dark) Color(0xFF0E1728) else Color(0xFFEAF0FA)
                    drawRect(base)
                    drawRect(
                        Brush.horizontalGradient(
                            colors = listOf(colors.primary.copy(alpha = if (dark) 0.14f else 0.10f), Color.Transparent),
                            endX = w * 0.45f,
                        ),
                    )
                    drawLine(
                        color = Color.White.copy(alpha = if (dark) 0.16f else 0.72f),
                        start = Offset(0f, 0.5f),
                        end = Offset(w, 0.5f),
                        strokeWidth = 1.dp.toPx(),
                    )
                }
                AppThemeStyle.LIQUID_GLASS -> {
                    val base = if (dark) Color(0xFF0A0F1D) else Color(0xFFEDF1FB)
                    drawRect(base)
                    drawRect(
                        Brush.radialGradient(
                            colors = listOf(colors.primary.copy(alpha = if (dark) 0.28f else 0.20f), Color.Transparent),
                            center = Offset(w * 0.16f, h * 0.5f),
                            radius = w * 0.35f,
                        ),
                    )
                    drawLine(
                        color = Color.White.copy(alpha = if (dark) 0.24f else 0.85f),
                        start = Offset(0f, 0.5f),
                        end = Offset(w, 0.5f),
                        strokeWidth = 1.dp.toPx(),
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Draggable + double-click-to-maximize title area
            WindowDraggableArea(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .pointerInput(Unit) {
                        var lastTapMs = 0L
                        var lastTapX = 0f
                        var lastTapY = 0f
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                if (event.type == PointerEventType.Press && event.buttons.isPrimaryPressed) {
                                    val pos = event.changes.firstOrNull()?.position ?: continue
                                    val now = System.currentTimeMillis()
                                    val dx = pos.x - lastTapX
                                    val dy = pos.y - lastTapY
                                    if (now - lastTapMs <= 350L && (dx * dx + dy * dy) <= 64f) {
                                        lastTapMs = 0L
                                        onToggleMaximize()
                                    } else {
                                        lastTapMs = now
                                        lastTapX = pos.x
                                        lastTapY = pos.y
                                    }
                                }
                            }
                        }
                    },
            ) {
                Row(
                    modifier = Modifier.fillMaxSize().padding(start = 12.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (pixel) {
                        PixelIcon(Res.drawable.pixel_isle, Modifier.size(20.dp))
                        Text(
                            text = buildAnnotatedString {
                                withStyle(SpanStyle(color = colors.primary)) { append("tML ") }
                                append("Pocket Hoster")
                            },
                            fontFamily = pixelTitleFontFamily(),
                            fontSize = 20.sp,
                            lineHeight = 20.sp,
                            color = colors.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    } else {
                        Image(
                            painter = painterResource(Res.drawable.ic_brand_logo),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = "tML Pocket Hoster",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = colors.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    // Subtle OS / theme badge
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = if (isGlass) colors.primary.copy(alpha = 0.16f) else colors.surfaceVariant.copy(alpha = 0.85f),
                        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.6f)),
                    ) {
                        Text(
                            text = "$osDisplayName · ${appearance.style.label}",
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            fontSize = 10.sp,
                            lineHeight = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isGlass) colors.primary else colors.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }

                    // Live server indicator pill when hosting
                    if (serverActive) {
                        val isOnline = engineState.runState == EngineRunState.RUNNING
                        val dotColor = if (isOnline) colors.primary else Color(0xFFEAB308)
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = dotColor.copy(alpha = 0.15f),
                            border = BorderStroke(1.dp, dotColor.copy(alpha = 0.4f)),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Box(Modifier.size(6.dp).clip(CircleShape).background(dotColor))
                                Text(
                                    text = "${engineState.serverName ?: "Server"} · ${if (isOnline) "Online" else engineState.runState.name.lowercase()}",
                                    fontSize = 10.sp,
                                    lineHeight = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }

            // Native-style Minimize, Maximize/Restore, and Close controls
            TitleBarCaptionButton(
                kind = CaptionButtonKind.MINIMIZE,
                iconTint = colors.onSurface,
                hoverBg = colors.onSurface.copy(alpha = 0.10f),
                hoverTint = colors.onSurface,
                onClick = onMinimize,
            )
            TitleBarCaptionButton(
                kind = if (isMaximized) CaptionButtonKind.RESTORE else CaptionButtonKind.MAXIMIZE,
                iconTint = colors.onSurface,
                hoverBg = colors.onSurface.copy(alpha = 0.10f),
                hoverTint = colors.onSurface,
                onClick = onToggleMaximize,
            )
            TitleBarCaptionButton(
                kind = CaptionButtonKind.CLOSE,
                iconTint = colors.onSurface,
                hoverBg = Color(0xFFE81123),
                hoverTint = Color.White,
                onClick = onClose,
            )
        }

        HorizontalDivider(
            modifier = Modifier.align(Alignment.BottomCenter),
            color = if (pixel) colors.primary.copy(alpha = 0.25f) else colors.outlineVariant.copy(alpha = 0.65f),
        )
    }
}

private enum class CaptionButtonKind { MINIMIZE, MAXIMIZE, RESTORE, CLOSE }

@Composable
private fun TitleBarCaptionButton(
    kind: CaptionButtonKind,
    iconTint: Color,
    hoverBg: Color,
    hoverTint: Color,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val tint = if (hovered) hoverTint else iconTint

    Box(
        modifier = Modifier
            .width(46.dp)
            .fillMaxHeight()
            .background(if (hovered) hoverBg else Color.Transparent)
            .hoverable(interactionSource)
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(11.dp)) {
            val stroke = 1.25.dp.toPx()
            val w = size.width
            val h = size.height
            when (kind) {
                CaptionButtonKind.MINIMIZE -> {
                    drawLine(tint, Offset(0.5f, h * 0.55f), Offset(w - 0.5f, h * 0.55f), strokeWidth = stroke, cap = StrokeCap.Round)
                }
                CaptionButtonKind.MAXIMIZE -> {
                    drawRect(
                        color = tint,
                        topLeft = Offset(0.8f, 0.8f),
                        size = Size(w - 1.6f, h - 1.6f),
                        style = Stroke(width = stroke),
                    )
                }
                CaptionButtonKind.RESTORE -> {
                    val shift = 2.4.dp.toPx()
                    val boxW = w - shift - 0.8f
                    val boxH = h - shift - 0.8f
                    // Front square
                    drawRect(
                        color = tint,
                        topLeft = Offset(0.6f, shift),
                        size = Size(boxW, boxH),
                        style = Stroke(width = stroke),
                    )
                    // Back peek (top & right edges)
                    drawLine(tint, Offset(shift, 0.6f), Offset(w - 0.6f, 0.6f), strokeWidth = stroke)
                    drawLine(tint, Offset(w - 0.6f, 0.6f), Offset(w - 0.6f, h - shift), strokeWidth = stroke)
                }
                CaptionButtonKind.CLOSE -> {
                    drawLine(tint, Offset(1f, 1f), Offset(w - 1f, h - 1f), strokeWidth = stroke * 1.1f, cap = StrokeCap.Round)
                    drawLine(tint, Offset(w - 1f, 1f), Offset(1f, h - 1f), strokeWidth = stroke * 1.1f, cap = StrokeCap.Round)
                }
            }
        }
    }
}

@Composable
private fun BoxScope.WindowResizeHandles(window: Frame) {
    val edge = 6.dp
    val corner = 10.dp

    // 4 Edges
    ResizeZone(window, WindowResizeEdge.LEFT, Modifier.align(Alignment.CenterStart).width(edge).fillMaxHeight().padding(vertical = corner))
    ResizeZone(window, WindowResizeEdge.RIGHT, Modifier.align(Alignment.CenterEnd).width(edge).fillMaxHeight().padding(vertical = corner))
    ResizeZone(window, WindowResizeEdge.TOP, Modifier.align(Alignment.TopCenter).height(edge).fillMaxWidth().padding(horizontal = corner))
    ResizeZone(window, WindowResizeEdge.BOTTOM, Modifier.align(Alignment.BottomCenter).height(edge).fillMaxWidth().padding(horizontal = corner))

    // 4 Corners (on top of edges)
    ResizeZone(window, WindowResizeEdge.TOP_LEFT, Modifier.align(Alignment.TopStart).size(corner))
    ResizeZone(window, WindowResizeEdge.TOP_RIGHT, Modifier.align(Alignment.TopEnd).size(corner))
    ResizeZone(window, WindowResizeEdge.BOTTOM_LEFT, Modifier.align(Alignment.BottomStart).size(corner))
    ResizeZone(window, WindowResizeEdge.BOTTOM_RIGHT, Modifier.align(Alignment.BottomEnd).size(corner))
}

@Composable
private fun ResizeZone(window: Frame, edge: WindowResizeEdge, modifier: Modifier) {
    val pointerIcon = remember(edge) { PointerIcon(Cursor.getPredefinedCursor(edge.awtCursorType)) }
    Box(
        modifier = modifier
            .pointerHoverIcon(pointerIcon)
            .pointerInput(edge) {
                var startMouse: Point? = null
                var startBounds: Rectangle? = null
                detectDragGestures(
                    onDragStart = {
                        startMouse = runCatching { MouseInfo.getPointerInfo()?.location }.getOrNull()
                        startBounds = window.bounds
                    },
                    onDragEnd = {
                        startMouse = null
                        startBounds = null
                    },
                    onDragCancel = {
                        startMouse = null
                        startBounds = null
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        val origin = startMouse ?: return@detectDragGestures
                        val initial = startBounds ?: return@detectDragGestures
                        val current = runCatching { MouseInfo.getPointerInfo()?.location }.getOrNull() ?: return@detectDragGestures
                        val next = DesktopWindowChrome.computeResizedBounds(
                            start = initial,
                            edge = edge,
                            dx = current.x - origin.x,
                            dy = current.y - origin.y,
                        )
                        window.setBounds(next.x, next.y, next.width, next.height)
                    },
                )
            },
    )
}
