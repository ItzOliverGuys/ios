package com.tml.pockethoster.linux

import java.io.File
import java.io.InputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Where an output line came from. */
enum class OutputStream { STDOUT, STDERR }

/** The outcome of one guest command. Output is kept up to [GuestRunner.MAX_CAPTURE] chars each. */
data class GuestResult(
    val command: List<String>,
    val exitCode: Int?,
    val stdout: String,
    val stderr: String,
    val timedOut: Boolean = false,
    val cancelled: Boolean = false,
    /** Set when the command could not be started at all (e.g. PRoot missing). */
    val startError: String? = null,
    val durationMillis: Long = 0,
) {
    val ok: Boolean get() = exitCode == 0 && !timedOut && !cancelled && startError == null

    /** One line for job details: what failed and why. */
    fun describe(): String = when {
        startError != null -> "Could not start: $startError"
        timedOut -> "Timed out: ${command.joinToString(" ")}"
        cancelled -> "Cancelled: ${command.joinToString(" ")}"
        else -> "Exit code $exitCode: ${command.joinToString(" ")}"
    }
}

/** Cooperative cancellation shared with the job that started a command. */
fun interface CancelSignal {
    fun isCancelled(): Boolean
}

/**
 * Runs a command inside one installed distribution. The app's only implementation is
 * [ProotRunner]; unit tests use fakes, so nothing in CI ever touches a real package manager.
 */
interface GuestRunner {
    fun run(
        command: List<String>,
        guestEnv: Map<String, String> = emptyMap(),
        timeoutMillis: Long = DEFAULT_TIMEOUT,
        cancel: CancelSignal = CancelSignal { false },
        onLine: (OutputStream, String) -> Unit = { _, _ -> },
    ): GuestResult

    companion object {
        const val DEFAULT_TIMEOUT = 10 * 60 * 1000L
        const val MAX_CAPTURE = 256 * 1024
    }
}

/** Why PRoot cannot run on this device or build. */
sealed class ProotAvailability {
    data object Available : ProotAvailability()
    /**
     * [unsupportedAbi] is true when the reason is the device's or this app build's ABI (for
     * example the armeabi-v7a APK), which no install can fix, rather than a missing file.
     */
    data class Unavailable(val reason: String, val unsupportedAbi: Boolean = false) : ProotAvailability()
}

/**
 * Starts PRoot as a child process with [ProcessBuilder] and captures stdout/stderr line by line.
 * A timeout or a cancel destroys PRoot (SIGTERM, then SIGKILL after a grace period); because
 * PRoot is started with `--kill-on-exit` its guest processes die with it, so nothing is left
 * running. Only commands inside the distribution are run; this class never runs anything on the
 * Android host except PRoot itself.
 */
