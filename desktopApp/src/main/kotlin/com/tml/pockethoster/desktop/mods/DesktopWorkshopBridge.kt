package com.tml.pockethoster.desktop.mods

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.tml.pockethoster.desktop.DesktopInstallers
import com.tml.pockethoster.desktop.DesktopPaths
import java.io.BufferedReader
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.net.URLEncoder
import java.nio.file.Files
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipFile
import org.json.JSONArray
import org.json.JSONObject

data class DesktopWorkshopItem(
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

data class DesktopWorkshopQueryResult(
    val appId: Int,
    val total: Long,
    val items: List<DesktopWorkshopItem>,
)

data class DesktopWorkshopDownload(
    val appId: Int,
    val id: String,
    val title: String,
    val fileName: String,
    val downloadedBytes: Long,
    val payloadFile: File,
)

data class DesktopModUpdate(
    val modId: String,
    val displayName: String,
    val workshopId: String,
    val installedVersion: String,
    val latestVersion: String,
    val isPlugin: Boolean,
)

data class DesktopCollectionEntry(
    val summary: DesktopWorkshopItem,
    val alreadyInstalled: Boolean,
    val isClientOnly: Boolean,
) {
    val selectedByDefault: Boolean get() = !alreadyInstalled && !isClientOnly
}

data class DesktopCollectionPreview(
    val collectionId: String,
    val entries: List<DesktopCollectionEntry>,
)

data class DesktopCollectionInstallResult(
    val installedCount: Int,
    val dependenciesInstalled: Int,
    val failed: List<String>,
)

/**
 * In-memory Skia image cache for `.tmod` icons and Steam Workshop thumbnails on Desktop.
 */
object DesktopImageCache {
    private val cache = ConcurrentHashMap<String, ImageBitmap>()
    private val failed = ConcurrentHashMap.newKeySet<String>()
    private const val MAX_ENTRIES = 64

    fun clear() {
        cache.clear()
        failed.clear()
    }

    fun loadTmodIcon(modFile: File): ImageBitmap? {
        val key = "tmod:${modFile.absolutePath}:${modFile.length()}:${modFile.lastModified()}"
        cache[key]?.let { return it }
        if (key in failed) return null
        val bytes = runCatching { TmodReader.readIconBytes(modFile) }.getOrNull()
        if (bytes == null || bytes.isEmpty()) {
            failed.add(key)
            return null
        }
        return decodeAndCache(key, bytes)
    }

    fun loadRemoteThumbnail(url: String): ImageBitmap? {
        if (url.isBlank() || !url.startsWith("https://")) return null
        val key = "url:$url"
        cache[key]?.let { return it }
        if (key in failed) return null
        val bytes = runCatching {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 6_000
                readTimeout = 8_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "tML-Pocket-Hoster-Desktop/1.0")
            }
            try {
                if (conn.responseCode !in 200..299) return@runCatching null
                val out = ByteArrayOutputStream()
                conn.inputStream.use { input ->
                    val buf = ByteArray(8192)
                    var total = 0
                    while (true) {
                        val r = input.read(buf)
                        if (r <= 0) break
                        total += r
                        if (total > 2 * 1024 * 1024) return@runCatching null
                        out.write(buf, 0, r)
                    }
                }
                out.toByteArray()
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
        if (bytes == null || bytes.isEmpty()) {
            failed.add(key)
            return null
        }
        return decodeAndCache(key, bytes)
    }

    private fun decodeAndCache(key: String, bytes: ByteArray): ImageBitmap? = runCatching {
        if (cache.size >= MAX_ENTRIES) cache.clear()
        val buffered = ImageIO.read(ByteArrayInputStream(bytes)) ?: return@runCatching null
        val bmp = buffered.toComposeImageBitmap()
        cache[key] = bmp
        bmp
    }.onFailure {
        failed.add(key)
    }.getOrNull()
}

/**
 * Manages the bundled `.NET 8` Steam Workshop helper (`PocketHoster.Workshop.dll`) over a local
 * `127.0.0.1` loopback TCP socket on Windows and Linux, plus Collection import and Update checks.
 */
class DesktopWorkshopBridge(
    private val paths: DesktopPaths,
    private val installers: DesktopInstallers = DesktopInstallers(paths),
) {
    private val lock = Any()
    @Volatile private var bridgeProcess: Process? = null
    @Volatile private var bridgePort: Int = 0
    @Volatile private var bridgeSecret: String = ""

    fun isBridgeAvailable(): Boolean = resolveBridgeDll() != null

    fun shutdown() {
        synchronized(lock) {
            val port = bridgePort
            val secret = bridgeSecret
            if (port > 0 && secret.isNotBlank()) {
                runCatching {
                    Socket().use { s ->
                        s.connect(InetSocketAddress("127.0.0.1", port), 1_000)
                        val req = JSONObject().put("secret", secret).put("method", "shutdown")
                        OutputStreamWriter(s.getOutputStream(), Charsets.UTF_8).apply {
                            write(req.toString())
                            write("\n")
                            flush()
                        }
                    }
                }
            }
            runCatching { bridgeProcess?.destroyForcibly() }
            bridgeProcess = null
            bridgePort = 0
            bridgeSecret = ""
        }
    }

    fun query(
        appId: Int = APP_TMODLOADER,
        sort: String = "popular",
        page: Int = 1,
        pageSize: Int = 20,
        search: String? = null,
        category: String? = null,
    ): DesktopWorkshopQueryResult {
        val params = JSONObject()
            .put("appId", appId)
            .put("sort", sort)
            .put("page", page)
            .put("pageSize", pageSize)
        if (!search.isNullOrBlank()) params.put("search", search.trim())
        if (!category.isNullOrBlank()) params.put("category", category)

        val data = request("workshop.query", params)
        val total = data.optLong("total", 0L)
        val arr = data.optJSONArray("items") ?: JSONArray()
        val items = List(arr.length()) { idx -> parseSummary(arr.getJSONObject(idx)) }
        return DesktopWorkshopQueryResult(appId = appId, total = total, items = items)
    }

    fun getDetails(appId: Int, workshopId: String): DesktopWorkshopItem {
        val data = request(
            "workshop.details",
            JSONObject().put("appId", appId).put("id", workshopId),
        )
        return parseSummary(data)
    }

    fun getBatchDetails(appId: Int, workshopIds: Collection<String>): List<DesktopWorkshopItem> {
        val ids = workshopIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (ids.isEmpty()) return emptyList()
        val arr = JSONArray()
        ids.forEach { arr.put(it) }
        val data = request(
            "workshop.batchDetails",
            JSONObject().put("appId", appId).put("ids", arr),
        )
        val items = data.optJSONArray("items") ?: JSONArray()
        return List(items.length()) { idx -> parseSummary(items.getJSONObject(idx)) }
    }

    fun findModByInternalName(internalName: String): DesktopWorkshopItem? {
        val data = request("workshop.findMod", JSONObject().put("name", internalName))
        return if (data.optString("id").isBlank()) null else parseSummary(data)
    }

    fun download(
        appId: Int,
        workshopId: String,
        onProgress: (String, Int) -> Unit,
    ): DesktopWorkshopDownload {
        val data = request(
            method = "workshop.download",
            params = JSONObject().put("appId", appId).put("id", workshopId),
            timeoutMs = 300_000,
            onProgress = onProgress,
        )
        val filePath = data.optString("file")
        if (filePath.isBlank()) throw IOException("Workshop download returned empty file path.")
        return DesktopWorkshopDownload(
            appId = data.optInt("appId", appId),
            id = data.optString("id", workshopId),
            title = data.optString("title"),
            fileName = data.optString("fileName"),
            downloadedBytes = data.optLong("downloadedBytes", 0L),
            payloadFile = File(filePath),
        )
    }

    /** Installs a downloaded Workshop payload into Shared Mod Library and links/enables it for [serverId]. */
    fun installDownload(
        download: DesktopWorkshopDownload,
        serverId: String?,
        isPlugin: Boolean = false,
        autoEnable: Boolean = true,
    ): String {
        val payload = download.payloadFile
        if (!payload.exists()) throw IOException("Downloaded Workshop payload is missing.")
        val tempRoot = if (payload.isDirectory) payload else payload.parentFile
        try {
            if (download.appId == APP_TMODLOADER) {
                val tmodFile = extractOrPickTmod(payload)
                    ?: throw IOException("Downloaded Steam Workshop item did not contain a .tmod file.")
                val libDir = paths.sharedModsLibraryDir.apply { mkdirs() }
                val targetName = tmodFile.name
                val destLib = File(libDir, targetName)
                tmodFile.copyTo(destLib, overwrite = true)

                val meta = runCatching { TmodReader.readCached(destLib) }.getOrNull()
                val modId = meta?.name?.ifBlank { destLib.nameWithoutExtension } ?: destLib.nameWithoutExtension
                val version = meta?.version.orEmpty()
                val modTitle = meta?.cleanTitle?.ifBlank { download.title } ?: download.title.ifBlank { modId }
                DesktopModMemoryStore(libDir).recordWorkshopModInstalled(
                    modId = modId,
                    workshopId = download.id,
                    title = modTitle,
                    version = version,
                    isPlugin = isPlugin,
                )

                if (serverId != null) {
                    val srvModsDir = paths.modsDir(serverId).apply { mkdirs() }
                    DesktopModMemoryStore(srvModsDir).recordWorkshopModInstalled(
                        modId = modId,
                        workshopId = download.id,
                        title = modTitle,
                        version = version,
                        isPlugin = isPlugin,
                    )
                    val repo = DesktopModRepository(srvModsDir, libDir)
                    if (autoEnable) {
                        repo.setModEnabled(modId, true)
                    } else {
                        repo.syncEnabledModsToServerDir()
                    }
                }
                return modTitle
            } else {
                // Terraria workshop world / resource pack
                if (serverId == null) throw IOException("Select a server to install Terraria Workshop worlds or packs.")
                val extractedDir = if (payload.isFile && isZipHeader(payload)) {
                    val dir = File(tempRoot, "unzipped").apply { mkdirs() }
                    extractZipSafely(payload, dir)
                    dir
                } else if (payload.isDirectory) {
                    payload
                } else {
                    payload.parentFile
                }
                val wlds = extractedDir.walkTopDown().filter { it.isFile && (it.extension.equals("wld", true) || it.extension.equals("twld", true)) }.toList()
                if (wlds.isNotEmpty()) {
                    val worldsDir = paths.worldsDir(serverId).apply { mkdirs() }
                    wlds.forEach { it.copyTo(File(worldsDir, it.name), overwrite = true) }
                    return "World (${wlds.first().name})"
                }
                val packsDir = paths.resourcePacksDir(serverId).apply { mkdirs() }
                val dest = File(packsDir, "workshop_${download.id}")
                dest.deleteRecursively()
                extractedDir.copyRecursively(dest, overwrite = true)
                return download.title.ifBlank { "Resource Pack #${download.id}" }
            }
        } finally {
            if (tempRoot != null && tempRoot.canonicalPath.startsWith(paths.workshopDownloadsDir.canonicalPath)) {
                runCatching { tempRoot.deleteRecursively() }
            }
        }
    }

    fun checkLibraryUpdates(installedMods: List<InstalledModItem>, libraryMemory: ServerModMemoryState): List<DesktopModUpdate> {
        val wids = installedMods.mapNotNull { it.workshopId?.takeIf(String::isNotBlank) }.distinct()
        if (wids.isEmpty()) return emptyList()
        val remoteById = getBatchDetails(APP_TMODLOADER, wids).associateBy { it.id }
        val updates = mutableListOf<DesktopModUpdate>()
        for (mod in installedMods) {
            val wid = mod.workshopId?.takeIf(String::isNotBlank) ?: continue
            val remote = remoteById[wid] ?: continue
            val installedVer = mod.metadata?.version?.trim().orEmpty()
            val remoteVer = remote.workshopVersion.trim()
            val record = libraryMemory.recordForMod(mod.id)
            val versionNewer = remoteVer.isNotBlank() &&
                installedVer.isNotBlank() &&
                !remoteVer.equals(installedVer, ignoreCase = true) &&
                DesktopModRepository.versionAtLeast(remoteVer, installedVer)
            val remoteUpdatedMs = remote.timeUpdatedSeconds * 1000L
            val installedAtMs = maxOf(record?.installedAtMillis ?: 0L, mod.file.lastModified())
            val timestampNewer = remoteUpdatedMs > 0L && installedAtMs > 0L && remoteUpdatedMs > installedAtMs + 5L * 60_000L
            if (versionNewer || (remoteVer.isBlank() && timestampNewer)) {
                updates.add(
                    DesktopModUpdate(
                        modId = mod.id,
                        displayName = mod.displayName,
                        workshopId = wid,
                        installedVersion = installedVer.ifBlank { "?" },
                        latestVersion = remoteVer.ifBlank { "Updated" },
                        isPlugin = mod.isPlugin,
                    ),
                )
            }
        }
        return updates.sortedBy { it.displayName.lowercase(Locale.US) }
    }

    fun previewCollection(
        rawInput: String,
        installedWorkshopIds: Set<String>,
        installedModIdsLower: Set<String>,
    ): DesktopCollectionPreview {
        val collectionId = extractCollectionId(rawInput)
            ?: throw IOException("Enter a valid Steam Workshop Collection URL or numeric ID.")
        val childIds = fetchCollectionChildIds(collectionId)
        if (childIds.isEmpty()) {
            throw IOException("No items found in collection #$collectionId. Make sure it is public.")
        }
        val details = LinkedHashMap<String, DesktopWorkshopItem>()
        childIds.chunked(50).forEach { chunk ->
            getBatchDetails(APP_TMODLOADER, chunk).forEach { details[it.id] = it }
        }
        val entries = childIds.mapNotNull { id ->
            val s = details[id] ?: return@mapNotNull null
            val already = s.id in installedWorkshopIds ||
                (s.internalName.isNotBlank() && s.internalName.lowercase(Locale.US) in installedModIdsLower)
            val clientOnly = s.modSide.equals("Client", ignoreCase = true)
            DesktopCollectionEntry(s, already, clientOnly)
        }
        if (entries.isEmpty()) throw IOException("Could not load details for collection #$collectionId.")
        return DesktopCollectionPreview(collectionId, entries)
    }

    fun installCollection(
        items: List<DesktopWorkshopItem>,
        serverId: String?,
        installedWorkshopIds: Set<String>,
        onProgress: (String) -> Unit,
    ): DesktopCollectionInstallResult {
        val queue = LinkedHashMap<String, Pair<String, Boolean>>()
        val selectedIds = items.map { it.id }.toSet()
        items.forEach { item ->
            item.dependencyIds.forEach { depId ->
                if (depId !in selectedIds && depId !in installedWorkshopIds && depId !in queue) {
                    queue[depId] = "Dependency #$depId" to true
                }
            }
            queue[item.id] = item.title.ifBlank { "#${item.id}" } to false
        }
        var ok = 0
        var deps = 0
        val failed = mutableListOf<String>()
        val total = queue.size
        queue.entries.forEachIndexed { idx, (wid, meta) ->
            val (label, isDep) = meta
            val prefix = "[${idx + 1}/$total] "
            try {
                onProgress("${prefix}Downloading $label…")
                val dl = download(APP_TMODLOADER, wid) { msg, _ -> onProgress("$prefix$label: $msg") }
                installDownload(dl, serverId, isPlugin = false, autoEnable = serverId != null)
                if (isDep) deps++ else ok++
            } catch (err: Throwable) {
                failed.add("$label: ${err.message ?: err.javaClass.simpleName}")
            }
        }
        return DesktopCollectionInstallResult(ok, deps, failed)
    }

    private fun ensureBridgeReady(): Pair<Int, String> {
        synchronized(lock) {
            val proc = bridgeProcess
            if (proc != null && proc.isAlive && bridgePort > 0 && bridgeSecret.isNotBlank()) {
                return bridgePort to bridgeSecret
            }
            runCatching { proc?.destroyForcibly() }
            bridgeProcess = null
            bridgePort = 0

            val bridgeDll = resolveBridgeDll()
                ?: throw IOException("Steam Workshop bridge is not bundled in this build. Rebuild via GitHub Actions or publish workshop-bridge/.")
            val dotnet = installers.ensureDotnet8()
            val secret = UUID.randomUUID().toString().replace("-", "") + UUID.randomUUID().toString().replace("-", "")
            paths.workshopDownloadsDir.mkdirs()

            val pb = ProcessBuilder(
                dotnet.absolutePath,
                bridgeDll.absolutePath,
                paths.workshopDownloadsDir.absolutePath,
                "tcp://127.0.0.1:0",
            ).directory(bridgeDll.parentFile).redirectErrorStream(true)
            pb.environment()["POCKETHOSTER_WORKSHOP_SECRET"] = secret
            pb.environment()["DOTNET_GCConserveMemory"] = "7"
            pb.environment()["DOTNET_TieredPGO"] = "0"
            pb.environment()["DOTNET_CLI_TELEMETRY_OPTOUT"] = "1"

            val started = pb.start()
            val reader = BufferedReader(InputStreamReader(started.inputStream, Charsets.UTF_8))
            var boundPort = 0
            val diagLines = mutableListOf<String>()
            val deadline = System.currentTimeMillis() + 20_000L

            val portHolder = IntArray(1)
            val errHolder = arrayOfNulls<String>(1)
            val readyLatch = java.util.concurrent.CountDownLatch(1)

            Thread({
                runCatching {
                    reader.useLines { lines ->
                        lines.forEach { raw ->
                            val line = raw.trim()
                            if (line.isEmpty()) return@forEach
                            if (diagLines.size < 20) diagLines.add(line)
                            val idx = line.indexOf("READY_TCP:")
                            if (idx >= 0) {
                                val p = line.substring(idx + "READY_TCP:".length).trim().toIntOrNull()
                                if (p != null && p in 1..65535) {
                                    portHolder[0] = p
                                    readyLatch.countDown()
                                }
                            }
                        }
                    }
                }.onFailure {
                    errHolder[0] = it.message
                }
                readyLatch.countDown()
            }, "desktop-workshop-bridge-log").apply {
                isDaemon = true
                start()
            }

            val remaining = (deadline - System.currentTimeMillis()).coerceAtLeast(1_000L)
            readyLatch.await(remaining, java.util.concurrent.TimeUnit.MILLISECONDS)
            boundPort = portHolder[0]
            if (boundPort <= 0 || !started.isAlive) {
                runCatching { started.destroyForcibly() }
                val tail = diagLines.takeLast(5).joinToString(" | ")
                throw IOException("Workshop bridge failed to start: ${errHolder[0] ?: tail.ifBlank { "exited early" }}")
            }

            bridgeProcess = started
            bridgePort = boundPort
            bridgeSecret = secret
            return boundPort to secret
        }
    }

    private fun resolveBridgeDll(): File? {
        val installedDll = File(paths.workshopBridgeDir, "PocketHoster.Workshop.dll")
        if (installedDll.isFile) return installedDll

        // Check bundled classpath resource (`workshop-bridge.zip`) packaged by desktopApp Gradle task
        val resStream = DesktopWorkshopBridge::class.java.getResourceAsStream("/workshop-bridge.zip")
        if (resStream != null) {
            val tmpZip = File(paths.runtimesDir, "workshop-bridge.bundled.zip")
            paths.runtimesDir.mkdirs()
            resStream.use { input -> FileOutputStream(tmpZip).use { output -> input.copyTo(output) } }
            val staging = File(paths.runtimesDir, "workshop-bridge.staging").apply {
                deleteRecursively()
                mkdirs()
            }
            extractZipSafely(tmpZip, staging)
            tmpZip.delete()
            if (File(staging, "PocketHoster.Workshop.dll").isFile) {
                paths.workshopBridgeDir.deleteRecursively()
                if (!staging.renameTo(paths.workshopBridgeDir)) {
                    staging.copyRecursively(paths.workshopBridgeDir, overwrite = true)
                    staging.deleteRecursively()
                }
                if (installedDll.isFile) return installedDll
            }
        }

        // Dev fallback when running via `./gradlew :desktopApp:run` from repo checkout
        val devCandidates = listOf(
            File("workshop-bridge/publish/PocketHoster.Workshop.dll"),
            File("../workshop-bridge/publish/PocketHoster.Workshop.dll"),
        )
        return devCandidates.firstOrNull { it.isFile }
    }

    private fun request(
        method: String,
        params: JSONObject,
        timeoutMs: Int = 45_000,
        onProgress: ((String, Int) -> Unit)? = null,
    ): JSONObject {
        val (port, secret) = ensureBridgeReady()
        Socket().use { socket ->
            socket.connect(InetSocketAddress("127.0.0.1", port), 5_000)
            socket.soTimeout = timeoutMs
            val writer = OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8)
            val payload = JSONObject()
                .put("secret", secret)
                .put("method", method)
                .put("params", params)
            writer.write(payload.toString())
            writer.write("\n")
            writer.flush()

            val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
            while (true) {
                val line = reader.readLine() ?: throw IOException("Workshop bridge closed connection unexpectedly.")
                if (line.isBlank()) continue
                val msg = JSONObject(line)
                if (msg.optString("event") == "progress") {
                    onProgress?.invoke(msg.optString("message"), msg.optInt("progress", 0))
                    continue
                }
                if (!msg.optBoolean("ok", false)) {
                    throw IOException(msg.optString("error", "Workshop request failed."))
                }
                return msg.optJSONObject("data") ?: JSONObject()
            }
        }
    }

    private fun extractOrPickTmod(payload: File): File? {
        if (payload.isFile && payload.extension.equals("tmod", ignoreCase = true)) return payload
        val searchDir = if (payload.isFile && isZipHeader(payload)) {
            val out = File(payload.parentFile, "extracted").apply { mkdirs() }
            extractZipSafely(payload, out)
            out
        } else if (payload.isDirectory) {
            payload
        } else {
            return null
        }
        val tmods = searchDir.walkTopDown().filter { it.isFile && it.extension.equals("tmod", ignoreCase = true) }.toList()
        if (tmods.isEmpty()) return null
        // Prefer the newest 1.4.4 / highest version directory when a mod ships multi-version folders
        return tmods.maxWithOrNull(compareBy<File> { it.parentFile?.name.orEmpty() }.thenBy { it.length() })
    }

    private fun isZipHeader(file: File): Boolean = runCatching {
        file.inputStream().use {
            val h = ByteArray(4)
            it.read(h) == 4 && h[0] == 0x50.toByte() && h[1] == 0x4B.toByte()
        }
    }.getOrDefault(false)

    private fun extractZipSafely(zipFile: File, destDir: File) {
        val rootCanon = destDir.canonicalPath + File.separator
        var totalBytes = 0L
        ZipFile(zipFile).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (entry.isDirectory) continue
                val clean = entry.name.replace('\\', '/').trimStart('/')
                val out = File(destDir, clean)
                if (!out.canonicalPath.startsWith(rootCanon)) {
                    throw IOException("Blocked unsafe ZIP entry: ${entry.name}")
                }
                out.parentFile?.mkdirs()
                zip.getInputStream(entry).use { input ->
                    FileOutputStream(out).use { output ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val r = input.read(buf)
                            if (r <= 0) break
                            totalBytes += r
                            if (totalBytes > MAX_EXTRACT_BYTES) throw IOException("ZIP archive exceeded safety limit.")
                            output.write(buf, 0, r)
                        }
                    }
                }
            }
        }
    }

    companion object {
        const val APP_TMODLOADER = 1281930
        const val APP_TERRARIA = 105600
        private const val MAX_EXTRACT_BYTES = 512L * 1024L * 1024L
        private const val COLLECTION_API_URL =
            "https://api.steampowered.com/ISteamRemoteStorage/GetCollectionDetails/v1/"
        private val PURE_DIGITS = Regex("""^\d{5,15}$""")
        private val QUERY_ID = Regex("""[?&]id=(\d{5,15})""")
        private val STEAM_URI = Regex("""CommunityFilePage/(\d{5,15})""", RegexOption.IGNORE_CASE)

        fun extractCollectionId(rawInput: String): String? {
            val trimmed = rawInput.trim()
            if (trimmed.isEmpty()) return null
            if (PURE_DIGITS.matches(trimmed)) return trimmed
            QUERY_ID.find(trimmed)?.groupValues?.getOrNull(1)?.let { return it }
            STEAM_URI.find(trimmed)?.groupValues?.getOrNull(1)?.let { return it }
            return null
        }

        fun parseCollectionChildIds(json: String): List<String> {
            val root = JSONObject(json)
            val cols = root.optJSONObject("response")?.optJSONArray("collectiondetails") ?: return emptyList()
            if (cols.length() == 0) return emptyList()
            val children = cols.optJSONObject(0)?.optJSONArray("children") ?: return emptyList()
            val out = LinkedHashSet<String>()
            for (i in 0 until children.length()) {
                val id = children.optJSONObject(i)?.optString("publishedfileid")?.trim().orEmpty()
                if (PURE_DIGITS.matches(id)) out.add(id)
            }
            return out.toList()
        }

        fun fetchCollectionChildIds(collectionId: String): List<String> {
            require(PURE_DIGITS.matches(collectionId)) { "Invalid Collection ID" }
            val body = "collectioncount=1&publishedfileids[0]=${URLEncoder.encode(collectionId, "UTF-8")}"
            val conn = (URL(COLLECTION_API_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 10_000
                readTimeout = 12_000
                doOutput = true
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                setRequestProperty("User-Agent", "tML-Pocket-Hoster-Desktop/1.0")
            }
            try {
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                if (conn.responseCode !in 200..299) throw IOException("Steam Collection API returned HTTP ${conn.responseCode}")
                val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                return parseCollectionChildIds(text)
            } finally {
                conn.disconnect()
            }
        }

        fun parseSummary(obj: JSONObject): DesktopWorkshopItem {
            fun JSONArray?.toStrings(): List<String> =
                if (this == null) emptyList() else List(length()) { optString(it) }.filter { it.isNotBlank() }
            return DesktopWorkshopItem(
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
}
