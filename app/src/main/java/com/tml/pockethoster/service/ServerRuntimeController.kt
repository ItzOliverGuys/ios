package com.tml.pockethoster.service

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import androidx.core.content.ContextCompat
import com.tml.pockethoster.runtime.WorkshopBridgeClient
import com.tml.pockethoster.runtime.WorkshopImageLoader
import com.tml.pockethoster.runtime.WorkshopQueryCache
import com.tml.pockethoster.ui.components.ModIconCache
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * UI-process client controller that communicates with [ServerHostService] (`:server` process)
 * over Android Binder [Messenger].
 *
 * Exposes two decoupled streams so UI screens outside the active Console never lag:
 * - [status]: lightweight run state (updates only on state changes)
 * - [consoleLines]: coalesced every 60 ms so rapid worldgen/mod output doesn't flood Compose
 */
class ServerRuntimeController(private val appContext: Context) {
    private val _status = MutableStateFlow(ServerRunStatus())
    val status: StateFlow<ServerRunStatus> = _status.asStateFlow()

    private val _consoleLines = MutableStateFlow<List<ConsoleLine>>(emptyList())
    val consoleLines: StateFlow<List<ConsoleLine>> = _consoleLines.asStateFlow()

    private val mainHandler = Handler(Looper.getMainLooper())
    private val pendingLines = ArrayDeque<Pair<ConsoleLine, Boolean>>()
    private var flushScheduled = false

    private var serviceMessenger: Messenger? = null
    private var isBound: Boolean = false

    private val flushLinesRunnable = Runnable {
        flushScheduled = false
        flushPendingConsoleLines()
    }

