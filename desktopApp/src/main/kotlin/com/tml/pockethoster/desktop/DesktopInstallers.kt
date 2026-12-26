package com.tml.pockethoster.desktop

import com.tml.pockethoster.domain.FreeFrpRelay
import com.tml.pockethoster.engine.InstallProgress
import com.tml.pockethoster.install.TerrariaServerPackageSpec
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.GZIPInputStream
import java.util.zip.ZipFile
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.json.JSONArray
import org.json.JSONObject

/**
 * Downloads and unpacks native PC runtimes on demand:
 * - Official Terraria dedicated server (`terraria.org`) — Windows or Linux native folder
 * - Official tModLoader release (`github.com/tModLoader/tModLoader` `tModLoader.zip`)
 * - Microsoft .NET 8 runtime (auto-detected on PATH or downloaded into `runtimes/dotnet8/`)
 * - `frpc` from `fatedier/frp` GitHub releases (matching OS and CPU architecture)
 */
class DesktopInstallers(private val paths: DesktopPaths) {
    fun isTerrariaInstalled(version: String): Boolean =
        findTerrariaEntry(paths.terrariaVersionDir(version)) != null

    fun isTmlInstalled(): Boolean = paths.tmlDll.isFile

    fun isFrpcInstalled(): Boolean = paths.frpBinary.isFile

    /**
     * Resolves the executable entry inside a Terraria install folder:
     * - Windows: `TerrariaServer.exe`
     * - Linux x64: native `TerrariaServer.bin.x86_64` (falls back to `TerrariaServer.exe` for Mono)
     * - macOS / Linux arm64: `TerrariaServer.exe`
     */
    fun findTerrariaEntry(dir: File): File? {
        if (!dir.isDirectory) return null
        val candidates = when {
            paths.os == DesktopOs.WINDOWS -> listOf("TerrariaServer.exe")
            paths.os == DesktopOs.LINUX && paths.arch == DesktopArch.X64 ->
                listOf("TerrariaServer.bin.x86_64", "TerrariaServer.exe")
            else -> listOf("TerrariaServer.exe")
        }
        return candidates.map { File(dir, it) }.firstOrNull { it.isFile }
    }

    /** Installs vanilla Terraria dedicated server [version] for this desktop OS. */
    fun installTerraria(version: String, onProgress: (InstallProgress) -> Unit): String {
        val url = TerrariaServerPackageSpec.url(version)
        val digits = TerrariaServerPackageSpec.digits(version)
        val osFolder = when (paths.os) {
            DesktopOs.WINDOWS -> "Windows"
            DesktopOs.LINUX -> "Linux"
            DesktopOs.MACOS -> "Mac"
        }
        val destDir = paths.terrariaVersionDir(version)
        val tmpZip = File(paths.runtimesDir, "terraria-$version.download.zip")
        paths.runtimesDir.mkdirs()

        try {
            downloadFile(url, tmpZip, "terraria-server-$digits.zip", onProgress)
            val staging = File(paths.runtimesDir, "terraria-$version.staging")
            staging.deleteRecursively()
            staging.mkdirs()

            var extracted = 0
            val expectedPrefix = "$digits/$osFolder/"
            val fallbackMarker = "/$osFolder/"
            ZipFile(tmpZip).use { zip ->
                val entries = zip.entries().toList()
                val matched = entries.filter { !it.isDirectory && it.name.startsWith(expectedPrefix, ignoreCase = true) }
                    .ifEmpty {
                        entries.filter { !it.isDirectory && it.name.contains(fallbackMarker, ignoreCase = true) }
                    }
                if (matched.isEmpty()) {
                    throw IOException("Package for Terraria $version has no $osFolder/ server files.")
                }
                for (entry in matched) {
                    val rel = if (entry.name.startsWith(expectedPrefix, ignoreCase = true)) {
                        entry.name.substring(expectedPrefix.length)
                    } else {
                        entry.name.substringAfter(fallbackMarker)
                    }
                    if (rel.isBlank()) continue
                    val out = safeResolve(staging, rel)
                    out.parentFile?.mkdirs()
                    zip.getInputStream(entry).use { input ->
                        FileOutputStream(out).use { output -> input.copyTo(output) }
                    }
                    if (paths.os != DesktopOs.WINDOWS && isLikelyUnixExecutable(rel)) {
                        out.setExecutable(true, false)
                    }
                    extracted++
                }
            }

            if (findTerrariaEntry(staging) == null) {
                throw IOException("Terraria $version archive did not contain a runnable server binary.")
            }
            destDir.deleteRecursively()
            if (!staging.renameTo(destDir)) {
                staging.copyRecursively(destDir, overwrite = true)
                staging.deleteRecursively()
            }
            return "Installed Terraria $version ($extracted files for ${paths.os.displayName})"
        } finally {
            tmpZip.delete()
        }
    }

