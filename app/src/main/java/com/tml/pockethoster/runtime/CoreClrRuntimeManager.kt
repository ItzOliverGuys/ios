package com.tml.pockethoster.runtime

import android.content.Context
import com.tml.pockethoster.BuildConfig
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Properties
import java.util.zip.ZipInputStream

data class CoreClrDownloadOption(
    val label: String,
    val abi: String,
    val rid: String,
    val version: String,
    /** Exact number of bytes the download fetches, or null when it is not known ahead of time. */
    val downloadSizeBytes: Long?,
)

/**
 * Downloads and installs official Microsoft Android CoreCLR runtime packs on demand
 * into `<filesDir>/runtime/coreclr/<abi>/installed/<version>/` so the APK stays slim.
 *
 * The runtime is pinned: on arm64 the app always uses the .NET 10 runtime pack
 * ([BuildConfig.CORECLR_VERSION_ARM64], 10.0.16 by default). On 10.0.16 it uses HTTP byte-range
 * downloads to skip ~150 MB of static libraries and fetch only the 32,518,144 bytes it needs.
 * Microsoft publishes no .NET 10 CoreCLR pack for 32-bit ARM (`android-arm` starts at 11.0), so
 * 32-bit devices keep using [BuildConfig.CORECLR_VERSION_ARM32].
 */
class CoreClrRuntimeManager(private val context: Context) {
    /** The single runtime this build installs for [abi]. */
    fun pinnedOption(abi: String): CoreClrDownloadOption = pinnedOptionFor(abi)

    companion object {
        val SKIP_DEBUG_NATIVE = setOf("libmscordaccore.so", "libmscordbi.so")

        /** The version whose byte ranges below were measured. */
        const val RANGED_ARM64_VERSION = "10.0.16"

        // Exact local ZIP record ranges in Microsoft.NETCore.App.Runtime.android-arm64 10.0.16
        // excluding ~150 MB of unused static .a libraries (matches tML-Pocket-Launcher).
        val NET10_ARM64_RANGES = listOf(
            1_057_096L..5_039_805L,
            157_485_606L..159_223_006L,
            160_062_337L..186_846_170L,
            189_895_739L..189_909_937L,
        )

        fun rangedDownloadBytes(): Long = NET10_ARM64_RANGES.sumOf { it.last - it.first + 1L }

        fun usesRanges(rid: String, version: String): Boolean =
            rid == "android-arm64" && version == RANGED_ARM64_VERSION

        fun pinnedOptionFor(
            abi: String,
            arm64Version: String = BuildConfig.CORECLR_VERSION_ARM64,
            arm32Version: String = BuildConfig.CORECLR_VERSION_ARM32,
        ): CoreClrDownloadOption = if (abi == RuntimeEnvironment.ABI_ARM32) {
            CoreClrDownloadOption(
                label = ".NET $arm32Version (ARMv7 32-bit)",
                abi = RuntimeEnvironment.ABI_ARM32,
                rid = "android-arm",
                version = arm32Version,
                downloadSizeBytes = null,
            )
        } else {
            CoreClrDownloadOption(
                label = ".NET $arm64Version",
                abi = RuntimeEnvironment.ABI_ARM64,
                rid = "android-arm64",
                version = arm64Version,
                downloadSizeBytes = if (usesRanges("android-arm64", arm64Version)) rangedDownloadBytes() else null,
            )
        }
    }

    fun deleteDownloadedRuntime(abi: String): Boolean {
        val root = RuntimeEnvironment.downloadedRuntimeRoot(context.filesDir, abi)
        return root.exists() && root.deleteRecursively()
    }

    fun downloadAndInstall(
        option: CoreClrDownloadOption,
        onProgress: (Float, String) -> Unit,
    ): File {
        val pkgId = "microsoft.netcore.app.runtime.${option.rid}"
        val url = "https://api.nuget.org/v3-flatcontainer/$pkgId/${option.version}/$pkgId.${option.version}.nupkg"
        val cacheZip = File(context.cacheDir, "$pkgId.${option.version}.nupkg.part")

        try {
            if (usesRanges(option.rid, option.version)) {
                val rangeOk = runCatching {
                    downloadRangesToFile(url, NET10_ARM64_RANGES, cacheZip, onProgress)
                }.isSuccess
                if (!rangeOk) {
                    onProgress(0.02f, "Falling back to full NuGet package download...")
                    downloadFullFile(url, cacheZip, onProgress)
                }
            } else {
                downloadFullFile(url, cacheZip, onProgress)
            }

            onProgress(0.82f, "Extracting .NET ${option.version} CoreCLR (${option.abi})...")
            return cacheZip.inputStream().use { stream ->
                installFromNupkgStream(option.abi, option.rid, option.version, stream)
            }.also {
                onProgress(1f, "CoreCLR .NET ${option.version} installed & ready")
            }
        } finally {
            cacheZip.delete()
        }
    }

