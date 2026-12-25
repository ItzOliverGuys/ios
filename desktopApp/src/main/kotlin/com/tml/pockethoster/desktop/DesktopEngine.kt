package com.tml.pockethoster.desktop

import com.tml.pockethoster.domain.FrpcConfigText
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.domain.TerrariaConsoleText
import com.tml.pockethoster.domain.TerrariaServerConfigText
import com.tml.pockethoster.engine.ConsoleLog
import com.tml.pockethoster.engine.Engine
import com.tml.pockethoster.engine.EngineAvailability
import com.tml.pockethoster.engine.EngineConsoleLine
import com.tml.pockethoster.engine.EngineKind
import com.tml.pockethoster.engine.EngineResult
import com.tml.pockethoster.engine.EngineRunState
import com.tml.pockethoster.engine.EngineState
import com.tml.pockethoster.engine.InstallProgress
import com.tml.pockethoster.engine.RuntimeComponents
import com.tml.pockethoster.engine.RuntimeInstallRequest
import com.tml.pockethoster.linux.FRP_RELAY_DROPPED_DETAIL
import com.tml.pockethoster.linux.FrpLogEvent
import com.tml.pockethoster.linux.FrpLogParser
import com.tml.pockethoster.linux.isSessionLost
import java.io.BufferedWriter
import java.io.File
import java.io.OutputStreamWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Native PC hosting engine for Windows and Linux: launches Terraria, .NET 8 tModLoader (with GC
 * memory tuning), and `frpc` directly as OS processes with zero PRoot / virtualization overhead.
 */
