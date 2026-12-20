package com.tml.pockethoster.service

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.os.Process
import android.util.Log
import com.tml.pockethoster.install.InstallLayout
import com.tml.pockethoster.install.LinuxSetup
import com.tml.pockethoster.install.ManifestStore
import com.tml.pockethoster.linux.ProotAvailability
import com.tml.pockethoster.linux.ProotRunner
import com.tml.pockethoster.linux.WorkshopBridgeLaunch
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.FileWriter
import java.io.IOException
import java.io.PrintWriter
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipInputStream

/**
 * Isolated `:workshop` process that runs `PocketHoster.Workshop.dll` (SteamKit2 3.5.0, net8.0)
 * with the Linux (PRoot) engine: Debian 13 and the shared .NET 8 linux-arm64 runtime. It serves
 * anonymous Steam Workshop queries & CDN downloads over a Unix domain socket in
 * `filesDir/workshop-ipc/` (see [WorkshopBridgeLaunch]).
 */
class WorkshopBridgeService : Service() {
    private val started = AtomicBoolean(false)

    @Volatile
    private var activeProcess: java.lang.Process? = null

    @Volatile
    private var activeSocketPath: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_BRIDGE) {
            stopBridgeImmediately()
            return START_NOT_STICKY
        }

        val secret = intent?.getStringExtra(EXTRA_SECRET).orEmpty()
        val socketPath = intent?.getStringExtra(EXTRA_SOCKET_PATH).orEmpty()
        val downloadsDir = intent?.getStringExtra(EXTRA_DOWNLOADS_DIR).orEmpty()

        if (secret.isBlank() || socketPath.isBlank() || downloadsDir.isBlank()) {
            stopSelf(startId)
            return START_NOT_STICKY
        }

        if (!started.compareAndSet(false, true)) {
            return START_NOT_STICKY
        }

        Thread(
            null,
            { runBridge(secret, socketPath, downloadsDir) },
            "PocketHoster-WorkshopBridge",
            8L * 1024L * 1024L,
        ).apply {
            isDaemon = false
            start()
        }

        return START_NOT_STICKY
    }

    private fun runBridge(secret: String, socketPath: String, downloadsDir: String) {
        val errorFile = File("$socketPath.error")
        val logFile = File(filesDir, "workshop.log")
        runCatching { errorFile.delete() }
        val logWriter = runCatching { PrintWriter(FileWriter(logFile, false), true) }.getOrNull()

        fun logLine(msg: String, isErr: Boolean = false) {
            if (isErr) Log.w(TAG, msg) else Log.i(TAG, msg)
            logWriter?.println("${if (isErr) "[ERR] " else ""}$msg")
            logWriter?.flush()
        }

        activeSocketPath = socketPath
        var process: java.lang.Process? = null
        try {
            logLine("[WorkshopBridge] Starting under PRoot (Linux .NET 8) from PID ${Process.myPid()}...")
            val distro = LinuxSetup.DISTRO
            val environment = LinuxTools.environment(this, distro)
            (ProotRunner.availability(environment, LinuxTools.abis(), appAbi = LinuxTools.appAbi(this)) as? ProotAvailability.Unavailable)?.let {
                throw IOException("${distro.displayName} is not ready: ${it.reason}")
            }
            val targetArch = LinuxTools.targetArch(this) ?: com.tml.pockethoster.linux.GuestArch.ARM64
            val installed = ManifestStore(InstallLayout(filesDir)).loadAll().filter { File(filesDir, it.relativePath).isDirectory }
            val dotnet = LinuxTools.dotnet8(installed, targetArch)
                ?: throw IOException(".NET 8 (${targetArch.dotnetRid}) is not installed. Install the Linux components to use Steam Workshop.")
            val bridgeDir = extractBundledWorkshopBridge()
            if (!File(bridgeDir, WorkshopBridgeLaunch.ENTRY_DLL).isFile) {
                throw IOException("PocketHoster.Workshop.dll is not bundled in this build.")
            }
            val socketFile = File(socketPath)
            val invocation = WorkshopBridgeLaunch.build(
                base = environment,
                dotnetDir = File(filesDir, dotnet.relativePath),
                bridgeDir = bridgeDir,
                ipcDir = socketFile.parentFile!!,
                downloadsDir = File(downloadsDir).apply { mkdirs() },
                socketFile = socketFile,
                secret = secret,
                totalRamBytes = LinuxTools.totalRam(this),
                is32Bit = !targetArch.is64Bit,
            )
            logLine("[WorkshopBridge] ${distro.displayName}, .NET ${dotnet.version}: ${invocation.guestCommand.take(2).joinToString(" ")}")
            environment.tmpDir.mkdirs()
            val builder = ProcessBuilder(invocation.argv).directory(environment.tmpDir)
            builder.environment().clear()
            builder.environment().putAll(invocation.processEnv)
            builder.redirectErrorStream(true)
            val proc = builder.start()
            process = proc
            activeProcess = proc
            proc.outputStream.close()
            proc.inputStream.bufferedReader().useLines { lines -> lines.forEach { logLine(it) } }
            val exit = proc.waitFor()
            if (exit != 0) {
                val tail = runCatching { logFile.readLines().takeLast(6).joinToString("\n") }.getOrDefault("")
                errorFile.writeText("Workshop bridge exited ($exit)\n$tail")
            }
        } catch (error: Throwable) {
            logLine("[WorkshopBridge] Fatal: ${error.javaClass.simpleName}: ${error.message}", isErr = true)
            runCatching { errorFile.writeText(error.message ?: error.javaClass.simpleName) }
        } finally {
            runCatching { process?.destroyForcibly() }
            activeProcess = null
            activeSocketPath?.let { p -> runCatching { File(p).delete() }; runCatching { File("$p.ready").delete() } }
            runCatching { logWriter?.close() }
            started.set(false)
            stopSelf()
            Process.killProcess(Process.myPid())
        }
    }

    private fun extractBundledWorkshopBridge(): File {
        val targetDir = File(filesDir, "runtime/workshop-bridge")
        val marker = File(targetDir, ".version")
        val apkStamp = runCatching {
            val pi = packageManager.getPackageInfo(packageName, 0)
            "${pi.longVersionCode}-${pi.lastUpdateTime}"
        }.getOrDefault("dev")

        if (File(targetDir, "PocketHoster.Workshop.dll").isFile &&
            marker.isFile &&
            marker.readText().trim() == apkStamp
        ) {
            return targetDir
        }

        val staging = File(filesDir, "runtime/workshop-bridge.staging").apply {
            deleteRecursively()
            mkdirs()
        }
        try {
            assets.open("workshop/workshop.zip").use { raw ->
                ZipInputStream(BufferedInputStream(raw)).use { zis ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val entry = zis.nextEntry ?: break
                        if (!entry.isDirectory) {
                            val name = entry.name.substringAfterLast('/')
                            val out = File(staging, name)
                            FileOutputStream(out).use { fos ->
                                while (true) {
                                    val r = zis.read(buf)
                                    if (r < 0) break
                                    fos.write(buf, 0, r)
                                }
                            }
                        }
                        zis.closeEntry()
                    }
                }
            }
            File(staging, ".version").writeText(apkStamp)
            targetDir.deleteRecursively()
            if (!staging.renameTo(targetDir)) {
                staging.copyRecursively(targetDir, overwrite = true)
                staging.deleteRecursively()
            }
            return targetDir
        } catch (err: Exception) {
            staging.deleteRecursively()
            throw IOException("Steam Workshop bridge asset is missing in this APK: ${err.message}", err)
        }
    }

    override fun onDestroy() {
        runCatching { activeProcess?.destroyForcibly() }
        activeProcess = null
        super.onDestroy()
    }

    private fun stopBridgeImmediately() {
        Log.i(TAG, "[WorkshopBridge] Stopping :workshop process to reclaim RAM for server hosting.")
        runCatching { activeProcess?.destroyForcibly() }
        activeProcess = null
        activeSocketPath?.let { p ->
            runCatching { File(p).delete() }
            runCatching { File("$p.ready").delete() }
        }
        started.set(false)
        stopSelf()
        Process.killProcess(Process.myPid())
    }

    companion object {
        const val ACTION_STOP_BRIDGE = "com.tml.pockethoster.action.STOP_WORKSHOP_BRIDGE"
        private const val TAG = "PocketHosterWorkshop"
        const val EXTRA_SECRET = "secret"
        const val EXTRA_SOCKET_PATH = "socket_path"
        const val EXTRA_DOWNLOADS_DIR = "downloads_dir"
    }
}
