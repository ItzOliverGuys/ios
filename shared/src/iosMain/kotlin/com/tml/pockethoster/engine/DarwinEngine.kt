@file:OptIn(ExperimentalForeignApi::class)

package com.tml.pockethoster.engine

import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.domain.TerrariaConsoleText
import com.tml.pockethoster.domain.TerrariaServerConfigText
import com.tml.pockethoster.install.TerrariaServerPackageSpec
import com.tml.pockethoster.storage.ServerStorageLayout
import kotlin.concurrent.AtomicInt
import kotlin.concurrent.AtomicReference
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import platform.Foundation.NSDate
import platform.Foundation.timeIntervalSinceNow
import platform.Foundation.NSDateFormatter
import platform.posix.FILE
import platform.posix.fclose
import platform.posix.fflush
import platform.posix.fopen
import platform.posix.fputs
import platform.posix.sleep
import platform.darwin.DISPATCH_TIME_NOW
import platform.darwin.dispatch_semaphore_create
import platform.darwin.dispatch_semaphore_signal
import platform.darwin.dispatch_semaphore_wait
import platform.darwin.dispatch_time

/**
 * The iOS hosting engine. iOS allows an app no second process (no fork/exec) and no JIT on
 * devices, so the server runs inside the app: an embedded Mono runtime in interpreter mode
 * runs PocketHost.Bootstrap.dll, which points the console at pipes the app reads and writes,
 * patches the app's own copy of the vanilla TerrariaServer.exe downloaded from terraria.org for
 * life inside an app (TerrariaPatcher / TerrariaCompat in iosApp/Bootstrap), and runs it
 * (`-nogns -config <serverconfig> -savedirectory <SaveData>`).
 *
 * The console shows, with timestamps: the engine's own steps ("[app] ..."), everything the server
 * prints, the bootstrap's diagnostics ("[bootstrap] ..."), and the native runtime's stderr
 * ("[tph-mono] ...", "[mono ...]", via [NativeStderr]). Every line also goes to the server's
 * logs/latest.log. Console input goes to the server's stdin.
 *
 * Status, honestly:
 * - Built and run in CI on the iOS simulator only. On Apple silicon this Mono build gets no
 *   writable+executable memory, so it runs in MONO_AOT_MODE_INTERP with System.Private.CoreLib
 *   AOT-compiled with --aot=interp at app build time (all managed code is still interpreted).
 *   The simulator allows things a device does not (JIT entitlements, unsigned code), so a run there
 *   does not prove an iPhone; the device path is enabled but has not been run on hardware.
 * - Vanilla Terraria only. tModLoader needs .NET 8 with JIT-generated MonoMod detours, which iOS
 *   forbids, so it is refused.
 * - The Mono runtime starts once per app session and stays up. Each server start loads a fresh copy
 *   of the server into its own AssemblyLoadContext, so stop + start (and restart) work in one
 *   session; a stopped run's code stays loaded (a few MB each), its world and state are released.
 */
class DarwinEngine(private val paths: DarwinPaths = DarwinPaths.default()) : Engine {
    override val kind: EngineKind = EngineKind.DARWIN
    override val displayName: String = "Darwin engine"

    private val installer = IosTerrariaPackageInstaller(paths)
    private val _state = MutableStateFlow(EngineState())
    private val _console = MutableStateFlow<List<EngineConsoleLine>>(emptyList())
    private val stdin = AtomicReference<Pipe?>(null)
    private val log = AtomicReference<CPointer<FILE>?>(null)
    private val logLock = AtomicInt(0)
    private val lastServerLineWasError = AtomicInt(0)
    private val runNumber = AtomicInt(0)

    /** Every console line as it is added (CI's trial prints them). */
    internal var lineListener: ((EngineConsoleLine) -> Unit)? = null