    fun installFromNupkgStream(
        abi: String,
        rid: String,
        version: String,
        inputStream: InputStream,
    ): File {
        val root = RuntimeEnvironment.downloadedRuntimeRoot(context.filesDir, abi).apply { mkdirs() }
        val staging = File(root, "$version.staging").apply {
            deleteRecursively()
            mkdirs()
        }
        val finalDir = File(root, version)

        val nativePrefix = "runtimes/$rid/native/"
        val libPrefix = "runtimes/$rid/lib/"
        var nativeCount = 0
        var dllCount = 0

        try {
            ZipInputStream(BufferedInputStream(inputStream)).use { zis ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val entry = zis.nextEntry ?: break
                    if (entry.isDirectory) {
                        zis.closeEntry()
                        continue
                    }
                    val name = entry.name
                    val fileName = name.substringAfterLast('/')
                    val isNativeSo = name.startsWith(nativePrefix) &&
                        fileName.startsWith("lib") &&
                        fileName.endsWith(".so") &&
                        fileName !in SKIP_DEBUG_NATIVE
                    val isManagedLib = name.startsWith(libPrefix) &&
                        (fileName.endsWith(".dll") || fileName.endsWith(".json"))

                    if (isNativeSo || isManagedLib) {
                        val outFile = File(staging, fileName)
                        FileOutputStream(outFile).use { fos ->
                            while (true) {
                                val read = zis.read(buffer)
                                if (read < 0) break
                                fos.write(buffer, 0, read)
                            }
                        }
                        if (isNativeSo) {
                            outFile.setExecutable(true, true)
                            nativeCount++
                        } else if (fileName.endsWith(".dll")) {
                            dllCount++
                        }
                    }
                    zis.closeEntry()
                }
            }

            if (!File(staging, "libcoreclr.so").isFile) {
                throw IOException("Package did not contain libcoreclr.so for $rid")
            }
            if (!File(staging, "System.Private.CoreLib.dll").isFile) {
                throw IOException("Package did not contain System.Private.CoreLib.dll for $rid")
            }

            val stamp = Properties().apply {
                setProperty("abi", abi)
                setProperty("rid", rid)
                setProperty("version", version)
                setProperty("nativeCount", nativeCount.toString())
                setProperty("dllCount", dllCount.toString())
                setProperty("installedAt", System.currentTimeMillis().toString())
            }
            File(staging, ".installed.properties").outputStream().use { stamp.store(it, null) }

            // Clean older builds of the same major so only the active runtime occupies disk space.
            // A runtime of another major (e.g. .NET 11 next to .NET 10) is left on disk, unused.
            root.listFiles()
                ?.filter { it.isDirectory && it != staging && CoreClrVersionPolicy.shouldRemoveOnInstall(it.name, version) }
                ?.forEach { it.deleteRecursively() }

            finalDir.deleteRecursively()
            if (!staging.renameTo(finalDir)) {
                staging.copyRecursively(finalDir, overwrite = true)
                staging.deleteRecursively()
            }
            // Install patched .NET 10 ARM64 crypto shim & enforce 0500 read+exec (Android 14+ DCL)
            if (abi == RuntimeEnvironment.ABI_ARM64 && version.startsWith("10.")) {
                runCatching {
                    val assetBytes = context.assets.open("runtime/arm64-v8a/libSystem.Security.Cryptography.Native.Android.so").use { it.readBytes() }
                    val cryptoTarget = File(finalDir, "libSystem.Security.Cryptography.Native.Android.so")
                    cryptoTarget.writeBytes(assetBytes)
                }
            }
            AndroidCryptoSupport.hardenNativePermissions(finalDir)

            return finalDir
        } catch (error: Exception) {
            staging.deleteRecursively()
            throw if (error is IOException) error else IOException("Failed to install CoreCLR package", error)
        }
    }

    private fun downloadRangesToFile(
        url: String,
        ranges: List<LongRange>,
        destFile: File,
        onProgress: (Float, String) -> Unit,
    ) {
        val totalBytes = ranges.sumOf { (it.last - it.first + 1L) }
        var downloaded = 0L
        FileOutputStream(destFile, false).use { output ->
            val buffer = ByteArray(64 * 1024)
            ranges.forEachIndexed { idx, range ->
                onProgress(
                    (downloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 0.78f),
                    "Downloading CoreCLR chunk ${idx + 1}/${ranges.size}...",
                )
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = true
                    connectTimeout = 20_000
                    readTimeout = 30_000
                    setRequestProperty("User-Agent", "tML-Pocket-Hoster/0.3")
                    setRequestProperty("Range", "bytes=${range.first}-${range.last}")
                }
                try {
                    val code = conn.responseCode
                    if (code != HttpURLConnection.HTTP_PARTIAL) {
                        throw IOException("Server did not honor byte-range request (HTTP $code)")
                    }
                    conn.inputStream.use { input ->
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            val ratio = (downloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                            val mbDone = downloaded / (1024.0 * 1024.0)
                            val mbTot = totalBytes / (1024.0 * 1024.0)
                            onProgress(
                                ratio * 0.80f,
                                String.format(java.util.Locale.US, "Downloading CoreCLR: %.1f / %.1f MB", mbDone, mbTot),
                            )
                        }
                    }
                } finally {
                    conn.disconnect()
                }
            }
        }
    }

    private fun downloadFullFile(
        url: String,
        destFile: File,
        onProgress: (Float, String) -> Unit,
    ) {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 20_000
            readTimeout = 30_000
            setRequestProperty("User-Agent", "tML-Pocket-Hoster/0.3")
        }
        try {
            onProgress(0.02f, "Connecting to NuGet...")
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IOException("NuGet returned HTTP $code")
            }
            val total = conn.contentLengthLong
            var downloaded = 0L
            conn.inputStream.use { input ->
                FileOutputStream(destFile, false).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        if (total > 0L) {
                            val ratio = (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                            val mbDone = downloaded / (1024.0 * 1024.0)
                            val mbTot = total / (1024.0 * 1024.0)
                            onProgress(
                                ratio * 0.80f,
                                String.format(java.util.Locale.US, "Downloading CoreCLR: %.1f / %.1f MB", mbDone, mbTot),
                            )
                        }
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
    }
}
