package com.tml.pockethoster.service

import androidx.core.app.ServiceCompat
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.net.wifi.WifiManager
import android.os.Messenger
import android.os.PowerManager
import android.os.RemoteException
import com.tml.pockethoster.MainActivity
import com.tml.pockethoster.data.ConsoleSessionStore
import com.tml.pockethoster.data.ModRepository
import com.tml.pockethoster.data.NotEnoughSpaceException
import com.tml.pockethoster.data.ServerRepository
import com.tml.pockethoster.data.ServerRuntimePaths
import com.tml.pockethoster.data.TmlServerCopier
import com.tml.pockethoster.data.WorldSnapshotStore
import com.tml.pockethoster.domain.ServerAutomationConfig
import com.tml.pockethoster.domain.LinuxEnvironment
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.domain.ServerConfigValidator
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.domain.TerrariaServerConfigGenerator
import com.tml.pockethoster.install.InstallLayout
import com.tml.pockethoster.install.ManifestStore
import com.tml.pockethoster.install.component
import com.tml.pockethoster.linux.FrpClientLocator
import com.tml.pockethoster.linux.FrpcVersion
import com.tml.pockethoster.linux.FrpLinuxLaunch
import com.tml.pockethoster.linux.GuestArch
import com.tml.pockethoster.linux.FrpLogEvent
import com.tml.pockethoster.linux.FrpLogParser
import com.tml.pockethoster.linux.FRP_RELAY_DROPPED_DETAIL
import com.tml.pockethoster.linux.isSessionLost
import com.tml.pockethoster.domain.FreeFrpRelay
import com.tml.pockethoster.domain.PublicIpIssueText
import com.tml.pockethoster.linux.HideAndroidShim
import com.tml.pockethoster.linux.LowMemorySaveGuard
import com.tml.pockethoster.linux.MemoryAllocation
import com.tml.pockethoster.linux.ProcessTree
import com.tml.pockethoster.linux.ProotAvailability
import com.tml.pockethoster.linux.ProotEnvironment
import com.tml.pockethoster.linux.ProotRunner
import com.tml.pockethoster.linux.RootfsPreparer
import com.tml.pockethoster.linux.ServerTelemetry
import com.tml.pockethoster.linux.TmlLinuxLaunch
import com.tml.pockethoster.linux.TerrariaLinuxLaunch
import com.tml.pockethoster.linux.DependencySetId
import com.tml.pockethoster.linux.DependencySets
import com.tml.pockethoster.linux.DpkgDatabase
import com.tml.pockethoster.install.ComponentId
import com.tml.pockethoster.install.VersionOrder
import com.tml.pockethoster.data.ServerCopySpec
import com.tml.pockethoster.runtime.TmlPackageManager
import com.tml.pockethoster.sync.ActiveSyncSession
import com.tml.pockethoster.sync.ServerSyncCoordinator
import com.tml.pockethoster.sync.SyncApiException
import java.io.File
import java.io.FileWriter
import java.io.InputStream
import java.io.OutputStreamWriter
import java.io.PrintWriter
import java.io.Writer
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Isolated `:server` foreground service that runs a tModLoader dedicated server with the Linux
 * (PRoot) engine: the server's own tModLoader copy (filesDir/servers/<id>/), the server's
 * distribution (Debian 13 by default), the shared .NET 8 linux-arm64 runtime and the
 * hide_android.so preload. See [TmlLinuxLaunch] for the exact command.
 *
 * The Console shows the server's real stdout/stderr; typed commands go to its stdin. Stop sends
 * `exit` (tModLoader saves the world, then exits) and kills the PRoot process tree if it has not
 * exited after [STOP_TIMEOUT_MS]. Force stop kills the tree at once with SIGKILL. Restart is a
 * Stop followed by a Start of the same server. App messages are prefixed "[Pocket Hoster]".
 */