class ProotRunner(
    val environment: ProotEnvironment,
    private val supportedAbis: List<String>,
    private val clock: () -> Long = System::currentTimeMillis,
    /** The ABI this app build runs as; null when unknown (JVM tests and the sandbox harness). */
    private val appAbi: String? = null,
) : GuestRunner {

    fun availability(): ProotAvailability = availability(environment, supportedAbis, appAbi = appAbi)

    override fun run(
        command: List<String>,
        guestEnv: Map<String, String>,
        timeoutMillis: Long,
        cancel: CancelSignal,
        onLine: (OutputStream, String) -> Unit,
    ): GuestResult {
        val start = clock()
        (availability() as? ProotAvailability.Unavailable)?.let {
            return GuestResult(command, null, "", "", startError = it.reason)
        }
        environment.tmpDir.mkdirs()
        if (command.firstOrNull() == "apt-get" && !cancel.isCancelled()) {
            // Android resolves the Debian mirrors on the current network. The guest's public
            // resolvers may be unreachable on Wi-Fi, a VPN, or a mobile network. Keep normal
            // guest DNS as a fallback and scope the hosts file to just this invocation.
            val hosts = DebianMirrorHosts.generate()
            if (hosts != null) {
                val file = runCatching { File.createTempFile("mirror-", ".hosts", environment.tmpDir) }.getOrNull()
                if (file != null) try {
                    if (runCatching { file.writeText(hosts) }.isSuccess) {
                        val env = environment.copy(extraBinds = environment.extraBinds + Bind(file.absolutePath, "/etc/hosts"))
                        return execute(env, command, guestEnv, timeoutMillis, cancel, onLine, start)
                    }
                } finally {
                    file.delete()
                }
            }
        }
        return execute(environment, command, guestEnv, timeoutMillis, cancel, onLine, start)
    }

    private fun execute(
        environment: ProotEnvironment,
        command: List<String>,
        guestEnv: Map<String, String>,
        timeoutMillis: Long,
        cancel: CancelSignal,
        onLine: (OutputStream, String) -> Unit,
        start: Long,
    ): GuestResult {
        if (cancel.isCancelled()) return GuestResult(command, null, "", "", cancelled = true)
        val invocation = ProotCommandBuilder.build(environment, command, guestEnv)
        val builder = ProcessBuilder(invocation.argv).directory(environment.tmpDir)
        builder.environment().clear()
        builder.environment().putAll(invocation.processEnv)
        val process = try {
            builder.start()
        } catch (e: Exception) {
            return GuestResult(command, null, "", "", startError = e.message ?: e.javaClass.simpleName)
        }
        process.outputStream.close()
        val out = Capture()
        val err = Capture()
        val tOut = pump(process.inputStream, out) { onLine(OutputStream.STDOUT, it) }
        val tErr = pump(process.errorStream, err) { onLine(OutputStream.STDERR, it) }
        var timedOut = false
        var cancelled = false
        while (true) {
            if (process.waitFor(200, TimeUnit.MILLISECONDS)) break
            if (cancel.isCancelled()) {
                cancelled = true
                break
            }
            if (clock() - start > timeoutMillis) {
                timedOut = true
                break
            }
        }
        if (timedOut || cancelled) destroy(process)
        tOut.join(2_000)
        tErr.join(2_000)
        return GuestResult(
            command = command,
            exitCode = if (process.isAlive) null else process.exitValue(),
            stdout = out.text(),
            stderr = err.text(),
            timedOut = timedOut,
            cancelled = cancelled,
            durationMillis = clock() - start,
        )
    }

    private fun destroy(process: Process) {
        process.destroy()
        if (!process.waitFor(3, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            process.waitFor(3, TimeUnit.SECONDS)
        }
    }

    private class Capture {
        private val sb = StringBuilder()
        private val truncated = AtomicBoolean(false)

        @Synchronized
        fun add(line: String) {
            if (sb.length + line.length + 1 > GuestRunner.MAX_CAPTURE) {
                // Keep the end of the output: that is where errors are.
                val drop = (sb.length + line.length + 1) - GuestRunner.MAX_CAPTURE
                sb.delete(0, minOf(drop, sb.length))
                truncated.set(true)
            }
            sb.append(line).append('\n')
        }

        @Synchronized
        fun text(): String = (if (truncated.get()) "[earlier output truncated]\n" else "") + sb.toString()
    }

    private fun pump(stream: InputStream, capture: Capture, onLine: (String) -> Unit): Thread =
        Thread({
            runCatching {
                stream.bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        capture.add(line)
                        runCatching { onLine(line) }
                    }
                }
            }
        }, "proot-output").apply {
            isDaemon = true
            start()
        }

    companion object {
        const val PRIMARY_ABI = "arm64-v8a"
        const val ARM32_ABI = "armeabi-v7a"
        val SUPPORTED_ABIS = listOf(PRIMARY_ABI, ARM32_ABI)
        const val PROOT_LIB = "libproot.so"
        const val LOADER_LIB = "libproot-loader.so"

        /**
         * [supportedAbis] are the device's ABIs; [appAbi] is the ABI this app process runs as
         * (from its nativeLibraryDir), null when unknown. PRoot is built for `arm64-v8a` and
         * `armeabi-v7a`, so x86/x86_64 builds or non-ARM devices report unavailable.
         */
        fun availability(
            env: ProotEnvironment,
            supportedAbis: List<String>,
            checkRootfs: Boolean = true,
            appAbi: String? = null,
        ): ProotAvailability {
            val target = GuestArch.forAndroid(supportedAbis, appAbi)
            return when {
                supportedAbis.none { it in SUPPORTED_ABIS } -> ProotAvailability.Unavailable(
                    "PRoot not available on this ABI: this device reports ${supportedAbis.joinToString().ifEmpty { "no ABIs" }}; " +
                        "the bundled PRoot is built for arm64-v8a and armeabi-v7a only",
                    unsupportedAbi = true,
                )
                appAbi != null && target == null -> ProotAvailability.Unavailable(
                    "PRoot not available on this ABI: this app build runs as $appAbi and PRoot is built for arm64-v8a and armeabi-v7a only. " +
                        "Install the arm64-v8a or armeabi-v7a APK to use Linux environments.",
                    unsupportedAbi = true,
                )
                !env.prootBinary.isFile -> ProotAvailability.Unavailable(
                    "PRoot ($PROOT_LIB) is not in this app build. Builds from CI include it; a local build needs native/proot/build-proot.sh",
                )
                !env.loaderBinary.isFile -> ProotAvailability.Unavailable("PRoot loader ($LOADER_LIB) is not in this app build")
                checkRootfs && !File(env.rootfs, "usr").isDirectory ->
                    ProotAvailability.Unavailable("The Linux environment at ${env.rootfs.name} is not installed")
                else -> ProotAvailability.Available
            }
        }

        /**
         * The ABI of an installed app's native libraries from its nativeLibraryDir, which
         * Android names after the instruction set: …/lib/arm64, …/lib/arm, …/lib/x86_64, …/lib/x86.
         */
        fun abiOfNativeLibraryDir(path: String): String? = when (path.trimEnd('/').substringAfterLast('/')) {
            "arm64" -> "arm64-v8a"
            "arm" -> "armeabi-v7a"
            "x86_64" -> "x86_64"
            "x86" -> "x86"
            else -> null
        }
    }
}
