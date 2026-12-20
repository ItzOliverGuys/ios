package com.tml.pockethoster.runtime

import android.content.Context
import android.content.Intent
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.SystemClock
import com.tml.pockethoster.install.InstallLayout
import com.tml.pockethoster.install.LinuxSetup
import com.tml.pockethoster.install.ManifestStore
import com.tml.pockethoster.linux.ProotAvailability
import com.tml.pockethoster.linux.ProotRunner
import com.tml.pockethoster.service.LinuxTools
import com.tml.pockethoster.service.WorkshopBridgeService
import java.io.BufferedReader
import java.io.File
import java.io.IOException
import java.io.InputStreamReader
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONArray
import org.json.JSONObject

data class WorkshopItemSummary(
    val appId: Int,
    val id: String,
    val internalName: String,
    val title: String,
    val author: String,
    val description: String,
    val fullDescription: String,
    val previewUrl: String,
    val bannerUrl: String,
    val fileSizeBytes: Long,
    val subscriptions: Long,
    val votesUp: Long,
    val modSide: String,
    val modReferences: String,
    val tmlVersions: List<String>,
    val tags: List<String>,
    val dependencyIds: List<String>,
    val timeUpdatedSeconds: Long = 0L,
    val workshopVersion: String = "",
)

data class WorkshopQueryResult(
    val appId: Int,
    val total: Long,
    val items: List<WorkshopItemSummary>,
)

data class WorkshopDownloadResult(
    val appId: Int,
    val id: String,
    val title: String,
    val fileName: String,
    val downloadedBytes: Long,
    val payloadFile: File,
)

/**
 * Communicates with [WorkshopBridgeService] (`:workshop` process) over a local Unix socket.
 */
object WorkshopBridgeClient {
    const val APP_TMODLOADER = 1281930
    const val APP_TERRARIA = 105600

    private val sessionSecret = UUID.randomUUID().toString() + UUID.randomUUID().toString()

    @Volatile
    private var endpointAddress: LocalSocketAddress? = null

    private val warmingUp = AtomicBoolean(false)

    /**
     * Quietly pre-starts the `:workshop` PRoot + .NET 8 bridge on a background thread when the
     * user enters the Mods tab, so tapping Steam Mods / Steam Plugins connects immediately.
     */
    fun warmUpAsync(context: Context) {
        val appCtx = context.applicationContext
        if (endpointAddress != null) return
        if (!warmingUp.compareAndSet(false, true)) return
        Thread(
            {
                try {
                    if (isBridgeBundled(appCtx) && linuxUnavailableReason(appCtx) == null) {
                        ensureBridgeReady(appCtx)
                    }
                } catch (_: Throwable) {
                    // Best-effort pre-warm; real user queries will surface any actual error.
                } finally {
                    warmingUp.set(false)
                }
            },
            "WorkshopBridge-WarmUp",
        ).apply {
            isDaemon = true
            start()
        }
    }

    /**
     * Why the bridge cannot run yet (it needs Debian 13 and the .NET 8 linux-arm64 runtime), or
     * null when it can.
     */
    fun linuxUnavailableReason(context: Context): String? {
        val app = context.applicationContext
        val env = LinuxTools.environment(app, LinuxSetup.DISTRO)
        (ProotRunner.availability(env, LinuxTools.abis(), appAbi = LinuxTools.appAbi(app)) as? ProotAvailability.Unavailable)?.let {
            return "Steam Workshop runs in the Linux environment: ${it.reason}"
        }
        val targetArch = LinuxTools.targetArch(app)
        val installed = ManifestStore(InstallLayout(app.filesDir)).loadAll().filter { File(app.filesDir, it.relativePath).isDirectory }
        if (LinuxTools.dotnet8(installed, targetArch) == null) {
            return "Steam Workshop needs .NET 8 (${targetArch?.dotnetRid ?: "linux-arm"}). Install the Linux components first."
        }
        return null
    }

    /**
     * Stops the `:workshop` bridge process (if running) so 100% of its PRoot + .NET 8 RAM
     * is freed before a game server loads heavy mods like Calamity. Safe no-op if not running.
     */
    fun stopBridge(context: Context) {
        val appCtx = context.applicationContext
        val currentAddr = endpointAddress
        val ipcDir = File(appCtx.filesDir, "workshop-ipc")
        val socketFile = File(ipcDir, "workshop.sock")
        val shouldStop = currentAddr != null || socketFile.exists()
        endpointAddress = null
        if (!shouldStop) return

        // Try polite socket shutdown first (fast), then force-stop the :workshop service process.
        Thread(
            {
                if (currentAddr != null && socketFile.exists()) {
                    runCatching {
                        LocalSocket().use { socket ->
                            socket.connect(currentAddr)
                            socket.soTimeout = 1500
                            val payload = JSONObject()
                                .put("secret", sessionSecret)
                                .put("method", "shutdown")
                                .toString() + "\n"
                            socket.outputStream.write(payload.toByteArray(Charsets.UTF_8))
                            socket.outputStream.flush()
                            BufferedReader(InputStreamReader(socket.inputStream, Charsets.UTF_8)).readLine()
                        }
                    }
                }
                runCatching {
                    val stopIntent = Intent(appCtx, WorkshopBridgeService::class.java).apply {
                        action = WorkshopBridgeService.ACTION_STOP_BRIDGE
                    }
                    appCtx.startService(stopIntent)
                }
                runCatching { socketFile.delete() }
                runCatching { File(ipcDir, "workshop.sock.ready").delete() }
            },
            "WorkshopBridge-Stop",
        ).apply {
            isDaemon = true
            start()
        }
    }