class ServerHostService : Service() {
    private val clients = CopyOnWriteArraySet<Messenger>()
    private val consoleLock = Any()
    private val consoleRing = ArrayDeque<ConsoleLine>(MAX_CONSOLE_LINES)
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)

    private val runningFlag = AtomicBoolean(false)
    private val restartRequested = AtomicBoolean(false)
    private val forceStopped = AtomicBoolean(false)
    private val stopTimedOut = AtomicBoolean(false)
    private var serverThread: Thread? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var sessionWriter: ConsoleSessionStore.ActiveSessionWriter? = null
    @Volatile private var activeSessionId: String? = null

    @Volatile private var process: Process? = null
    @Volatile private var processPid: Int? = null
    @Volatile private var frpProcess: Process? = null
    @Volatile private var frpPid: Int? = null
    @Volatile private var activeFrpConfigFile: File? = null
    @Volatile private var stdin: Writer? = null
    @Volatile private var currentState: ServerRunState = ServerRunState.STOPPED
    @Volatile private var activeServerId: String? = null
    @Volatile private var activeServerName: String? = null
    @Volatile private var startedAtMillis: Long = 0L
    @Volatile private var statusDetail: String? = null
    @Volatile private var lastExitCode: Int? = null
    @Volatile private var hasRestartCommand: Boolean = false
    @Volatile private var activePort: Int = 0
    @Volatile private var activeSoftware: ServerSoftware = ServerSoftware.TMODLOADER
    @Volatile private var publicAddress: String? = null
    @Volatile private var tunnelState: TunnelState = TunnelState.OFF
    @Volatile private var tunnelDetail: String? = null
    /** Set when Public IP is enabled but frpc is missing, so the server runs locally only. */
    @Volatile private var frpSkipped: Boolean = false
    @Volatile private var activeRssBytes: Long = 0L
    @Volatile private var activeMemoryLimitMb: Int = 0
    @Volatile private var activeAutomation: ServerAutomationConfig = ServerAutomationConfig()
    @Volatile private var worldExistedBeforeStart: Boolean = true
    private val firstWorldGenRestartTriggered = AtomicBoolean(false)
    private val playerTracker = ServerTelemetry.PlayerPresenceTracker()
    private val crashGuard = ServerTelemetry.CrashRestartGuard()
    private val lowMemoryGuard = LowMemorySaveGuard()
    @Volatile private var monitorStop = AtomicBoolean(false)
    @Volatile private var activeSyncSession: ActiveSyncSession? = null
    @Volatile private var pendingSyncUpload: Boolean = false
    @Volatile private var syncSaveBaselineMtime: Long = 0L
    @Volatile private var syncSaveSawComplete: Boolean = false
    @Volatile private var syncHeartbeatStop = AtomicBoolean(true)

    private val incomingHandler = object : Handler(Looper.getMainLooper()) {
        override fun handleMessage(msg: Message) {
            when (msg.what) {
                ServerProcessProtocol.MSG_SUBSCRIBE -> msg.replyTo?.let { client ->
                    clients.add(client)
                    sendSnapshotTo(client)
                }
                ServerProcessProtocol.MSG_UNSUBSCRIBE -> msg.replyTo?.let { clients.remove(it) }
                ServerProcessProtocol.MSG_SEND_COMMAND -> {
                    val cmd = msg.data.getString(ServerProcessProtocol.KEY_COMMAND)?.trim().orEmpty()
                    if (cmd.isNotEmpty()) handleConsoleCommand(cmd)
                }
                ServerProcessProtocol.MSG_REQUEST_STOP -> requestGracefulStop(restart = false)
                ServerProcessProtocol.MSG_RESTART -> {
                    val notice = msg.data.getString(ServerProcessProtocol.KEY_NOTICE)
                    if (notice != null && runningFlag.get()) appendLine(notice, isError = true)
                    requestGracefulStop(restart = true)
                }
                ServerProcessProtocol.MSG_FORCE_KILL -> forceStop()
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
                val notice = intent.getStringExtra(ServerProcessProtocol.EXTRA_START_NOTICE)
                if (!serverId.isNullOrBlank()) startServerById(serverId, notice)
            }
            ServerProcessProtocol.ACTION_STOP_SERVER -> requestGracefulStop(restart = false)
        }
        return START_NOT_STICKY
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (runningFlag.get() &&
            currentState == ServerRunState.RUNNING &&
            lowMemoryGuard.shouldSaveOnTrimMemory(level, System.currentTimeMillis())
        ) {
            appendLine(
                "$APP Android reported low system memory (level $level) — sending protective world save.",
                isError = true,
            )
            writeStdin("save")
        }
    }

    override fun onDestroy() {
        // The service is going away: never leave a server running without its host.
        killProcessTree()
        runCatching { activeFrpConfigFile?.delete() }
        activeFrpConfigFile = null
        releaseWakeLock()
        closeSessionWriter(lastExitCode, statusDetail)
        super.onDestroy()
    }

    private fun startServerById(serverId: String, notice: String? = null) {
        if (!runningFlag.compareAndSet(false, true)) {
            appendLine("$APP A server is already active.", isError = true)
            return
        }
        val server = ServerRepository(filesDir).loadServer(serverId)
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
        hasRestartCommand = false
        publicAddress = null
        tunnelState = TunnelState.OFF
        tunnelDetail = null
        activeRssBytes = 0L
        activeMemoryLimitMb = 0
        playerTracker.reset()
        crashGuard.reset()
        firstWorldGenRestartTriggered.set(false)
        forceStopped.set(false)
        stopTimedOut.set(false)
        restartRequested.set(false)
        synchronized(consoleLock) { consoleRing.clear() }

        val refusal = promoteToForeground(server.name, "Starting (Linux)…")
        if (refusal != null) {
            // Android would not let the service run in the foreground: report it and stop
            // instead of crashing the :server process. The line stays in the console ring, so a
            // client that subscribes after this still sees it.
            val message = ForegroundServiceTypes.serverRefusalMessage(refusal)
            appendLine("$APP $message", isError = true)
            updateState(ServerRunState.ERROR, message)
            runningFlag.set(false)
            stopSelf()
            return
        }
        acquireWakeLock()
        openSessionWriter(ServerRuntimePaths.logsDir(filesDir, server.id))
        notice?.let { appendLine(it, isError = true) }
        updateState(ServerRunState.STARTING, "Preparing the Linux environment…")

        serverThread = Thread({ runServerLoop(server.id) }, "PocketHoster-LinuxServer").apply {
            isDaemon = false
            start()
        }
    }

    private fun runServerLoop(serverId: String) {
        try {
            while (true) {
                val exit = runOnce(serverId)
                if (forceStopped.get()) {
                    updateState(ServerRunState.STOPPED, "Force stopped")
                    break
                }
                if (restartRequested.getAndSet(false) && exit != null) {
                    appendLine("$APP Server stopped (exit $exit). Starting it again…", isError = false)
                    startedAtMillis = System.currentTimeMillis()
                    lastExitCode = null
                    hasRestartCommand = false
                    publicAddress = null
                    tunnelState = TunnelState.OFF
                    tunnelDetail = null
                    activeRssBytes = 0L
                    playerTracker.reset()
                    firstWorldGenRestartTriggered.set(false)
                    closeSessionWriter(exit, "Restarted")
                    synchronized(consoleLock) { consoleRing.clear() }
                    openSessionWriter(ServerRuntimePaths.logsDir(filesDir, serverId))
                    updateState(ServerRunState.STARTING, "Restarting…")
                    updateNotification(activeServerName ?: "Server", "Restarting…")
                    continue
                }
                if (exit != null && exit != 0 && currentState != ServerRunState.STOPPING && activeAutomation.autoRestartOnCrash) {
                    val attempt = crashGuard.recordCrashAndAllowRestart(System.currentTimeMillis())
                    if (attempt != null) {
                        appendLine(
                            "$APP Crash watchdog: server exited with code $exit. Restarting in 5s (attempt $attempt/${crashGuard.maxRestarts})…",
                            isError = true,
                        )
                        updateState(ServerRunState.STARTING, "Crash watchdog restarting ($attempt/${crashGuard.maxRestarts})…")
                        updateNotification(activeServerName ?: "Server", "Crash watchdog restarting…")
                        for (tick in 0 until 25) {
                            if (forceStopped.get()) break
                            runCatching { Thread.sleep(200L) }
                        }
                        if (forceStopped.get()) {
                            updateState(ServerRunState.STOPPED, "Force stopped")
                            break
                        }
                        startedAtMillis = System.currentTimeMillis()
                        lastExitCode = null
                        hasRestartCommand = false
                        publicAddress = null
                        tunnelState = TunnelState.OFF
                        tunnelDetail = null
                        activeRssBytes = 0L
                        playerTracker.reset()
                        firstWorldGenRestartTriggered.set(false)
                        closeSessionWriter(exit, "Crash watchdog restart")
                        synchronized(consoleLock) { consoleRing.clear() }
                        openSessionWriter(ServerRuntimePaths.logsDir(filesDir, serverId))
                        continue
                    } else {
                        appendLine(
                            "$APP Crash watchdog paused (${crashGuard.maxRestarts} crashes in 10 min) to avoid a restart loop.",
                            isError = true,
                        )
                    }
                }
                if (exit != null) {
                    lastExitCode = exit
                    activeRssBytes = 0L
                    playerTracker.reset()
                    if (exit == 0 || currentState == ServerRunState.STOPPING) {
                        updateState(ServerRunState.STOPPED, "Stopped (exit $exit)")
                    } else {
                        updateState(ServerRunState.ERROR, "Exited with code $exit")
                    }
                }
                break
            }
        } catch (error: Throwable) {
            appendLine("$APP Fatal error: ${error.javaClass.simpleName}: ${error.message}", isError = true)
            updateState(ServerRunState.ERROR, error.message ?: "Unexpected failure")
        } finally {
            activeSyncSession?.let { syncSession ->
                activeSyncSession = null
                runCatching {
                    ServerSyncCoordinator(filesDir).releaseSession(
                        session = syncSession,
                        uploadFinalWorld = false,
                        onLog = { msg, err -> appendLine("$APP $msg", isError = err) },
                    )
                }
            }
            killProcessTree()
            runningFlag.set(false)
            releaseWakeLock()
            closeSessionWriter(lastExitCode, statusDetail)
            stopForegroundCompat()
            stopSelf()
        }
    }

    /** Prepares and runs the server once. Returns its exit code, or null when it never started. */
    private fun runOnce(serverId: String): Int? {
        val server = ServerRepository(filesDir).loadServer(serverId)
            ?: return fail("Server profile disappeared before launch.")
        activePort = server.world.port
        activeSoftware = server.software

        val syncCoordinator = ServerSyncCoordinator(filesDir)
        val syncSession = try {
            syncCoordinator.prepareForHost(server) { msg, err -> appendLine("$APP $msg", isError = err) }
        } catch (err: SyncApiException) {
            return fail(err.message)
        } catch (err: Exception) {
            return fail("Cloud Sync failed: ${err.message ?: err.javaClass.simpleName}")
        }
        activeSyncSession = syncSession
        pendingSyncUpload = false
        syncSaveSawComplete = false
        stopTimedOut.set(false)
        val syncHeartbeatThread = syncSession?.let { startSyncHeartbeatThread(it, syncCoordinator) }

        var cleanExit = false
        try {
            val exit = if (server.software == ServerSoftware.TERRARIA) {
                runTerrariaOnce(server)
            } else {
                runTModLoaderOnce(server)
            }
            val worldsDir = ServerRuntimePaths.worldsDir(filesDir, server.id)
            val tmpSaving = worldsDir.listFiles()?.any { it.name.endsWith(".wld.tmp", ignoreCase = true) } == true
            cleanExit = exit == 0 && !forceStopped.get() && !stopTimedOut.get() && !tmpSaving
            return exit
        } finally {
            syncHeartbeatStop.set(true)
            syncHeartbeatThread?.interrupt()
            activeSyncSession = null
            if (syncSession != null) {
                syncCoordinator.releaseSession(
                    session = syncSession,
                    uploadFinalWorld = cleanExit,
                    onLog = { msg, err -> appendLine("$APP $msg", isError = err) },
                )
            }
        }
    }

    private fun runTModLoaderOnce(server: com.tml.pockethoster.domain.ServerConfig): Int? {

        val distro = (server.linuxEnvironment ?: LinuxEnvironment.DEFAULT).component
        val environment = LinuxTools.environment(this, distro)
        (ProotRunner.availability(environment, LinuxTools.abis(), appAbi = LinuxTools.appAbi(this)) as? ProotAvailability.Unavailable)?.let {
            return fail("${distro.displayName}: ${it.reason}. Install it in Settings → Installations.")
        }
        val targetArch = LinuxTools.targetArch(this) ?: GuestArch.ARM64
        val is32Bit = !targetArch.is64Bit
        val layout = InstallLayout(filesDir)
        val installed = ManifestStore(layout).loadAll().filter { File(filesDir, it.relativePath).isDirectory }
        val dotnet = LinuxTools.dotnet8(installed, targetArch)
            ?: return fail(".NET 8 (${targetArch.dotnetRid}) is not installed. Install it in Settings → Installations.")
        val dotnetDir = File(filesDir, dotnet.relativePath)

        val tml = TmlPackageManager(this).resolveTmlVersion(server.version)
            ?: return fail("No tModLoader server package is installed. Install one in Profile → Installations.")

        val copier = TmlServerCopier(filesDir)
        if (!copier.isCopyPresent(server.id)) {
            val sourceDir = tml.installDir
            appendLine("$APP This server has no tModLoader copy yet. Copying tModLoader ${tml.versionTag} into its folder…", isError = false)
            updateState(ServerRunState.STARTING, "Copying tModLoader…")
            var lastTenth = -1
            try {
                val marker = copier.copy(server.id, tml.versionTag, sourceDir, isCancelled = { forceStopped.get() }) { p ->
                    val tenth = p.percent / 10
                    if (tenth != lastTenth) {
                        lastTenth = tenth
                        appendLine("$APP Copying tModLoader: ${p.percent}% (${p.filesDone}/${p.filesTotal} files, ${p.bytesDone / MIB}/${p.bytesTotal / MIB} MB)", isError = false)
                        updateState(ServerRunState.STARTING, "Copying tModLoader · ${p.percent}%")
                    }
                }
                appendLine("$APP Copied ${marker.files} files (${marker.bytes / MIB} MB).", isError = false)
            } catch (e: NotEnoughSpaceException) {
                return fail(e.message ?: "Not enough free space")
            }
            if (forceStopped.get()) return null
        } else {
            copier.readMarker(server.id)?.let { appendLine("$APP Using this server's own tModLoader ${it.version} copy.", isError = false) }
        }

        ServerRuntimePaths.ensureSubdirectories(filesDir, server.id)
        val config = ServerRuntimePaths.writeTerrariaServerConfig(filesDir, server, TmlLinuxLaunch.SERVER_GUEST_DIR)
        val shim = HideAndroidShim.ensure(File(filesDir, SHIM_DIR), targetArch) {
            runCatching { assets.open(HideAndroidShim.assetPath(targetArch)) }.getOrNull()
        }
        val serverDir = ServerRuntimePaths.serverDir(filesDir, server.id)
        ServerRuntimePaths.migrateExistingServerModsToLibrary(filesDir)
        val modRepo = ModRepository(
            modsDir = ServerRuntimePaths.modsDir(filesDir, server.id),
            libraryDir = ServerRuntimePaths.sharedModsLibraryDir(filesDir),
        )
        modRepo.ensureEnabledFileExists()
        val enabledMods = modRepo.readEnabledIds()
        modRepo.syncEnabledModsToServerDir(enabledMods)
        modRepo.memoryStore.recordLastRun(enabledMods)

        val totalRam = LinuxTools.totalRam(this)
        val freeRam = LinuxTools.freeRam(this)
        activeAutomation = server.automation
        val worldNameFile = TerrariaServerConfigGenerator.worldFileName(server)
        val worldsDir = ServerRuntimePaths.worldsDir(filesDir, server.id)
        worldExistedBeforeStart = File(worldsDir, "$worldNameFile.wld").isFile
        firstWorldGenRestartTriggered.set(false)
        if (worldExistedBeforeStart && server.automation.autoSnapshotOnStart) {
            runCatching {
                WorldSnapshotStore(ServerRuntimePaths.worldSnapshotsDir(filesDir, server.id))
                    .takeSnapshot(worldsDir, worldNameFile, reason = "Pre-start")
            }.onSuccess { snap ->
                if (snap != null) {
                    appendLine("$APP Pre-start world snapshot saved (${MemoryAllocation.formatBytes(snap.sizeBytes)}).", isError = false)
                }
            }
        }
        // Automatic uses the RAM free right now, so the GC limit fits what the phone can give.
        val memoryMb = MemoryAllocation.effectiveMb(server.memoryLimitMb, freeRam, is32Bit = is32Bit)
        activeMemoryLimitMb = memoryMb
        val invocation = TmlLinuxLaunch.build(environment, serverDir, dotnetDir, shim.parentFile!!, totalRam, memoryMb, is32Bit = is32Bit)
        frpSkipped = false
        val frpSetup = prepareFrpTunnel(server, environment, installed)
        if (server.publicIp.enabled && frpSetup == null && !frpSkipped) return null
        appendLine("$APP ${distro.displayName} · .NET ${dotnet.version} · ${environment.rootfs.name}", isError = false)
        val gcConserve = TmlLinuxLaunch.gcConserveMemoryLevel(totalRam, is32Bit = is32Bit)
        appendLine(
            "$APP RAM allocation: ${MemoryAllocation.label(memoryMb)} " +
                "(${if (server.memoryLimitMb == null) "automatic" else "set in Server settings"}; GC heap limit ${MemoryAllocation.hex(memoryMb)}, " +
                "conserve=$gcConserve, highMem=75%, PGO=off, glibcArenas=2)" +
                (totalRam?.let { " · phone RAM ${MemoryAllocation.gb(it, 1)}" } ?: ""),
            isError = false,
        )
        runStartupDiagnostics(TmlLinuxLaunch.environment(environment, serverDir, dotnetDir, shim.parentFile!!), dotnet.version, totalRam, memoryMb, is32Bit = is32Bit)
        if (forceStopped.get()) return null
        appendLine("$APP World: ${server.world.worldName} (${server.world.worldSize}, ${server.world.difficulty}) on port ${server.world.port}", isError = false)
        appendLine("$APP Mods enabled (${enabledMods.size}): ${if (enabledMods.isEmpty()) "none" else enabledMods.joinToString(", ")}", isError = false)
        appendLine("$APP Config: ${config.name} · GC heap limit ${invocation.argv.firstOrNull { it.startsWith("DOTNET_GCHeapHardLimit=") }?.substringAfter('=')}", isError = false)
        appendLine("$APP Guest command: ${invocation.guestCommand.joinToString(" ")}", isError = false)

        killLeftoverFromPidFile()
        environment.tmpDir.mkdirs()
        val builder = ProcessBuilder(invocation.argv).directory(environment.tmpDir)
        builder.environment().clear()
        builder.environment().putAll(invocation.processEnv)
        val started = try {
            builder.start()
        } catch (e: Exception) {
            return fail("Could not start PRoot: ${e.message ?: e.javaClass.simpleName}")
        }
        process = started
        processPid = pidOf(started)
        stdin = OutputStreamWriter(started.outputStream, Charsets.UTF_8)
        writePidFile(processPid)
        updateState(ServerRunState.STARTING, "Starting tModLoader…")
        updateNotification(server.name, "Starting · port ${server.world.port}")
        frpSetup?.let { startFrpTunnel(it) }

        val outPump = pump(started.inputStream, isError = false)
        val errPump = pump(started.errorStream, isError = true)
        val monitor = startTelemetryAndAutoSaveThread()
        val exit = started.waitFor()
        monitorStop.set(true)
        monitor.interrupt()
        monitor.join(1_500)
        outPump.join(3_000)
        errPump.join(3_000)
        stopFrpTunnel()
        killProcessTree()
        process = null
        processPid = null
        runCatching { stdin?.close() }
        stdin = null
        pidFile().delete()
        appendLine("$APP Server process exited with code $exit.", isError = exit != 0 && currentState != ServerRunState.STOPPING)
        if (exit != 0 && currentState != ServerRunState.STOPPING && !forceStopped.get()) showServerLogException(serverDir)
        return exit
    }

    /**
     * Vanilla Terraria: the server's own copy of TerrariaServer.exe (and FNA.dll, configs,
     * OpenNAT.dll) run by the distribution's Mono with -nogns. See [TerrariaLinuxLaunch].
     */
    private fun runTerrariaOnce(server: com.tml.pockethoster.domain.ServerConfig): Int? {
        val distro = (server.linuxEnvironment ?: LinuxEnvironment.DEFAULT).component
        val environment = LinuxTools.environment(this, distro)
        (ProotRunner.availability(environment, LinuxTools.abis(), appAbi = LinuxTools.appAbi(this)) as? ProotAvailability.Unavailable)?.let {
            return fail("${distro.displayName}: ${it.reason}. Install it in Settings → Installations.")
        }
        val targetArch = LinuxTools.targetArch(this) ?: GuestArch.ARM64
        val is32Bit = !targetArch.is64Bit
        val monoSet = DependencySets.get(distro, DependencySetId.MONO)
            ?: return fail("Mono packages are not defined for ${distro.displayName}.")
        val dpkg = runCatching { DpkgDatabase.read(environment.rootfs) }.getOrNull()
        val missingMono = dpkg?.let { DependencySets.missing(monoSet, it) } ?: monoSet.packageNames
        if (missingMono.isNotEmpty()) {
            return fail("Mono is not installed in ${distro.displayName} (missing: ${missingMono.joinToString()}). Install \"${monoSet.id.title}\" in Profile → Installations.")
        }
        val mono = dpkg?.get("mono-runtime")

        val layout = InstallLayout(filesDir)
        val installedTerraria = ManifestStore(layout).loadAll()
            .filter { it.component == ComponentId.TERRARIA_SERVER && File(filesDir, it.relativePath).isDirectory }
        val terraria = (server.version?.let { v -> installedTerraria.firstOrNull { it.version == v } }
            ?: installedTerraria.maxWithOrNull { a, b -> VersionOrder.compare(a.version, b.version) })
            ?: return fail(
                "Terraria ${server.version ?: ""} server files are not installed. Install them in Profile → Installations.".replace("  ", " "),
            )
        if (server.version != null && terraria.version != server.version) {
            appendLine("$APP Terraria ${server.version} is not installed; using the installed ${terraria.version}.", isError = true)
        }

        val copier = TmlServerCopier(filesDir, spec = ServerCopySpec.TERRARIA)
        val marker = copier.readMarker(server.id)
        if (!copier.isCopyPresent(server.id) || marker?.version != terraria.version) {
            appendLine("$APP Copying the Terraria ${terraria.version} server files into this server's folder…", isError = false)
            updateState(ServerRunState.STARTING, "Copying Terraria…")
            try {
                val copied = copier.copy(server.id, terraria.version, File(filesDir, terraria.relativePath), isCancelled = { forceStopped.get() }) { p ->
                    updateState(ServerRunState.STARTING, "Copying Terraria · ${p.percent}%")
                }
                appendLine("$APP Copied ${copied.files} files (${copied.bytes / MIB} MB): ${copied.entries.joinToString(", ")}.", isError = false)
            } catch (e: NotEnoughSpaceException) {
                return fail(e.message ?: "Not enough free space")
            } catch (e: com.tml.pockethoster.data.CopyCancelledException) {
                return null
            }
            if (forceStopped.get()) return null
        } else {
            appendLine("$APP Using this server's own Terraria ${marker.version} files.", isError = false)
        }

        ServerRuntimePaths.worldsDir(filesDir, server.id).mkdirs()
        ServerRuntimePaths.logsDir(filesDir, server.id).mkdirs()
        val config = ServerRuntimePaths.writeTerrariaServerConfig(filesDir, server, TerrariaLinuxLaunch.SERVER_GUEST_DIR)
        val serverDir = ServerRuntimePaths.serverDir(filesDir, server.id)
        val totalRam = LinuxTools.totalRam(this)
        val freeRam = LinuxTools.freeRam(this)
        activeAutomation = server.automation
        val worldNameFile = TerrariaServerConfigGenerator.worldFileName(server)
        val worldsDir = ServerRuntimePaths.worldsDir(filesDir, server.id)
        worldExistedBeforeStart = File(worldsDir, "$worldNameFile.wld").isFile
        firstWorldGenRestartTriggered.set(false)
        if (worldExistedBeforeStart && server.automation.autoSnapshotOnStart) {
            runCatching {
                WorldSnapshotStore(ServerRuntimePaths.worldSnapshotsDir(filesDir, server.id))
                    .takeSnapshot(worldsDir, worldNameFile, reason = "Pre-start")
            }.onSuccess { snap ->
                if (snap != null) {
                    appendLine("$APP Pre-start world snapshot saved (${MemoryAllocation.formatBytes(snap.sizeBytes)}).", isError = false)
                }
            }
        }
        val memoryMb = MemoryAllocation.effectiveMb(server.memoryLimitMb, freeRam, is32Bit = is32Bit)
        activeMemoryLimitMb = memoryMb
        val invocation = TerrariaLinuxLaunch.build(environment, serverDir, totalRam, memoryMb, is32Bit = is32Bit)
        val installedAll = ManifestStore(layout).loadAll().filter { File(filesDir, it.relativePath).isDirectory }
        frpSkipped = false
        val frpSetup = prepareFrpTunnel(server, environment, installedAll)
        if (server.publicIp.enabled && frpSetup == null && !frpSkipped) return null
        appendLine(
            "$APP ${distro.displayName} · Mono ${mono?.version ?: "?"} (${mono?.architecture ?: "?"}) · Terraria ${terraria.version} · ${environment.rootfs.name}",
            isError = false,
        )
        appendLine(
            "$APP RAM allocation: ${MemoryAllocation.label(memoryMb)} " +
                "(${if (server.memoryLimitMb == null) "automatic" else "set in Server settings"}; Mono max-heap-size ${memoryMb}m)" +
                (totalRam?.let { " · phone RAM ${MemoryAllocation.gb(it, 1)}" } ?: ""),
            isError = false,
        )
        val worldExists = File(ServerRuntimePaths.worldsDir(filesDir, server.id), "${TerrariaServerConfigGenerator.worldFileName(server)}.wld").isFile
        appendLine(
            "$APP World: ${server.world.worldName} (${server.world.worldSize}, ${server.world.difficulty}) on port ${server.world.port}" +
                if (worldExists) "" else " · not created yet, Terraria generates it now (this takes a while)",
            isError = false,
        )
        appendLine("$APP Config: ${config.name}", isError = false)
        appendLine("$APP Guest command: ${invocation.guestCommand.joinToString(" ")}", isError = false)
        if (forceStopped.get()) return null

        killLeftoverFromPidFile()
        environment.tmpDir.mkdirs()
        val builder = ProcessBuilder(invocation.argv).directory(environment.tmpDir)
        builder.environment().clear()
        builder.environment().putAll(invocation.processEnv)
        val started = try {
            builder.start()
        } catch (e: Exception) {
            return fail("Could not start PRoot: ${e.message ?: e.javaClass.simpleName}")
        }
        process = started
        processPid = pidOf(started)
        stdin = OutputStreamWriter(started.outputStream, Charsets.UTF_8)
        writePidFile(processPid)
        updateState(ServerRunState.STARTING, if (worldExists) "Starting Terraria…" else "Generating the world…")
        updateNotification(server.name, "Starting · port ${server.world.port}")
        frpSetup?.let { startFrpTunnel(it) }

        val outPump = pump(started.inputStream, isError = false)
        val errPump = pump(started.errorStream, isError = true)
        val monitor = startTelemetryAndAutoSaveThread()
        val exit = started.waitFor()
        monitorStop.set(true)
        monitor.interrupt()
        monitor.join(1_500)
        outPump.join(3_000)
        errPump.join(3_000)
        stopFrpTunnel()
        killProcessTree()
        process = null
        processPid = null
        runCatching { stdin?.close() }
        stdin = null
        pidFile().delete()
        appendLine("$APP Server process exited with code $exit.", isError = exit != 0 && currentState != ServerRunState.STOPPING)
        if (exit == 0 && currentState == ServerRunState.STARTING && !forceStopped.get() && !restartRequested.get()) {
            // Terraria exits with 0 after "Server crash: …" too; never report that as a clean stop.
            lastExitCode = exit
            return fail("Terraria exited before it finished starting (see the lines above).")
        }
        return exit
    }

    /**
     * Runs [TmlLinuxLaunch.diagnosticScript] in the server's guest (same binds) and copies its
     * output to the console. A failure here never blocks the launch.
     */
    private fun runStartupDiagnostics(
        env: ProotEnvironment,
        dotnetVersion: String?,
        totalRam: Long?,
        memoryLimitMb: Int?,
        is32Bit: Boolean = false,
    ) {
        appendLine("$APP Startup checks…", isError = false)
        val result = runCatching {
            LinuxTools.runner(this, env).run(
                TmlLinuxLaunch.diagnosticCommand(dotnetVersion),
                TmlLinuxLaunch.diagnosticEnv(totalRam, memoryLimitMb, is32Bit = is32Bit),
                timeoutMillis = 90_000,
                cancel = { forceStopped.get() },
            ) { _, line -> appendDiagnosticLine(line) }
        }
        result.exceptionOrNull()?.let { appendLine("$APP Startup checks could not run: ${it.message ?: it.javaClass.simpleName}", isError = true) }
        result.getOrNull()?.takeIf { !it.ok }?.let { appendLine("$APP Startup checks: ${it.describe()}", isError = true) }
    }

    private fun appendDiagnosticLine(line: String) {
        when {
            TmlLinuxLaunch.isPreloadFailure(line) ->
                appendLine("$APP Shim preload FAILED: $line", isError = true)
            line.startsWith(APP) -> appendLine(line, isError = line.contains("MISSING") || line.contains(": NO "))
            line.isNotBlank() -> appendLine("$APP $line", isError = false)
        }
    }

    /** After a failed run, the first exception at the end of tModLoader's server.log. */
    private fun showServerLogException(serverDir: File) {
        val log = File(File(serverDir, "tModLoader-Logs"), "server.log")
        if (!log.isFile) return
        val tail = runCatching { readTail(log, 64 * 1024).lines() }.getOrNull() ?: return
        val excerpt = TmlLinuxLaunch.exceptionExcerpt(tail.takeLast(200))
        if (excerpt.isEmpty()) return
        appendLine("$APP From tModLoader-Logs/server.log:", isError = true)
        excerpt.forEach { appendLine("$APP   $it", isError = true) }
    }

    private fun readTail(file: File, maxBytes: Int): String {
        java.io.RandomAccessFile(file, "r").use { raf ->
            val start = (raf.length() - maxBytes).coerceAtLeast(0)
            raf.seek(start)
            val bytes = ByteArray((raf.length() - start).toInt())
            raf.readFully(bytes)
            return String(bytes, Charsets.UTF_8)
        }
    }

    private fun fail(message: String): Int? {
        appendLine("$APP $message", isError = true)
        updateState(ServerRunState.ERROR, message)
        return null
    }

    private fun pump(stream: InputStream, isError: Boolean): Thread = Thread({
        runCatching {
            stream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.forEach { line ->
                    // Keep draining even if handling one line fails: a server whose stdout pipe
                    // is not read blocks in Console.WriteLine, game thread included.
                    runCatching { handleServerLine(line, isError) }
                }
            }
        }
    }, if (isError) "server-stderr" else "server-stdout").apply {
        isDaemon = true
        start()
    }

    private fun handleServerLine(line: String, isError: Boolean) {
        appendLine(line, isError)
        if (TmlLinuxLaunch.isPreloadFailure(line)) {
            appendLine("$APP The hide_android shim did NOT load (see the line above), so MonoMod may treat this as Android.", isError = true)
        }
        val ready = if (activeSoftware == ServerSoftware.TERRARIA) {
            TerrariaLinuxLaunch.isReadyLine(line) || ConsoleOutput.isServerStartedLine(line)
        } else {
            ConsoleOutput.isServerStartedLine(line)
        }
        if (ready && currentState == ServerRunState.STARTING) {
            val runningDetail = if (tunnelState == TunnelState.CONNECTED && publicAddress != null) {
                "Running · $publicAddress"
            } else {
                "Running · ${LocalNetwork.lanEndpoint(activePort)}"
            }
            updateState(ServerRunState.RUNNING, runningDetail)
            updateNotification(activeServerName ?: "Server", runningDetail)
            announcePublicIpWhenReady()
            if (!worldExistedBeforeStart &&
                activeAutomation.restartAfterFirstWorldGen &&
                firstWorldGenRestartTriggered.compareAndSet(false, true)
            ) {
                appendLine(
                    "$APP First-time world generation complete. Saving and restarting cleanly to free WorldGen RAM…",
                    isError = false,
                )
                Thread(
                    {
                        runCatching { Thread.sleep(2_000L) }
                        if (currentState == ServerRunState.RUNNING && !forceStopped.get()) {
                            requestGracefulStop(restart = true)
                        }
                    },
                    "worldgen-clean-restart",
                ).apply {
                    isDaemon = true
                    start()
                }
            }
        }
        if (currentState == ServerRunState.RUNNING && playerTracker.onLine(line)) {
            updateState(currentState, statusDetail)
        }
        if (pendingSyncUpload && (line.contains("Validating world save: 100%", ignoreCase = true) || line.contains("Saved world", ignoreCase = true))) {
            syncSaveSawComplete = true
        }
        if (!hasRestartCommand && currentState == ServerRunState.RUNNING && ConsoleCommands.reportsRestartCommand(line)) {
            hasRestartCommand = true
            updateState(currentState, statusDetail)
        }
    }


    /**
     * Keeps the shared host lease alive even during slow first-time tModLoader copies or
     * world generation before the server process and telemetry loop start.
     */
    private fun startSyncHeartbeatThread(
        session: ActiveSyncSession,
        coordinator: ServerSyncCoordinator,
    ): Thread {
        syncHeartbeatStop = AtomicBoolean(false)
        val stopFlag = syncHeartbeatStop
        return Thread(
            {
                while (!stopFlag.get() && !forceStopped.get()) {
                    try {
                        Thread.sleep(5_000L)
                    } catch (_: InterruptedException) {
                        break
                    }
                    if (stopFlag.get() || forceStopped.get()) break
                    val liveAddr = if (tunnelState == TunnelState.CONNECTED) publicAddress else null
                    coordinator.heartbeatIfDue(session, liveAddr, System.currentTimeMillis()) { msg, err ->
                        appendLine("$APP $msg", isError = err)
                    }
                }
            },
            "sync-lease-heartbeat",
        ).apply {
            isDaemon = true
            start()
        }
    }

    private fun startTelemetryAndAutoSaveThread(): Thread {
        lowMemoryGuard.reset()
        monitorStop = AtomicBoolean(false)
        val stopFlag = monitorStop
        return Thread(
            {
                var lastBroadcastRss = -1L
                var lastAutoSaveAt = System.currentTimeMillis()
                var lastCloudSyncAt = System.currentTimeMillis()
                var syncSaveRequestedAt = 0L
                val syncCoordinator = ServerSyncCoordinator(filesDir)
                while (!stopFlag.get() && !forceStopped.get()) {
                    try {
                        Thread.sleep(4_000L)
                    } catch (_: InterruptedException) {
                        break
                    }
                    if (stopFlag.get() || forceStopped.get()) break

                    val pid = processPid
                    if (pid != null) {
                        var rss = runCatching { ServerTelemetry.readProcessTreeRssBytes(pid) }.getOrDefault(0L)
                        val fPid = frpPid
                        if (fPid != null) {
                            rss += runCatching { ServerTelemetry.readProcessTreeRssBytes(fPid) }.getOrDefault(0L)
                        }
                        if (rss > 0L) {
                            activeRssBytes = rss
                            // Broadcast every change, so every RAM stat in the app follows the
                            // process as closely as the sample interval allows.
                            if (rss != lastBroadcastRss) {
                                lastBroadcastRss = rss
                                updateState(currentState, statusDetail)
                            }
                            if (currentState == ServerRunState.RUNNING &&
                                lowMemoryGuard.evaluateRss(rss, activeMemoryLimitMb, System.currentTimeMillis())
                            ) {
                                appendLine(
                                    "$APP High RAM usage (${MemoryAllocation.formatBytes(rss)} / ${MemoryAllocation.label(activeMemoryLimitMb)}) — sending protective world save.",
                                    isError = true,
                                )
                                writeStdin("save")
                            }
                        }
                    }

                    val saveMins = activeAutomation.autoSaveIntervalMinutes
                    if (saveMins > 0 && currentState == ServerRunState.RUNNING) {
                        val now = System.currentTimeMillis()
                        if (now - lastAutoSaveAt >= saveMins * 60_000L) {
                            lastAutoSaveAt = now
                            appendLine("$APP Auto-save triggered (every ${saveMins}m).", isError = false)
                            writeStdin("save")
                        }
                    }

                    val sync = activeSyncSession
                    if (sync != null) {
                        val now = System.currentTimeMillis()
                        if (currentState == ServerRunState.RUNNING && sync.syncIntervalMinutes > 0) {
                            val worldsDir = ServerRuntimePaths.worldsDir(filesDir, sync.serverId)
                            val wldFile = com.tml.pockethoster.sync.WorldSyncPacker.resolveWorldFile(worldsDir, sync.worldFileName)
                            val tmpSaving = worldsDir.listFiles()?.any { it.name.endsWith(".wld.tmp", ignoreCase = true) } == true
                            if (pendingSyncUpload) {
                                val elapsed = now - syncSaveRequestedAt
                                val mtimeChanged = wldFile != null && wldFile.lastModified() > syncSaveBaselineMtime
                                val readyToUpload = !tmpSaving && (
                                    (syncSaveSawComplete && elapsed >= 3_000L) ||
                                        (mtimeChanged && elapsed >= 4_000L) ||
                                        elapsed >= 25_000L
                                    )
                                if (readyToUpload) {
                                    pendingSyncUpload = false
                                    syncSaveSawComplete = false
                                    lastCloudSyncAt = now
                                    syncCoordinator.uploadWorldNow(sync, reason = "auto-sync") { msg, err ->
                                        appendLine("$APP $msg", isError = err)
                                    }
                                }
                            } else if (now - lastCloudSyncAt >= sync.syncIntervalMinutes * 60_000L) {
                                syncSaveBaselineMtime = wldFile?.lastModified() ?: 0L
                                syncSaveSawComplete = false
                                syncSaveRequestedAt = now
                                pendingSyncUpload = true
                                appendLine("$APP Cloud Sync: saving world before upload…", isError = false)
                                writeStdin("save")
                            }
                        }
                    }
                }
            },
            "server-telemetry",
        ).apply {
            isDaemon = true
            start()
        }
    }

    private fun writeStdin(line: String): Boolean = runCatching {
        val w = stdin ?: return false
        synchronized(w) {
            w.write(line)
            w.write("\n")
            w.flush()
        }
        true
    }.getOrDefault(false)

    private fun handleConsoleCommand(cmd: String) {
        appendLine("> $cmd", isError = false)
        if (!writeStdin(cmd)) {
            appendLine("$APP The server is not accepting commands right now.", isError = true)
            return
        }
        if (cmd.equals("exit", ignoreCase = true) || cmd.equals("exit-nosave", ignoreCase = true)) {
            updateState(ServerRunState.STOPPING, "Shutting down…")
            scheduleStopTimeout()
        }
    }

    private fun requestGracefulStop(restart: Boolean) {
        if (!runningFlag.get()) {
            stopForegroundCompat()
            stopSelf()
            return
        }
        if (currentState == ServerRunState.STOPPING) return
        restartRequested.set(restart)
        if (restart) appendLine("$APP Restarting… sending 'exit' so the world is saved first.", isError = false)
        else appendLine("$APP Stopping… sending 'exit' so the world is saved first.", isError = false)
        updateState(ServerRunState.STOPPING, if (restart) "Saving, then restarting…" else "Saving & stopping…")
        updateNotification(activeServerName ?: "Server", if (restart) "Restarting…" else "Saving & stopping…")
        if (process == null) {
            // Still preparing (copying tModLoader): nothing to save yet.
            appendLine("$APP The server process has not started yet; cancelling.", isError = false)
            restartRequested.set(false)
            forceStopped.set(true)
            return
        }
        if (!writeStdin("exit")) appendLine("$APP Could not send 'exit'; the server will be stopped.", isError = true)
        scheduleStopTimeout()
    }

    private fun scheduleStopTimeout() {
        val proc = process ?: return
        incomingHandler.postDelayed({
            if (process === proc && proc.isAlive) {
                stopTimedOut.set(true)
                appendLine("$APP The server did not exit within ${STOP_TIMEOUT_MS / 1000} s; stopping its processes.", isError = true)
                killProcessTree()
            }
        }, STOP_TIMEOUT_MS)
    }

    /** Kills the PRoot process tree at once (SIGKILL), without waiting for a save. */
    private fun forceStop() {
        if (!runningFlag.get()) return
        appendLine("$APP Force stop: killing the server processes now (no save).", isError = true)
        forceStopped.set(true)
        restartRequested.set(false)
        updateState(ServerRunState.STOPPING, "Force stopping…")
        killProcessTree()
    }

    private data class PreparedFrpTunnel(
        val server: ServerConfig,
        val endpoint: String,
        val environment: ProotEnvironment,
        val configDir: File,
        val invocation: com.tml.pockethoster.linux.ProotInvocation,
    )

    private fun prepareFrpTunnel(
        server: ServerConfig,
        environment: ProotEnvironment,
        installed: List<com.tml.pockethoster.install.InstalledComponent>,
    ): PreparedFrpTunnel? {
        if (!server.publicIp.enabled) {
            publicAddress = null
            tunnelState = TunnelState.OFF
            tunnelDetail = null
            return null
        }
        val publicIp = server.publicIp
        val issues = ServerConfigValidator.validatePublicIp(publicIp, server.world.port)
        val endpoint = publicIp.publicEndpoint(server.world.port)
        if (issues.isNotEmpty() || endpoint == null) {
            val reasons = PublicIpIssueText.describe(issues, publicIp, server.world.port)
            fail("Public IP configuration is incomplete or invalid ($reasons). Check Server settings → Network.")
            return null
        }
        val targetArch = LinuxTools.targetArch(this)
        val frpInstalls = installed.filter {
            it.component == ComponentId.FRP_CLIENT &&
                (targetArch == null || it.architecture == targetArch.dpkgArch || it.architecture == "arm")
        }.ifEmpty { installed.filter { it.component == ComponentId.FRP_CLIENT } }
        // Prefer the frpc that matches freefrp.com's frps version (see FrpcVersion).
        val frpInstall = FrpcVersion.pick(frpInstalls.map { it.version })
            ?.let { picked -> frpInstalls.firstOrNull { it.version == picked } }
            ?: frpInstalls.firstOrNull()
        if (frpInstall == null) {
            skipTunnel("frp Tunnel Client (frpc) is not installed, so Public IP is off for this run. Install it in Settings → Installations.")
            return null
        }
        val frpcBinary = FrpClientLocator.findBinary(File(filesDir, frpInstall.relativePath))
        if (frpcBinary == null) {
            skipTunnel("frpc binary was not found in the installed frp folder, so Public IP is off for this run. Reinstall frpc in Settings → Installations.")
            return null
        }
        runCatching { RootfsPreparer.prepare(environment.rootfs) }
        val configDir = File(filesDir, "linux/run/frp-${server.id}").apply {
            mkdirs()
            setReadable(false, false); setReadable(true, true)
            setWritable(false, false); setWritable(true, true)
            setExecutable(false, false); setExecutable(true, true)
        }
        val configFile = File(configDir, FrpLinuxLaunch.CONFIG_FILE)
        configFile.writeText(FrpLinuxLaunch.buildConfigToml(server), Charsets.UTF_8)
        configFile.setReadable(false, false); configFile.setReadable(true, true)
        configFile.setWritable(false, false); configFile.setWritable(true, true)
        activeFrpConfigFile = configFile
        if (server.password.isBlank()) {
            appendLine(
                "$APP Security notice: Public IP is enabled with no join password. Anyone who finds this port can join — set a unique password in Server settings → Gameplay.",
                isError = true,
            )
        }
        FrpcVersion.note(frpInstall.version)?.let { appendLine("$APP $it", isError = true) }
        val invocation = FrpLinuxLaunch.build(environment, frpcBinary, configDir)
        publicAddress = endpoint
        tunnelState = TunnelState.CONNECTING
        tunnelDetail = "Connecting to ${publicIp.effectiveAddr()}:${publicIp.effectiveControlPort()}…"
        return PreparedFrpTunnel(server, endpoint, environment, configDir, invocation)
    }

    /** Public IP is enabled but cannot run: say so and host locally instead of refusing to start. */
    private fun skipTunnel(message: String) {
        publicAddress = null
        tunnelState = TunnelState.OFF
        tunnelDetail = null
        frpSkipped = true
        appendLine("$APP $message", isError = true)
    }

    private fun startFrpTunnel(prepared: PreparedFrpTunnel) {
        val relay = prepared.server.publicIp
        appendLine("$APP Public IP tunnel (frpc): connecting to ${relay.effectiveAddr()}:${relay.effectiveControlPort()} → ${prepared.endpoint}", isError = false)
        prepared.environment.tmpDir.mkdirs()
        val builder = ProcessBuilder(prepared.invocation.argv).directory(prepared.environment.tmpDir)
        builder.environment().clear()
        builder.environment().putAll(prepared.invocation.processEnv)
        builder.redirectErrorStream(true)
        val started = try {
            builder.start()
        } catch (e: Exception) {
            tunnelState = TunnelState.ERROR
            tunnelDetail = "Could not start frpc: ${e.message ?: e.javaClass.simpleName}"
            appendLine("$APP $tunnelDetail", isError = true)
            updateState(currentState, statusDetail)
            return
        }
        frpProcess = started
        frpPid = pidOf(started)
        writePidFile(frpPid, frpPidFile())
        runCatching { started.outputStream.close() }
        updateState(currentState, statusDetail)

        Thread({
            var loggedInOnce = false
            var dropped = false
            runCatching {
                started.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                    lines.forEach { raw ->
                        // One bad line must never stop this reader: frpc writes its log to this
                        // pipe, and a pipe nobody drains blocks frpc's logging and then its tunnel.
                        if (dropped) return@forEach
                        runCatching { handleFrpLine(raw, prepared, started, loggedInOnce) }
                            .onSuccess { result ->
                                if (result == FrpLineResult.LOGGED_IN) loggedInOnce = true
                                if (result == FrpLineResult.DROPPED) dropped = true
                            }
                    }
                }
            }
        }, "frpc-output").apply {
            isDaemon = true
            start()
        }
    }

    private enum class FrpLineResult { NONE, LOGGED_IN, DROPPED }

    /**
     * Handles one frpc output line. Returns LOGGED_IN once frpc has logged in to the relay, and
     * DROPPED when an established relay session was lost: frpc is then stopped (no reconnect).
     */
    private fun handleFrpLine(raw: String, prepared: PreparedFrpTunnel, process: Process, loggedInBefore: Boolean): FrpLineResult {
        val line = FrpLogParser.stripAnsi(raw).trim()
        if (line.isEmpty()) return FrpLineResult.NONE
        val event = FrpLogParser.parse(line)
        appendLine(
            "[frpc] $line",
            isError = event is FrpLogEvent.Error || event is FrpLogEvent.LocalServiceUnreachable || event is FrpLogEvent.SessionTrouble,
        )
        if (event.isSessionLost(loggedInBefore)) {
            dropFrpTunnel(process)
            return FrpLineResult.DROPPED
        }
        when (event) {
            FrpLogEvent.Connecting -> Unit
            FrpLogEvent.LoggedIn -> {
                tunnelState = TunnelState.CONNECTING
                tunnelDetail = "Logged in to relay, binding port ${prepared.server.world.port}…"
                updateState(currentState, statusDetail)
                return FrpLineResult.LOGGED_IN
            }
            FrpLogEvent.ProxyStarted -> {
                tunnelState = TunnelState.CONNECTED
                tunnelDetail = "Public IP active: ${prepared.endpoint}"
                appendLine("$APP ${FrpLinuxLaunch.startedLine(prepared.server)}", isError = false)
                appendLine("$APP Public IP active! Players can join via IP: ${prepared.endpoint}", isError = false)
                val nextDetail = if (currentState == ServerRunState.RUNNING) "Running · ${prepared.endpoint}" else statusDetail
                updateState(currentState, nextDetail)
                if (currentState == ServerRunState.RUNNING) {
                    updateNotification(activeServerName ?: "Server", "Running · ${prepared.endpoint}")
                }
            }
            is FrpLogEvent.LocalServiceUnreachable -> appendLine("$APP Relay: ${event.detail}", isError = true)
            is FrpLogEvent.SessionTrouble -> appendLine("$APP Relay: ${event.detail}", isError = true)
            is FrpLogEvent.Error -> {
                tunnelState = TunnelState.ERROR
                tunnelDetail = event.detail
                appendLine("$APP Tunnel error: ${event.detail}", isError = true)
                updateState(currentState, statusDetail)
            }
            null -> Unit
        }
        return FrpLineResult.NONE
    }

    /**
     * The relay session of a running tunnel dropped: stop frpc (it would reconnect on its own) and
     * show the tunnel as failed until the next server start. Only acts on the current frpc.
     */
    private fun dropFrpTunnel(process: Process) {
        if (frpProcess !== process) return
        tunnelState = TunnelState.ERROR
        tunnelDetail = FRP_RELAY_DROPPED_DETAIL
        appendLine(
            "$APP Relay: the connection to ${FreeFrpRelay.LABEL} dropped. Players on the Public IP were cut off; " +
                "restart the server to reconnect (same Wi-Fi joins still work).",
            isError = true,
        )
        // SIGTERM first so frpc logs out and freefrp.com frees the port at once (as stopFrpTunnel).
        val pid = frpPid
        if (pid != null && process.isAlive) {
            val tree = runCatching { ProcessTree.descendants(pid, ProcessTree.snapshot()) }.getOrDefault(emptyList())
            tree.forEach { runCatching { android.os.Process.sendSignal(it, SIGTERM) } }
            runCatching { process.waitFor(1_500, TimeUnit.MILLISECONDS) }
        }
        killProcessWithPid(process, pid)
        frpProcess = null
        frpPid = null
        runCatching { frpPidFile().delete() }
        if (currentState == ServerRunState.RUNNING) {
            val runningDetail = "Running · Public IP dropped"
            updateState(currentState, runningDetail)
            updateNotification(activeServerName ?: "Server", runningDetail)
        } else {
            updateState(currentState, statusDetail)
        }
    }

    /**
     * The tunnel usually connects while the server is still starting (Terraria can spend minutes
     * generating the world), so its "Public IP active" line scrolls far up. Repeat the address
     * once the server is ready, where players and hosts actually look.
     */
    private fun announcePublicIpWhenReady() {
        val local = LocalNetwork.lanEndpoint(activePort)
        val address = publicAddress
        when {
            address == null || tunnelState == TunnelState.OFF ->
                appendLine("$APP Server ready. Players on the same Wi-Fi can join via IP: $local", isError = false)
            tunnelState == TunnelState.CONNECTED -> {
                appendLine("$APP Server ready. Players can join via Public IP: $address (same Wi-Fi: $local)", isError = false)
                appendLine(
                    "$APP If a join through the Public IP stalls (for example on \"Receiving tile data\"), try a join on the same Wi-Fi at $local. " +
                        "If that works, the server is fine and the relay path is the problem; the [frpc] and Relay lines here say why.",
                    isError = false,
                )
            }
            tunnelState == TunnelState.CONNECTING ->
                appendLine("$APP Server ready. Same Wi-Fi: $local. Public IP $address works once the tunnel connects.", isError = false)
            else ->
                appendLine("$APP Server ready. Same Wi-Fi: $local. The Public IP tunnel failed: ${tunnelDetail ?: "see [frpc] lines above"}", isError = true)
        }
    }

    private fun stopFrpTunnel() {
        // Ask frpc to close its relay session first (SIGTERM makes it log out), so freefrp.com
        // frees this server's proxy name and port at once instead of after a keepalive timeout;
        // a restart can then claim the same port. SIGKILL follows for anything still running.
        val fPid = frpPid
        val fProc = frpProcess
        if (fPid != null && fProc != null && fProc.isAlive) {
            val tree = runCatching { ProcessTree.descendants(fPid, ProcessTree.snapshot()) }.getOrDefault(emptyList())
            tree.forEach { runCatching { android.os.Process.sendSignal(it, SIGTERM) } }
            runCatching { fProc.waitFor(1_500, TimeUnit.MILLISECONDS) }
        }
        killProcessWithPid(frpProcess, frpPid)
        frpProcess = null
        frpPid = null
        frpPidFile().delete()
        runCatching { activeFrpConfigFile?.delete() }
        activeFrpConfigFile = null
        if (tunnelState != TunnelState.OFF) {
            tunnelState = TunnelState.OFF
            tunnelDetail = null
        }
    }

    private fun killProcessWithPid(proc: Process?, pid: Int?) {
        if (pid != null) {
            val tree = runCatching { ProcessTree.descendants(pid, ProcessTree.snapshot()) }.getOrDefault(emptyList())
            tree.forEach { runCatching { android.os.Process.sendSignal(it, SIGKILL) } }
            runCatching { android.os.Process.sendSignal(pid, SIGKILL) }
        }
        if (proc != null && proc.isAlive) {
            proc.destroyForcibly()
            runCatching { proc.waitFor(3, TimeUnit.SECONDS) }
        }
    }

    private fun killProcessTree() {
        killProcessWithPid(process, processPid)
        killProcessWithPid(frpProcess, frpPid)
    }

    /** A server left running by a host process Android killed would hold the port: end it. */
    private fun killLeftoverFromPidFile() {
        listOf(pidFile(), frpPidFile()).forEach { file ->
            val pid = runCatching { file.readText().trim().toInt() }.getOrNull() ?: return@forEach
            val cmd = ProcessTree.commandLine(pid)
            if (cmd != null && cmd.contains(ProotRunner.PROOT_LIB)) {
                appendLine("$APP Ending a leftover process from an earlier session (pid $pid).", isError = false)
                ProcessTree.descendants(pid, ProcessTree.snapshot()).forEach { runCatching { android.os.Process.sendSignal(it, SIGKILL) } }
                runCatching { android.os.Process.sendSignal(pid, SIGKILL) }
            }
            file.delete()
        }
    }

    private fun pidFile(): File = File(filesDir, "linux/run/server.pid")

    private fun frpPidFile(): File = File(filesDir, "linux/run/frp.pid")

    private fun writePidFile(pid: Int?, file: File = pidFile()) {
        pid ?: return
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(pid.toString())
        }
    }

    private fun pidOf(p: Process): Int? {
        var c: Class<*>? = p.javaClass
        while (c != null) {
            runCatching {
                val f = c.getDeclaredField("pid")
                f.isAccessible = true
                return (f.get(p) as Number).toInt()
            }
            c = c.superclass
        }
        return Regex("""pid=(\d+)""").find(p.toString())?.groupValues?.get(1)?.toIntOrNull()
    }

    private fun appendLine(text: String, isError: Boolean) {
        val entry = ConsoleLine(
            timestamp = synchronized(timeFormat) { timeFormat.format(Date()) },
            text = text,
            isError = isError,
        )
        var replaces = false
        synchronized(consoleLock) {
            val last = consoleRing.peekLast()
            if (last != null && ConsoleOutput.isProgressLine(last.text) && ConsoleOutput.isProgressLine(text)) {
                consoleRing.removeLast()
                replaces = true
            } else if (consoleRing.size >= MAX_CONSOLE_LINES) {
                consoleRing.removeFirst()
            }
            consoleRing.addLast(entry)
            sessionWriter?.writeLine(entry)
        }
        val bundle = Bundle().apply {
            putString(ServerProcessProtocol.KEY_LINE_TIME, entry.timestamp)
            putString(ServerProcessProtocol.KEY_LINE_TEXT, entry.text)
            putBoolean(ServerProcessProtocol.KEY_LINE_ERR, entry.isError)
            putBoolean(ServerProcessProtocol.KEY_LINE_REPLACES_LAST, replaces)
        }
        broadcastMessage(ServerProcessProtocol.MSG_CONSOLE_LINE, bundle)
    }

    private fun stateBundle(): Bundle = Bundle().apply {
        putString(ServerProcessProtocol.KEY_SERVER_ID, activeServerId)
        putString(ServerProcessProtocol.KEY_SERVER_NAME, activeServerName)
        putString(ServerProcessProtocol.KEY_SESSION_ID, activeSessionId)
        putString(ServerProcessProtocol.KEY_STATE, currentState.name)
        putString(ServerProcessProtocol.KEY_DETAIL, statusDetail)
        putLong(ServerProcessProtocol.KEY_STARTED_AT, startedAtMillis)
        putBoolean(ServerProcessProtocol.KEY_HAS_EXIT_CODE, lastExitCode != null)
        lastExitCode?.let { putInt(ServerProcessProtocol.KEY_EXIT_CODE, it) }
        putBoolean(ServerProcessProtocol.KEY_HAS_RESTART_COMMAND, hasRestartCommand)
        putString(ServerProcessProtocol.KEY_PUBLIC_ADDRESS, publicAddress)
        putString(ServerProcessProtocol.KEY_TUNNEL_STATE, tunnelState.name)
        putString(ServerProcessProtocol.KEY_TUNNEL_DETAIL, tunnelDetail)
        putLong(ServerProcessProtocol.KEY_RSS_BYTES, activeRssBytes)
        putInt(ServerProcessProtocol.KEY_MEMORY_LIMIT_MB, activeMemoryLimitMb)
        val players = playerTracker.snapshot()
        putInt(ServerProcessProtocol.KEY_ONLINE_PLAYERS, players.size)
        putStringArrayList(ServerProcessProtocol.KEY_ONLINE_PLAYER_NAMES, ArrayList(players))
    }

    private fun updateState(newState: ServerRunState, detail: String?) {
        currentState = newState
        statusDetail = detail
        broadcastMessage(ServerProcessProtocol.MSG_STATE_CHANGED, stateBundle())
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
        val bundle = stateBundle().apply {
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
        val channel = NotificationChannel(CHANNEL_ID, "Dedicated Server Hosting", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Keeps the dedicated server (Linux engine) running in the background."
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(title: String, subtitle: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(this, 0, openIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val stopIntent = Intent(this, ServerHostService::class.java).apply { action = ServerProcessProtocol.ACTION_STOP_SERVER }
        val stopPending = PendingIntent.getService(this, 1, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val stopAction = Notification.Action.Builder(android.R.drawable.ic_media_pause, "Stop", stopPending).build()
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setOngoing(true)
            .setContentIntent(openPending)
            .addAction(stopAction)
            .build()
    }

    /**
     * Runs the service in the foreground as specialUse (Android 14+; untyped before). Returns the
     * error when Android refuses, null when it worked.
     */
    private fun promoteToForeground(title: String, subtitle: String): Throwable? {
        val notification = buildNotification(title, subtitle)
        return try {
            val type = ForegroundServiceTypes.forServerHost(Build.VERSION.SDK_INT)
            if (type != null) {
                ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            null
        } catch (error: RuntimeException) {
            if (ForegroundServiceTypes.isRefusal(error)) error else throw error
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
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "tMLPocketHoster:LinuxServer").apply {
                setReferenceCounted(false)
            }
        }
        if (wakeLock?.isHeld == false) wakeLock?.acquire(12 * 60 * 60 * 1000L)
        acquireWifiLock()
    }

    private fun releaseWakeLock() {
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        runCatching { if (wifiLock?.isHeld == true) wifiLock?.release() }
    }

    /**
     * Keeps Wi-Fi out of power-save while a server runs, so the radio does not batch or delay
     * packets when the screen goes off (LAN players and the relay connection both ride on it).
     * Needs only WAKE_LOCK, which the app already holds.
     */
    @Suppress("DEPRECATION")
    private fun acquireWifiLock() {
        runCatching {
            val wm = applicationContext.getSystemService(WifiManager::class.java) ?: return
            if (wifiLock == null) {
                // HIGH_PERF keeps Wi-Fi out of power-save with the screen off. Android 14 deprecates
                // it and may ignore it; LOW_LATENCY would only apply with the app in front.
                val mode = WifiManager.WIFI_MODE_FULL_HIGH_PERF
                wifiLock = wm.createWifiLock(mode, "tMLPocketHoster:Server").apply { setReferenceCounted(false) }
            }
            if (wifiLock?.isHeld == false) wifiLock?.acquire()
        }
    }

    private fun openSessionWriter(logsDir: File) {
        closeSessionWriter(lastExitCode, statusDetail)
        runCatching {
            val writer = ConsoleSessionStore(logsDir).startSession(startedAtMillis.takeIf { it > 0L } ?: System.currentTimeMillis())
            sessionWriter = writer
            activeSessionId = writer.sessionId
        }
    }

    private fun closeSessionWriter(exitCode: Int?, summary: String?) {
        runCatching { sessionWriter?.finish(exitCode, summary) }
        sessionWriter = null
    }

    private companion object {
        const val APP = ConsoleCommands.APP_PREFIX
        const val CHANNEL_ID = "pockethoster_server_channel"
        const val NOTIFICATION_ID = 4201
        const val MAX_CONSOLE_LINES = 600
        const val STOP_TIMEOUT_MS = 45_000L
        const val SIGKILL = 9
        const val SIGTERM = 15
        const val MIB = 1024L * 1024L
        const val SHIM_DIR = "linux/tools/hide_android"
    }
}