    override val currentState: EngineState get() = _state.value
    override val state: StateFlow<EngineState> = _state.asStateFlow()
    override val console: StateFlow<List<EngineConsoleLine>> = _console.asStateFlow()

    init {
        // Exceptions the app catches or that nothing caught show in the console as well as crash.log.
        NativeCrashLog.setConsoleSink { text ->
            appendLine(EngineConsoleLine(now(), text, true, _state.value.serverId ?: EngineConsoleLine.ALL_SERVERS))
        }
    }

    override fun availability(): EngineAvailability = when {
        !DarwinFs.exists("${paths.dotnetDir}/System.Private.CoreLib.dll") ->
            EngineAvailability.Unavailable("This build has no .NET base class library in its bundle.")
        !DarwinFs.exists(paths.bootstrapAssembly) ->
            EngineAvailability.Unavailable("This build has no PocketHost.Bootstrap.dll in its bundle.")
        !MonoHost.isSimulator && paths.coreLibAotImages.none { DarwinFs.exists(it) } ->
            EngineAvailability.Unavailable(NO_AOT_IMAGE)
        else -> EngineAvailability.Available
    }

    override fun isRuntimeInstalled(request: RuntimeInstallRequest): Boolean = when (request.componentId) {
        RuntimeComponents.TERRARIA_SERVER -> installer.isInstalled(request.version)
        else -> false
    }

    override fun installRuntime(
        request: RuntimeInstallRequest,
        onProgress: (InstallProgress) -> Unit,
        onResult: (EngineResult) -> Unit,
    ) {
        when (request.componentId) {
            RuntimeComponents.TERRARIA_SERVER -> Unit
            RuntimeComponents.TMODLOADER_SERVER -> return onResult(EngineResult.NotAvailable(TMODLOADER_NOT_SUPPORTED))
            else -> return onResult(EngineResult.NotAvailable("Only the vanilla Terraria server can be installed on iOS."))
        }
        if (request.version !in TerrariaServerPackageSpec.KNOWN_VERSIONS) {
            return onResult(EngineResult.Failed("Terraria ${request.version} is not a version terraria.org serves."))
        }
        val version = request.version
        appLine("Installing Terraria $version: downloading the dedicated server files from terraria.org…", scope = EngineConsoleLine.ALL_SERVERS)
        MonoHost.startThread("terraria-install") {
            val started = NSDate()
            val result = try {
                val files = installer.install(version) { progress ->
                    onProgress(progress)
                    val file = progress.file
                    if (file != null) {
                        appLine(
                            "Downloaded and checked $file (${megabytes(progress.bytesDone)} of ${megabytes(progress.bytesTotal)} MB compressed)",
                            scope = EngineConsoleLine.ALL_SERVERS,
                        )
                    }
                }
                appLine(
                    "Installed Terraria $version in ${paths.terrariaDir(version).substringAfterLast("/Library/")} " +
                        "(${files.joinToString(", ")}) in ${elapsed(started)}",
                    scope = EngineConsoleLine.ALL_SERVERS,
                )
                EngineResult.Accepted("Installed Terraria $version: ${files.joinToString(", ")}")
            } catch (e: IosTerrariaPackageInstaller.InstallException) {
                appLine("Installing Terraria $version failed: ${e.message ?: "download failed"}", isError = true, scope = EngineConsoleLine.ALL_SERVERS)
                EngineResult.Failed(e.message ?: "Download failed")
            }
            onResult(result)
        }
    }

