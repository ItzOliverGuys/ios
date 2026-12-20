package com.tml.pockethoster.service

// Run state of the one hosted server, as the UI sees it. Shared by the Android app (filled by its
// server service) and the iOS app (mapped from the Darwin engine).

enum class ServerRunState {
    STOPPED,
    STARTING,
    RUNNING,
    STOPPING,
    ERROR,
}

enum class TunnelState {
    OFF,
    CONNECTING,
    CONNECTED,
    ERROR,
}

data class ConsoleLine(
    val timestamp: String,
    val text: String,
    val isError: Boolean = false,
)

/**
 * Lightweight server run status collected by Home/Cards/Navigation.
 * Deliberately excludes [consoleLines] so high-frequency server log bursts
 * never trigger recompositions outside the open Console screen.
 */
data class ServerRunStatus(
    val activeServerId: String? = null,
    val activeServerName: String? = null,
    val activeSessionId: String? = null,
    val state: ServerRunState = ServerRunState.STOPPED,
    val statusDetail: String? = null,
    val startedAtMillis: Long = 0L,
    val lastExitCode: Int? = null,
    val serverHasRestartCommand: Boolean = false,
    val publicAddress: String? = null,
    val tunnelState: TunnelState = TunnelState.OFF,
    val tunnelDetail: String? = null,
    val rssBytes: Long = 0L,
    val memoryLimitMb: Int = 0,
    val onlinePlayers: Int = 0,
    val onlinePlayerNames: List<String> = emptyList(),
)

data class ServerRuntimeSnapshot(
    val activeServerId: String? = null,
    val activeServerName: String? = null,
    val activeSessionId: String? = null,
    val state: ServerRunState = ServerRunState.STOPPED,
    val statusDetail: String? = null,
    val startedAtMillis: Long = 0L,
    val lastExitCode: Int? = null,
    val consoleLines: List<ConsoleLine> = emptyList(),
    /** Set when the running server's own output listed a `restart` command. */
    val serverHasRestartCommand: Boolean = false,
    val publicAddress: String? = null,
    val tunnelState: TunnelState = TunnelState.OFF,
    val tunnelDetail: String? = null,
    val rssBytes: Long = 0L,
    val memoryLimitMb: Int = 0,
    val onlinePlayers: Int = 0,
    val onlinePlayerNames: List<String> = emptyList(),
)

