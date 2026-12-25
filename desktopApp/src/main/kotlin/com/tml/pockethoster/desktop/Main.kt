package com.tml.pockethoster.desktop

import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.tml.pockethoster.ui.app.PocketHosterApp
import com.tml.pockethoster.ui.res.Res
import com.tml.pockethoster.ui.res.ic_brand_logo
import org.jetbrains.compose.resources.painterResource

fun main() {
    val paths = DesktopPaths.default().apply { ensureBaseDirs() }
    val engine = DesktopEngine(paths)
    val platform = DesktopAppPlatform(paths)

    Runtime.getRuntime().addShutdownHook(
        Thread({ engine.shutdown() }, "desktop-shutdown-hook"),
    )

    application {
        val windowState = rememberWindowState(
            width = 1120.dp,
            height = 760.dp,
            position = WindowPosition(Alignment.Center),
        )
        Window(
            onCloseRequest = {
                engine.shutdown()
                exitApplication()
            },
            state = windowState,
            title = "tML Pocket Hoster (${paths.os.displayName})",
            icon = painterResource(Res.drawable.ic_brand_logo),
        ) {
            val hostEngine = remember { engine }
            val hostPlatform = remember { platform }
            PocketHosterApp(engine = hostEngine, platform = hostPlatform)
        }
    }
}
