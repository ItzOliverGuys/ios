package com.tml.pockethoster.desktop

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.window.Notification
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.isTraySupported
import androidx.compose.ui.window.rememberTrayState
import androidx.compose.ui.window.rememberWindowState
import com.tml.pockethoster.desktop.mods.DesktopImageCache
import com.tml.pockethoster.desktop.mods.DesktopModsTab
import com.tml.pockethoster.desktop.mods.DesktopWorkshopBridge
import com.tml.pockethoster.desktop.sync.DesktopCloudSyncTab
import com.tml.pockethoster.desktop.sync.DesktopSyncCoordinator
import com.tml.pockethoster.engine.EngineRunState
import com.tml.pockethoster.ui.app.PocketHosterApp
import com.tml.pockethoster.ui.res.Res
import com.tml.pockethoster.ui.res.ic_brand_logo
import com.tml.pockethoster.ui.theme.AppThemeMode
import javax.swing.SwingUtilities
import org.jetbrains.compose.resources.painterResource

fun main() {
    val paths = DesktopPaths.default().apply { ensureBaseDirs() }
    val installers = DesktopInstallers(paths)
    val workshop = DesktopWorkshopBridge(paths, installers)
    val syncCoordinator = DesktopSyncCoordinator(paths = paths, workshop = workshop)
    val engine = DesktopEngine(
        paths = paths,
        installers = installers,
        onBeforeStart = {
            DesktopImageCache.clear()
            DesktopGifCache.clear()
            workshop.shutdown()
            System.gc()
        },
        syncCoordinator = syncCoordinator,
    )
    val appUpdater = DesktopAppUpdater(paths)
    val appearanceStore = DesktopAppearanceStore(paths.appearanceFile)
    val worldCoverStore = DesktopWorldCoverStore(paths.worldCoversFile)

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
        val appIcon = painterResource(Res.drawable.ic_brand_logo)
        val engineState by engine.state.collectAsState()
        val serverActive = engineState.runState == EngineRunState.STARTING ||
            engineState.runState == EngineRunState.RUNNING ||
            engineState.runState == EngineRunState.STOPPING

        var windowVisible by remember { mutableStateOf(true) }
        val trayState = rememberTrayState()

        LaunchedEffect(windowVisible) {
            engine.setLowPowerPolling(!windowVisible)
        }

        if (isTraySupported) {
            val activeLabel = if (serverActive) {
                "tML Pocket Hoster — ${engineState.serverName ?: "Server"} (${engineState.runState.name.lowercase()})"
            } else {
                "tML Pocket Hoster (${paths.os.displayName})"
            }
            Tray(
                icon = appIcon,
                state = trayState,
                tooltip = activeLabel,
                onAction = { windowVisible = true },
                menu = {
                    Item(
                        text = if (windowVisible) "Hide to Tray (Save RAM)" else "Show Window",
                        onClick = { windowVisible = !windowVisible },
                    )
                    if (serverActive) {
                        Item(
                            text = "Stop Server (${engineState.serverName ?: "Active"})",
                            onClick = { engine.stop() },
                        )
                    }
                    Separator()
                    Item(
                        text = "Exit tML Pocket Hoster",
                        onClick = {
                            workshop.shutdown()
                            engine.shutdown()
                            exitApplication()
                        },
                    )
                },
            )
        }

        val initialSize = remember { DesktopWindowChrome.detectInitialWindowSizeDp() }
        val windowState = rememberWindowState(
            size = initialSize,
            position = WindowPosition(Alignment.Center),
        )
        var placementBeforeFullscreen by remember { mutableStateOf(WindowPlacement.Floating) }

        fun toggleFullscreen() {
            if (windowState.placement == WindowPlacement.Fullscreen) {
                windowState.placement = placementBeforeFullscreen
            } else {
                placementBeforeFullscreen = windowState.placement
                windowState.placement = WindowPlacement.Fullscreen
            }
        }

        val handleClose: () -> Unit = {
            if (isTraySupported && serverActive) {
                windowVisible = false
                trayState.sendNotification(
                    Notification(
                        title = "tML Pocket Hoster",
                        message = "${engineState.serverName ?: "Server"} is running in the tray to save RAM. Double-click the tray icon to reopen.",
                        type = Notification.Type.Info,
                    ),
                )
            } else {
                workshop.shutdown()
                engine.shutdown()
                exitApplication()
            }
        }

        Window(
            onCloseRequest = handleClose,
            visible = windowVisible,
            state = windowState,
            undecorated = true,
            resizable = true,
            title = "tML Pocket Hoster (${paths.os.displayName})",
            icon = appIcon,
            onPreviewKeyEvent = { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.F11) {
                    toggleFullscreen()
                    true
                } else {
                    false
                }
            },
        ) {
            val hostEngine = remember { engine }
            val hostPlatform = remember {
                DesktopAppPlatform(
                    paths = paths,
                    syncCoordinator = syncCoordinator,
                    appUpdater = appUpdater,
                    onExitForUpdate = {
                        workshop.shutdown()
                        engine.shutdown()
                        exitApplication()
                    },
                )
            }
            val hostWorkshop = remember { workshop }
            val hostCovers = remember { worldCoverStore }
            val initialAppearance = remember { appearanceStore.load() }
            var currentAppearance by remember { mutableStateOf(initialAppearance) }
            val systemDark = isSystemInDarkTheme()
            val resolvedDark = when (currentAppearance.mode) {
                AppThemeMode.SYSTEM -> systemDark
                AppThemeMode.DARK -> true
                AppThemeMode.LIGHT -> false
            }

            LaunchedEffect(currentAppearance, resolvedDark, windowVisible) {
                if (!windowVisible) return@LaunchedEffect
                SwingUtilities.invokeLater {
                    DesktopWindowChrome.applyTaskbarSafeMaximizedBounds(window)
                    DesktopWindowChrome.applyAwtBackdrop(window, currentAppearance, resolvedDark)
                }
            }

            DesktopThemedWindowFrame(
                osDisplayName = paths.os.displayName,
                appearance = currentAppearance,
                engineState = engineState,
                windowState = windowState,
                onToggleFullscreen = ::toggleFullscreen,
                onCloseRequest = handleClose,
            ) {
                PocketHosterApp(
                    engine = hostEngine,
                    platform = hostPlatform,
                    initialAppearance = initialAppearance,
                    onAppearanceSaved = { next ->
                        currentAppearance = next
                        appearanceStore.save(next)
                    },
                    worldCoverStore = hostCovers,
                    worldCoverRenderer = { coverKey, play, mod ->
                        DesktopGifCoverArt(
                            coverKey = coverKey,
                            play = play && windowVisible,
                            modifier = mod,
                        )
                    },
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
                            coordinator = syncCoordinator,
                        )
                    },
                )
            }
        }
    }
}
