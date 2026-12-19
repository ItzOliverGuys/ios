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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * UI-process client controller that communicates with [ServerHostService] (`:server` process)
 * over Android Binder [Messenger].
 */
class ServerRuntimeController(private val appContext: Context) {
    private val _snapshot = MutableStateFlow(ServerRuntimeSnapshot())
    val snapshot: StateFlow<ServerRuntimeSnapshot> = _snapshot.asStateFlow()

    private var serviceMessenger: Messenger? = null
    private var isBound: Boolean = false

    private val replyMessenger = Messenger(object : Handler(Looper.getMainLooper()) {
        override fun handleMessage(msg: Message) {
            val data = msg.data
            when (msg.what) {
                ServerProcessProtocol.MSG_SNAPSHOT -> applySnapshot(data)
                ServerProcessProtocol.MSG_STATE_CHANGED -> applyStateUpdate(data)
                ServerProcessProtocol.MSG_CONSOLE_LINE -> appendConsoleLine(data)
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
            _snapshot.update { current ->
                if (current.state == ServerRunState.RUNNING ||
                    current.state == ServerRunState.STARTING ||
                    current.state == ServerRunState.STOPPING
                ) {
                    current.copy(
                        state = ServerRunState.STOPPED,
                        statusDetail = current.statusDetail ?: "Server process ended",
                    )
                } else {
                    current
                }
            }
        }
    }

    /**
     * Reattaches if `:server` is already running without creating a new service process.
     */
    fun bindIfRunning() {
        if (isBound) return
        val intent = Intent(appContext, ServerHostService::class.java)
        runCatching {
            appContext.bindService(intent, connection, 0)
        }
    }

    fun unbind() {
        if (!isBound) return
        sendToService(ServerProcessProtocol.MSG_UNSUBSCRIBE, replyTo = replyMessenger)
        runCatching { appContext.unbindService(connection) }
        serviceMessenger = null
        isBound = false
    }

    /**
     * [notice] is an optional "[Pocket Hoster]" line the service prints at the top of this run's
     * console and log (e.g. "starting anyway with missing mod dependencies").
     */
    fun startServer(serverId: String, serverName: String, notice: String? = null) {
        _snapshot.value = ServerRuntimeSnapshot(
            activeServerId = serverId,
            activeServerName = serverName,
            state = ServerRunState.STARTING,
            statusDetail = "Starting…",
            startedAtMillis = System.currentTimeMillis(),
            consoleLines = listOfNotNull(
                ConsoleLine(nowStamp(), "${ConsoleCommands.APP_PREFIX} Starting $serverName…"),
                notice?.let { ConsoleLine(nowStamp(), it, true) },
            ),
        )

        val startIntent = Intent(appContext, ServerHostService::class.java).apply {
            action = ServerProcessProtocol.ACTION_START_SERVER
            putExtra(ServerProcessProtocol.EXTRA_SERVER_ID, serverId)
            notice?.let { putExtra(ServerProcessProtocol.EXTRA_START_NOTICE, it) }
        }
        try {
            ContextCompat.startForegroundService(appContext, startIntent)
        } catch (error: RuntimeException) {
            // E.g. ForegroundServiceStartNotAllowedException when the app is not allowed to
            // start a foreground service right now: show why instead of crashing.
            if (!ForegroundServiceTypes.isRefusal(error)) throw error
            val message = ForegroundServiceTypes.serverRefusalMessage(error)
            _snapshot.update {
                it.copy(
                    state = ServerRunState.ERROR,
                    statusDetail = message,
                    consoleLines = (it.consoleLines + ConsoleLine(nowStamp(), "${ConsoleCommands.APP_PREFIX} $message", true)).takeLast(MAX_UI_LINES),
                )
            }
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

    /** Kills the server's PRoot process tree at once (SIGKILL), without saving. */
    fun forceKillServer() {
        sendToService(ServerProcessProtocol.MSG_FORCE_KILL)
    }

    /** Saves and stops the running server, then starts it again; [notice] is printed first. */
    fun restartServer(notice: String? = null) {
        val bundle = notice?.let { Bundle().apply { putString(ServerProcessProtocol.KEY_NOTICE, it) } }
        sendToService(ServerProcessProtocol.MSG_RESTART, bundle)
    }

    /** Shows an app message in the Console without sending anything to the server. */
    fun appendLocalLine(text: String, isError: Boolean = false) {
        _snapshot.update { it.copy(consoleLines = (it.consoleLines + ConsoleLine(nowStamp(), text, isError)).takeLast(MAX_UI_LINES)) }
    }

    private fun nowStamp(): String =
        java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())

    fun sendCommand(command: String) {
        val trimmed = command.trim()
        if (trimmed.isEmpty()) return
        val bundle = Bundle().apply {
            putString(ServerProcessProtocol.KEY_COMMAND, trimmed)
        }
        sendToService(ServerProcessProtocol.MSG_SEND_COMMAND, bundle)
    }

    fun clearLocalConsole() {
        _snapshot.update { it.copy(consoleLines = emptyList()) }
    }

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
        _snapshot.value = ServerRuntimeSnapshot(
            activeServerId = data.getString(ServerProcessProtocol.KEY_SERVER_ID),
            activeServerName = data.getString(ServerProcessProtocol.KEY_SERVER_NAME),
            state = state,
            statusDetail = data.getString(ServerProcessProtocol.KEY_DETAIL),
            startedAtMillis = data.getLong(ServerProcessProtocol.KEY_STARTED_AT, 0L),
            lastExitCode = exitCode,
            consoleLines = entries,
            serverHasRestartCommand = data.getBoolean(ServerProcessProtocol.KEY_HAS_RESTART_COMMAND, false),
        )
    }

    private fun applyStateUpdate(data: Bundle) {
        val state = parseState(data.getString(ServerProcessProtocol.KEY_STATE))
        val exitCode = if (data.getBoolean(ServerProcessProtocol.KEY_HAS_EXIT_CODE)) {
            data.getInt(ServerProcessProtocol.KEY_EXIT_CODE)
        } else {
            null
        }
        _snapshot.update { current ->
            current.copy(
                activeServerId = data.getString(ServerProcessProtocol.KEY_SERVER_ID) ?: current.activeServerId,
                activeServerName = data.getString(ServerProcessProtocol.KEY_SERVER_NAME) ?: current.activeServerName,
                state = state,
                statusDetail = data.getString(ServerProcessProtocol.KEY_DETAIL),
                startedAtMillis = data.getLong(ServerProcessProtocol.KEY_STARTED_AT, current.startedAtMillis),
                lastExitCode = exitCode ?: current.lastExitCode,
                serverHasRestartCommand = data.getBoolean(ServerProcessProtocol.KEY_HAS_RESTART_COMMAND, false),
            )
        }
    }

    private fun appendConsoleLine(data: Bundle) {
        val entry = ConsoleLine(
            timestamp = data.getString(ServerProcessProtocol.KEY_LINE_TIME) ?: "--:--:--",
            text = data.getString(ServerProcessProtocol.KEY_LINE_TEXT).orEmpty(),
            isError = data.getBoolean(ServerProcessProtocol.KEY_LINE_ERR, false),
        )
        val replacesLast = data.getBoolean(ServerProcessProtocol.KEY_LINE_REPLACES_LAST, false)
        _snapshot.update { current ->
            val base = if (replacesLast && current.consoleLines.isNotEmpty()) current.consoleLines.dropLast(1) else current.consoleLines
            current.copy(consoleLines = (base + entry).takeLast(MAX_UI_LINES))
        }
    }

    private fun parseState(raw: String?): ServerRunState =
        raw?.let { runCatching { ServerRunState.valueOf(it) }.getOrNull() } ?: ServerRunState.STOPPED

    private companion object {
        const val MAX_UI_LINES = 600
    }
}
