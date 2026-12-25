package com.tml.pockethoster.desktop

import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.tml.pockethoster.desktop.mods.DesktopModsTab
import com.tml.pockethoster.desktop.mods.DesktopWorkshopBridge
import com.tml.pockethoster.desktop.sync.DesktopCloudSyncTab
import com.tml.pockethoster.ui.app.PocketHosterApp
import com.tml.pockethoster.ui.res.Res
import com.tml.pockethoster.ui.res.ic_brand_logo
import org.jetbrains.compose.resources.painterResource

fun main() {
    val paths = DesktopPaths.default().apply { ensureBaseDirs() }
    val installers = DesktopInstallers(paths)
    val engine = DesktopEngine(paths, installers)
    val platform = DesktopAppPlatform(paths)
    val workshop = DesktopWorkshopBridge(paths, installers)
    val appearanceStore = DesktopAppearanceStore(paths.appearanceFile)

    Runtime.getRuntime().addShutdownHook(
        Thread(
            {
                workshop.shutdown()
                engine.shutdown()
            },
            "desktop-shutdown-hook",
        ),
    )

    application {
        val windowState = rememberWindowState(
            width = 1220.dp,
            height = 800.dp,
            position = WindowPosition(Alignment.Center),
        )
        Window(
            onCloseRequest = {
                workshop.shutdown()
                engine.shutdown()
                exitApplication()
            },
            state = windowState,
            title = "tML Pocket Hoster (${paths.os.displayName})",
            icon = painterResource(Res.drawable.ic_brand_logo),
        ) {
            val hostEngine = remember { engine }
            val hostPlatform = remember { platform }
            val hostWorkshop = remember { workshop }
            val initialAppearance = remember { appearanceStore.load() }

            PocketHosterApp(
                engine = hostEngine,
                platform = hostPlatform,
                initialAppearance = initialAppearance,
                onAppearanceSaved = { appearanceStore.save(it) },
                modsTabContent = { servers, openEditor, openFiles ->
                    DesktopModsTab(
                        paths = paths,
                        platform = hostPlatform,
                        workshop = hostWorkshop,
                        servers = servers,
                        onOpenConfigEditor = openEditor,
                        onOpenServerFiles = openFiles,
                    )
                },
                cloudSyncTabContent = { servers, reloadServers ->
                    DesktopCloudSyncTab(
                        paths = paths,
                        workshop = hostWorkshop,
                        servers = servers,
                        onServersChanged = reloadServers,
                    )
                },
            )
        }
    }
}
