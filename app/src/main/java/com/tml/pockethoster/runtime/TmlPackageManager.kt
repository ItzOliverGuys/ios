package com.tml.pockethoster.runtime

import android.content.Context
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Properties
import java.util.zip.ZipInputStream
import org.json.JSONArray

data class InstalledTmlVersion(
    val versionTag: String,
    val installDir: File,
    val entryDll: File,
    val fromInstallationsManager: Boolean = false,
)

data class RemoteTmlRelease(
    val tagName: String,
    val name: String,
    val downloadUrl: String,
    val sizeBytes: Long,
)

/**
 * Discovers tModLoader dedicated server packages from BOTH:
 * 1. Oliver's Installations manager (`<filesDir>/software/tmodloader/<version>/`)
 * 2. CoreCLR runtime packages (`<filesDir>/runtime/tmodloader/<version>/`)
 *
 * Also handles bundled CoreCLR BCL extraction and direct ZIP / GitHub installation.
 */
class TmlPackageManager(private val context: Context) {
    private val installationsTmlRoot = File(context.filesDir, "software/tmodloader")
    private val runtimeTmlRoot = File(context.filesDir, "runtime/tmodloader")

    fun ensureBclExtracted(abi: String, expectedVersion: String): File {
        val targetDir = RuntimeEnvironment.bclDir(context.filesDir, abi)
        val markerFile = File(targetDir, ".version")
        val coreLib = File(targetDir, "System.Private.CoreLib.dll")

        if (coreLib.isFile && markerFile.isFile && markerFile.readText().trim() == expectedVersion) {
            return targetDir
        }

        val assetPath = RuntimeEnvironment.bclAssetPath(abi)
        val tempDir = File(targetDir.parentFile, "bcl.extracting").apply {
            deleteRecursively()
            mkdirs()
        }

        try {
            context.assets.open(assetPath).use { assetStream ->
                extractZipSafely(assetStream, tempDir)
            }
            if (!File(tempDir, "System.Private.CoreLib.dll").isFile) {
                throw IOException("Bundled BCL archive is missing System.Private.CoreLib.dll")
            }
            File(tempDir, ".version").writeText(expectedVersion)
            targetDir.deleteRecursively()
            if (!tempDir.renameTo(targetDir)) {
                tempDir.copyRecursively(targetDir, overwrite = true)
                tempDir.deleteRecursively()
            }
            return targetDir
        } catch (error: Exception) {
            tempDir.deleteRecursively()
            throw if (error is IOException) error else IOException("Failed to extract CoreCLR BCL", error)
        }
    }

    fun listInstalledTmlVersions(): List<InstalledTmlVersion> {
        val found = linkedMapOf<String, InstalledTmlVersion>()

        fun scanRoot(root: File, fromInstallations: Boolean) {
            val dirs = root.listFiles() ?: return
            dirs.asSequence()
                .filter { it.isDirectory }
                .sortedByDescending { it.name }
                .forEach { dir ->
                    val dll = findEntryDll(dir) ?: return@forEach
                    val tag = dir.name
                    if (!found.containsKey(tag)) {
                        found[tag] = InstalledTmlVersion(
                            versionTag = tag,
                            installDir = dll.parentFile ?: dir,
                            entryDll = dll,
                            fromInstallationsManager = fromInstallations,
                        )
                    }
                }
        }

        // Prefer versions installed via Oliver's Installations screen first, then runtime/tmodloader
        scanRoot(installationsTmlRoot, fromInstallations = true)
        scanRoot(runtimeTmlRoot, fromInstallations = false)
        return found.values.sortedByDescending { it.versionTag }
    }

    private fun findEntryDll(dir: File): File? {
        val direct = File(dir, "tModLoader.dll")
        if (direct.isFile) return direct
        return dir.walkTopDown()
            .maxDepth(3)
            .firstOrNull { it.isFile && it.name == "tModLoader.dll" }
    }

    fun resolveTmlVersion(preferredTag: String?): InstalledTmlVersion? {
        val installed = listInstalledTmlVersions()
        if (installed.isEmpty()) return null
        if (!preferredTag.isNullOrBlank()) {
            val clean = preferredTag.trim()
            installed.firstOrNull {
                it.versionTag.equals(clean, ignoreCase = true) ||
                    it.versionTag.removePrefix("v").equals(clean.removePrefix("v"), ignoreCase = true)
            }?.let { return it }
        }
        return installed.first()
    }

    fun deleteInstalledTmlVersion(versionTag: String): Boolean {
        val dir = File(runtimeTmlRoot, sanitizeTag(versionTag))
        return dir.exists() && dir.deleteRecursively()
    }

