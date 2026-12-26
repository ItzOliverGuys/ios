package com.tml.pockethoster.desktop

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary
import com.tml.pockethoster.ui.theme.AppAppearanceConfig
import com.tml.pockethoster.ui.theme.AppThemeStyle
import java.awt.Color as AwtColor
import java.awt.Window

/** RGB colors applied to the native window title bar, title text, and border. */
data class WindowChromeColors(
    val captionRgb: Int,
    val textRgb: Int,
    val borderRgb: Int,
    val dark: Boolean,
)

/**
 * Syncs the native Windows 10/11 title bar (DWM non-client chrome) and AWT window backdrop with
 * the active [AppAppearanceConfig].
 *
 * - Windows 11 (build 22000+): sets dark/light window chrome AND exact theme RGB colors for the
 *   caption bar, title text, and window border (`DWMWA_CAPTION_COLOR`, `DWMWA_TEXT_COLOR`,
 *   `DWMWA_BORDER_COLOR`).
 * - Windows 10 (1903/2004+): toggles `DWMWA_USE_IMMERSIVE_DARK_MODE` (attribute 20, falling back
 *   to 19) so dark themes get a dark native title bar instead of bright white.
 * - Linux / macOS: updates AWT background only and never loads Windows DLLs.
 */
object DesktopWindowChrome {
    private const val DWMWA_USE_IMMERSIVE_DARK_MODE_BEFORE_20H1 = 19
    private const val DWMWA_USE_IMMERSIVE_DARK_MODE = 20
    private const val DWMWA_BORDER_COLOR = 34
    private const val DWMWA_CAPTION_COLOR = 35
    private const val DWMWA_TEXT_COLOR = 36

    private const val SWP_NOSIZE = 0x0001
    private const val SWP_NOMOVE = 0x0002
    private const val SWP_NOZORDER = 0x0004
    private const val SWP_NOACTIVATE = 0x0010
    private const val SWP_FRAMECHANGED = 0x0020
    private const val SWP_REFRESH_FRAME = SWP_NOSIZE or SWP_NOMOVE or SWP_NOZORDER or SWP_NOACTIVATE or SWP_FRAMECHANGED

    private interface DwmApi : StdCallLibrary {
        fun DwmSetWindowAttribute(
            hwnd: Pointer,
            dwAttribute: Int,
            pvAttribute: IntByReference,
            cbAttribute: Int,
        ): Int
    }

    private interface User32Api : StdCallLibrary {
        fun SetWindowPos(
            hWnd: Pointer,
            hWndInsertAfter: Pointer?,
            x: Int,
            y: Int,
            cx: Int,
            cy: Int,
            uFlags: Int,
        ): Boolean
    }

    private val dwmApi: DwmApi? by lazy {
        runCatching { Native.load("dwmapi", DwmApi::class.java) }.getOrNull()
    }

    private val user32Api: User32Api? by lazy {
        runCatching { Native.load("user32", User32Api::class.java) }.getOrNull()
    }

    /** Maps the active theme style and dark/light mode to matching title bar RGB colors. */
    fun resolveColors(appearance: AppAppearanceConfig, dark: Boolean): WindowChromeColors = when (appearance.style) {
        AppThemeStyle.PIXEL -> if (dark) {
            WindowChromeColors(captionRgb = 0x12182E, textRgb = 0xF6F7FF, borderRgb = 0x353D5D, dark = true)
        } else {
            WindowChromeColors(captionRgb = 0xE8EEFC, textRgb = 0x181D33, borderRgb = 0xC6D1EC, dark = false)
        }
        AppThemeStyle.DEFAULT -> if (dark) {
            WindowChromeColors(captionRgb = 0x111811, textRgb = 0xE8EFE2, borderRgb = 0x222D20, dark = true)
        } else {
            WindowChromeColors(captionRgb = 0xEDF3E4, textRgb = 0x161C12, borderRgb = 0xD2DDC9, dark = false)
        }
        AppThemeStyle.GLASS -> if (dark) {
            WindowChromeColors(captionRgb = 0x0B1220, textRgb = 0xF0F4FC, borderRgb = 0x22324A, dark = true)
        } else {
            WindowChromeColors(captionRgb = 0xEAF0FA, textRgb = 0x121A29, borderRgb = 0xB8C7E0, dark = false)
        }
        AppThemeStyle.LIQUID_GLASS -> if (dark) {
            WindowChromeColors(captionRgb = 0x0C1120, textRgb = 0xF3F6FF, borderRgb = 0x263452, dark = true)
        } else {
            WindowChromeColors(captionRgb = 0xEDF1FB, textRgb = 0x131929, borderRgb = 0xC2CDE6, dark = false)
        }
        AppThemeStyle.TML_CLASSIC -> if (dark) {
            WindowChromeColors(captionRgb = 0x1B2444, textRgb = 0xF1F5FF, borderRgb = 0x344472, dark = true)
        } else {
            WindowChromeColors(captionRgb = 0xEEF4FD, textRgb = 0x1D2A47, borderRgb = 0xC8D4E9, dark = false)
        }
    }

    /** Converts standard `0xRRGGBB` into Win32 `COLORREF` (`0x00BBGGRR`). */
    fun rgbToColorRef(rgb: Int): Int {
        val r = (rgb shr 16) and 0xFF
        val g = (rgb shr 8) and 0xFF
        val b = rgb and 0xFF
        return (b shl 16) or (g shl 8) or r
    }

    /** Applies the themed chrome to [window]. Safe to call repeatedly on theme/mode switches. */
    fun apply(
        window: Window,
        os: DesktopOs,
        appearance: AppAppearanceConfig,
        dark: Boolean,
    ): Boolean {
        val colors = resolveColors(appearance, dark)
        runCatching {
            window.background = AwtColor(colors.captionRgb)
        }
        if (os != DesktopOs.WINDOWS || !window.isDisplayable) {
            return false
        }
        return runCatching {
            val dwm = dwmApi ?: return false
            val hwnd = Native.getWindowPointer(window) ?: return false

            val darkFlag = IntByReference(if (colors.dark) 1 else 0)
            val hrDark = dwm.DwmSetWindowAttribute(hwnd, DWMWA_USE_IMMERSIVE_DARK_MODE, darkFlag, 4)
            if (hrDark != 0) {
                dwm.DwmSetWindowAttribute(hwnd, DWMWA_USE_IMMERSIVE_DARK_MODE_BEFORE_20H1, darkFlag, 4)
            }

            // Windows 11 exact caption, text, and border tinting (harmlessly returns E_INVALIDARG on Win 10).
            dwm.DwmSetWindowAttribute(hwnd, DWMWA_CAPTION_COLOR, IntByReference(rgbToColorRef(colors.captionRgb)), 4)
            dwm.DwmSetWindowAttribute(hwnd, DWMWA_TEXT_COLOR, IntByReference(rgbToColorRef(colors.textRgb)), 4)
            dwm.DwmSetWindowAttribute(hwnd, DWMWA_BORDER_COLOR, IntByReference(rgbToColorRef(colors.borderRgb)), 4)

            // Force immediate non-client repaint so the title bar updates live without minimizing/refocusing.
            user32Api?.SetWindowPos(hwnd, null, 0, 0, 0, 0, SWP_REFRESH_FRAME)
            true
        }.getOrDefault(false)
    }
}
