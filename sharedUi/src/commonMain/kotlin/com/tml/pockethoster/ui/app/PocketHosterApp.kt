package com.tml.pockethoster.ui.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.engine.AppErrors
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
import com.tml.pockethoster.ui.components.WorldCovers
import com.tml.pockethoster.ui.navigation.FloatingBottomNav
import com.tml.pockethoster.ui.navigation.MainTab
import com.tml.pockethoster.ui.navigation.WorldNavigation
import com.tml.pockethoster.ui.res.*
import com.tml.pockethoster.ui.theme.AppAppearanceConfig
import com.tml.pockethoster.ui.theme.AppThemeStyle
import com.tml.pockethoster.ui.theme.AppearanceStore
import com.tml.pockethoster.ui.theme.TMLPocketHosterTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/**
 * The app shell driven by an [Engine]: the same bottom navigation, Home, Create wizard, Console,
 * Files, Mods and Profile as the Android app, in shared Compose. The iOS app runs it on the
 * Darwin engine today; features its [platform] lacks show the same UI, disabled, with a note.
 */
@Composable
fun PocketHosterApp(engine: Engine, platform: AppPlatform, modifier: Modifier = Modifier) {
    // Saved on the device; a fresh install starts in Pixel Worlds (dark, mint), as on Android.
    var appearance by remember { mutableStateOf(AppearanceStore.load()) }
    TMLPocketHosterTheme(appearance = appearance) {
        val state = remember(engine, platform) { AppState(engine, platform) }
        val engineState by engine.state.collectAsState(engine.currentState)
        val engineLines by engine.console.collectAsState(emptyList())
        val runStatus = engineState.toRunStatus().copy(
            onlinePlayers = state.onlinePlayers.size,
            onlinePlayerNames = state.onlinePlayers.toList(),
        )

        // Uptime and online players for Home's dashboard card (the engine reports neither).
        LaunchedEffect(engineState.runState, engineState.serverId) {
            when (engineState.runState) {
                EngineRunState.RUNNING -> if (state.runningSince == null) state.runningSince = kotlin.time.TimeSource.Monotonic.markNow()
                EngineRunState.STARTING -> {
                    state.runningSince = null
                    state.resetPlayers(engineLines)
                }
                EngineRunState.STOPPED, EngineRunState.ERROR -> {
                    state.runningSince = null
                    state.resetPlayers(engineLines)
                }
                EngineRunState.STOPPING -> Unit
            }
        }
        LaunchedEffect(engineLines) {
            if (engineState.runState == EngineRunState.RUNNING || engineState.runState == EngineRunState.STARTING) {
                state.trackPlayers(engineLines, engineState.serverId)
            }
        }

        // Restart = stop, then start again once the engine reports the server stopped.
        LaunchedEffect(engineState.runState, state.pendingRestartId) {
            val id = state.pendingRestartId ?: return@LaunchedEffect
            if (engineState.runState == EngineRunState.STOPPED || engineState.runState == EngineRunState.ERROR) {
                state.pendingRestartId = null
                AppErrors.guard("Restart") { state.servers.firstOrNull { it.id == id }?.let { state.start(it) } }
            }
        }

        // Periodic auto-save: sends `save` every N minutes while the server runs.
        val runningServer = state.servers.firstOrNull { it.id == engineState.serverId }
        val autoSaveMinutes = runningServer?.automation?.autoSaveIntervalMinutes ?: 0
        LaunchedEffect(engineState.runState, engineState.serverId, autoSaveMinutes) {
            if (engineState.runState != EngineRunState.RUNNING || autoSaveMinutes <= 0) return@LaunchedEffect
            while (true) {
                kotlinx.coroutines.delay(autoSaveMinutes * 60_000L)
                if (state.engine.currentState.runState != EngineRunState.RUNNING) break
                if (state.send("save")) state.automationNote = "Auto-save sent (every $autoSaveMinutes min)."
            }
        }

        // Clean restart after the first World generation, to release its peak memory.
        LaunchedEffect(engineState.runState, state.worldGenRestartId) {
            val id = state.worldGenRestartId ?: return@LaunchedEffect
            if (engineState.runState == EngineRunState.RUNNING && engineState.serverId == id) {
                state.worldGenRestartId = null
                val server = state.servers.firstOrNull { it.id == id } ?: return@LaunchedEffect
                state.send("save")
                kotlinx.coroutines.delay(5_000)
                state.automationNote = "World generated: restarting once to free memory."
                AppErrors.guard("Restart") { state.restart(server) }
            }
        }

        // Watchdog: restart a server that crashed, at most 3 times in 10 minutes.
        LaunchedEffect(engineState.runState) {
            if (engineState.runState != EngineRunState.ERROR || state.pendingRestartId != null) return@LaunchedEffect
            val server = state.servers.firstOrNull { it.id == state.lastStartedId } ?: return@LaunchedEffect
            if (!server.automation.autoRestartOnCrash) return@LaunchedEffect
            state.watchdogRestarts.removeAll { it.elapsedNow() > kotlin.time.Duration.parse("10m") }
            if (state.watchdogRestarts.size >= 3) {
                state.automationNote = "Watchdog: 3 crash restarts in 10 minutes, not restarting again."
                return@LaunchedEffect
            }
            kotlinx.coroutines.delay(3_000)
            if (state.engine.currentState.runState != EngineRunState.ERROR) return@LaunchedEffect
            state.watchdogRestarts.add(kotlin.time.TimeSource.Monotonic.markNow())
            state.automationNote = "Watchdog: the server crashed, restarting (${state.watchdogRestarts.size}/3)."
            AppErrors.guard("Watchdog restart") { state.start(server) }
        }

        // The root is not inside a Surface (the grid backdrop shows through), so nothing provides a
        // content color: Text and Icon without an explicit color would fall back to black, which is
        // nearly invisible on the dark theme. Provide the theme's onBackground for the whole app.
        Box(modifier = modifier.fillMaxSize()) {
            GridBackground(modifier = Modifier.fillMaxSize(), isRoot = true)
            CompositionLocalProvider(
                LocalHasRootBackdrop provides true,
                LocalContentColor provides MaterialTheme.colorScheme.onBackground,
            ) {
                val consoleServer = state.consoleServerId?.let { id -> state.servers.firstOrNull { it.id == id } }
                val editorFile = state.editorFile
                when {
                    editorFile != null -> FileEditorScreen(
                        state = state,
                        file = editorFile,
                        onClose = { state.editorFile = null },
                    )
                    state.showInstallations -> InstallationsScreen(
                        state = state,
                        onBack = { state.showInstallations = false },
                    )
                    consoleServer != null -> EngineConsoleScreen(
                        server = consoleServer,
                        state = state,
                        runStatus = runStatus,
                        lines = engineLines
                            .filter { line ->
                                when (line.scope) {
                                    null -> engineState.serverId == consoleServer.id
                                    EngineConsoleLine.ALL_SERVERS -> true
                                    else -> line.scope == consoleServer.id
                                }
                            }
                            .map { it.toConsoleLine() },
                        onBack = { state.consoleServerId = null },
                    )
                    state.showCreate -> CreateServerWizard(
                        state = state,
                        platform = platform,
                        onCancel = { state.showCreate = false },
                        onCreated = { server ->
                            if (state.addServer(server)) {
                                state.showCreate = false
                                state.selectedTab = MainTab.Home
                                state.createdNotice = server.id to server.name
                            }
                        },
                    )
                    else -> MainTabs(
                        state = state,
                        runStatus = runStatus,
                        appearance = appearance,
                        onAppearanceChange = {
                            appearance = it
                            AppearanceStore.save(it)
                        },
                    )
                }
                state.deleteServerId?.let { id ->
                    state.servers.firstOrNull { it.id == id }?.let { server ->
                        DeleteServerConfirm(
                            server = server,
                            onConfirm = {
                                state.deleteServerId = null
                                state.deleteServer(id)
                            },
                            onDismiss = { state.deleteServerId = null },
                        )
                    } ?: run { state.deleteServerId = null }
                }
                state.storageError?.let { error ->
                    AlertDialog(
                        onDismissRequest = { state.storageError = null },
                        title = { Text(stringResource(Res.string.files_operation_error)) },
                        text = { Text(error) },
                        confirmButton = { TextButton(onClick = { state.storageError = null }) { Text(stringResource(Res.string.create_landed_dismiss)) } },
                    )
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
            val select = { tab: MainTab ->
                if (tab != state.selectedTab) {
                    focusManager.clearFocus()
                    state.selectedTab = tab
                }
            }
            if (appearance.style == AppThemeStyle.PIXEL) {
                WorldNavigation(
                    selectedTab = state.selectedTab,
                    onCreate = { state.showCreate = true },
                    onSelect = select,
                )
            } else {
                FloatingBottomNav(
                    selectedTab = state.selectedTab,
                    onSelect = select,
                    onCreate = { state.showCreate = true },
                )
            }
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

/** UI state of the shell. Server profiles are loaded from and saved through the [platform]. */
internal class AppState(val engine: Engine, val platform: AppPlatform) {
    /** Engine callbacks arrive on its own threads; their state changes are posted here (errors are logged, not fatal). */
    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main + AppErrors.handler)

    fun onMain(block: () -> Unit) {
        mainScope.launch { block() }
    }

    val servers = mutableStateListOf<ServerConfig>().apply { addAll(platform.loadServers()) }
    /** The folder open in Files, below the server's own folder ([filesServerId]). */
    var filesPath by mutableStateOf<List<String>>(emptyList())
    /** Bumped after a file operation so Files lists the folder again. */
    var filesRevision by mutableIntStateOf(0)
    /** The last file operation's error, shown in Files. */
    var filesMessage by mutableStateOf<String?>(null)
    /** The file open in the text editor. */
    var editorFile by mutableStateOf<ServerFileRef?>(null)
    /** A profile that could not be saved or deleted. */
    var storageError by mutableStateOf<String?>(null)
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

    /** Saves a new server; false (with [storageError] set) when it could not be saved. */
    fun addServer(server: ServerConfig): Boolean {
        val error = platform.saveServer(server)
        if (error != null) {
            storageError = error
            return false
        }
        servers.add(0, server)
        return true
    }

    /** Deletes a stopped server's files and profile, as on Android. */
    fun deleteServer(id: String) {
        val engineState = engine.currentState
        if (engineState.serverId == id && engineState.runState.toServerRunState() in ACTIVE_RUN_STATES) {
            storageError = "Stop the server before deleting it."
            return
        }
        val error = platform.deleteServer(id)
        if (error != null) {
            storageError = error
            return
        }
        servers.removeAll { it.id == id }
        WorldCovers.save(id, null)
        if (filesServerId == id) {
            filesServerId = null
            filesPath = emptyList()
        }
        if (editorFile?.serverId == id) editorFile = null
        if (consoleServerId == id) consoleServerId = null
        if (detailsServerId == id) detailsServerId = null
        if (createdNotice?.first == id) createdNotice = null
    }

    /** [version] is a Terraria version, or [TML_KEY] for the tModLoader install. */
    fun request(version: String) =
        if (version == TML_KEY) RuntimeInstallRequest(RuntimeComponents.TMODLOADER_SERVER, "latest")
        else RuntimeInstallRequest(RuntimeComponents.TERRARIA_SERVER, version)

    /** Saves an edited profile and shows it; false (with [storageError] set) when it could not be saved. */
    fun updateServer(server: ServerConfig): Boolean {
        val error = platform.saveServer(server)
        if (error != null) {
            storageError = error
            return false
        }
        val i = servers.indexOfFirst { it.id == server.id }
        if (i >= 0) servers[i] = server
        return true
    }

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
            // The engine calls back from its download thread; Compose state changes only on the main thread.
            onProgress = { progress -> onMain { if (version in installing) installing[version] = progress } },
            onResult = { result ->
                onMain {
                    installing.remove(version)
                    if (result !is EngineResult.Accepted) installErrors[version] = result.text()
                    installRevision++
                }
            },
        )
    }

    /** When the running server reached RUNNING (Home's uptime); null while it isn't running. */
    var runningSince by mutableStateOf<kotlin.time.TimeMark?>(null)

    /** Players online on the running server, from its console's join and leave lines. */
    val onlinePlayers = mutableStateListOf<String>()
    /** The newest console line already read for [onlinePlayers]. */
    private var lastPlayerLine: EngineConsoleLine? = null

    /** Forgets the players (a new run starts or the server stopped); [lines] so far are not read again. */
    fun resetPlayers(lines: List<EngineConsoleLine>) {
        onlinePlayers.clear()
        lastPlayerLine = lines.lastOrNull()
    }

    /** Reads the console lines after the last one read; joins and leaves of [serverId] update [onlinePlayers]. */
    fun trackPlayers(lines: List<EngineConsoleLine>, serverId: String?) {
        if (lines.isEmpty()) return
        val last = lastPlayerLine
        val from = if (last == null) 0 else lines.indexOfLast { it === last } + 1
        for (i in from until lines.size) {
            val line = lines[i]
            if (line.scope != null && line.scope != serverId) continue
            PlayerPresence.apply(line.text, onlinePlayers)
        }
        lastPlayerLine = lines.last()
    }

    /** The server last started from the app (the watchdog restarts this one after a crash). */
    var lastStartedId by mutableStateOf<String?>(null)
    /** Set when a server started without a world: restart it once after World generation (option). */
    var worldGenRestartId by mutableStateOf<String?>(null)
    /** Watchdog restart times, to cap restarts at 3 per 10 minutes. */
    val watchdogRestarts = mutableListOf<kotlin.time.TimeMark>()
    /** The last automatic action (auto-save, watchdog), shown on the Console. */
    var automationNote by mutableStateOf<String?>(null)
    /**
     * Starts [version]'s install (a Terraria version or [TML_KEY]) unless it is already installing
     * or installed. The Create wizard calls this when a software (and, for vanilla Terraria, its
     * version) is picked, so the install runs in the background while the wizard goes on.
     * Nothing installs at launch; Installations' Install/Reinstall still call [install] directly.
     */
    fun ensureInstalled(version: String) {
        if (version.isEmpty() || version in installing || isInstalled(version)) return
        install(version)
    }

    fun start(server: ServerConfig) {
        if (createdNotice?.first == server.id) createdNotice = null
        val hasWorld = platform.worldFileExists(server)
        if (hasWorld && server.automation.autoSnapshotOnStart && platform.worldSnapshotsSupported) {
            platform.createWorldSnapshot(server, automatic = true)?.let { automationNote = "Pre-start backup failed: $it" }
        }
        val result = engine.start(server)
        lastMessage = result.text()
        if (result is EngineResult.Accepted) {
            lastStartedId = server.id
            worldGenRestartId = if (!hasWorld && server.automation.restartAfterFirstWorldGen) server.id else null
        }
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

/** Player joins and leaves in Terraria and tModLoader console lines (as Android's PlayerPresenceTracker). */
internal object PlayerPresence {
    private val ansi = Regex("""\u001B\[[0-9;]*[A-Za-z]""")
    private val leadingPrefix = Regex("""^(?:\[\d{2}:\d{2}:\d{2}(?:\.\d+)?]\s*|\[[^\]]+]\s*|:\s*)+""")
    private val join = Regex("""^(.+?)\s+has joined\.?$""")
    private val leave = Regex("""^(.+?)\s+has left\.?$""")

    fun clean(raw: String): String = leadingPrefix.replace(ansi.replace(raw, "").trim().trimStart('\uFEFF'), "").trim()

    fun apply(raw: String, players: MutableList<String>) {
        val line = clean(raw)
        if (line.isEmpty()) return
        if (line.equals("No players connected.", ignoreCase = true)) {
            players.clear()
            return
        }
        join.matchEntire(line)?.let { m ->
            val name = m.groupValues[1].trim()
            if (name.isNotEmpty() && name.length <= 40 && name !in players) players.add(name)
            return
        }
        leave.matchEntire(line)?.let { m -> players.remove(m.groupValues[1].trim()) }
    }
}

/** The install key (and stored version) of tModLoader servers: one tModLoader install serves them all. */
internal const val TML_KEY = "tModLoader"

/** The install a server needs: its Terraria version, or [TML_KEY]. */
internal fun installKey(server: ServerConfig): String? = if (server.software == ServerSoftware.TMODLOADER) TML_KEY else server.version

/** What a server needs installed before it can start, as the install card says it. */
internal fun needsInstallText(version: String): String =
    if (version == TML_KEY) "Install tModLoader first (Settings › Installations)" else "Install Terraria $version first"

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
