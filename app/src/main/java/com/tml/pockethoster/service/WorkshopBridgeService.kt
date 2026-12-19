package com.tml.pockethoster.service

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.os.Process
import android.util.Log
import com.tml.pockethoster.runtime.AndroidCryptoSupport
import com.tml.pockethoster.runtime.CoreClrNativeHost
import com.tml.pockethoster.runtime.CoreClrSource
import com.tml.pockethoster.runtime.RuntimeEnvironment
import com.tml.pockethoster.runtime.TmlPackageManager
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.FileWriter
import java.io.IOException
import java.io.PrintWriter
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipInputStream

/**
 * Isolated `:workshop` process that runs `PocketHoster.Workshop.dll` (SteamKit2 3.5.0)
 * inside Android CoreCLR and serves anonymous Steam Workshop queries & CDN downloads
 * over a local Unix domain socket (`filesDir/workshop.sock`).
 */
class WorkshopBridgeService : Service() {
    private val started = AtomicBoolean(false)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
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

        try {
            logLine("[WorkshopBridge] Starting in PID ${Process.myPid()}...")
            val coreClrStatus = RuntimeEnvironment.inspectCoreClrStatus(this)
            val coreClrDir = coreClrStatus.coreClrDir
            if (!coreClrStatus.isCoreClrReady || coreClrDir == null) {
                throw IOException(
                    coreClrStatus.probeError
                        ?: "Android CoreCLR is not installed yet. Download CoreCLR in the Runtime tab to enable Steam Workshop.",
                )
            }

            val abi = coreClrStatus.abiInfo
            logLine("[WorkshopBridge] CoreCLR=${coreClrStatus.installedVersion} abi=${abi.activeRuntimeAbi} source=${coreClrStatus.source}")

            val bclDir = if (coreClrStatus.source == CoreClrSource.DOWNLOADED) {
                coreClrDir
            } else {
                TmlPackageManager(this).ensureBclExtracted(abi.activeRuntimeAbi, abi.expectedDotNetVersion)
            }

            // Prepare & load patched Android SSL/Crypto provider (registers net.dot.android.crypto.* via JNI_OnLoad)
            AndroidCryptoSupport.prepareAndLoadCryptoProvider(
                context = this,
                coreClrDir = coreClrDir,
                abi = abi.activeRuntimeAbi,
                installedVersion = coreClrStatus.installedVersion,
                source = coreClrStatus.source,
            )
            logLine("[WorkshopBridge] Android SSL/Crypto provider loaded.")

            val bridgeDir = extractBundledWorkshopBridge()
            val entryDll = File(bridgeDir, "PocketHoster.Workshop.dll")
            if (!entryDll.isFile) {
                throw IOException("PocketHoster.Workshop.dll is not bundled in this build.")
            }
            logLine("[WorkshopBridge] Launching ${entryDll.name}...")

            val exit = CoreClrNativeHost.runAssembly(
                coreClrDir = coreClrDir,
                nativeLibDir = File(applicationInfo.nativeLibraryDir),
                workingDir = bridgeDir,
                entryAssembly = entryDll,
                bclDir = bclDir,
                tmlInstallDir = bridgeDir,
                args = listOf(downloadsDir, secret, socketPath),
                is32BitRuntime = abi.activeRuntimeAbi == RuntimeEnvironment.ABI_ARM32,
                invariantGlobalization = true,
                appFirstTpa = true,
            ) { line, isErr ->
                logLine(line, isErr)
            }
            if (exit != 0) {
                val tail = runCatching { logFile.readLines().takeLast(6).joinToString("\n") }.getOrDefault("")
                errorFile.writeText("Workshop bridge exited ($exit)\n$tail")
            }
        } catch (error: Throwable) {
            logLine("[WorkshopBridge] Fatal: ${error.javaClass.simpleName}: ${error.message}", isErr = true)
            runCatching {
                errorFile.writeText(error.message ?: error.javaClass.simpleName)
            }
        } finally {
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

    companion object {
        private const val TAG = "PocketHosterWorkshop"
        const val EXTRA_SECRET = "secret"
        const val EXTRA_SOCKET_PATH = "socket_path"
        const val EXTRA_DOWNLOADS_DIR = "downloads_dir"
    }
}
