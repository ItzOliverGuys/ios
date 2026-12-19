package com.tml.pockethoster.service

import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.PowerManager
import android.os.Process
import android.os.RemoteException
import com.tml.pockethoster.MainActivity
import com.tml.pockethoster.data.ModRepository
import com.tml.pockethoster.data.ServerRepository
import com.tml.pockethoster.data.ServerRuntimePaths
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.runtime.AndroidCryptoSupport
import com.tml.pockethoster.runtime.CoreClrNativeHost
import com.tml.pockethoster.runtime.CoreClrSource
import com.tml.pockethoster.runtime.RuntimeEnvironment
import com.tml.pockethoster.runtime.TmlPackageManager
import java.io.File
import java.io.FileWriter
import java.io.PrintWriter
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Isolated `:server` ForegroundService that hosts `tModLoader.dll -server` inside
 * Android CoreCLR (downloaded on demand or bundled), using Oliver's server profiles and
 * private storage folders (`filesDir/servers/<serverId>/`).
 */
class ServerHostService : Service() {
    private val clients = CopyOnWriteArraySet<Messenger>()
    private val consoleLock = Any()
    private val consoleRing = ArrayDeque<ConsoleLine>(MAX_CONSOLE_LINES)
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)

    private val runningFlag = AtomicBoolean(false)
    private var serverThread: Thread? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var logWriter: PrintWriter? = null

    @Volatile
    private var currentState: ServerRunState = ServerRunState.STOPPED

    @Volatile
    private var activeServerId: String? = null

    @Volatile
    private var activeServerName: String? = null

    @Volatile
    private var startedAtMillis: Long = 0L

    @Volatile
    private var statusDetail: String? = null

    @Volatile
    private var lastExitCode: Int? = null

    private val incomingHandler = object : Handler(Looper.getMainLooper()) {
        override fun handleMessage(msg: Message) {
            when (msg.what) {
                ServerProcessProtocol.MSG_SUBSCRIBE -> {
                    msg.replyTo?.let { client ->
                        clients.add(client)
                        sendSnapshotTo(client)
                    }
                }
                ServerProcessProtocol.MSG_UNSUBSCRIBE -> {
                    msg.replyTo?.let { clients.remove(it) }
                }
                ServerProcessProtocol.MSG_SEND_COMMAND -> {
                    val cmd = msg.data.getString(ServerProcessProtocol.KEY_COMMAND)?.trim().orEmpty()
                    if (cmd.isNotEmpty()) {
                        handleConsoleCommand(cmd)
                    }
                }
                ServerProcessProtocol.MSG_REQUEST_STOP -> {
                    requestGracefulStop()
                }
                ServerProcessProtocol.MSG_FORCE_KILL -> {
                    forceTerminateProcess()
                }
                else -> super.handleMessage(msg)
            }
        }
    }

    private val serviceMessenger = Messenger(incomingHandler)

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onBind(intent: Intent?): IBinder = serviceMessenger.binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ServerProcessProtocol.ACTION_START_SERVER -> {
                val serverId = intent.getStringExtra(ServerProcessProtocol.EXTRA_SERVER_ID)
                if (!serverId.isNullOrBlank()) {
                    startServerById(serverId)
                }
            }
            ServerProcessProtocol.ACTION_STOP_SERVER -> {
                requestGracefulStop()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        releaseWakeLock()
        closeLogWriter()
        super.onDestroy()
    }

    private fun startServerById(serverId: String) {
        if (!runningFlag.compareAndSet(false, true)) {
            appendLine("[Hoster] A server instance is already active in this process.", isError = true)
            return
        }

        val repository = ServerRepository(filesDir)
        val server = repository.loadServer(serverId)
        if (server == null) {
            runningFlag.set(false)
            updateState(ServerRunState.ERROR, "Server profile not found ($serverId)")
            stopSelf()
            return
        }

        activeServerId = server.id
        activeServerName = server.name
        startedAtMillis = System.currentTimeMillis()
        lastExitCode = null
        synchronized(consoleLock) { consoleRing.clear() }

        promoteToForeground(server.name, "Starting CoreCLR server...")
        acquireWakeLock()
        openLogWriter(ServerRuntimePaths.logsDir(filesDir, server.id))
        updateState(ServerRunState.STARTING, "Preparing CoreCLR runtime...")

        serverThread = Thread(
            null,
            { runServerLoop(repository, server.id) },
            "PocketHoster-CoreCLR",
            CORECLR_THREAD_STACK_BYTES,
        ).apply {
            isDaemon = false
            start()
        }
    }

    private fun runServerLoop(repository: ServerRepository, serverId: String) {
        var exitCode = -1
        try {
            val server = repository.loadServer(serverId)
                ?: throw IllegalStateException("Server profile disappeared before launch.")

            if (server.software != ServerSoftware.TMODLOADER) {
                appendLine(
                    "[Hoster] Vanilla Terraria dedicated server runtime is not integrated yet. " +
                        "Create a tModLoader Dedicated Server profile to host with Android CoreCLR.",
                    isError = true,
                )
                updateState(ServerRunState.ERROR, "Vanilla Terraria runtime not available yet")
                return
            }

            val coreClrStatus = RuntimeEnvironment.inspectCoreClrStatus(this)
            val abi = coreClrStatus.abiInfo
            appendLine(
                "[Hoster] Runtime ABI: ${abi.activeRuntimeAbi} " +
                    "(.NET ${coreClrStatus.installedVersion ?: abi.expectedDotNetVersion} CoreCLR, " +
                    "source=${coreClrStatus.source}, 64-bit=${abi.is64BitDevice})",
                isError = false,
            )

            val coreClrDir = coreClrStatus.coreClrDir
            if (!coreClrStatus.isCoreClrReady || coreClrDir == null) {
                val reason = coreClrStatus.probeError
                    ?: "Android CoreCLR is not installed. Open Profile → Android CoreCLR Runtime to download it."
                appendLine("[Hoster] $reason", isError = true)
                updateState(ServerRunState.ERROR, reason)
                return
            }

            val pkgManager = TmlPackageManager(this)
            val installedTml = pkgManager.resolveTmlVersion(server.version)
            if (installedTml == null) {
                val msg = "No tModLoader server package installed. Install one in Profile → Installations or Profile → Android CoreCLR Runtime."
                appendLine("[Hoster] $msg", isError = true)
                updateState(ServerRunState.ERROR, msg)
                return
            }

            val bclDir = if (coreClrStatus.source == CoreClrSource.DOWNLOADED) {
                coreClrDir
            } else {
                appendLine("[Hoster] Extracting/verifying bundled CoreCLR BCL (${abi.activeRuntimeAbi})...", isError = false)
                pkgManager.ensureBclExtracted(abi.activeRuntimeAbi, abi.expectedDotNetVersion)
            }

            AndroidCryptoSupport.prepareAndLoadCryptoProvider(
                context = this,
                coreClrDir = coreClrDir,
                abi = abi.activeRuntimeAbi,
                installedVersion = coreClrStatus.installedVersion,
                source = coreClrStatus.source,
            )

            ServerRuntimePaths.ensureSubdirectories(filesDir, server.id)
            val configTxt = ServerRuntimePaths.writeTerrariaServerConfig(filesDir, server)
            val saveDataDir = ServerRuntimePaths.saveDataDir(filesDir, server.id)
            val serverDir = ServerRuntimePaths.serverDir(filesDir, server.id)
            val modRepo = ModRepository(ServerRuntimePaths.modsDir(filesDir, server.id))
            val enabledMods = modRepo.readEnabledIds()
            modRepo.memoryStore.recordLastRun(enabledMods)

            appendLine("[Hoster] Using tModLoader ${installedTml.versionTag} (${installedTml.entryDll.name})", isError = false)
            appendLine("[Hoster] World: ${server.world.worldName} (${server.world.worldSize}, ${server.world.difficulty}) on port ${server.world.port}", isError = false)
            appendLine("[Hoster] Mods enabled (${enabledMods.size}): ${if (enabledMods.isEmpty()) "None (vanilla tModLoader)" else enabledMods.joinToString(", ")}", isError = false)
            appendLine("[Hoster] Config: ${configTxt.absolutePath}", isError = false)

            val launchArgs = listOf(
                "-server",
                "-config", configTxt.absolutePath,
                "-tmlsavedirectory", saveDataDir.absolutePath,
                "-nosteam",
            )

            val heapHardLimitHex = compute64BitHeapLimitHex()
            updateState(ServerRunState.RUNNING, "Running on port ${server.world.port} · ${enabledMods.size} mod(s)")
            updateNotification(server.name, "Running · Port ${server.world.port} · ${enabledMods.size} mod(s)")

            exitCode = CoreClrNativeHost.runAssembly(
                coreClrDir = coreClrDir,
                nativeLibDir = File(applicationInfo.nativeLibraryDir),
                workingDir = serverDir,
                entryAssembly = installedTml.entryDll,
                bclDir = bclDir,
                tmlInstallDir = installedTml.installDir,
                args = launchArgs,
                is32BitRuntime = abi.activeRuntimeAbi == RuntimeEnvironment.ABI_ARM32,
                gcHeapHardLimitHex = heapHardLimitHex,
            ) { line, isErr ->
                appendLine(line, isErr)
            }

            lastExitCode = exitCode
            appendLine("[Hoster] Server exited with code $exitCode.", isError = exitCode != 0)
            if (exitCode == 0 || currentState == ServerRunState.STOPPING) {
                updateState(ServerRunState.STOPPED, "Stopped cleanly (exit $exitCode)")
            } else {
                updateState(ServerRunState.ERROR, "Exited with code $exitCode")
            }
        } catch (error: Throwable) {
            appendLine("[Hoster] Fatal error: ${error.javaClass.simpleName}: ${error.message}", isError = true)
            updateState(ServerRunState.ERROR, error.message ?: "Unexpected runtime failure")
        } finally {
            runningFlag.set(false)
            releaseWakeLock()
            closeLogWriter()
            stopForegroundCompat()
            stopSelf()
            incomingHandler.postDelayed({
                if (!runningFlag.get()) {
                    Process.killProcess(Process.myPid())
                }
            }, 600L)
        }
    }

    private fun compute64BitHeapLimitHex(): String? {
        if (!Process.is64Bit()) return null
        val am = getSystemService(ActivityManager::class.java) ?: return null
        val memInfo = ActivityManager.MemoryInfo()
        am.getMemoryInfo(memInfo)
        if (memInfo.totalMem <= 0L) return null
        val mib = 1024L * 1024L
        val targetMiB = ((memInfo.totalMem * 40L / 100L) / mib).toInt().coerceIn(512, 4096)
        val roundedMiB = ((targetMiB / 256) * 256).coerceAtLeast(512)
        return (roundedMiB.toLong() * mib).toString(16)
    }

    private fun handleConsoleCommand(cmd: String) {
        appendLine("> $cmd", isError = false)
        val ok = CoreClrNativeHost.sendStdinLine(cmd)
        if (!ok) {
            appendLine("[Hoster] Server stdin pipe is not open.", isError = true)
        }
        if (cmd.equals("exit", ignoreCase = true) || cmd.equals("exit-nosave", ignoreCase = true)) {
            updateState(ServerRunState.STOPPING, "Shutting down server...")
        }
    }

    private fun requestGracefulStop() {
        if (!runningFlag.get()) {
            stopForegroundCompat()
            stopSelf()
            return
        }
        updateState(ServerRunState.STOPPING, "Sending 'exit' to save and stop...")
        updateNotification(activeServerName ?: "Server", "Saving & stopping...")
        appendLine("[Hoster] Requesting graceful shutdown ('exit')...", isError = false)
        CoreClrNativeHost.sendStdinLine("exit")
        CoreClrNativeHost.closeStdin()

        incomingHandler.postDelayed({
            if (runningFlag.get()) {
                appendLine("[Hoster] Shutdown timed out; terminating server process.", isError = true)
                forceTerminateProcess()
            }
        }, 12_000L)
    }

    private fun forceTerminateProcess() {
        appendLine("[Hoster] Force stopping server process.", isError = true)
        updateState(ServerRunState.STOPPED, "Force stopped")
        releaseWakeLock()
        closeLogWriter()
        stopForegroundCompat()
        stopSelf()
        incomingHandler.postDelayed({
            Process.killProcess(Process.myPid())
        }, 150L)
    }

    private fun appendLine(text: String, isError: Boolean) {
        val entry = ConsoleLine(
            timestamp = synchronized(timeFormat) { timeFormat.format(Date()) },
            text = text,
            isError = isError,
        )
        synchronized(consoleLock) {
            if (consoleRing.size >= MAX_CONSOLE_LINES) {
                consoleRing.removeFirst()
            }
            consoleRing.addLast(entry)
            logWriter?.println("[${entry.timestamp}]${if (isError) " [ERR]" else ""} ${entry.text}")
            logWriter?.flush()
        }

        val bundle = Bundle().apply {
            putString(ServerProcessProtocol.KEY_LINE_TIME, entry.timestamp)
            putString(ServerProcessProtocol.KEY_LINE_TEXT, entry.text)
            putBoolean(ServerProcessProtocol.KEY_LINE_ERR, entry.isError)
        }
        broadcastMessage(ServerProcessProtocol.MSG_CONSOLE_LINE, bundle)
    }

    private fun updateState(newState: ServerRunState, detail: String?) {
        currentState = newState
        statusDetail = detail
        val bundle = Bundle().apply {
            putString(ServerProcessProtocol.KEY_SERVER_ID, activeServerId)
            putString(ServerProcessProtocol.KEY_SERVER_NAME, activeServerName)
            putString(ServerProcessProtocol.KEY_STATE, newState.name)
            putString(ServerProcessProtocol.KEY_DETAIL, detail)
            putLong(ServerProcessProtocol.KEY_STARTED_AT, startedAtMillis)
            putBoolean(ServerProcessProtocol.KEY_HAS_EXIT_CODE, lastExitCode != null)
            lastExitCode?.let { putInt(ServerProcessProtocol.KEY_EXIT_CODE, it) }
        }
        broadcastMessage(ServerProcessProtocol.MSG_STATE_CHANGED, bundle)
    }

    private fun sendSnapshotTo(client: Messenger) {
        val lines: ArrayList<String>
        val times: ArrayList<String>
        val errs: BooleanArray
        synchronized(consoleLock) {
            lines = ArrayList(consoleRing.size)
            times = ArrayList(consoleRing.size)
            errs = BooleanArray(consoleRing.size)
            consoleRing.forEachIndexed { idx, entry ->
                lines.add(entry.text)
                times.add(entry.timestamp)
                errs[idx] = entry.isError
            }
        }

        val bundle = Bundle().apply {
            putString(ServerProcessProtocol.KEY_SERVER_ID, activeServerId)
            putString(ServerProcessProtocol.KEY_SERVER_NAME, activeServerName)
            putString(ServerProcessProtocol.KEY_STATE, currentState.name)
            putString(ServerProcessProtocol.KEY_DETAIL, statusDetail)
            putLong(ServerProcessProtocol.KEY_STARTED_AT, startedAtMillis)
            putBoolean(ServerProcessProtocol.KEY_HAS_EXIT_CODE, lastExitCode != null)
            lastExitCode?.let { putInt(ServerProcessProtocol.KEY_EXIT_CODE, it) }
            putStringArrayList(ServerProcessProtocol.KEY_SNAPSHOT_LINES, lines)
            putStringArrayList(ServerProcessProtocol.KEY_SNAPSHOT_TIMES, times)
            putBooleanArray(ServerProcessProtocol.KEY_SNAPSHOT_ERRS, errs)
        }

        val msg = Message.obtain(null, ServerProcessProtocol.MSG_SNAPSHOT).apply { data = bundle }
        try {
            client.send(msg)
        } catch (_: RemoteException) {
            clients.remove(client)
        }
    }

    private fun broadcastMessage(what: Int, bundle: Bundle) {
        for (client in clients) {
            val msg = Message.obtain(null, what).apply { data = Bundle(bundle) }
            try {
                client.send(msg)
            } catch (_: RemoteException) {
                clients.remove(client)
            }
        }
    }

    private fun ensureNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Dedicated Server Hosting",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Keeps the Android CoreCLR tModLoader dedicated server running in the background."
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(title: String, subtitle: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val stopIntent = Intent(this, ServerHostService::class.java).apply {
            action = ServerProcessProtocol.ACTION_STOP_SERVER
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val stopAction = Notification.Action.Builder(
            android.R.drawable.ic_media_pause,
            "Stop",
            stopPending,
        ).build()

        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setOngoing(true)
            .setContentIntent(openPending)
            .addAction(stopAction)
            .build()
    }

    private fun promoteToForeground(title: String, subtitle: String) {
        val notification = buildNotification(title, subtitle)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(title: String, subtitle: String) {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.notify(NOTIFICATION_ID, buildNotification(title, subtitle))
    }

    private fun stopForegroundCompat() {
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    private fun acquireWakeLock() {
        val pm = getSystemService(PowerManager::class.java) ?: return
        if (wakeLock == null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "tMLPocketHoster:CoreClrServer").apply {
                setReferenceCounted(false)
            }
        }
        if (wakeLock?.isHeld == false) {
            wakeLock?.acquire(12 * 60 * 60 * 1000L)
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        }
    }

    private fun openLogWriter(logsDir: File) {
        closeLogWriter()
        logsDir.mkdirs()
        runCatching {
            logWriter = PrintWriter(FileWriter(File(logsDir, "latest.log"), false), true)
        }
    }

    private fun closeLogWriter() {
        runCatching { logWriter?.close() }
        logWriter = null
    }

    private companion object {
        const val CHANNEL_ID = "pockethoster_server_channel"
        const val NOTIFICATION_ID = 4201
        const val MAX_CONSOLE_LINES = 600
        const val CORECLR_THREAD_STACK_BYTES = 8L * 1024L * 1024L
    }
}
