package com.tml.pockethoster.service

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

object ServerProcessProtocol {
    const val ACTION_START_SERVER = "com.tml.pockethoster.action.START_SERVER"
    const val ACTION_STOP_SERVER = "com.tml.pockethoster.action.STOP_SERVER"
    const val EXTRA_SERVER_ID = "server_id"
    /** Optional app line shown (as an error) at the top of the new run's console. */
    const val EXTRA_START_NOTICE = "start_notice"

    // Client -> Service messages
    const val MSG_SUBSCRIBE = 1
    const val MSG_UNSUBSCRIBE = 2
    const val MSG_SEND_COMMAND = 3
    const val MSG_REQUEST_STOP = 4
    const val MSG_FORCE_KILL = 5
    const val MSG_RESTART = 6

    // Service -> Client messages
    const val MSG_SNAPSHOT = 101
    const val MSG_STATE_CHANGED = 102
    const val MSG_CONSOLE_LINE = 103

    // Bundle keys
    const val KEY_SERVER_ID = "serverId"
    const val KEY_SERVER_NAME = "serverName"
    const val KEY_SESSION_ID = "sessionId"
    const val KEY_STATE = "state"
    const val KEY_DETAIL = "detail"
    const val KEY_STARTED_AT = "startedAt"
    const val KEY_EXIT_CODE = "exitCode"
    const val KEY_HAS_EXIT_CODE = "hasExitCode"
    const val KEY_COMMAND = "command"
    /** Optional app line for MSG_RESTART, printed before the restart begins. */
    const val KEY_NOTICE = "notice"
    const val KEY_LINE_TEXT = "lineText"
    const val KEY_LINE_TIME = "lineTime"
    const val KEY_LINE_ERR = "lineErr"
    const val KEY_SNAPSHOT_LINES = "snapshotLines"
    const val KEY_SNAPSHOT_TIMES = "snapshotTimes"
    const val KEY_SNAPSHOT_ERRS = "snapshotErrs"
    /** On a console line: it replaces the previous line (a world-generation progress update). */
    const val KEY_LINE_REPLACES_LAST = "lineReplacesLast"
    const val KEY_HAS_RESTART_COMMAND = "hasRestartCommand"
    const val KEY_PUBLIC_ADDRESS = "publicAddress"
    const val KEY_TUNNEL_STATE = "tunnelState"
    const val KEY_TUNNEL_DETAIL = "tunnelDetail"
    const val KEY_RSS_BYTES = "rssBytes"
    const val KEY_MEMORY_LIMIT_MB = "memoryLimitMb"
    const val KEY_ONLINE_PLAYERS = "onlinePlayers"
    const val KEY_ONLINE_PLAYER_NAMES = "onlinePlayerNames"
}
