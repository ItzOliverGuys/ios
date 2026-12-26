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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.unit.DpSize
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
import java.awt.GraphicsEnvironment
import java.awt.Insets
import java.awt.MouseInfo
import java.awt.Point
import java.awt.Rectangle
import java.awt.Toolkit
import kotlin.math.hypot
import kotlin.math.roundToInt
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
 * - Screen-aware initial startup sizing so 768p / 125%–150% laptops never overflow behind the taskbar
 * - Taskbar-safe maximize bounds + true taskbar-hiding Fullscreen toggle (F11 / title bar button)
 * - Drag-to-restore anchor math when dragging the title bar out of Maximized or Fullscreen
 * - 8-direction edge/corner resize clamping without overlapping the Close button
 */
object DesktopWindowChrome {
    const val MIN_WINDOW_WIDTH = 640
    const val MIN_WINDOW_HEIGHT = 480
    const val PREFERRED_WINDOW_WIDTH = 1220
    const val PREFERRED_WINDOW_HEIGHT = 800

    /** Computes the screen's usable work area excluding taskbar/dock insets. */
    fun computeWorkAreaBounds(screenBounds: Rectangle, insets: Insets): Rectangle = Rectangle(
        screenBounds.x + insets.left,
        screenBounds.y + insets.top,
        (screenBounds.width - insets.left - insets.right).coerceAtLeast(MIN_WINDOW_WIDTH),
        (screenBounds.height - insets.top - insets.bottom).coerceAtLeast(MIN_WINDOW_HEIGHT),
    )

    /**
     * Fits the initial floating window size inside the primary monitor's usable work area so
     * compact or HiDPI-scaled laptops (e.g. 1366x768 at 125%) open cleanly above the taskbar.
     */
    fun computeInitialWindowSize(workAreaWidth: Int, workAreaHeight: Int): Dimension {
        val maxW = (workAreaWidth * 0.94).roundToInt().coerceAtLeast(1)
        val maxH = (workAreaHeight * 0.92).roundToInt().coerceAtLeast(1)
        val w = PREFERRED_WINDOW_WIDTH.coerceAtMost(maxW).coerceAtLeast(MIN_WINDOW_WIDTH.coerceAtMost(workAreaWidth))
        val h = PREFERRED_WINDOW_HEIGHT.coerceAtMost(maxH).coerceAtLeast(MIN_WINDOW_HEIGHT.coerceAtMost(workAreaHeight))
        return Dimension(w, h)
    }

    /** Detects a laptop-safe initial window size in logical dp for `rememberWindowState`. */
    fun detectInitialWindowSizeDp(): DpSize = runCatching {
        val gc = GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.defaultConfiguration
        val insets = Toolkit.getDefaultToolkit().getScreenInsets(gc)
        val work = computeWorkAreaBounds(gc.bounds, insets)
        val dim = computeInitialWindowSize(work.width, work.height)
        DpSize(dim.width.dp, dim.height.dp)
    }.getOrElse {
        DpSize(PREFERRED_WINDOW_WIDTH.dp, PREFERRED_WINDOW_HEIGHT.dp)
    }

    /** Ensures `WindowPlacement.Maximized` on an undecorated Frame never covers the Windows taskbar. */
    fun applyTaskbarSafeMaximizedBounds(frame: Frame) {
        runCatching {
            val gc = frame.graphicsConfiguration ?: return
            val insets = Toolkit.getDefaultToolkit().getScreenInsets(gc)
            val work = computeWorkAreaBounds(gc.bounds, insets)
            frame.maximizedBounds = work
            frame.minimumSize = Dimension(
                MIN_WINDOW_WIDTH.coerceAtMost(work.width),
                MIN_WINDOW_HEIGHT.coerceAtMost(work.height),
            )
        }
    }

