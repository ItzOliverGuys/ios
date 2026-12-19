package com.tml.pockethoster.runtime

import android.content.Context
import android.os.Build
import com.tml.pockethoster.BuildConfig
import java.io.File

enum class CoreClrSource {
    NONE,
    DOWNLOADED,
    BUNDLED,
}

data class DeviceAbiInfo(
    val primaryAbi: String,
    val is64BitDevice: Boolean,
    val is32BitOnly: Boolean,
    val activeRuntimeAbi: String,
    val expectedDotNetVersion: String,
)

data class CoreClrRuntimeStatus(
    val abiInfo: DeviceAbiInfo,
    val source: CoreClrSource,
    val nativeHostLoaded: Boolean,
    val coreClrDir: File?,
    val bclDir: File?,
    val installedVersion: String?,
    val probeError: String?,
    val bclAssetBundled: Boolean,
) {
    val libCoreClrPresent: Boolean
        get() = coreClrDir?.let { File(it, "libcoreclr.so").isFile } == true

    val bclReady: Boolean
        get() = bclDir?.let { File(it, "System.Private.CoreLib.dll").isFile } == true

    /** True when the runtime files are on disk (downloaded or bundled), whether or not they load. */
    val runtimeFilesDetected: Boolean
        get() = source != CoreClrSource.NONE

    val isCoreClrReady: Boolean
        get() = nativeHostLoaded && libCoreClrPresent && probeError == null && (bclReady || bclAssetBundled)
}

object RuntimeEnvironment {
    const val ABI_ARM64 = "arm64-v8a"
    const val ABI_ARM32 = "armeabi-v7a"

    fun inspectDeviceAbi(
        supported64BitAbis: Array<String> = Build.SUPPORTED_64_BIT_ABIS,
        supported32BitAbis: Array<String> = Build.SUPPORTED_32_BIT_ABIS,
        nativeLibDir: File? = null,
    ): DeviceAbiInfo {
        val is64Bit = supported64BitAbis.isNotEmpty()
        val is32BitOnly = !is64Bit
        val primaryAbi = supported64BitAbis.firstOrNull()
            ?: supported32BitAbis.firstOrNull()
            ?: ABI_ARM32

        val activeAbi = when {
            nativeLibDir?.absolutePath?.contains("arm64") == true -> ABI_ARM64
            nativeLibDir?.absolutePath?.contains("arm") == true &&
                nativeLibDir.absolutePath.contains("arm64").not() -> ABI_ARM32
            BuildConfig.TARGET_ABI == ABI_ARM32 -> ABI_ARM32
            is32BitOnly -> ABI_ARM32
            else -> ABI_ARM64
        }

        val expectedVersion = if (activeAbi == ABI_ARM32) {
            BuildConfig.CORECLR_VERSION_ARM32
        } else {
            BuildConfig.CORECLR_VERSION_ARM64
        }

        return DeviceAbiInfo(
            primaryAbi = primaryAbi,
            is64BitDevice = is64Bit,
            is32BitOnly = is32BitOnly,
            activeRuntimeAbi = activeAbi,
            expectedDotNetVersion = expectedVersion,
        )
    }

    fun bclDir(filesDir: File, abi: String): File =
        File(filesDir, "runtime/coreclr/$abi/bcl")

    fun bclAssetPath(abi: String): String =
        "coreclr/$abi/bcl.zip"

    fun downloadedRuntimeRoot(filesDir: File, abi: String): File =
        File(filesDir, "runtime/coreclr/$abi/installed")

    /** The runtime version this build is pinned to for [abi] (.NET 10 on arm64). */
    fun pinnedVersion(abi: String): String =
        if (abi == ABI_ARM32) BuildConfig.CORECLR_VERSION_ARM32 else BuildConfig.CORECLR_VERSION_ARM64

    /**
     * The complete downloaded runtime of the pinned major for [abi], if any. Runtimes of other
     * majors (for example a .NET 11 runtime installed earlier) are left on disk and ignored.
     */
    fun findDownloadedRuntimeDir(
        filesDir: File,
        abi: String,
        pinnedVersion: String = pinnedVersion(abi),
    ): Pair<String, File>? {
        val root = downloadedRuntimeRoot(filesDir, abi)
        val complete = root.listFiles()
            ?.filter { it.isDirectory && File(it, "libcoreclr.so").isFile && File(it, "System.Private.CoreLib.dll").isFile }
            ?.associateBy { it.name }
            .orEmpty()
        val chosen = CoreClrVersionPolicy.selectRuntimeVersion(complete.keys, pinnedVersion) ?: return null
        return chosen to complete.getValue(chosen)
    }

    fun inspectCoreClrStatus(context: Context): CoreClrRuntimeStatus {
        val nativeDir = File(context.applicationInfo.nativeLibraryDir)
        val abiInfo = inspectDeviceAbi(nativeLibDir = nativeDir)
        val nativeLoaded = CoreClrNativeHost.ensureLoaded()

        // 1. Prefer on-demand downloaded runtime inside filesDir (slim APK path, like tML-Pocket-Launcher)
        val downloaded = findDownloadedRuntimeDir(context.filesDir, abiInfo.activeRuntimeAbi)
        if (downloaded != null) {
            val (ver, dir) = downloaded
            AndroidCryptoSupport.hardenNativePermissions(dir)
            val probeError = if (!nativeLoaded) {
                CoreClrNativeHost.loadError() ?: "libpockethoster_coreclr.so failed to load"
            } else {
                CoreClrNativeHost.probeRuntime(dir.absolutePath)
            }
            return CoreClrRuntimeStatus(
                abiInfo = abiInfo.copy(expectedDotNetVersion = ver),
                source = CoreClrSource.DOWNLOADED,
                nativeHostLoaded = nativeLoaded,
                coreClrDir = dir,
                bclDir = dir,
                installedVersion = ver,
                probeError = probeError,
                bclAssetBundled = false,
            )
        }

        // 2. Fallback to APK-bundled runtime (when built with -PbundleCoreClr=true)
        val bundledLib = File(nativeDir, "libcoreclr.so").isFile
        val bclAssetExists = runCatching {
            context.assets.open(bclAssetPath(abiInfo.activeRuntimeAbi)).close()
            true
        }.getOrDefault(false)
        val extractedBclDir = bclDir(context.filesDir, abiInfo.activeRuntimeAbi)

        if (bundledLib) {
            val probeError = if (!nativeLoaded) {
                CoreClrNativeHost.loadError() ?: "libpockethoster_coreclr.so failed to load"
            } else {
                CoreClrNativeHost.probeRuntime(nativeDir.absolutePath)
            }
            return CoreClrRuntimeStatus(
                abiInfo = abiInfo,
                source = CoreClrSource.BUNDLED,
                nativeHostLoaded = nativeLoaded,
                coreClrDir = nativeDir,
                bclDir = extractedBclDir,
                installedVersion = abiInfo.expectedDotNetVersion,
                probeError = probeError,
                bclAssetBundled = bclAssetExists,
            )
        }

        return CoreClrRuntimeStatus(
            abiInfo = abiInfo,
            source = CoreClrSource.NONE,
            nativeHostLoaded = nativeLoaded,
            coreClrDir = null,
            bclDir = null,
            installedVersion = null,
            probeError = if (!nativeLoaded) {
                CoreClrNativeHost.loadError() ?: "libpockethoster_coreclr.so failed to load"
            } else {
                "Android CoreCLR is not downloaded yet. Install it from the Install required components prompt."
            },
            bclAssetBundled = false,
        )
    }
}
