package com.tml.pockethoster.engine

import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.domain.WorldDifficulty
import com.tml.pockethoster.domain.WorldSettings
import com.tml.pockethoster.domain.WorldSize
import kotlin.concurrent.AtomicReference
import platform.Foundation.NSDate
import platform.Foundation.timeIntervalSinceNow
import platform.darwin.DISPATCH_TIME_FOREVER
import platform.darwin.dispatch_semaphore_create
import platform.darwin.dispatch_semaphore_signal
import platform.darwin.dispatch_semaphore_wait
import platform.posix.sleep

/**
 * Proves the embedded runtime end to end without Terraria: starts Mono in interpreter mode,
 * runs PocketHost.Bootstrap.dll's self-test (managed code, console out through a pipe, one line
 * read back from a stdin pipe) and checks what it printed. CI launches the app on the iOS
 * simulator with `--tph-selftest` to run it. Passing on the simulator does not prove the same
 * works on a device.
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
     * [version] from terraria.org and runs the Darwin engine through a whole session, printing every
     * console line: start (world generation or load) until "Listening on port", a console command
     * (`say`), a client connecting (CI's probe script connects to port 7777), `save`, stop, and a
     * second start + stop in the same app process. Prints `trial=PASS` and returns 0 only when the
     * server started, answered, saved, stopped and started again. The simulator allows things an
     * iPhone does not, so passing here does not prove a device.
     */
    fun runTerrariaTrial(version: String, readySeconds: Int = 1500): Int {
        val engine = DarwinEngine()
        println("[tph-trial] simulator=${MonoHost.isSimulator} availability=${engine.availability()}")
        val seen = AtomicReference<List<String>>(emptyList())
        val lastProgressPrint = AtomicReference<NSDate?>(null)
        engine.lineListener = { line ->
            while (true) {
                val old = seen.value
                if (seen.compareAndSet(old, old + line.text)) break
            }
            val isProgress = ConsoleLog.progressShape(line.text) != null
            // World generation prints a line per percent; print one every few seconds.
            val last = lastProgressPrint.value
            if (!isProgress || last == null || -last.timeIntervalSinceNow > 3.0) {
                if (isProgress) lastProgressPrint.value = NSDate()
                println("[tph-trial] console: [${line.timestamp}]${if (line.isError) " (error)" else ""} ${line.text}")
            }
        }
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
        val paths = DarwinPaths.default()

        fun waitFor(seconds: Int, what: String, done: () -> Boolean): Boolean {
            for (i in 0 until seconds) {
                if (done()) return true
                sleep(1u)
            }
            val ok = done()
            if (!ok) println("[tph-trial] timed out after ${seconds}s waiting for $what")
            return ok
        }
        fun sawSince(mark: Int, text: String) = seen.value.drop(mark).any { it.contains(text) }
        fun state() = engine.currentState.runState
        fun ended() = state() == EngineRunState.STOPPED || state() == EngineRunState.ERROR

        fun session(label: String, withProbe: Boolean): Map<String, Boolean> {
            val results = LinkedHashMap<String, Boolean>()
            val mark = seen.value.size
            println("[tph-trial] $label: start: ${engine.start(server)}")
            val ready = waitFor(readySeconds, "$label to listen") { state() == EngineRunState.RUNNING || ended() } &&
                state() == EngineRunState.RUNNING
            results["$label.listening"] = ready
            if (!ready) return results
            val sayText = "hi from CI ($label)"
            println("[tph-trial] $label: say: ${engine.sendCommand("say $sayText")}")
            results["$label.say"] = waitFor(60, "the say echo") { sawSince(mark, "<Server> $sayText") }
            if (withProbe) {
                // .github/scripts/terraria-probe.py connects to 127.0.0.1:7777 and sends Terraria's hello.
                results["$label.clientConnected"] = waitFor(60, "the CI probe to connect") { sawSince(mark, "is connecting") }
            }
            println("[tph-trial] $label: save: ${engine.sendCommand("save")}")
            results["$label.save"] = waitFor(300, "the world save") { sawSince(mark, "Saving world data") }
            println("[tph-trial] $label: stop: ${engine.stop()}")
            results["$label.stopped"] = waitFor(600, "the server to stop") { ended() } &&
                state() == EngineRunState.STOPPED && engine.currentState.lastExitCode == 0
            return results
        }

        val all = LinkedHashMap<String, Boolean>()
        all += session("run1", withProbe = true)
        val worlds = DarwinFs.list(paths.worldsDir(server.id))
        all["worldFileInServerFolder"] = worlds.any { it.endsWith(".wld") }
        println("[tph-trial] worlds folder: ${paths.worldsDir(server.id)} -> $worlds")
        if (all["run1.stopped"] == true) {
            // A second start in the same app process: the runtime stays up, the server is loaded afresh.
            all += session("run2", withProbe = false)
        }
        println("[tph-trial] final=${engine.currentState}")
        println("[tph-trial] results: " + all.entries.joinToString(" ") { "${it.key}=${it.value}" })
        val required = listOf(
            "run1.listening", "run1.say", "run1.save", "run1.stopped", "worldFileInServerFolder",
            "run2.listening", "run2.say", "run2.stopped",
        )
        val pass = required.all { all[it] == true }
        println("[tph-trial] trial=${if (pass) "PASS" else "FAIL"} (client probe connected: ${all["run1.clientConnected"]})")
        engine.lineListener = null
        return if (pass) 0 else 1
    }
}