    fun isBridgeBundled(context: Context): Boolean = runCatching {
        context.assets.open("workshop/workshop.zip").close()
        true
    }.getOrDefault(false)

    @Synchronized
    private fun ensureBridgeReady(context: Context): LocalSocketAddress {
        val appCtx = context.applicationContext
        // The bridge runs under PRoot; this folder is bound into the guest at the same path.
        val ipcDir = File(appCtx.filesDir, "workshop-ipc").apply {
            mkdirs()
            setReadable(false, false); setReadable(true, true)
            setWritable(false, false); setWritable(true, true)
            setExecutable(false, false); setExecutable(true, true)
        }
        val socketFile = File(ipcDir, "workshop.sock")
        val readyFile = File(ipcDir, "workshop.sock.ready")
        val errorFile = File(ipcDir, "workshop.sock.error")

        endpointAddress?.let { existing ->
            if (socketFile.exists() && pingQuietly(existing)) {
                return existing
            }
            endpointAddress = null
        }

        if (!isBridgeBundled(appCtx)) {
            throw IOException("Steam Workshop bridge is not bundled in this debug build.")
        }

        linuxUnavailableReason(appCtx)?.let { throw IOException(it) }

        readyFile.delete()
        errorFile.delete()
        socketFile.delete()

        val downloadsDir = File(appCtx.cacheDir, "workshop-downloads").apply { mkdirs() }
        val intent = Intent(appCtx, WorkshopBridgeService::class.java).apply {
            putExtra(WorkshopBridgeService.EXTRA_SECRET, sessionSecret)
            putExtra(WorkshopBridgeService.EXTRA_SOCKET_PATH, socketFile.absolutePath)
            putExtra(WorkshopBridgeService.EXTRA_DOWNLOADS_DIR, downloadsDir.absolutePath)
        }
        appCtx.startService(intent)

        // PRoot and .NET start more slowly than an in-process runtime did.
        val deadline = SystemClock.elapsedRealtime() + 60_000L
        while (SystemClock.elapsedRealtime() < deadline) {
            if (errorFile.isFile) {
                val msg = errorFile.readText().trim().ifBlank { "Workshop bridge failed to start" }
                errorFile.delete()
                throw IOException(msg)
            }
            if (readyFile.isFile && socketFile.exists()) {
                readyFile.delete()
                return LocalSocketAddress(socketFile.absolutePath, LocalSocketAddress.Namespace.FILESYSTEM)
                    .also { endpointAddress = it }
            }
            Thread.sleep(80L)
        }
        val logTail = readDiagnosticLogTail(appCtx)
        val extra = if (logTail.isNotBlank()) "\n\nBridge log:\n$logTail" else ""
        throw IOException("Timed out starting the Steam Workshop bridge.$extra")
    }

    fun readDiagnosticLogTail(context: Context, maxLines: Int = 12): String = runCatching {
        val logFile = File(context.applicationContext.filesDir, "workshop.log")
        if (!logFile.isFile) "" else logFile.readLines().takeLast(maxLines).joinToString("\n")
    }.getOrDefault("")

    private fun pingQuietly(address: LocalSocketAddress): Boolean = runCatching {
        LocalSocket().use { socket ->
            socket.connect(address)
            socket.soTimeout = 3000
            val payload = JSONObject()
                .put("secret", sessionSecret)
                .put("method", "ping")
                .toString() + "\n"
            socket.outputStream.write(payload.toByteArray(Charsets.UTF_8))
            socket.outputStream.flush()
            val line = BufferedReader(InputStreamReader(socket.inputStream, Charsets.UTF_8)).readLine()
            line != null && JSONObject(line).optBoolean("ok", false)
        }
    }.getOrDefault(false)

