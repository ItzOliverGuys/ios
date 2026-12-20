package com.tml.pockethoster.ui.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.engine.Engine
import com.tml.pockethoster.engine.EngineConsoleLine
import com.tml.pockethoster.engine.EngineResult
import com.tml.pockethoster.engine.EngineRunState
import com.tml.pockethoster.engine.EngineState
import com.tml.pockethoster.engine.InstallProgress
import com.tml.pockethoster.engine.RuntimeComponents
import com.tml.pockethoster.engine.RuntimeInstallRequest
import com.tml.pockethoster.service.ConsoleLine
import com.tml.pockethoster.service.ServerRunState
import com.tml.pockethoster.service.ServerRunStatus
import com.tml.pockethoster.ui.components.GridBackground
import com.tml.pockethoster.ui.components.LocalHasRootBackdrop
import com.tml.pockethoster.ui.navigation.FloatingBottomNav
import com.tml.pockethoster.ui.navigation.MainTab
import com.tml.pockethoster.ui.theme.AppAppearanceConfig
import com.tml.pockethoster.ui.theme.TMLPocketHosterTheme

/**
 * The app shell driven by an [Engine]: the same bottom navigation, Home, Create wizard, Console,
 * Files, Mods and Profile as the Android app, in shared Compose. The iOS app runs it on the
 * Darwin engine today; features its [platform] lacks show the same UI, disabled, with a note.
 */
@Composable
fun PocketHosterApp(engine: Engine, platform: AppPlatform, modifier: Modifier = Modifier) {
    var appearance by remember { mutableStateOf(AppAppearanceConfig()) }
    TMLPocketHosterTheme(appearance = appearance) {
        val state = remember(engine, platform) { AppState(engine, platform) }
        val engineState by engine.state.collectAsState(engine.currentState)
        val engineLines by engine.console.collectAsState(emptyList())
        val runStatus = engineState.toRunStatus()

        // Restart = stop, then start again once the engine reports the server stopped.
        LaunchedEffect(engineState.runState, state.pendingRestartId) {
            val id = state.pendingRestartId ?: return@LaunchedEffect
            if (engineState.runState == EngineRunState.STOPPED || engineState.runState == EngineRunState.ERROR) {
                state.pendingRestartId = null
                state.servers.firstOrNull { it.id == id }?.let { state.start(it) }
            }
        }

        Box(modifier = modifier.fillMaxSize()) {
            GridBackground(modifier = Modifier.fillMaxSize(), isRoot = true)
            CompositionLocalProvider(LocalHasRootBackdrop provides true) {
                val consoleServer = state.consoleServerId?.let { id -> state.servers.firstOrNull { it.id == id } }
                when {
                    state.showInstallations -> InstallationsScreen(
                        state = state,
                        onBack = { state.showInstallations = false },
                    )
                    consoleServer != null -> EngineConsoleScreen(
                        server = consoleServer,
                        state = state,
                        runStatus = runStatus,
                        lines = if (engineState.serverId == consoleServer.id) engineLines.map { it.toConsoleLine() } else emptyList(),
                        onBack = { state.consoleServerId = null },
                    )
                    state.showCreate -> CreateServerWizard(
                        platform = platform,
                        onCancel = { state.showCreate = false },
                        onCreated = { server ->
                            state.servers.add(0, server)
                            state.showCreate = false
                            state.selectedTab = MainTab.Home
                            state.createdNotice = server.id to server.name
                        },
                    )
                    else -> MainTabs(state = state, runStatus = runStatus, appearance = appearance, onAppearanceChange = { appearance = it })
                }
                state.deleteServerId?.let { id ->
                    state.servers.firstOrNull { it.id == id }?.let { server ->
                        DeleteServerConfirm(
                            server = server,
                            onConfirm = {
                                state.servers.removeAll { it.id == id }
                                state.deleteServerId = null
                            },
                            onDismiss = { state.deleteServerId = null },
                        )
                    } ?: run { state.deleteServerId = null }
                }
            }
        }
    }
}