    /** Installs tModLoader (from user-placed `tModLoader.zip` or latest official GitHub release). */
    fun installTml(onProgress: (InstallProgress) -> Unit): String {
        val localZip = paths.tmlImportZip.takeIf { it.isFile }
        val tmpZip = File(paths.runtimesDir, "tModLoader.download.zip")
        paths.runtimesDir.mkdirs()
        val sourceZip = localZip ?: tmpZip

        try {
            if (localZip == null) {
                downloadFile(TML_LATEST_ZIP_URL, tmpZip, "tModLoader.zip", onProgress)
            }
            val staging = File(paths.runtimesDir, "tmodloader.staging")
            staging.deleteRecursively()
            staging.mkdirs()

            var extracted = 0
            ZipFile(sourceZip).use { zip ->
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (entry.isDirectory) continue
                    val out = safeResolve(staging, entry.name)
                    out.parentFile?.mkdirs()
                    zip.getInputStream(entry).use { input ->
                        FileOutputStream(out).use { output -> input.copyTo(output) }
                    }
                    if (paths.os != DesktopOs.WINDOWS && isLikelyUnixExecutable(entry.name)) {
                        out.setExecutable(true, false)
                    }
                    extracted++
                }
            }

            if (!File(staging, "tModLoader.dll").isFile) {
                throw IOException("tModLoader.zip did not contain tModLoader.dll.")
            }
            paths.tmlDir.deleteRecursively()
            if (!staging.renameTo(paths.tmlDir)) {
                staging.copyRecursively(paths.tmlDir, overwrite = true)
                staging.deleteRecursively()
            }

            // Ensure .NET 8 is available right away so first Start works smoothly.
            val dotnetNote = runCatching {
                val dotnet = ensureDotnet8(onProgress)
                " (.NET 8 ready: ${dotnet.name})"
            }.getOrElse { " (note: .NET 8 auto-setup will retry on Start: ${it.message})" }

            val sourceLabel = if (localZip != null) "local tModLoader.zip" else "official GitHub release"
            return "Installed tModLoader ($extracted files from $sourceLabel)$dotnetNote"
        } finally {
            if (localZip == null) tmpZip.delete()
        }
    }

    /**
     * Finds a working .NET 8 runtime on the PC (private install first, then system PATH / default
     * install locations). If none exists, downloads Microsoft's official .NET 8 runtime archive.
     */
    fun ensureDotnet8(onProgress: (InstallProgress) -> Unit = {}): File {
        findExistingDotnet8()?.let { return it }

        val rid = paths.dotnetRid()
        val ext = if (paths.os == DesktopOs.WINDOWS) "zip" else "tar.gz"
        val indexText = getText(DOTNET_INDEX_URL)
        val channels = JSONObject(indexText).getJSONArray("releases-index")
        var releasesJsonUrl: String? = null
        for (i in 0 until channels.length()) {
            val ch = channels.getJSONObject(i)
            if (ch.optString("channel-version") == "8.0") {
                releasesJsonUrl = ch.optString("releases.json")
                break
            }
        }
        val relUrl = releasesJsonUrl?.takeIf { it.isNotBlank() }
            ?: throw IOException("Could not find .NET 8.0 channel in Microsoft release metadata.")

        val releasesText = getText(relUrl)
        val releases = JSONObject(releasesText).getJSONArray("releases")
        var downloadUrl: String? = null
        var fileName: String? = null
        val expectedName = "dotnet-runtime-$rid.$ext"

        outer@ for (i in 0 until releases.length()) {
            val rel = releases.getJSONObject(i)
            val runtime = rel.optJSONObject("runtime") ?: continue
            val files = runtime.optJSONArray("files") ?: continue
            for (j in 0 until files.length()) {
                val f = files.getJSONObject(j)
                if (f.optString("rid") == rid && f.optString("name") == expectedName) {
                    downloadUrl = f.optString("url")
                    fileName = expectedName
                    break@outer
                }
            }
        }
        val url = downloadUrl?.takeIf { it.isNotBlank() }
            ?: throw IOException("No official .NET 8 runtime found for $rid.")

        val archive = File(paths.runtimesDir, "dotnet8.download.$ext")
        paths.runtimesDir.mkdirs()
        try {
            downloadFile(url, archive, fileName ?: "dotnet-runtime", onProgress)
            val staging = File(paths.runtimesDir, "dotnet8.staging")
            staging.deleteRecursively()
            staging.mkdirs()
            if (ext == "zip") {
                extractZip(archive, staging)
            } else {
                extractTarGz(archive, staging)
            }
            val bin = File(staging, if (paths.os == DesktopOs.WINDOWS) "dotnet.exe" else "dotnet")
            if (!bin.isFile) throw IOException("Downloaded .NET 8 archive did not contain ${bin.name}.")
            if (paths.os != DesktopOs.WINDOWS) bin.setExecutable(true, false)

            paths.dotnetDir.deleteRecursively()
            if (!staging.renameTo(paths.dotnetDir)) {
                staging.copyRecursively(paths.dotnetDir, overwrite = true)
                staging.deleteRecursively()
            }
            return paths.dotnetBinary
        } finally {
            archive.delete()
        }
    }

    fun findExistingDotnet8(): File? {
        if (paths.dotnetBinary.isFile && hasDotnet8Runtime(paths.dotnetBinary)) {
            return paths.dotnetBinary
        }
        val exeName = if (paths.os == DesktopOs.WINDOWS) "dotnet.exe" else "dotnet"
        val candidates = LinkedHashSet<File>()
        System.getenv("DOTNET_ROOT")?.takeIf { it.isNotBlank() }?.let { candidates.add(File(it, exeName)) }
        System.getenv("PATH")?.split(File.pathSeparator)?.forEach { dir ->
            if (dir.isNotBlank()) candidates.add(File(dir, exeName))
        }
        val home = System.getProperty("user.home").orEmpty()
        if (home.isNotBlank()) candidates.add(File(home, ".dotnet/$exeName"))
        when (paths.os) {
            DesktopOs.WINDOWS -> {
                candidates.add(File("C:\\Program Files\\dotnet\\dotnet.exe"))
            }
            DesktopOs.LINUX -> {
                candidates.add(File("/usr/bin/dotnet"))
                candidates.add(File("/usr/local/bin/dotnet"))
                candidates.add(File("/usr/share/dotnet/dotnet"))
            }
            DesktopOs.MACOS -> {
                candidates.add(File("/usr/local/share/dotnet/dotnet"))
                candidates.add(File("/opt/homebrew/bin/dotnet"))
            }
        }
        return candidates.firstOrNull { it.isFile && hasDotnet8Runtime(it) }
    }

    /** Ensures native `frpc` / `frpc.exe` is installed for Public IP hosting. */
    fun ensureFrpc(onProgress: (InstallProgress) -> Unit = {}): File {
        if (paths.frpBinary.isFile) return paths.frpBinary

        val platformKey = paths.frpPlatformKey()
        val ext = if (paths.os == DesktopOs.WINDOWS) "zip" else "tar.gz"
        val assetPattern = Regex("""^frp_[^_]+_${Regex.escape(platformKey)}\.${Regex.escape(ext)}$""")
        val releasesJson = JSONArray(getText(FRP_RELEASES_API, GITHUB_HEADERS))

        var preferredUrl: String? = null
        var fallbackUrl: String? = null
        var pickedName = "frpc.$ext"
        val targetMinor = FreeFrpRelay.FRPS_VERSION.substringBeforeLast('.')

        for (i in 0 until releasesJson.length()) {
            val rel = releasesJson.getJSONObject(i)
            if (rel.optBoolean("prerelease", false) || rel.optBoolean("draft", false)) continue
            val tag = rel.optString("tag_name").removePrefix("v")
            val assets = rel.optJSONArray("assets") ?: continue
            for (j in 0 until assets.length()) {
                val asset = assets.getJSONObject(j)
                val name = asset.optString("name")
                if (!assetPattern.matches(name)) continue
                val url = asset.optString("browser_download_url")
                if (url.isBlank()) continue
                if (fallbackUrl == null) {
                    fallbackUrl = url
                    pickedName = name
                }
                if (tag.startsWith("$targetMinor.")) {
                    preferredUrl = url
                    pickedName = name
                    break
                }
            }
            if (preferredUrl != null) break
        }

        val url = preferredUrl ?: fallbackUrl
            ?: throw IOException("No fatedier/frp release archive found for $platformKey.")

        val archive = File(paths.runtimesDir, "frpc.download.$ext")
        paths.runtimesDir.mkdirs()
        try {
            downloadFile(url, archive, pickedName, onProgress)
            val staging = File(paths.runtimesDir, "frpc.staging")
            staging.deleteRecursively()
            staging.mkdirs()
            if (ext == "zip") {
                extractZip(archive, staging)
            } else {
                extractTarGz(archive, staging)
            }
            val expectedName = paths.frpBinary.name
            val found = staging.walkTopDown().firstOrNull { it.isFile && it.name.equals(expectedName, ignoreCase = true) }
                ?: throw IOException("frp archive did not contain $expectedName.")
            paths.frpDir.mkdirs()
            found.copyTo(paths.frpBinary, overwrite = true)
            if (paths.os != DesktopOs.WINDOWS) {
                paths.frpBinary.setExecutable(true, false)
            }
            staging.deleteRecursively()
            return paths.frpBinary
        } finally {
            archive.delete()
        }
    }

    private fun hasDotnet8Runtime(binary: File): Boolean = runCatching {
        val proc = ProcessBuilder(binary.absolutePath, "--list-runtimes")
            .redirectErrorStream(true)
            .start()
        val output = proc.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        proc.waitFor()
        output.lineSequence().any { it.trim().startsWith("Microsoft.NETCore.App 8.") }
    }.getOrDefault(false)

    private fun extractZip(archive: File, destDir: File) {
        ZipFile(archive).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (entry.isDirectory) continue
                val out = safeResolve(destDir, entry.name)
                out.parentFile?.mkdirs()
                zip.getInputStream(entry).use { input ->
                    FileOutputStream(out).use { output -> input.copyTo(output) }
                }
            }
        }
    }

    private fun extractTarGz(archive: File, destDir: File) {
        TarArchiveInputStream(GZIPInputStream(BufferedInputStream(FileInputStream(archive)))).use { tar ->
            while (true) {
                val entry = tar.nextEntry ?: break
                if (entry.isDirectory || entry.isSymbolicLink || entry.isLink) continue
                val out = safeResolve(destDir, entry.name)
                out.parentFile?.mkdirs()
                FileOutputStream(out).use { output -> tar.copyTo(output) }
                if ((entry.mode and 0b001_001_001) != 0) {
                    out.setExecutable(true, false)
                }
            }
        }
    }

    private fun safeResolve(destDir: File, rawEntryName: String): File {
        val clean = rawEntryName.replace('\\', '/').trimStart('/')
        val out = File(destDir, clean)
        val rootCanonical = destDir.canonicalPath + File.separator
        val outCanonical = out.canonicalPath
        if (!outCanonical.startsWith(rootCanonical)) {
            throw IOException("Blocked unsafe archive entry: $rawEntryName")
        }
        return out
    }

    private fun isLikelyUnixExecutable(path: String): Boolean {
        val name = path.substringAfterLast('/')
        return name == "TerrariaServer" ||
            name.startsWith("TerrariaServer.bin.") ||
            name.endsWith(".sh") ||
            name == "dotnet" ||
            name == "frpc"
    }

    private fun getText(urlStr: String, headers: Map<String, String> = emptyMap()): String {
        val conn = openHttp(urlStr, headers)
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("HTTP $code from $urlStr")
            return conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun downloadFile(
        urlStr: String,
        target: File,
        label: String,
        onProgress: (InstallProgress) -> Unit,
    ) {
        onProgress(InstallProgress(0L, 0L, label))
        val conn = openHttp(urlStr, emptyMap())
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("HTTP $code downloading $label")
            val total = conn.contentLengthLong.coerceAtLeast(0L)
            var done = 0L
            var lastReport = 0L
            val buf = ByteArray(32 * 1024)
            conn.inputStream.use { input ->
                FileOutputStream(target).use { output ->
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        output.write(buf, 0, read)
                        done += read
                        val now = System.currentTimeMillis()
                        if (now - lastReport >= 150L || (total > 0L && done >= total)) {
                            lastReport = now
                            onProgress(InstallProgress(done, total, label))
                        }
                    }
                }
            }
            onProgress(InstallProgress(done, if (total > 0L) total else done, label))
        } finally {
            conn.disconnect()
        }
    }

    private fun openHttp(urlStr: String, headers: Map<String, String>, redirectsLeft: Int = 5): HttpURLConnection {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = 15_000
            readTimeout = 45_000
            setRequestProperty("User-Agent", "tML-Pocket-Hoster-Desktop/1.0")
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        val code = conn.responseCode
        if (code in setOf(301, 302, 303, 307, 308) && redirectsLeft > 0) {
            val location = conn.getHeaderField("Location")
            conn.disconnect()
            if (!location.isNullOrBlank()) {
                val resolved = URL(URL(urlStr), location).toString()
                return openHttp(resolved, headers, redirectsLeft - 1)
            }
        }
        return conn
    }

    companion object {
        const val TML_LATEST_ZIP_URL =
            "https://github.com/tModLoader/tModLoader/releases/latest/download/tModLoader.zip"
        const val DOTNET_INDEX_URL =
            "https://builds.dotnet.microsoft.com/dotnet/release-metadata/releases-index.json"
        const val FRP_RELEASES_API =
            "https://api.github.com/repos/fatedier/frp/releases?per_page=20"
        private val GITHUB_HEADERS = mapOf(
            "Accept" to "application/vnd.github+json",
            "X-GitHub-Api-Version" to "2022-11-28",
        )
    }
}