    override fun start(server: ServerConfig): EngineResult {
        if (server.software != ServerSoftware.TERRARIA) return EngineResult.NotAvailable(TMODLOADER_NOT_SUPPORTED)
        val unavailable = availability() as? EngineAvailability.Unavailable
        if (unavailable != null) return EngineResult.NotAvailable(unavailable.reason)
        val version = server.version ?: return EngineResult.Failed("Choose a Terraria version for this server first.")
        if (_state.value.runState in ACTIVE) return EngineResult.Failed("A server is already running.")
        if (!installer.isInstalled(version)) return EngineResult.Failed("Install Terraria $version first.")

        // The server's own folder in Documents (Android's layout): SaveData/Worlds, serverconfig.txt, logs.
        val worlds = paths.worldsDir(server.id)
        if (!DarwinFs.mkdirs(worlds)) return EngineResult.Failed("Could not create the worlds folder.")
        DarwinFs.mkdirs(paths.logsDir(server.id))
        val configPath = paths.configFile(server.id)
        val worldFile = "$worlds/${TerrariaServerConfigText.worldFileName(server)}.wld"
        val configText = TerrariaServerConfigText.build(
            server = server,
            worldFilePath = worldFile,
            worldsDirPath = worlds,
            modsDirPath = ServerStorageLayout.modsDir(paths.serversRoot, server.id),
        )
        if (!DarwinFs.write(configPath, configText.encodeToByteArray())) return EngineResult.Failed("Could not write serverconfig.txt.")
        val logPath = paths.latestLogFile(server.id)
        val rotated = LogRotation.rotate(paths.logsDir(server.id), logPath)
        openLog(logPath)

        val output = Pipe.open() ?: return EngineResult.Failed("Could not open the console pipe.")
        val input = Pipe.open() ?: run {
            output.closeRead(); output.closeWrite()
            return EngineResult.Failed("Could not open the console pipe.")
        }
        val run = runNumber.addAndGet(1)
        val scope = server.id
        stdin.value = input
        lastServerLineWasError.value = 0
        _state.value = EngineState(EngineRunState.STARTING, server.id, server.name, "Starting…")

        // Native stderr (Mono's own log, the runtime setup) goes to this server's console from now on.
        val captureError = NativeStderr.install()
        NativeStderr.setSink { line -> nativeLine(line, scope) }

        val exe = "${paths.terrariaDir(version)}/${TerrariaServerPackageSpec.ENTRY_EXE}"
        val serverArgs = listOf(
            "-nogns", "-config", configPath,
            // Terraria's own files (favorites.json, config.json) go into the server's SaveData,
            // like tModLoader's -tmlsavedirectory on Android; otherwise $HOME/.local/share/Terraria.
            "-savedirectory", paths.saveDataDir(server.id),
        )
        appLine("──────── ${server.name} · Terraria $version · start ${stamp()} ────────", scope = scope)
        appLine("Server folder: ${visiblePath(paths.serverDir(server.id))} (Files app: On My iPhone › Pocket Hoster)", scope = scope)
        appLine(
            if (DarwinFs.exists(worldFile)) "World: ${visiblePath(worldFile)} (loads the saved world)"
            else "World: ${visiblePath(worldFile)} (not created yet: Terraria generates it first, which takes a while in interpreter mode)",
            scope = scope,
        )
        appLine("Wrote serverconfig.txt; console log: ${visiblePath(logPath)}", scope = scope)
        if (rotated != null) appLine(rotated, scope = scope)
        if (captureError != null) appLine("Native runtime output is not captured: $captureError", isError = true, scope = scope)
        appLine(
            if (MonoHost.isStarted) "Mono runtime already running in this app session (server start #$run, runtime kept alive between runs)"
            else "Starting the embedded Mono runtime (interpreter, AOT-compiled CoreLib)${if (MonoHost.isSimulator) " on the iOS simulator" else ""}…",
            scope = scope,
        )
        appLine("Launch: ${TerrariaServerPackageSpec.ENTRY_EXE} ${serverArgs.joinToString(" ") { if (it.contains(' ')) "\"$it\"" else it }}", scope = scope)

        val consoleDrained = dispatch_semaphore_create(0)
        MonoHost.startThread("terraria-console") {
            val buffer = ByteArray(16 * 1024)
            val splitter = LineSplitter { line -> onServerLine(line, scope) }
            while (true) {
                val chunk = output.readChunk(buffer) ?: break
                splitter.feed(chunk)
            }
            splitter.finish()
            output.closeRead()
            dispatch_semaphore_signal(consoleDrained)
        }

