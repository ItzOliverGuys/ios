package com.tml.pockethoster.engine

import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.domain.WorldDifficulty
import com.tml.pockethoster.domain.WorldSettings
import com.tml.pockethoster.domain.WorldSize
import platform.darwin.DISPATCH_TIME_FOREVER
import platform.darwin.dispatch_semaphore_create
import platform.darwin.dispatch_semaphore_signal
import platform.darwin.dispatch_semaphore_wait
import platform.posix.sleep

/**
 * Proves the embedded runtime end to end without Terraria: starts Mono in interpreter-only mode,
 * runs PocketHost.Bootstrap.dll's self-test (managed code, console out through a pipe, one line
 * read back from a stdin pipe) and checks what it printed. CI launches the app on the iOS
 * simulator with `--tph-selftest` to run it. The simulator allows JIT, so passing here does not
 * prove the same works on a device.
 */
object DarwinSelfTest {
    const val LAUNCH_ARGUMENT = "--tph-selftest"
    const val OK_MARKER = "PocketHost self-test OK"
    private const val PING = "ping-from-kotlin"

    data class Result(val passed: Boolean, val exitCode: Int, val lines: List<String>, val error: String?)

    /** Blocks until the self-test finishes. Never call on the main thread of a running UI. */
    fun run(paths: DarwinPaths = DarwinPaths.default()): Result {
        val output = Pipe.open() ?: return Result(false, -1, emptyList(), "pipe() failed")
        val input = Pipe.open() ?: return Result(false, -1, emptyList(), "pipe() failed")
        input.writeText("$PING\n")
        input.closeWrite()

        val lines = ArrayList<String>()
        val splitter = LineSplitter { lines += it }
        var exitCode = -1
        var error: String? = null
        // Output is small (well under a pipe's buffer), so it can be read after the run ends.
        MonoHost.runAndWait("tph-selftest") {
            error = MonoHost.ensureStarted(paths)
            if (error == null) {
                exitCode = MonoHost.exec(
                    paths.bootstrapAssembly,
                    listOf(output.writeFd.toString(), input.readFd.toString(), "selftest"),
                )
                if (exitCode != 0) error = MonoHost.lastError().ifEmpty { null }
            }
        }
        output.closeWrite()
        input.closeRead()
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val chunk = output.readChunk(buffer) ?: break
            splitter.feed(chunk)
        }
        splitter.finish()
        output.closeRead()

        val passed = exitCode == 0 && lines.any { it == OK_MARKER } && lines.any { it == "stdin echo: $PING" }
        return Result(passed, exitCode, lines, error)
    }

    /** For the app's launch: prints the result to stdout (CI reads it) and returns the process exit code. */
    fun runAndReport(): Int {
        println("[tph-selftest] simulator=${MonoHost.isSimulator}")
        val result = run()
        result.lines.forEach { println("[tph-selftest] managed: $it") }
        result.error?.let { println("[tph-selftest] error: $it") }
        println("[tph-selftest] exitCode=${result.exitCode} passed=${result.passed}")
        return if (result.passed) 0 else 1
    }

    const val TRIAL_ARGUMENT = "--tph-terraria-trial"

    /**
     * An experiment CI runs on the simulator (it does not fail the build): installs vanilla Terraria
     * [version] from terraria.org, starts it on the Darwin engine and reports whether it reached
     * "Listening on port", printing every console line. Returns 0 only if the server got ready.
     */
    fun runTerrariaTrial(version: String, readySeconds: Int = 900): Int {
        val engine = DarwinEngine()
        println("[tph-trial] simulator=${MonoHost.isSimulator} availability=${engine.availability()}")
        val request = RuntimeInstallRequest(RuntimeComponents.TERRARIA_SERVER, version)
        if (!engine.isRuntimeInstalled(request)) {
            val done = dispatch_semaphore_create(0)
            var result: EngineResult? = null
            engine.installRuntime(request, { p -> println("[tph-trial] download ${p.bytesDone}/${p.bytesTotal} ${p.file ?: ""}") }) {
                result = it
                dispatch_semaphore_signal(done)
            }
            dispatch_semaphore_wait(done, DISPATCH_TIME_FOREVER)
            println("[tph-trial] install: $result")
        }
        val server = ServerConfig(
            id = "ci-trial", name = "CI trial", software = ServerSoftware.TERRARIA, version = version,
            world = WorldSettings("CI Trial", WorldSize.SMALL, WorldDifficulty.NORMAL, "", 8, 7777), createdAt = 0,
        )
        println("[tph-trial] start: ${engine.start(server)}")
        var printed = 0
        fun drain() {
            val lines = engine.console.value
            lines.drop(printed).forEach { println("[tph-trial] console: ${it.text}") }
            printed = lines.size
        }
        var ready = false
        for (second in 0 until readySeconds) {
            sleep(1u)
            drain()
            val state = engine.currentState.runState
            if (state == EngineRunState.RUNNING) { ready = true; break }
            if (state == EngineRunState.STOPPED || state == EngineRunState.ERROR) break
        }
        if (ready) {
            println("[tph-trial] stop: ${engine.stop()}")
            for (second in 0 until 180) {
                sleep(1u)
                drain()
                if (engine.currentState.runState !in setOf(EngineRunState.STOPPING, EngineRunState.RUNNING)) break
            }
        }
        drain()
        println("[tph-trial] final=${engine.currentState} ready=$ready")
        return if (ready) 0 else 1
    }
}