    /**
     * Computes the restored floating window top-left position when dragging out of Maximized or
     * Fullscreen so the cursor remains anchored at the same relative spot on the title bar.
     */
    fun computeDragRestoreLocation(
        mouseX: Int,
        mouseY: Int,
        anchorRatioX: Float,
        restoredWidth: Int,
        titleBarHalfHeight: Int = 19,
        minY: Int = 0,
    ): Point {
        val ratio = anchorRatioX.coerceIn(0.1f, 0.9f)
        val x = mouseX - (restoredWidth * ratio).roundToInt()
        val y = (mouseY - titleBarHalfHeight).coerceAtLeast(minY)
        return Point(x, y)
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

private val TITLE_BAR_HEIGHT = 38.dp
private val CAPTION_BUTTON_WIDTH = 46.dp
private val CAPTION_BUTTONS_TOTAL_WIDTH = CAPTION_BUTTON_WIDTH * 4

/**
 * Wraps the entire app inside a custom-styled, theme-reactive desktop window frame:
 * - Styled title bar adapting live to Pixel Worlds, tML Classic, Pocket Grid, Frosted & Liquid Glass
 * - Taskbar-safe Maximize (`□`), true taskbar-hiding Fullscreen (`⛶` / `F11`), and drag-to-restore
 * - Unobstructed Close (`✕`) button + edge/corner resize handles while floating
 */
@Composable
fun FrameWindowScope.DesktopThemedWindowFrame(
    osDisplayName: String,
    appearance: AppAppearanceConfig,
    engineState: EngineState,
    windowState: WindowState,
    onToggleFullscreen: () -> Unit,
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
    val isFullscreen = windowState.placement == WindowPlacement.Fullscreen
    val isExpanded = isMaximized || isFullscreen

    var lastFloatingSize by remember {
        mutableStateOf(
            Dimension(
                windowState.size.width.value.roundToInt().coerceAtLeast(DesktopWindowChrome.MIN_WINDOW_WIDTH),
                windowState.size.height.value.roundToInt().coerceAtLeast(DesktopWindowChrome.MIN_WINDOW_HEIGHT),
            ),
        )
    }

    LaunchedEffect(windowState.placement, windowState.size) {
        if (windowState.placement == WindowPlacement.Floating) {
            val w = windowState.size.width.value.roundToInt()
            val h = windowState.size.height.value.roundToInt()
            if (w >= DesktopWindowChrome.MIN_WINDOW_WIDTH && h >= DesktopWindowChrome.MIN_WINDOW_HEIGHT) {
                lastFloatingSize = Dimension(w, h)
            }
        }
    }

    fun toggleMaximize() {
        DesktopWindowChrome.applyTaskbarSafeMaximizedBounds(window)
        windowState.placement = if (isMaximized) WindowPlacement.Floating else WindowPlacement.Maximized
    }

    fun restoreToFloatingAtCursor(anchorRatioX: Float): Point? {
        val mouse = runCatching { MouseInfo.getPointerInfo()?.location }.getOrNull() ?: return null
        val gcBoundsY = runCatching { window.graphicsConfiguration?.bounds?.y ?: 0 }.getOrDefault(0)
        val restoredW = lastFloatingSize.width.coerceAtLeast(DesktopWindowChrome.MIN_WINDOW_WIDTH)
        val restoredH = lastFloatingSize.height.coerceAtLeast(DesktopWindowChrome.MIN_WINDOW_HEIGHT)
        val target = DesktopWindowChrome.computeDragRestoreLocation(
            mouseX = mouse.x,
            mouseY = mouse.y,
            anchorRatioX = anchorRatioX,
            restoredWidth = restoredW,
            minY = gcBoundsY,
        )
        windowState.placement = WindowPlacement.Floating
        window.setBounds(target.x, target.y, restoredW, restoredH)
        return Point(mouse.x - target.x, mouse.y - target.y)
    }

    TMLPocketHosterTheme(appearance = appearance) {
        val colors = MaterialTheme.colorScheme
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.background)
                .then(
                    if (!isExpanded) {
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
                    isFullscreen = isFullscreen,
                    onMinimize = { windowState.isMinimized = true },
                    onToggleMaximize = ::toggleMaximize,
                    onToggleFullscreen = onToggleFullscreen,
                    onDragRestoreFromExpanded = ::restoreToFloatingAtCursor,
                    onClose = onCloseRequest,
                )
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    content()
                }
            }

            // Invisible edge & corner resize zones while floating (never overlaps caption buttons)
            if (!isExpanded) {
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
    isFullscreen: Boolean,
    onMinimize: () -> Unit,
    onToggleMaximize: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onDragRestoreFromExpanded: (anchorRatioX: Float) -> Point?,
    onClose: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val pixel = appearance.style == AppThemeStyle.PIXEL
    val isGlass = appearance.style.isGlassLike
    val isExpanded = isMaximized || isFullscreen
    val serverActive = engineState.runState == EngineRunState.STARTING ||
        engineState.runState == EngineRunState.RUNNING ||
        engineState.runState == EngineRunState.STOPPING

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(TITLE_BAR_HEIGHT),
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
            val titleContent: @Composable () -> Unit = {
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

            val doubleClickModifier = Modifier.pointerInput(isFullscreen) {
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
                                if (isFullscreen) onToggleFullscreen() else onToggleMaximize()
                            } else {
                                lastTapMs = now
                                lastTapX = pos.x
                                lastTapY = pos.y
                            }
                        }
                    }
                }
            }

            if (!isExpanded) {
                // Floating: use Compose's native WindowDraggableArea
                WindowDraggableArea(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .then(doubleClickModifier),
                ) {
                    titleContent()
                }
            } else {
                // Maximized / Fullscreen: dragging snaps cleanly back to floating under the cursor
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .then(doubleClickModifier)
                        .pointerInput(isMaximized, isFullscreen) {
                            var totalDx = 0f
                            var totalDy = 0f
                            var anchorRatio = 0.5f
                            var grabOffset: Point? = null
                            detectDragGestures(
                                onDragStart = { startOffset ->
                                    totalDx = 0f
                                    totalDy = 0f
                                    anchorRatio = if (size.width > 0) (startOffset.x / size.width.toFloat()).coerceIn(0.1f, 0.9f) else 0.5f
                                    grabOffset = null
                                },
                                onDragEnd = { grabOffset = null },
                                onDragCancel = { grabOffset = null },
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    val offset = grabOffset
                                    if (offset == null) {
                                        totalDx += dragAmount.x
                                        totalDy += dragAmount.y
                                        if (hypot(totalDx.toDouble(), totalDy.toDouble()) >= 8.0) {
                                            grabOffset = onDragRestoreFromExpanded(anchorRatio)
                                        }
                                    } else {
                                        val mouse = runCatching { MouseInfo.getPointerInfo()?.location }.getOrNull() ?: return@detectDragGestures
                                        window.setLocation(mouse.x - offset.x, mouse.y - offset.y)
                                    }
                                },
                            )
                        },
                ) {
                    titleContent()
                }
            }

            // Minimize, Maximize/Restore, Fullscreen (hides taskbar / F11), and Close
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
                kind = if (isFullscreen) CaptionButtonKind.EXIT_FULLSCREEN else CaptionButtonKind.FULLSCREEN,
                iconTint = if (isFullscreen) colors.primary else colors.onSurface,
                hoverBg = colors.primary.copy(alpha = 0.14f),
                hoverTint = colors.primary,
                onClick = onToggleFullscreen,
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