class DesktopEngine(
    private val paths: DesktopPaths,
    private val installers: DesktopInstallers = DesktopInstallers(paths),
) : Engine {
    override val kind: EngineKind = EngineKind.DESKTOP
    override val displayName: String = "${paths.os.displayName} native engine"

    private val _state = MutableStateFlow(EngineState())
    override val currentState: EngineState get() = _state.value
    override val state: StateFlow<EngineState> = _state.asStateFlow()

    private val _console = MutableStateFlow<List<EngineConsoleLine>>(emptyList())
    override val console: StateFlow<List<EngineConsoleLine>> = _console.asStateFlow()

    private val lock = Any()
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.ROOT)
    private val running = AtomicBoolean(false)
    private val stopRequested = AtomicBoolean(false)
    private val forceStopped = AtomicBoolean(false)

    @Volatile private var gameProcess: Process? = null
    @Volatile private var gameStdin: BufferedWriter? = null
    @Volatile private var frpProcess: Process? = null
    @Volatile private var activeFrpConfigFile: File? = null
    @Volatile private var activeServerId: String? = null
    @Volatile private var latestLogWriter: BufferedWriter? = null

    override fun availability(): EngineAvailability = EngineAvailability.Available

    override fun isRuntimeInstalled(request: RuntimeInstallRequest): Boolean = when (request.componentId) {
        RuntimeComponents.TERRARIA_SERVER -> installers.isTerrariaInstalled(request.version)
        RuntimeComponents.TMODLOADER_SERVER -> installers.isTmlInstalled()
        else -> false
    }

    override fun installRuntime(
        request: RuntimeInstallRequest,
        onProgress: (InstallProgress) -> Unit,
        onResult: (EngineResult) -> Unit,
    ) {
        Thread({
            try {
                val summary = when (request.componentId) {
                    RuntimeComponents.TERRARIA_SERVER -> {
                        appendLine("[Pocket Hoster] Installing Terraria ${request.version}…", scope = EngineConsoleLine.ALL_SERVERS)
                        installers.installTerraria(request.version, onProgress)
                    }
                    RuntimeComponents.TMODLOADER_SERVER -> {
                        appendLine("[Pocket Hoster] Installing tModLoader…", scope = EngineConsoleLine.ALL_SERVERS)
                        installers.installTml(onProgress)
                    }
                    else -> {
                        onResult(EngineResult.NotAvailable("Unknown component ${request.componentId}"))
                        return@Thread
                    }
                }
                appendLine("[Pocket Hoster] $summary", scope = EngineConsoleLine.ALL_SERVERS)
                onResult(EngineResult.Accepted(summary))
            } catch (err: Throwable) {
                val msg = err.message?.takeIf { it.isNotBlank() } ?: err.javaClass.simpleName
                appendLine("[Pocket Hoster] Install failed: $msg", isError = true, scope = EngineConsoleLine.ALL_SERVERS)
                onResult(EngineResult.Failed(msg))
            }
        }, "desktop-install-${request.componentId}").apply {
            isDaemon = true
            start()
        }
    }

    override fun start(server: ServerConfig): EngineResult {
        if (!running.compareAndSet(false, true)) {
            return EngineResult.Failed("Another server is already running.")
        }
        stopRequested.set(false)
        forceStopped.set(false)
        activeServerId = server.id
        _state.value = EngineState(
            runState = EngineRunState.STARTING,
            serverId = server.id,
            serverName = server.name,
            detail = "Starting (${paths.os.displayName} native)…",
        )

        Thread({ runServerLifecycle(server) }, "desktop-server-${server.id.take(8)}").apply {
            isDaemon = true
            start()
        }
        return EngineResult.Accepted("Starting ${server.name}…")
    }

    override fun stop(): EngineResult {
        if (!running.get()) {
            return EngineResult.Failed("No server is running.")
        }
        stopRequested.set(true)
        val cur = _state.value
        _state.value = cur.copy(runState = EngineRunState.STOPPING, detail = "Saving and stopping…")
        appendLine("[Pocket Hoster] Sending 'exit' to save and stop the server…", scope = activeServerId)

        val sent = writeStdin(TerrariaConsoleText.EXIT_COMMAND)
        if (!sent) {
            killProcessTree(gameProcess)
            return EngineResult.Accepted("Stopping server process…")
        }

        // Graceful shutdown watchdog: if the process hasn't exited after 30s, terminate it.
        val proc = gameProcess
        Thread({
            if (proc != null && !proc.waitFor(30, TimeUnit.SECONDS)) {
                appendLine("[Pocket Hoster] Server did not exit within 30s; terminating.", isError = true, scope = activeServerId)
                killProcessTree(proc)
            }
        }, "desktop-stop-timeout").apply {
            isDaemon = true
            start()
        }
        return EngineResult.Accepted("Stopping ${cur.serverName ?: "server"}…")
    }

    override fun forceStop(): EngineResult {
        if (!running.get()) {
            return EngineResult.Failed("No server is running.")
        }
        forceStopped.set(true)
        stopRequested.set(true)
        val cur = _state.value
        _state.value = cur.copy(runState = EngineRunState.STOPPING, detail = "Force stopping…")
        appendLine("[Pocket Hoster] Force stop: terminating server process tree immediately.", isError = true, scope = activeServerId)
        stopFrpTunnel()
        killProcessTree(gameProcess)
        return EngineResult.Accepted("Force stopping…")
    }

    override fun sendCommand(command: String): EngineResult {
        val clean = command.trim()
        if (clean.isEmpty()) return EngineResult.Failed("Empty command.")
        if (!running.get() || _state.value.runState != EngineRunState.RUNNING) {
            return EngineResult.Failed("The server is not running.")
        }
        appendLine("> $clean", scope = activeServerId)
        return if (writeStdin(clean)) {
            if (clean.equals("exit", ignoreCase = true) || clean.equals("exit-nosave", ignoreCase = true)) {
                stopRequested.set(true)
                _state.value = _state.value.copy(runState = EngineRunState.STOPPING, detail = "Shutting down…")
            }
            EngineResult.Accepted("Sent")
        } else {
            EngineResult.Failed("Could not write command to server stdin.")
        }
    }

    /** Called when the desktop window closes so no orphaned game or frpc process remains. */
    fun shutdown() {
        if (!running.get()) {
            stopFrpTunnel()
            return
        }
        stopRequested.set(true)
        if (writeStdin(TerrariaConsoleText.EXIT_COMMAND)) {
            runCatching { gameProcess?.waitFor(8, TimeUnit.SECONDS) }
        }
        stopFrpTunnel()
        killProcessTree(gameProcess)
    }

    private fun runServerLifecycle(server: ServerConfig) {
        val scope = server.id
        try {
            paths.ensureBaseDirs()
            val worldsDir = paths.worldsDir(server.id).apply { mkdirs() }
            val modsDir = paths.modsDir(server.id).apply { if (server.software == ServerSoftware.TMODLOADER) mkdirs() }
            val logsDir = paths.logsDir(server.id).apply { mkdirs() }
            openLogFile(File(logsDir, "latest.log"))

            val worldFileName = TerrariaServerConfigText.worldFileName(server)
            val worldFile = File(worldsDir, "$worldFileName.wld")
            val configFile = paths.serverConfigFile(server.id)
            val configText = TerrariaServerConfigText.build(
                server = server,
                worldFilePath = worldFile.absolutePath,
                worldsDirPath = worldsDir.absolutePath,
                modsDirPath = modsDir.absolutePath,
            )
            configFile.writeText(configText, Charsets.UTF_8)

            val launchSpec = when (server.software) {
                ServerSoftware.TMODLOADER -> {
                    if (!installers.isTmlInstalled()) {
                        failStart(server, "tModLoader is not installed. Install it in Settings → Installations.")
                        return
                    }
                    appendLine("[Pocket Hoster] Checking .NET 8 runtime…", scope = scope)
                    val dotnetBin = installers.ensureDotnet8 { p ->
                        if (p.bytesTotal > 0L) {
                            val pct = ((p.bytesDone * 100L) / p.bytesTotal).toInt().coerceIn(0, 100)
                            appendLine("[Pocket Hoster] Downloading .NET 8 runtime $pct%", scope = scope)
                        }
                    }
                    appendLine("[Pocket Hoster] Launching native tModLoader with .NET 8 GC tuning (${dotnetBin.absolutePath})…", scope = scope)
                    DesktopLaunchBuilder.buildTmlLaunch(
                        server = server,
                        dotnetBinary = dotnetBin,
                        tmlDir = paths.tmlDir,
                        configFile = configFile,
                        os = paths.os,
                    )
                }
                ServerSoftware.TERRARIA -> {
                    val ver = server.version ?: run {
                        failStart(server, "No Terraria version selected for this server.")
                        return
                    }
                    val entry = installers.findTerrariaEntry(paths.terrariaVersionDir(ver)) ?: run {
                        failStart(server, "Terraria $ver is not installed. Install it in Settings → Installations.")
                        return
                    }
                    appendLine("[Pocket Hoster] Launching native Terraria $ver (${entry.name})…", scope = scope)
                    DesktopLaunchBuilder.buildTerrariaLaunch(entry, configFile, paths.os)
                }
            }

            if (server.publicIp.enabled) {
                startFrpTunnelAsync(server, scope)
            }

            val pb = ProcessBuilder(launchSpec.command)
                .directory(launchSpec.workingDir)
                .redirectErrorStream(true)
            pb.environment().putAll(launchSpec.envOverrides)

            val proc = pb.start()
            gameProcess = proc
            gameStdin = BufferedWriter(OutputStreamWriter(proc.outputStream, Charsets.UTF_8))

            var prevErr = false
            var markedReady = false
            proc.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.forEach { raw ->
                    val cleaned = FrpLogParser.stripAnsi(raw).trimEnd()
                    if (cleaned.isBlank()) return@forEach
                    val err = ConsoleLog.isError(cleaned, prevErr)
                    prevErr = err
                    appendLine(cleaned, isError = err, scope = scope)

                    if (!markedReady && (TerrariaConsoleText.isReadyLine(cleaned) || cleaned.contains("Server started", ignoreCase = true))) {
                        markedReady = true
                        val pub = server.publicIp.takeIf { it.enabled }?.publicEndpoint()
                        val detail = if (pub != null) "Running · Public IP $pub" else "Running · Port ${server.world.port}"
                        _state.value = _state.value.copy(runState = EngineRunState.RUNNING, detail = detail)
                        appendLine("[Pocket Hoster] Server ready on port ${server.world.port}.", scope = scope)
                    }
                }
            }

            val exitCode = proc.waitFor()
            val expectedStop = stopRequested.get() || forceStopped.get() || exitCode == 0
            _state.value = EngineState(
                runState = if (expectedStop) EngineRunState.STOPPED else EngineRunState.ERROR,
                serverId = server.id,
                serverName = server.name,
                detail = when {
                    forceStopped.get() -> "Force stopped"
                    expectedStop -> "Stopped (exit $exitCode)"
                    else -> "Exited with code $exitCode"
                },
                lastExitCode = exitCode,
            )
            appendLine("[Pocket Hoster] Server process exited with code $exitCode.", isError = !expectedStop, scope = scope)
        } catch (err: Throwable) {
            val msg = err.message?.takeIf { it.isNotBlank() } ?: err.javaClass.simpleName
            failStart(server, msg)
        } finally {
            stopFrpTunnel()
            runCatching { gameStdin?.close() }
            gameStdin = null
            gameProcess = null
            closeLogFile()
            running.set(false)
        }
    }

    private fun startFrpTunnelAsync(server: ServerConfig, scope: String) {
        val port = server.world.port
        val endpoint = server.publicIp.publicEndpoint() ?: return
        Thread({
            try {
                if (!installers.isFrpcInstalled()) {
                    appendLine("[frpc] Downloading native frpc for ${paths.os.displayName}…", scope = scope)
                }
                val frpcBin = installers.ensureFrpc { p ->
                    if (p.bytesTotal > 0L) {
                        val pct = ((p.bytesDone * 100L) / p.bytesTotal).toInt().coerceIn(0, 100)
                        appendLine("[frpc] Downloading frpc $pct%", scope = scope)
                    }
                }
                if (!running.get() || stopRequested.get()) return@Thread

                val runDir = paths.frpRunDir(server.id).apply { mkdirs() }
                val cfgFile = File(runDir, "frpc.toml")
                cfgFile.writeText(FrpcConfigText.build(server, port = port), Charsets.UTF_8)
                if (paths.os != DesktopOs.WINDOWS) {
                    cfgFile.setReadable(false, false); cfgFile.setReadable(true, true)
                    cfgFile.setWritable(false, false); cfgFile.setWritable(true, true)
                }
                activeFrpConfigFile = cfgFile

                val spec = DesktopLaunchBuilder.buildFrpcLaunch(frpcBin, cfgFile)
                appendLine("[Pocket Hoster] Public IP tunnel (frpc): connecting to $endpoint…", scope = scope)
                val proc = ProcessBuilder(spec.command)
                    .directory(spec.workingDir)
                    .redirectErrorStream(true)
                    .start()
                frpProcess = proc

                var loggedIn = false
                proc.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                    lines.forEach { raw ->
                        val line = FrpLogParser.stripAnsi(raw).trim()
                        if (line.isEmpty()) return@forEach
                        val event = FrpLogParser.parse(line)
                        appendLine("[frpc] $line", isError = event is FrpLogEvent.Error, scope = scope)
                        when {
                            event == FrpLogEvent.LoggedIn -> loggedIn = true
                            event == FrpLogEvent.ProxyStarted -> {
                                appendLine("[Pocket Hoster] Public IP active! Friends can join via: $endpoint", scope = scope)
                            }
                            event.isSessionLost(loggedIn) -> {
                                appendLine("[Pocket Hoster] $FRP_RELAY_DROPPED_DETAIL", isError = true, scope = scope)
                                killProcessTree(proc)
                                return@forEach
                            }
                            event is FrpLogEvent.Error -> {
                                appendLine("[Pocket Hoster] Tunnel error: ${event.detail}", isError = true, scope = scope)
                            }
                        }
                    }
                }
            } catch (err: Throwable) {
                appendLine("[Pocket Hoster] Public IP tunnel unavailable (LAN still works): ${err.message}", isError = true, scope = scope)
            }
        }, "desktop-frpc-${server.id.take(8)}").apply {
            isDaemon = true
            start()
        }
    }

    private fun stopFrpTunnel() {
        val proc = frpProcess
        frpProcess = null
        killProcessTree(proc)
        runCatching { activeFrpConfigFile?.delete() }
        activeFrpConfigFile = null
    }

    private fun failStart(server: ServerConfig, reason: String) {
        appendLine("[Pocket Hoster] $reason", isError = true, scope = server.id)
        _state.value = EngineState(
            runState = EngineRunState.ERROR,
            serverId = server.id,
            serverName = server.name,
            detail = reason,
        )
    }

    private fun writeStdin(line: String): Boolean {
        val writer = gameStdin ?: return false
        return runCatching {
            synchronized(writer) {
                writer.write(line)
                writer.newLine()
                writer.flush()
            }
            true
        }.getOrDefault(false)
    }

    private fun killProcessTree(proc: Process?) {
        if (proc == null) return
        runCatching {
            proc.toHandle().descendants().forEach { child ->
                runCatching { child.destroyForcibly() }
            }
        }
        runCatching { proc.destroyForcibly() }
    }

    private fun appendLine(text: String, isError: Boolean = false, scope: String? = null) {
        val stamp = synchronized(timeFormat) { timeFormat.format(Date()) }
        val entry = EngineConsoleLine(timestamp = stamp, text = text, isError = isError, scope = scope)
        synchronized(lock) {
            _console.value = ConsoleLog.append(_console.value, entry, MAX_CONSOLE_LINES)
            runCatching {
                latestLogWriter?.let { w ->
                    w.write("[$stamp] $text")
                    w.newLine()
                    w.flush()
                }
            }
        }
    }

    private fun openLogFile(file: File) {
        synchronized(lock) {
            runCatching { latestLogWriter?.close() }
            latestLogWriter = runCatching {
                file.parentFile?.mkdirs()
                BufferedWriter(OutputStreamWriter(file.outputStream(), Charsets.UTF_8))
            }.getOrNull()
        }
    }

    private fun closeLogFile() {
        synchronized(lock) {
            runCatching { latestLogWriter?.close() }
            latestLogWriter = null
        }
    }

    companion object {
        private const val MAX_CONSOLE_LINES = 800
    }
}
