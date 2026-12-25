package com.tml.pockethoster.engine

import com.tml.pockethoster.domain.ServerConfig
import kotlinx.coroutines.flow.Flow

/** Which hosting engine runs the servers on this device. */
enum class EngineKind {
    /** Android: Linux userland under PRoot (Debian / Ubuntu), .NET and Mono inside it. */
    LINUX_PROOT,

    /**
     * iOS: the server runs inside the app's own process (iOS allows no fork/exec and no JIT on
     * devices), on an embedded Mono runtime in interpreter mode.
     */
    DARWIN,

    /** Desktop (Windows / Linux): launches native Terraria, .NET 8 tModLoader, and frpc processes. */
    DESKTOP,
}

/** Whether an engine can host servers on this device right now. */
sealed class EngineAvailability {
    data object Available : EngineAvailability()

    /** [reason] is shown to the user as is, so it must be true and readable. */
    data class Unavailable(val reason: String) : EngineAvailability()
}

enum class EngineRunState {
    STOPPED,
    STARTING,
    RUNNING,
    STOPPING,
    ERROR,
}

/** The run state of the one server an engine hosts at a time. */
data class EngineState(
    val runState: EngineRunState = EngineRunState.STOPPED,
    val serverId: String? = null,
    val serverName: String? = null,
    /** Short human-readable status ("Starting…", "Server process ended"), when there is one. */
    val detail: String? = null,
    val lastExitCode: Int? = null,
    val startedAtMillis: Long = 0L,
    val publicAddress: String? = null,
    val tunnelState: String = "OFF",
    val tunnelDetail: String? = null,
    val rssBytes: Long = 0L,
    val memoryLimitMb: Int = 0,
    val onlinePlayers: Int = 0,
    val onlinePlayerNames: List<String> = emptyList(),
)

data class EngineConsoleLine(
    val timestamp: String,
    val text: String,
    val isError: Boolean = false,
    /**
     * Which server's console shows the line: a server id, [ALL_SERVERS] for engine-wide lines
     * (installing a Terraria version), or null for the server the engine runs now (the older behaviour).
     */
    val scope: String? = null,
) {
    companion object {
        const val ALL_SERVERS = "*"
    }
}

/**
 * The outcome of asking an engine to do something. [Accepted] means the engine took the request,
 * not that the server is running: the result shows up later in [Engine.state] and [Engine.console].
 */
sealed class EngineResult {
    data class Accepted(val detail: String) : EngineResult()

    data class Failed(val reason: String) : EngineResult()

    /** The engine cannot do this on this device or in this build. */
    data class NotAvailable(val reason: String) : EngineResult()
}

/** Progress of an install, counted in bytes really received. */
data class InstallProgress(val bytesDone: Long, val bytesTotal: Long, val file: String? = null)

/** A runtime component to install (a Linux distribution, a .NET runtime, a server package…). */
data class RuntimeInstallRequest(
    /** The component's catalog id, e.g. "dotnet-runtime" or "tmodloader-server". */
    val componentId: String,
    val version: String,
)

/**
 * A hosting engine: installs what servers need, starts and stops one server, forwards console
 * commands and streams its output. Android implements it with the Linux (PRoot) engine; iOS
 * implements it with the in-process Darwin engine.
 */
interface Engine {
    val kind: EngineKind

    /** Shown in the UI, e.g. "Linux engine" or "Darwin engine". */
    val displayName: String

    fun availability(): EngineAvailability

    /** The latest state; [state] emits every change after it. */
    val currentState: EngineState
    val state: Flow<EngineState>

    /** The console's current lines, newest last; emits a new list whenever lines arrive. */
    val console: Flow<List<EngineConsoleLine>>

    /** Whether [request] is installed and ready for [start]. */
    fun isRuntimeInstalled(request: RuntimeInstallRequest): Boolean

    /**
     * Queues an install. [onProgress] and [onResult] may be called on another thread; [onResult]
     * is called exactly once. An engine that tracks progress elsewhere may never call [onProgress].
     */
    fun installRuntime(
        request: RuntimeInstallRequest,
        onProgress: (InstallProgress) -> Unit,
        onResult: (EngineResult) -> Unit,
    )

    fun start(server: ServerConfig): EngineResult

    fun stop(): EngineResult

    /** Immediately terminates the server process tree where the platform runs a child process. */
    fun forceStop(): EngineResult = EngineResult.NotAvailable("Force stop is not supported by $displayName.")

    fun sendCommand(command: String): EngineResult
}

/** Catalog ids of the runtime components engines understand (the same ids the Android Installations use). */
object RuntimeComponents {
    const val TERRARIA_SERVER = "terraria-server"
    const val TMODLOADER_SERVER = "tmodloader-server"
}