private enum class CaptionButtonKind { MINIMIZE, MAXIMIZE, RESTORE, FULLSCREEN, EXIT_FULLSCREEN, CLOSE }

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
            .width(CAPTION_BUTTON_WIDTH)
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
                    drawRect(
                        color = tint,
                        topLeft = Offset(0.6f, shift),
                        size = Size(boxW, boxH),
                        style = Stroke(width = stroke),
                    )
                    drawLine(tint, Offset(shift, 0.6f), Offset(w - 0.6f, 0.6f), strokeWidth = stroke)
                    drawLine(tint, Offset(w - 0.6f, 0.6f), Offset(w - 0.6f, h - shift), strokeWidth = stroke)
                }
                CaptionButtonKind.FULLSCREEN -> {
                    // 4 outward corner brackets (standard fullscreen glyph)
                    val arm = w * 0.34f
                    val p = 0.7f
                    // Top-left
                    drawLine(tint, Offset(p, p), Offset(p + arm, p), strokeWidth = stroke, cap = StrokeCap.Round)
                    drawLine(tint, Offset(p, p), Offset(p, p + arm), strokeWidth = stroke, cap = StrokeCap.Round)
                    // Top-right
                    drawLine(tint, Offset(w - p, p), Offset(w - p - arm, p), strokeWidth = stroke, cap = StrokeCap.Round)
                    drawLine(tint, Offset(w - p, p), Offset(w - p, p + arm), strokeWidth = stroke, cap = StrokeCap.Round)
                    // Bottom-left
                    drawLine(tint, Offset(p, h - p), Offset(p + arm, h - p), strokeWidth = stroke, cap = StrokeCap.Round)
                    drawLine(tint, Offset(p, h - p), Offset(p, h - p - arm), strokeWidth = stroke, cap = StrokeCap.Round)
                    // Bottom-right
                    drawLine(tint, Offset(w - p, h - p), Offset(w - p - arm, h - p), strokeWidth = stroke, cap = StrokeCap.Round)
                    drawLine(tint, Offset(w - p, h - p), Offset(w - p, h - p - arm), strokeWidth = stroke, cap = StrokeCap.Round)
                }
                CaptionButtonKind.EXIT_FULLSCREEN -> {
                    // 4 inward corner brackets
                    val arm = w * 0.34f
                    val p = 0.7f
                    // Top-left pointing inward
                    drawLine(tint, Offset(p, p + arm), Offset(p + arm, p + arm), strokeWidth = stroke, cap = StrokeCap.Round)
                    drawLine(tint, Offset(p + arm, p), Offset(p + arm, p + arm), strokeWidth = stroke, cap = StrokeCap.Round)
                    // Top-right pointing inward
                    drawLine(tint, Offset(w - p, p + arm), Offset(w - p - arm, p + arm), strokeWidth = stroke, cap = StrokeCap.Round)
                    drawLine(tint, Offset(w - p - arm, p), Offset(w - p - arm, p + arm), strokeWidth = stroke, cap = StrokeCap.Round)
                    // Bottom-left pointing inward
                    drawLine(tint, Offset(p, h - p - arm), Offset(p + arm, h - p - arm), strokeWidth = stroke, cap = StrokeCap.Round)
                    drawLine(tint, Offset(p + arm, h - p), Offset(p + arm, h - p - arm), strokeWidth = stroke, cap = StrokeCap.Round)
                    // Bottom-right pointing inward
                    drawLine(tint, Offset(w - p, h - p - arm), Offset(w - p - arm, h - p - arm), strokeWidth = stroke, cap = StrokeCap.Round)
                    drawLine(tint, Offset(w - p - arm, h - p), Offset(w - p - arm, h - p - arm), strokeWidth = stroke, cap = StrokeCap.Round)
                }
                CaptionButtonKind.CLOSE -> {
                    drawLine(tint, Offset(1f, 1f), Offset(w - 1f, h - 1f), strokeWidth = stroke * 1.1f, cap = StrokeCap.Round)
                    drawLine(tint, Offset(w - 1f, 1f), Offset(1f, h - 1f), strokeWidth = stroke * 1.1f, cap = StrokeCap.Round)
                }
            }
        }
    }
}

