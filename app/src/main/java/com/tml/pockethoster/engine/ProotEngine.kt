package com.tml.pockethoster.engine

import android.content.Context
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.install.ComponentId
import com.tml.pockethoster.install.EnqueueResult
import com.tml.pockethoster.linux.ProotAvailability
import com.tml.pockethoster.service.ConsoleLine
import com.tml.pockethoster.service.InstallationsController
import com.tml.pockethoster.service.LinuxTools
import com.tml.pockethoster.service.ServerRunState
import com.tml.pockethoster.service.ServerRunStatus
import com.tml.pockethoster.service.ServerRuntimeController
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * The Android hosting engine (Linux userland under PRoot) seen through the shared [Engine]
 * interface. It adapts what the app already has, [ServerRuntimeController] for the server process
 * and [InstallationsController] for installs, and changes none of it. The Android UI still talks to
 * those controllers directly; this adapter exists so shared code can drive either platform's engine.
 */
class ProotEngine(
    context: Context,
    private val runtime: ServerRuntimeController,
) : Engine {
    private val appContext = context.applicationContext

    override val kind: EngineKind = EngineKind.LINUX_PROOT
    override val displayName: String = "Linux engine"

    override fun availability(): EngineAvailability = LinuxTools.packageInstallAvailability(appContext).toEngineAvailability()

    override val currentState: EngineState get() = runtime.status.value.toEngineState()
    override val state: Flow<EngineState> = runtime.status.map { it.toEngineState() }
    override val console: Flow<List<EngineConsoleLine>> = runtime.consoleLines.map { lines -> lines.map { it.toEngineLine() } }

    override fun isRuntimeInstalled(request: RuntimeInstallRequest): Boolean =
        InstallationsController.state.value.installed.any { it.component.id == request.componentId && it.version == request.version }

    /** Install progress is shown by the Installations screen and notification, so [onProgress] is not called. */
    override fun installRuntime(
        request: RuntimeInstallRequest,
        onProgress: (InstallProgress) -> Unit,
        onResult: (EngineResult) -> Unit,
    ) {
        val component = ComponentId.fromId(request.componentId)
            ?: return onResult(EngineResult.Failed("Unknown component ${request.componentId}"))
        val entries = InstallationsController.catalog.value.entries
            ?: return onResult(EngineResult.Failed("The component catalog is not loaded yet"))
        val artifact = entries.firstOrNull { it.component == component }?.artifacts?.firstOrNull { it.version == request.version }
            ?: return onResult(EngineResult.Failed("${component.displayName} ${request.version} is not in the catalog"))
        InstallationsController.install(appContext, artifact) { onResult(it.toEngineResult()) }
    }

    override fun start(server: ServerConfig): EngineResult {
        runtime.startServer(server.id, server.name)
        return EngineResult.Accepted("Starting ${server.name}")
    }

    override fun stop(): EngineResult {
        runtime.stopServer()
        return EngineResult.Accepted("Stopping")
    }

    override fun sendCommand(command: String): EngineResult {
        if (command.isBlank()) return EngineResult.Failed("Type a command first.")
        runtime.sendCommand(command)
        return EngineResult.Accepted("Sent")
    }
}

internal fun ServerRunState.toEngineRunState(): EngineRunState = when (this) {
    ServerRunState.STOPPED -> EngineRunState.STOPPED
    ServerRunState.STARTING -> EngineRunState.STARTING
    ServerRunState.RUNNING -> EngineRunState.RUNNING
    ServerRunState.STOPPING -> EngineRunState.STOPPING
    ServerRunState.ERROR -> EngineRunState.ERROR
}

internal fun ServerRunStatus.toEngineState(): EngineState = EngineState(
    runState = state.toEngineRunState(),
    serverId = activeServerId,
    serverName = activeServerName,
    detail = statusDetail,
    lastExitCode = lastExitCode,
)

internal fun ConsoleLine.toEngineLine(): EngineConsoleLine = EngineConsoleLine(timestamp, text, isError)

internal fun ProotAvailability.toEngineAvailability(): EngineAvailability = when (this) {
    ProotAvailability.Available -> EngineAvailability.Available
    is ProotAvailability.Unavailable -> EngineAvailability.Unavailable(reason)
}

internal fun EnqueueResult.toEngineResult(): EngineResult = when (this) {
    is EnqueueResult.Enqueued -> EngineResult.Accepted("Install queued")
    is EnqueueResult.AlreadyRunning -> EngineResult.Accepted("Already installing")
    is EnqueueResult.AlreadyInstalled -> EngineResult.Accepted("Already installed")
    is EnqueueResult.NotInstallable -> EngineResult.Failed(reason)
}