@Composable
private fun MainTabs(
    state: AppState,
    runStatus: ServerRunStatus,
    appearance: AppAppearanceConfig,
    onAppearanceChange: (AppAppearanceConfig) -> Unit,
) {
    val focusManager = LocalFocusManager.current
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = Color.Transparent,
        bottomBar = {
            FloatingBottomNav(
                selectedTab = state.selectedTab,
                onSelect = { tab ->
                    if (tab != state.selectedTab) {
                        focusManager.clearFocus()
                        state.selectedTab = tab
                    }
                },
                onCreate = { state.showCreate = true },
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .imePadding(),
        ) {
            when (state.selectedTab) {
                MainTab.Home -> HomeTab(state = state, runStatus = runStatus)
                MainTab.Mods -> ModsTab(platform = state.platform)
                MainTab.Files -> FilesTab(state = state)
                MainTab.Settings -> ProfileTab(
                    state = state,
                    appearance = appearance,
                    onAppearanceChange = onAppearanceChange,
                )
            }
        }
    }
}

/** UI state of the shell; server profiles live here (in memory) until the platform persists them. */
internal class AppState(val engine: Engine, val platform: AppPlatform) {
    val servers = mutableStateListOf<ServerConfig>()
    var selectedTab by mutableStateOf(MainTab.Home)
    var showCreate by mutableStateOf(false)
    var showInstallations by mutableStateOf(false)
    var consoleServerId by mutableStateOf<String?>(null)
    var filesServerId by mutableStateOf<String?>(null)
    var deleteServerId by mutableStateOf<String?>(null)
    var detailsServerId by mutableStateOf<String?>(null)
    /** (server id, server name) of the "created" notice on Home. */
    var createdNotice by mutableStateOf<Pair<String, String>?>(null)
    var pendingRestartId by mutableStateOf<String?>(null)
    /** The engine's answer to the last action, shown in the Console. */
    var lastMessage by mutableStateOf<String?>(null)

    /** Installs in progress by Terraria version (null progress = waiting for the first bytes). */
    val installing = mutableStateMapOf<String, InstallProgress?>()
    val installErrors = mutableStateMapOf<String, String>()
    /** Bumped when an install finishes, so installed checks run again. */
    var installRevision by mutableIntStateOf(0)

    fun request(version: String) = RuntimeInstallRequest(RuntimeComponents.TERRARIA_SERVER, version)

    fun isInstalled(version: String?): Boolean {
        @Suppress("UNUSED_VARIABLE")
        val revision = installRevision
        return version != null && engine.isRuntimeInstalled(request(version))
    }

    fun install(version: String) {
        if (version in installing) return
        installing[version] = null
        installErrors.remove(version)
        engine.installRuntime(
            request(version),
            onProgress = { progress -> installing[version] = progress },
            onResult = { result ->
                installing.remove(version)
                if (result !is EngineResult.Accepted) installErrors[version] = result.text()
                installRevision++
            },
        )
    }

    fun start(server: ServerConfig) {
        if (createdNotice?.first == server.id) createdNotice = null
        lastMessage = engine.start(server).text()
        consoleServerId = server.id
    }

    fun stop() {
        lastMessage = engine.stop().text()
    }

    fun restart(server: ServerConfig) {
        val result = engine.stop()
        lastMessage = result.text()
        if (result is EngineResult.Accepted) pendingRestartId = server.id
    }

    fun send(command: String): Boolean {
        val result = engine.sendCommand(command)
        if (result !is EngineResult.Accepted) lastMessage = result.text()
        return result is EngineResult.Accepted
    }
}

internal fun EngineResult.text(): String = when (this) {
    is EngineResult.Accepted -> detail
    is EngineResult.Failed -> reason
    is EngineResult.NotAvailable -> reason
}

internal fun EngineRunState.toServerRunState(): ServerRunState = when (this) {
    EngineRunState.STOPPED -> ServerRunState.STOPPED
    EngineRunState.STARTING -> ServerRunState.STARTING
    EngineRunState.RUNNING -> ServerRunState.RUNNING
    EngineRunState.STOPPING -> ServerRunState.STOPPING
    EngineRunState.ERROR -> ServerRunState.ERROR
}

internal fun EngineState.toRunStatus(): ServerRunStatus = ServerRunStatus(
    activeServerId = serverId,
    activeServerName = serverName,
    state = runState.toServerRunState(),
    statusDetail = detail,
    lastExitCode = lastExitCode,
)

internal fun EngineConsoleLine.toConsoleLine(): ConsoleLine = ConsoleLine(timestamp, text, isError)

internal val ACTIVE_RUN_STATES = setOf(ServerRunState.STARTING, ServerRunState.RUNNING, ServerRunState.STOPPING)
