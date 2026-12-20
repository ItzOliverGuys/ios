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
import platform.Foundation.NSDateFormatter
import platform.posix.FILE
import platform.posix.fclose
import platform.posix.fflush
import platform.posix.fopen
import platform.posix.fputs

/**
 * The iOS hosting engine. iOS allows an app no second process (no fork/exec) and no JIT on
 * devices, so the server runs inside the app: an embedded Mono runtime in interpreter mode
 * runs PocketHost.Bootstrap.dll, which points the console at pipes the app reads and writes and
 * then runs the vanilla TerrariaServer.exe downloaded from terraria.org
 * (`-nogns -config <serverconfig>`).
 *
 * Status, honestly:
 * - Built and run in CI on the iOS simulator only. On Apple silicon this Mono build gets no
 *   writable+executable memory (simulator or device), so it runs in MONO_AOT_MODE_INTERP with
 *   System.Private.CoreLib AOT-compiled with --aot=interp at app build time (the image holds the
 *   interpreter's trampolines; all managed code is still interpreted). On a device this build
 *   still reports itself unavailable: that path has not been run on iPhone hardware yet.
 * - Vanilla Terraria only. tModLoader needs .NET 8 with JIT-generated MonoMod detours, which iOS
 *   forbids, so it is refused.
 * - The Mono runtime starts once per process and cannot be restarted; running a second server in
 *   the same app session is untested.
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

    override val currentState: EngineState get() = _state.value
    override val state: StateFlow<EngineState> = _state.asStateFlow()
    override val console: StateFlow<List<EngineConsoleLine>> = _console.asStateFlow()

    override fun availability(): EngineAvailability = when {
        !MonoHost.isSimulator -> EngineAvailability.Unavailable(DEVICE_NOT_READY)
        !DarwinFs.exists("${paths.dotnetDir}/System.Private.CoreLib.dll") ->
            EngineAvailability.Unavailable("This build has no .NET base class library in its bundle.")
        !DarwinFs.exists(paths.bootstrapAssembly) ->
            EngineAvailability.Unavailable("This build has no PocketHost.Bootstrap.dll in its bundle.")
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
        MonoHost.startThread("terraria-install") {
            val result = try {
                val files = installer.install(request.version, onProgress)
                EngineResult.Accepted("Installed Terraria ${request.version}: ${files.joinToString(", ")}")
            } catch (e: IosTerrariaPackageInstaller.InstallException) {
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
        val configText = TerrariaServerConfigText.build(
            server = server,
            worldFilePath = "$worlds/${TerrariaServerConfigText.worldFileName(server)}.wld",
            worldsDirPath = worlds,
            modsDirPath = ServerStorageLayout.modsDir(paths.serversRoot, server.id),
        )
        if (!DarwinFs.write(configPath, configText.encodeToByteArray())) return EngineResult.Failed("Could not write serverconfig.txt.")
        openLog(paths.latestLogFile(server.id))

        val output = Pipe.open() ?: return EngineResult.Failed("Could not open the console pipe.")
        val input = Pipe.open() ?: run {
            output.closeRead(); output.closeWrite()
            return EngineResult.Failed("Could not open the console pipe.")
        }
        stdin.value = input
        _console.value = emptyList()
        _state.value = EngineState(EngineRunState.STARTING, server.id, server.name, "Starting…")
        appLine("Starting ${server.name} (Terraria $version) on the embedded Mono runtime, interpreter mode.")

        MonoHost.startThread("terraria-console") {
            val buffer = ByteArray(16 * 1024)
            val splitter = LineSplitter { line -> onServerLine(line) }
            while (true) {
                val chunk = output.readChunk(buffer) ?: break
                splitter.feed(chunk)
            }
            splitter.finish()
            output.closeRead()
        }

        MonoHost.startThread("terraria-server") {
            val startError = MonoHost.ensureStarted(paths)
            val code = if (startError != null) {
                appLine("The Mono runtime did not start: $startError", isError = true)
                -1
            } else {
                MonoHost.exec(
                    paths.bootstrapAssembly,
                    listOf(
                        output.writeFd.toString(), input.readFd.toString(), "run",
                        "${paths.terrariaDir(version)}/${TerrariaServerPackageSpec.ENTRY_EXE}",
                        "-nogns", "-config", configPath,
                        // Terraria's own files (favorites.json, config.json) go into the server's SaveData,
                        // like tModLoader's -tmlsavedirectory on Android; otherwise $HOME/.local/share/Terraria.
                        "-savedirectory", paths.saveDataDir(server.id),
                    ),
                    probeDir = paths.terrariaDir(version),
                )
            }
            stdin.value = null
            output.closeWrite()
            input.closeWrite()
            input.closeRead()
            val error = if (code != 0) MonoHost.lastError() else ""
            if (code != 0 && error.isNotEmpty()) appLine(error, isError = true)
            appLine("Server process ended (exit code $code).", isError = code != 0)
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
        if (!pipe.writeText(TerrariaConsoleText.EXIT_COMMAND + "\n")) return EngineResult.Failed("The server's console is closed.")
        _state.update { it.copy(runState = EngineRunState.STOPPING, detail = "Saving the world and stopping…") }
        appLine("Sent '${TerrariaConsoleText.EXIT_COMMAND}': Terraria saves the world, then stops.")
        return EngineResult.Accepted("Stopping")
    }

    override fun sendCommand(command: String): EngineResult {
        val text = command.trim()
        if (text.isEmpty()) return EngineResult.Failed("Type a command first.")
        val pipe = stdin.value ?: return EngineResult.Failed("No server is running.")
        if (!pipe.writeText(text + "\n")) return EngineResult.Failed("The server's console is closed.")
        appendLine(EngineConsoleLine(now(), "> $text"))
        return EngineResult.Accepted("Sent")
    }

    private fun onServerLine(line: String) {
        appendLine(EngineConsoleLine(now(), line))
        if (TerrariaConsoleText.isReadyLine(line) && _state.value.runState == EngineRunState.STARTING) {
            _state.update { it.copy(runState = EngineRunState.RUNNING, detail = "Running") }
            appLine("Server ready. Players on the same Wi-Fi can join this iPhone's IP address.")
        }
    }

    private fun appLine(text: String, isError: Boolean = false) = appendLine(EngineConsoleLine(now(), "$APP_PREFIX $text", isError))

    private fun appendLine(line: EngineConsoleLine) {
        _console.update { (it + line).takeLast(MAX_LINES) }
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

    private fun now(): String {
        val formatter = NSDateFormatter()
        formatter.dateFormat = "HH:mm:ss"
        return formatter.stringFromDate(NSDate())
    }

    companion object {
        const val APP_PREFIX = "[app]"
        private const val MAX_LINES = 600
        private val ACTIVE = setOf(EngineRunState.STARTING, EngineRunState.RUNNING, EngineRunState.STOPPING)

        const val DEVICE_NOT_READY =
            "Not available on iPhone hardware yet: interpreter mode there needs an AOT-compiled .NET core library " +
                "and a statically linked Mono runtime, which this build doesn't include."
        const val TMODLOADER_NOT_SUPPORTED =
            "tModLoader can't run on iOS: it needs .NET 8 with JIT-generated MonoMod detours, and iOS forbids JIT. " +
                "Vanilla Terraria only."
    }
}
