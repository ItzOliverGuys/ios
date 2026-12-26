package com.tml.pockethoster.desktop

import com.tml.pockethoster.ui.app.AppUpdateCheckResult
import com.tml.pockethoster.ui.app.AppUpdateInfo
import java.awt.Desktop
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Properties
import org.json.JSONArray
import org.json.JSONObject

data class DesktopBuildInfo(
    val packageVersion: String,
    val displayVersion: String,
    val repoSlug: String,
) {
    val label: String get() = "$displayVersion ($packageVersion)"
}

/**
 * Checks GitHub Releases for newer PC builds, downloads the matching Windows `.exe` or Linux `.deb`
 * installer into `<rootDir>/updates/`, and launches the in-place upgrade cleanly.
 */
class DesktopAppUpdater(
    private val paths: DesktopPaths,
    val buildInfo: DesktopBuildInfo = loadBuildInfo(),
) {
    fun checkForUpdate(): AppUpdateCheckResult = runCatching {
        val url = "https://api.github.com/repos/${buildInfo.repoSlug}/releases?per_page=10"
        val conn = openGet(url, acceptJson = true)
        val code = conn.responseCode
        val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
            ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
        conn.disconnect()
        if (code !in 200..299) {
            return AppUpdateCheckResult.Failed("GitHub returned HTTP $code while checking updates.")
        }
        parseReleasesResponse(body, buildInfo.packageVersion, paths.os)
    }.getOrElse { err ->
        AppUpdateCheckResult.Failed(err.message ?: "Could not reach GitHub Releases.")
    }

    /**
     * Downloads [update] atomically to `<rootDir>/updates/<assetName>` with progress callbacks,
     * then launches the installer. Calls [onReadyToExit] on Windows `.exe` so the running app
     * exits cleanly before the MSI/EXE upgrades files in-place.
     */
    fun downloadAndLaunchInstaller(
        update: AppUpdateInfo,
        onProgress: (Long, Long) -> Unit,
        onReadyToExit: () -> Unit,
    ): String? = runCatching {
        val dir = paths.updatesDir.apply { mkdirs() }
        val safeName = File(update.assetName).name.ifBlank { "tML-Pocket-Hoster-update.bin" }
        val target = File(dir, safeName)
        val part = File(dir, "$safeName.part")

        try {
            val conn = openGet(update.downloadUrl, acceptJson = false)
            val code = conn.responseCode
            if (code !in 200..299) {
                conn.disconnect()
                return "Download failed (HTTP $code)."
            }
            val total = conn.contentLengthLong.takeIf { it > 0L } ?: update.sizeBytes
            conn.inputStream.use { input ->
                FileOutputStream(part).use { out ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    var lastEmit = 0L
                    while (true) {
                        val read = input.read(buf)
                        if (read < 0) break
                        out.write(buf, 0, read)
                        done += read
                        val now = System.currentTimeMillis()
                        if (now - lastEmit >= 120L) {
                            onProgress(done, total)
                            lastEmit = now
                        }
                    }
                    onProgress(done, total.coerceAtLeast(done))
                }
            }
            conn.disconnect()
            if (target.exists()) target.delete()
            if (!part.renameTo(target)) {
                part.copyTo(target, overwrite = true)
                part.delete()
            }
        } catch (t: Throwable) {
            part.delete()
            throw t
        }

        launchDownloadedFile(target, paths.os, onReadyToExit)
    }.getOrElse { err ->
        err.message ?: "Update download failed."
    }

    private fun launchDownloadedFile(file: File, os: DesktopOs, onReadyToExit: () -> Unit): String? {
        return when (os) {
            DesktopOs.WINDOWS -> {
                if (file.name.endsWith(".exe", ignoreCase = true)) {
                    // Launch the Windows upgrade installer detached, then exit this app so MSI can replace files cleanly.
                    ProcessBuilder("cmd", "/c", "start", "", file.absolutePath)
                        .directory(file.parentFile)
                        .start()
                    onReadyToExit()
                    null
                } else {
                    if (Desktop.isDesktopSupported()) {
                        Desktop.getDesktop().open(file.parentFile)
                    }
                    "Downloaded ${file.name}. Extract it over your portable folder to finish updating."
                }
            }
            DesktopOs.LINUX -> {
                runCatching { ProcessBuilder("xdg-open", file.absolutePath).start() }
                    .onFailure { runCatching { ProcessBuilder("xdg-open", file.parentFile.absolutePath).start() } }
                "Downloaded ${file.name} to ${file.parentFile.absolutePath}. Install it with your package manager (or `sudo apt install ./${file.name}`)."
            }
            DesktopOs.MACOS -> {
                runCatching { ProcessBuilder("open", file.parentFile.absolutePath).start() }
                "Downloaded ${file.name} to ${file.parentFile.absolutePath}."
            }
        }
    }

    private fun openGet(urlStr: String, acceptJson: Boolean): HttpURLConnection {
        var current = urlStr
        repeat(5) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = 15_000
                readTimeout = if (acceptJson) 15_000 else 120_000
                setRequestProperty("User-Agent", "tML-Pocket-Hoster-Desktop/${buildInfo.packageVersion}")
                if (acceptJson) {
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
                }
            }
            val code = conn.responseCode
            if (code in setOf(301, 302, 303, 307, 308)) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank()) return conn
                current = URL(URL(current), loc).toString()
            } else {
                return conn
            }
        }
        throw IllegalStateException("Too many redirects while contacting update server.")
    }

    companion object {
        private val VERSION_REGEX = Regex("""(\d+(?:\.\d+){1,3})""")

        fun loadBuildInfo(): DesktopBuildInfo {
            val props = Properties()
            runCatching {
                DesktopAppUpdater::class.java.getResourceAsStream("/desktop-build-info.properties")?.use {
                    props.load(it)
                }
            }
            return DesktopBuildInfo(
                packageVersion = props.getProperty("packageVersion", "1.14.5").trim().ifEmpty { "1.14.5" },
                displayVersion = props.getProperty("displayVersion", "v0.14.5").trim().ifEmpty { "v0.14.5" },
                repoSlug = props.getProperty("repoSlug", "KinglessCrown/tML-Pocket-Hoster").trim().ifEmpty { "KinglessCrown/tML-Pocket-Hoster" },
            )
        }

        /** Extracts the leading dotted numeric tuple (e.g. `pc-v1.14.42` -> `[1, 14, 42]`). */
        fun parseVersionTuple(raw: String): List<Int> {
            val match = VERSION_REGEX.find(raw) ?: return emptyList()
            return match.groupValues[1].split('.').mapNotNull { it.toIntOrNull() }
        }

        /** Returns true when [candidate] is strictly newer than [current]. */
        fun isNewerVersion(candidate: String, current: String): Boolean {
            val a = parseVersionTuple(candidate)
            val b = parseVersionTuple(current)
            if (a.isEmpty() || b.isEmpty()) return false
            val len = maxOf(a.size, b.size)
            for (i in 0 until len) {
                val av = a.getOrElse(i) { 0 }
                val bv = b.getOrElse(i) { 0 }
                if (av != bv) return av > bv
            }
            return false
        }

        /** Picks the best matching installer asset for [os] from a GitHub release's `assets` JSON array. */
        fun selectAssetForOs(assets: JSONArray, os: DesktopOs): JSONObject? {
            val list = (0 until assets.length()).mapNotNull { assets.optJSONObject(it) }
            val preferredSuffixes = when (os) {
                DesktopOs.WINDOWS -> listOf(".exe", "windows-x64-portable.zip", ".zip")
                DesktopOs.LINUX -> listOf(".deb", "linux-x64-portable.tar.gz", ".tar.gz")
                DesktopOs.MACOS -> listOf(".dmg", ".pkg", ".zip")
            }
            for (suffix in preferredSuffixes) {
                val found = list.firstOrNull { obj ->
                    val name = obj.optString("name").lowercase()
                    val url = obj.optString("browser_download_url")
                    name.endsWith(suffix) && url.isNotBlank()
                }
                if (found != null) return found
            }
            return null
        }

        /** Pure parser for GitHub `/releases` JSON array — unit-tested directly without network calls. */
        fun parseReleasesResponse(
            jsonText: String,
            currentPackageVersion: String,
            os: DesktopOs,
        ): AppUpdateCheckResult {
            val arr = JSONArray(jsonText)
            for (i in 0 until arr.length()) {
                val rel = arr.optJSONObject(i) ?: continue
                if (rel.optBoolean("draft", false)) continue
                val assets = rel.optJSONArray("assets") ?: continue
                val asset = selectAssetForOs(assets, os) ?: continue

                val tag = rel.optString("tag_name").trim()
                val title = rel.optString("name").trim().ifBlank { tag }
                val candidatePkgVer = VERSION_REGEX.find(tag)?.groupValues?.get(1)
                    ?: VERSION_REGEX.find(asset.optString("name"))?.groupValues?.get(1)
                    ?: continue

                if (isNewerVersion(candidatePkgVer, currentPackageVersion)) {
                    return AppUpdateCheckResult.UpdateAvailable(
                        AppUpdateInfo(
                            versionLabel = title,
                            packageVersion = candidatePkgVer,
                            releaseNotes = rel.optString("body").trim(),
                            assetName = asset.optString("name"),
                            downloadUrl = asset.optString("browser_download_url"),
                            releaseUrl = rel.optString("html_url"),
                            sizeBytes = asset.optLong("size", 0L),
                        ),
                    )
                }
                return AppUpdateCheckResult.UpToDate(currentPackageVersion)
            }
            return AppUpdateCheckResult.UpToDate(currentPackageVersion)
        }
    }
}