    private fun request(
        context: Context,
        method: String,
        params: JSONObject,
        timeoutMs: Int = 45_000,
        onProgress: (String, Int) -> Unit = { _, _ -> },
    ): JSONObject {
        val address = ensureBridgeReady(context)
        LocalSocket().use { socket ->
            socket.connect(address)
            socket.soTimeout = timeoutMs
            val lineOut = JSONObject()
                .put("secret", sessionSecret)
                .put("method", method)
                .put("params", params)
                .toString() + "\n"
            socket.outputStream.write(lineOut.toByteArray(Charsets.UTF_8))
            socket.outputStream.flush()

            val reader = BufferedReader(InputStreamReader(socket.inputStream, Charsets.UTF_8))
            while (true) {
                val raw = reader.readLine()
                    ?: throw IOException("Steam Workshop bridge closed the connection unexpectedly")
                val obj = JSONObject(raw)
                if (obj.optString("event") == "progress") {
                    onProgress(obj.optString("message"), obj.optInt("progress", -1))
                    continue
                }
                if (!obj.optBoolean("ok", false)) {
                    throw IOException(obj.optString("error", "Steam Workshop request failed"))
                }
                return obj.optJSONObject("data") ?: JSONObject()
            }
        }
    }

    fun query(
        context: Context,
        appId: Int,
        sort: String = "popular",
        page: Int = 1,
        pageSize: Int = 20,
        search: String? = null,
        category: String? = null,
        version: String? = if (appId == APP_TMODLOADER) "1.4.4" else null,
    ): WorkshopQueryResult {
        val params = JSONObject()
            .put("appId", appId)
            .put("sort", sort)
            .put("page", page)
            .put("pageSize", pageSize)
            .put("days", 90)
        if (!search.isNullOrBlank()) params.put("search", search.trim())
        if (!category.isNullOrBlank()) params.put("category", category.trim())
        if (!version.isNullOrBlank()) params.put("version", version.trim())

        val data = request(context, "workshop.query", params)
        val arr = data.optJSONArray("items") ?: JSONArray()
        val items = List(arr.length()) { idx -> parseSummary(arr.getJSONObject(idx)) }
        return WorkshopQueryResult(
            appId = data.optInt("appId", appId),
            total = data.optLong("total", items.size.toLong()),
            items = items,
        )
    }

    fun getDetails(context: Context, appId: Int, workshopId: String): WorkshopItemSummary {
        val params = JSONObject()
            .put("appId", appId)
            .put("id", workshopId)
        return parseSummary(request(context, "workshop.details", params))
    }

    fun getBatchDetails(context: Context, appId: Int, workshopIds: Collection<String>): List<WorkshopItemSummary> {
        val cleanIds = workshopIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(64)
        if (cleanIds.isEmpty()) return emptyList()
        val params = JSONObject()
            .put("appId", appId)
            .put("ids", JSONArray(cleanIds))
        val data = request(context, "workshop.batchDetails", params)
        val arr = data.optJSONArray("items") ?: JSONArray()
        return List(arr.length()) { idx -> parseSummary(arr.getJSONObject(idx)) }
    }

    fun findModByInternalName(context: Context, internalName: String): WorkshopItemSummary? {
        val data = request(
            context,
            "workshop.findMod",
            JSONObject().put("name", internalName),
        )
        return if (data.optString("id").isBlank()) null else parseSummary(data)
    }

    fun download(
        context: Context,
        appId: Int,
        workshopId: String,
        onProgress: (String, Int) -> Unit,
    ): WorkshopDownloadResult {
        val data = request(
            context = context,
            method = "workshop.download",
            params = JSONObject()
                .put("appId", appId)
                .put("id", workshopId),
            timeoutMs = 300_000,
            onProgress = onProgress,
        )
        val filePath = data.optString("file")
        if (filePath.isBlank()) throw IOException("Workshop download returned empty file path")
        return WorkshopDownloadResult(
            appId = data.optInt("appId", appId),
            id = data.optString("id", workshopId),
            title = data.optString("title"),
            fileName = data.optString("fileName"),
            downloadedBytes = data.optLong("downloadedBytes", 0L),
            payloadFile = File(filePath),
        )
    }

    private fun parseSummary(obj: JSONObject): WorkshopItemSummary {
        fun JSONArray?.toStrings(): List<String> =
            if (this == null) emptyList() else List(length()) { optString(it) }.filter { it.isNotBlank() }

        return WorkshopItemSummary(
            appId = obj.optInt("appId", APP_TMODLOADER),
            id = obj.optString("id"),
            internalName = obj.optString("internalName"),
            title = obj.optString("title"),
            author = obj.optString("author"),
            description = obj.optString("description"),
            fullDescription = obj.optString("fullDescription"),
            previewUrl = obj.optString("previewUrl"),
            bannerUrl = obj.optString("bannerUrl"),
            fileSizeBytes = obj.optLong("fileSize", 0L),
            subscriptions = obj.optLong("subscriptions", 0L),
            votesUp = obj.optLong("votesUp", 0L),
            modSide = obj.optString("modSide", "Both"),
            modReferences = obj.optString("modReferences"),
            tmlVersions = obj.optJSONArray("tmlVersions").toStrings(),
            tags = obj.optJSONArray("tags").toStrings(),
            dependencyIds = obj.optJSONArray("dependencyIds").toStrings(),
            timeUpdatedSeconds = obj.optLong("timeUpdated", 0L),
            workshopVersion = obj.optString("version"),
        )
    }
}