    fun fetchRemoteTmlReleases(limit: Int = 8): List<RemoteTmlRelease> {
        val url = URL("https://api.github.com/repos/tModLoader/tModLoader/releases?per_page=$limit")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "tML-Pocket-Hoster/0.5")
        }

        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IOException("GitHub API returned HTTP $code")
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val array = JSONArray(body)
            val releases = mutableListOf<RemoteTmlRelease>()

            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                if (obj.optBoolean("draft", false)) continue
                val tag = obj.optString("tag_name").trim()
                if (tag.isEmpty()) continue
                val title = obj.optString("name").ifBlank { tag }
                val assets = obj.optJSONArray("assets") ?: continue

                var zipUrl: String? = null
                var zipSize = 0L
                for (a in 0 until assets.length()) {
                    val asset = assets.getJSONObject(a)
                    val assetName = asset.optString("name")
                    if (assetName.equals("tModLoader.zip", ignoreCase = true)) {
                        zipUrl = asset.optString("browser_download_url")
                        zipSize = asset.optLong("size", 0L)
                        break
                    }
                }
                if (!zipUrl.isNullOrBlank()) {
                    releases += RemoteTmlRelease(
                        tagName = tag,
                        name = title,
                        downloadUrl = zipUrl,
                        sizeBytes = zipSize,
                    )
                }
            }
            return releases
        } finally {
            conn.disconnect()
        }
    }

    fun downloadAndInstallRelease(
        release: RemoteTmlRelease,
        onProgress: (Float, String) -> Unit,
    ): InstalledTmlVersion {
        val tempZip = File(context.cacheDir, "tml-${sanitizeTag(release.tagName)}.zip.part")
        val conn = (URL(release.downloadUrl).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 20_000
            readTimeout = 30_000
            setRequestProperty("User-Agent", "tML-Pocket-Hoster/0.5")
        }

        try {
            onProgress(0.02f, "Connecting to GitHub...")
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IOException("Download failed with HTTP $code")
            }
            val total = conn.contentLengthLong.takeIf { it > 0L } ?: release.sizeBytes
            var downloaded = 0L

            conn.inputStream.use { input ->
                FileOutputStream(tempZip).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        if (total > 0L) {
                            val ratio = (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                            onProgress(ratio * 0.75f, "Downloading ${release.tagName} (${(ratio * 100).toInt()}%)")
                        }
                    }
                }
            }

            onProgress(0.80f, "Extracting ${release.tagName}...")
            return tempZip.inputStream().use { stream ->
                installTmlFromZipStream(release.tagName, stream)
            }.also {
                onProgress(1f, "Installed ${it.versionTag}")
            }
        } finally {
            conn.disconnect()
            tempZip.delete()
        }
    }

    fun installTmlFromZipStream(versionTag: String, inputStream: InputStream): InstalledTmlVersion {
        val cleanTag = sanitizeTag(versionTag.ifBlank { "imported-${System.currentTimeMillis()}" })
        runtimeTmlRoot.mkdirs()
        val stagingDir = File(runtimeTmlRoot, "$cleanTag.staging").apply {
            deleteRecursively()
            mkdirs()
        }
        val finalDir = File(runtimeTmlRoot, cleanTag)

        try {
            extractZipSafely(inputStream, stagingDir)

            val dllDirect = File(stagingDir, "tModLoader.dll")
            val resolvedRoot = if (dllDirect.isFile) {
                stagingDir
            } else {
                stagingDir.walkTopDown()
                    .maxDepth(3)
                    .firstOrNull { it.isFile && it.name == "tModLoader.dll" }
                    ?.parentFile
                    ?: throw IOException("Archive does not contain tModLoader.dll")
            }

            finalDir.deleteRecursively()
            if (resolvedRoot == stagingDir) {
                if (!stagingDir.renameTo(finalDir)) {
                    stagingDir.copyRecursively(finalDir, overwrite = true)
                    stagingDir.deleteRecursively()
                }
            } else {
                resolvedRoot.copyRecursively(finalDir, overwrite = true)
                stagingDir.deleteRecursively()
            }

            val entryDll = File(finalDir, "tModLoader.dll")
            if (!entryDll.isFile) {
                throw IOException("tModLoader.dll missing after installation")
            }

            val props = Properties().apply {
                setProperty("versionTag", cleanTag)
                setProperty("installedAt", System.currentTimeMillis().toString())
            }
            File(finalDir, ".tml-install.properties").outputStream().use { props.store(it, null) }

            return InstalledTmlVersion(cleanTag, finalDir, entryDll, fromInstallationsManager = false)
        } catch (error: Exception) {
            stagingDir.deleteRecursively()
            throw if (error is IOException) error else IOException("Failed to install tModLoader archive", error)
        }
    }

    private fun extractZipSafely(inputStream: InputStream, destDir: File) {
        val canonicalDest = destDir.canonicalFile
        ZipInputStream(BufferedInputStream(inputStream)).use { zis ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val entry = zis.nextEntry ?: break
                val targetFile = File(canonicalDest, entry.name).canonicalFile
                if (!targetFile.path.startsWith(canonicalDest.path + File.separator) &&
                    targetFile != canonicalDest
                ) {
                    throw IOException("Blocked unsafe ZIP path: ${entry.name}")
                }
                if (entry.isDirectory) {
                    targetFile.mkdirs()
                } else {
                    targetFile.parentFile?.mkdirs()
                    FileOutputStream(targetFile).use { fos ->
                        while (true) {
                            val read = zis.read(buffer)
                            if (read < 0) break
                            fos.write(buffer, 0, read)
                        }
                    }
                }
                zis.closeEntry()
            }
        }
    }

    private fun sanitizeTag(raw: String): String =
        raw.trim().replace(Regex("[^A-Za-z0-9._-]"), "_").take(64).ifEmpty { "custom" }
}