    private val replyMessenger = Messenger(object : Handler(Looper.getMainLooper()) {
        override fun handleMessage(msg: Message) {
            val data = msg.data
            when (msg.what) {
                ServerProcessProtocol.MSG_SNAPSHOT -> applySnapshot(data)
                ServerProcessProtocol.MSG_STATE_CHANGED -> applyStateUpdate(data)
                ServerProcessProtocol.MSG_CONSOLE_LINE -> enqueueConsoleLine(data)
                else -> super.handleMessage(msg)
            }
        }
    })

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val remote = Messenger(binder)
            serviceMessenger = remote
            isBound = true
            sendToService(ServerProcessProtocol.MSG_SUBSCRIBE, replyTo = replyMessenger)
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            serviceMessenger = null
            isBound = false
            flushPendingConsoleLines()
            val prev = _status.value
            if (prev.state == ServerRunState.RUNNING ||
                prev.state == ServerRunState.STARTING ||
                prev.state == ServerRunState.STOPPING
            ) {
                val updated = prev.copy(
                    state = ServerRunState.STOPPED,
                    statusDetail = prev.statusDetail ?: "Server process ended",
                    tunnelState = TunnelState.OFF,
                    tunnelDetail = null,
                )
                _status.value = updated
            }
        }
    }

    fun bindIfRunning() {
        if (isBound) return
        val intent = Intent(appContext, ServerHostService::class.java)
        runCatching {
            appContext.bindService(intent, connection, 0)
        }
    }

    fun unbind() {
        mainHandler.removeCallbacks(flushLinesRunnable)
        flushScheduled = false
        if (!isBound) return
        sendToService(ServerProcessProtocol.MSG_UNSUBSCRIBE, replyTo = replyMessenger)
        runCatching { appContext.unbindService(connection) }
        serviceMessenger = null
        isBound = false
    }

    fun startServer(serverId: String, serverName: String, notice: String? = null) {
        // Reclaim UI bitmap/query caches and shut down :workshop before loading heavy mods.
        ModIconCache.clear()
        WorkshopImageLoader.clearMemoryCache()
        WorkshopQueryCache.clearMemoryCache()
        WorkshopBridgeClient.stopBridge(appContext)

        pendingLines.clear()
        mainHandler.removeCallbacks(flushLinesRunnable)
        flushScheduled = false

        val initialLines = listOfNotNull(
            ConsoleLine(nowStamp(), "${ConsoleCommands.APP_PREFIX} Starting $serverName…"),
            notice?.let { ConsoleLine(nowStamp(), it, true) },
        )
        val initialStatus = ServerRunStatus(
            activeServerId = serverId,
            activeServerName = serverName,
            activeSessionId = null,
            state = ServerRunState.STARTING,
            statusDetail = "Starting…",
            startedAtMillis = System.currentTimeMillis(),
            lastExitCode = null,
            serverHasRestartCommand = false,
            publicAddress = null,
            tunnelState = TunnelState.OFF,
            tunnelDetail = null,
        )
        _status.value = initialStatus
        _consoleLines.value = initialLines

        val startIntent = Intent(appContext, ServerHostService::class.java).apply {
            action = ServerProcessProtocol.ACTION_START_SERVER
            putExtra(ServerProcessProtocol.EXTRA_SERVER_ID, serverId)
            notice?.let { putExtra(ServerProcessProtocol.EXTRA_START_NOTICE, it) }
        }
        try {
            ContextCompat.startForegroundService(appContext, startIntent)
        } catch (error: RuntimeException) {
            if (!ForegroundServiceTypes.isRefusal(error)) throw error
            val message = ForegroundServiceTypes.serverRefusalMessage(error)
            val errStatus = initialStatus.copy(state = ServerRunState.ERROR, statusDetail = message)
            val errLines = (initialLines + ConsoleLine(nowStamp(), "${ConsoleCommands.APP_PREFIX} $message", true)).takeLast(MAX_UI_LINES)
            _status.value = errStatus
            _consoleLines.value = errLines
            return
        }
        appContext.bindService(
            Intent(appContext, ServerHostService::class.java),
            connection,
            Context.BIND_AUTO_CREATE,
        )
    }

    fun stopServer() {
        if (serviceMessenger != null) {
            sendToService(ServerProcessProtocol.MSG_REQUEST_STOP)
        } else {
            val stopIntent = Intent(appContext, ServerHostService::class.java).apply {
                action = ServerProcessProtocol.ACTION_STOP_SERVER
            }
            runCatching { appContext.startService(stopIntent) }
        }
    }

    fun forceKillServer() {
        sendToService(ServerProcessProtocol.MSG_FORCE_KILL)
    }

    fun restartServer(notice: String? = null) {
        val bundle = notice?.let { Bundle().apply { putString(ServerProcessProtocol.KEY_NOTICE, it) } }
        sendToService(ServerProcessProtocol.MSG_RESTART, bundle)
    }

    fun appendLocalLine(text: String, isError: Boolean = false) {
        flushPendingConsoleLines()
        val updated = (_consoleLines.value + ConsoleLine(nowStamp(), text, isError)).takeLast(MAX_UI_LINES)
        _consoleLines.value = updated
    }

    fun sendCommand(command: String) {
        val trimmed = command.trim()
        if (trimmed.isEmpty()) return
        val bundle = Bundle().apply {
            putString(ServerProcessProtocol.KEY_COMMAND, trimmed)
        }
        sendToService(ServerProcessProtocol.MSG_SEND_COMMAND, bundle)
    }

    fun clearLocalConsole() {
        pendingLines.clear()
        _consoleLines.value = emptyList()
    }

    private fun nowStamp(): String =
        java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())

    private fun sendToService(what: Int, bundle: Bundle? = null, replyTo: Messenger? = null) {
        val target = serviceMessenger ?: return
        val msg = Message.obtain(null, what).apply {
            if (bundle != null) data = bundle
            if (replyTo != null) this.replyTo = replyTo
        }
        try {
            target.send(msg)
        } catch (_: RemoteException) {
            serviceMessenger = null
            isBound = false
        }
    }

    private fun applySnapshot(data: Bundle) {
        pendingLines.clear()
        val lines = data.getStringArrayList(ServerProcessProtocol.KEY_SNAPSHOT_LINES).orEmpty()
        val times = data.getStringArrayList(ServerProcessProtocol.KEY_SNAPSHOT_TIMES).orEmpty()
        val errs = data.getBooleanArray(ServerProcessProtocol.KEY_SNAPSHOT_ERRS) ?: BooleanArray(0)
        val entries = lines.indices.map { i ->
            ConsoleLine(
                timestamp = times.getOrElse(i) { "--:--:--" },
                text = lines[i],
                isError = errs.getOrElse(i) { false },
            )
        }
        val state = parseState(data.getString(ServerProcessProtocol.KEY_STATE))
        val exitCode = if (data.getBoolean(ServerProcessProtocol.KEY_HAS_EXIT_CODE)) {
            data.getInt(ServerProcessProtocol.KEY_EXIT_CODE)
        } else {
            null
        }
        val nextStatus = ServerRunStatus(
            activeServerId = data.getString(ServerProcessProtocol.KEY_SERVER_ID),
            activeServerName = data.getString(ServerProcessProtocol.KEY_SERVER_NAME),
            activeSessionId = data.getString(ServerProcessProtocol.KEY_SESSION_ID),
            state = state,
            statusDetail = data.getString(ServerProcessProtocol.KEY_DETAIL),
            startedAtMillis = data.getLong(ServerProcessProtocol.KEY_STARTED_AT, 0L),
            lastExitCode = exitCode,
            serverHasRestartCommand = data.getBoolean(ServerProcessProtocol.KEY_HAS_RESTART_COMMAND, false),
            publicAddress = data.getString(ServerProcessProtocol.KEY_PUBLIC_ADDRESS),
            tunnelState = parseTunnelState(data.getString(ServerProcessProtocol.KEY_TUNNEL_STATE)),
            tunnelDetail = data.getString(ServerProcessProtocol.KEY_TUNNEL_DETAIL),
            rssBytes = data.getLong(ServerProcessProtocol.KEY_RSS_BYTES, 0L),
            memoryLimitMb = data.getInt(ServerProcessProtocol.KEY_MEMORY_LIMIT_MB, 0),
            onlinePlayers = data.getInt(ServerProcessProtocol.KEY_ONLINE_PLAYERS, 0),
            onlinePlayerNames = data.getStringArrayList(ServerProcessProtocol.KEY_ONLINE_PLAYER_NAMES).orEmpty(),
        )
        _status.value = nextStatus
        _consoleLines.value = entries
    }

    private fun applyStateUpdate(data: Bundle) {
        flushPendingConsoleLines()
        val state = parseState(data.getString(ServerProcessProtocol.KEY_STATE))
        val exitCode = if (data.getBoolean(ServerProcessProtocol.KEY_HAS_EXIT_CODE)) {
            data.getInt(ServerProcessProtocol.KEY_EXIT_CODE)
        } else {
            null
        }
        val prev = _status.value
        val nextStatus = prev.copy(
            activeServerId = data.getString(ServerProcessProtocol.KEY_SERVER_ID) ?: prev.activeServerId,
            activeServerName = data.getString(ServerProcessProtocol.KEY_SERVER_NAME) ?: prev.activeServerName,
            activeSessionId = data.getString(ServerProcessProtocol.KEY_SESSION_ID) ?: prev.activeSessionId,
            state = state,
            statusDetail = data.getString(ServerProcessProtocol.KEY_DETAIL),
            startedAtMillis = data.getLong(ServerProcessProtocol.KEY_STARTED_AT, prev.startedAtMillis),
            lastExitCode = exitCode ?: prev.lastExitCode,
            serverHasRestartCommand = data.getBoolean(ServerProcessProtocol.KEY_HAS_RESTART_COMMAND, false),
            publicAddress = data.getString(ServerProcessProtocol.KEY_PUBLIC_ADDRESS),
            tunnelState = parseTunnelState(data.getString(ServerProcessProtocol.KEY_TUNNEL_STATE)),
            tunnelDetail = data.getString(ServerProcessProtocol.KEY_TUNNEL_DETAIL),
            rssBytes = data.getLong(ServerProcessProtocol.KEY_RSS_BYTES, prev.rssBytes),
            memoryLimitMb = data.getInt(ServerProcessProtocol.KEY_MEMORY_LIMIT_MB, prev.memoryLimitMb),
            onlinePlayers = data.getInt(ServerProcessProtocol.KEY_ONLINE_PLAYERS, prev.onlinePlayers),
            onlinePlayerNames = data.getStringArrayList(ServerProcessProtocol.KEY_ONLINE_PLAYER_NAMES) ?: prev.onlinePlayerNames,
        )
        _status.value = nextStatus
    }

    private fun enqueueConsoleLine(data: Bundle) {
        val entry = ConsoleLine(
            timestamp = data.getString(ServerProcessProtocol.KEY_LINE_TIME) ?: "--:--:--",
            text = data.getString(ServerProcessProtocol.KEY_LINE_TEXT).orEmpty(),
            isError = data.getBoolean(ServerProcessProtocol.KEY_LINE_ERR, false),
        )
        val replacesLast = data.getBoolean(ServerProcessProtocol.KEY_LINE_REPLACES_LAST, false)
        pendingLines.addLast(entry to replacesLast)
        if (!flushScheduled) {
            flushScheduled = true
            mainHandler.postDelayed(flushLinesRunnable, CONSOLE_BATCH_MS)
        }
    }

    private fun flushPendingConsoleLines() {
        if (pendingLines.isEmpty()) return
        val mutable = _consoleLines.value.toMutableList()
        while (pendingLines.isNotEmpty()) {
            val (entry, replacesLast) = pendingLines.removeFirst()
            if (replacesLast && mutable.isNotEmpty()) {
                mutable[mutable.lastIndex] = entry
            } else {
                mutable.add(entry)
            }
        }
        val trimmed = if (mutable.size > MAX_UI_LINES) mutable.takeLast(MAX_UI_LINES) else mutable
        _consoleLines.value = trimmed
    }

    private fun parseState(raw: String?): ServerRunState =
        raw?.let { runCatching { ServerRunState.valueOf(it) }.getOrNull() } ?: ServerRunState.STOPPED

    private fun parseTunnelState(raw: String?): TunnelState =
        raw?.let { runCatching { TunnelState.valueOf(it) }.getOrNull() } ?: TunnelState.OFF

    private companion object {
        const val MAX_UI_LINES = 600
        const val CONSOLE_BATCH_MS = 60L
    }
}