        MonoHost.startThread("terraria-server") {
            val started = NSDate()
            val firstStart = !MonoHost.isStarted
            val startError = MonoHost.ensureStarted(paths)
            val code = if (startError != null) {
                appLine("The Mono runtime did not start: $startError", isError = true, scope = scope)
                -1
            } else {
                if (firstStart) {
                    val image = MonoHost.aotImage
                    appLine("Mono runtime started in ${elapsed(started)}${if (image.isNotEmpty()) " (CoreLib AOT image ${image.substringAfterLast('/')})" else ""}", scope = scope)
                }
                MonoHost.setCrashLog(logPath)
                MonoHost.exec(
                    paths.bootstrapAssembly,
                    listOf(output.writeFd.toString(), input.readFd.toString(), "run", exe) + serverArgs,
                    // The bootstrap loads the server, FNA and the embedded libraries into a load context of
                    // its own per run; the native probe only serves the base class library.
                    probeDir = "",
                )
            }
            MonoHost.setCrashLog("")
            stdin.value = null
            output.closeWrite()
            input.closeWrite()
            input.closeRead()
            // Let the console thread print the server's last lines before the end-of-run lines.
            dispatch_semaphore_wait(consoleDrained, dispatch_time(DISPATCH_TIME_NOW, 5_000_000_000L))
            val error = if (code != 0) MonoHost.lastError() else ""
            if (code != 0 && error.isNotEmpty()) appLine(error, isError = true, scope = scope)
            appLine(
                "Server ended with exit code $code after ${elapsed(started)}" + when {
                    code == 0 -> ". The app and its runtime keep running; Start runs it again."
                    else -> ". See the lines above for why."
                },
                isError = code != 0,
                scope = scope,
            )
            if (code == 0 && DarwinFs.exists(worldFile)) {
                appLine("World saved: ${visiblePath(worldFile)} (${megabytes(DarwinFs.size(worldFile) ?: 0L)} MB)", scope = scope)
            }
            _state.update {
                it.copy(
                    runState = if (code == 0) EngineRunState.STOPPED else EngineRunState.ERROR,
                    detail = if (code == 0) "Stopped" else "Ended with exit code $code",
                    lastExitCode = code,
                )
            }
            closeLog()
        }
        return EngineResult.Accepted("Starting ${server.name}")
    }

    override fun stop(): EngineResult {
        val pipe = stdin.value ?: return EngineResult.Failed("No server is running.")
        val scope = _state.value.serverId
        if (!pipe.writeText(TerrariaConsoleText.EXIT_COMMAND + "\n")) return EngineResult.Failed("The server's console is closed.")
        _state.update { it.copy(runState = EngineRunState.STOPPING, detail = "Saving the world and stopping…") }
        appLine("Sent '${TerrariaConsoleText.EXIT_COMMAND}': Terraria saves the world, then stops.", scope = scope)
        val run = runNumber.value
        MonoHost.startThread("terraria-stop-watch") {
            sleep(STOP_WARNING_SECONDS.toUInt())
            if (runNumber.value == run && _state.value.runState == EngineRunState.STOPPING) {
                appLine(
                    "Still stopping after $STOP_WARNING_SECONDS s: saving a big world is slow in interpreter mode. " +
                        "Keep the app open until it says the server ended.",
                    scope = scope,
                )
            }
        }
        return EngineResult.Accepted("Stopping")
    }

    override fun sendCommand(command: String): EngineResult {
        val text = command.trim()
        if (text.isEmpty()) return EngineResult.Failed("Type a command first.")
        val pipe = stdin.value ?: return EngineResult.Failed("No server is running.")
        if (!pipe.writeText(text + "\n")) return EngineResult.Failed("The server's console is closed.")
        appendLine(EngineConsoleLine(now(), "> $text", scope = _state.value.serverId))
        return EngineResult.Accepted("Sent")
    }

    private fun onServerLine(line: String, scope: String) {
        val error = ConsoleLog.isError(line, lastServerLineWasError.value == 1)
        lastServerLineWasError.value = if (error) 1 else 0
        appendLine(EngineConsoleLine(now(), line, error, scope))
        if (TerrariaConsoleText.isReadyLine(line) && _state.value.runState == EngineRunState.STARTING) {
            _state.update { it.copy(runState = EngineRunState.RUNNING, detail = "Running") }
            appLine("Server ready. Players on the same Wi-Fi can join this iPhone's IP address.", scope = scope)
        }
    }

    private fun nativeLine(line: String, scope: String) {
        appendLine(EngineConsoleLine(now(), line, ConsoleLog.isError(line), scope))
    }

    private fun appLine(text: String, isError: Boolean = false, scope: String? = _state.value.serverId) =
        appendLine(EngineConsoleLine(now(), "$APP_PREFIX $text", isError, scope))

    private fun appendLine(line: EngineConsoleLine) {
        _console.update { ConsoleLog.append(it, line, MAX_LINES) }
        lineListener?.invoke(line)
        withLogLock {
            log.value?.let { file ->
                fputs("${line.timestamp} ${line.text}\n", file)
                fflush(file)
            }
        }
    }

    /** The console and server threads both write lines; closing must not race a write. */
    private inline fun <T> withLogLock(block: () -> T): T {
        while (!logLock.compareAndSet(0, 1)) Unit
        try {
            return block()
        } finally {
            logLock.value = 0
        }
    }

    /** logs/latest.log of the server being run: its console, as on Android. Replaced at each start. */
    private fun openLog(path: String) = withLogLock {
        log.getAndSet(null)?.let { fclose(it) }
        log.value = fopen(path, "w")
    }

    private fun closeLog() = withLogLock {
        log.getAndSet(null)?.let { fclose(it) }
    }

    private fun now(): String = format("HH:mm:ss")

    private fun stamp(): String = format("yyyy-MM-dd HH:mm:ss")

    private fun format(pattern: String): String {
        val formatter = NSDateFormatter()
        formatter.dateFormat = pattern
        return formatter.stringFromDate(NSDate())
    }

    private fun elapsed(since: NSDate): String {
        val seconds = (-since.timeIntervalSinceNow).toLong()
        return if (seconds < 60) "${seconds}s" else "${seconds / 60}m ${seconds % 60}s"
    }

    private fun megabytes(bytes: Long): String {
        val tenths = (bytes * 10 + 524_288) / 1_048_576
        return "${tenths / 10}.${tenths % 10}"
    }

    /** A path as the Files app shows it (from "tML Pocket Hoster/"), not the app container path. */
    private fun visiblePath(path: String): String {
        val marker = "/${ServerStorageLayout.APP_DIR_NAME}/"
        val i = path.indexOf(marker)
        return if (i >= 0) path.substring(i + 1) else path
    }

    companion object {
        const val APP_PREFIX = "[app]"
        private const val MAX_LINES = 2000
        private const val STOP_WARNING_SECONDS = 90
        private val ACTIVE = setOf(EngineRunState.STARTING, EngineRunState.RUNNING, EngineRunState.STOPPING)

        const val NO_AOT_IMAGE =
            "This build has no AOT-compiled .NET core library (System.Private.CoreLib.dll.dylib), which the " +
                "interpreter needs on iPhone. Install a build whose CI step compiled it."
        const val TMODLOADER_NOT_SUPPORTED =
            "tModLoader can't run on iOS: it needs .NET 8 with JIT-generated MonoMod detours, and iOS forbids JIT. " +
                "Vanilla Terraria only."
    }
}