/**
 * Edge & corner resize handles that deliberately stay clear of the top-right caption buttons
 * (Minimize / Maximize / Fullscreen / Close) so clicking Close at the very corner never misfires.
 */
@Composable
private fun BoxScope.WindowResizeHandles(window: Frame) {
    val edge = 5.dp
    val corner = 10.dp

    // 4 Edges (TOP stops before caption buttons; RIGHT starts below the title bar)
    ResizeZone(window, WindowResizeEdge.LEFT, Modifier.align(Alignment.CenterStart).width(edge).fillMaxHeight().padding(vertical = corner))
    ResizeZone(window, WindowResizeEdge.RIGHT, Modifier.align(Alignment.CenterEnd).width(edge).fillMaxHeight().padding(top = TITLE_BAR_HEIGHT, bottom = corner))
    ResizeZone(window, WindowResizeEdge.TOP, Modifier.align(Alignment.TopCenter).height(edge).fillMaxWidth().padding(start = corner, end = CAPTION_BUTTONS_TOTAL_WIDTH))
    ResizeZone(window, WindowResizeEdge.BOTTOM, Modifier.align(Alignment.BottomCenter).height(edge).fillMaxWidth().padding(horizontal = corner))

    // 3 Safe Corners (TOP_RIGHT intentionally omitted so Close button owns the top-right corner)
    ResizeZone(window, WindowResizeEdge.TOP_LEFT, Modifier.align(Alignment.TopStart).size(corner))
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
