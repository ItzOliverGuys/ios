package com.tml.pockethoster.runtime

import java.io.File

/**
 * JNI wrapper for `libpockethoster_coreclr.so` (headless Android CoreCLR host).
 *
 * Always run [runAssembly] inside an isolated process (`:server` or `:workshop`) so CoreCLR's
 * process-wide lifetime and `Environment.Exit()` calls cannot terminate the UI process.
 */
object CoreClrNativeHost {
    @Volatile
    private var loaded: Boolean = false

    @Volatile
    private var lastLoadError: String? = null

    fun ensureLoaded(): Boolean {
        if (loaded) return true
        synchronized(this) {
            if (loaded) return true
            return try {
                System.loadLibrary("pockethoster_coreclr")
                loaded = true
                lastLoadError = null
                true
            } catch (error: UnsatisfiedLinkError) {
                lastLoadError = error.message ?: "UnsatisfiedLinkError loading libpockethoster_coreclr.so"
                false
            }
        }
    }

    fun loadError(): String? = lastLoadError

    fun probeRuntime(coreClrDir: String): String? {
        if (!ensureLoaded()) return lastLoadError ?: "Native host library unavailable"
        return nativeProbeRuntime(coreClrDir)
    }

    fun buildTpaList(bclDir: File, appDir: File, appFirst: Boolean = false): String {
        val bySimpleName = LinkedHashMap<String, String>()

        fun addDllsFrom(dir: File, recursive: Boolean) {
            if (!dir.isDirectory) return
            val sequence = if (recursive) dir.walkTopDown() else (dir.listFiles()?.asSequence() ?: emptySequence())
            sequence
                .filter { it.isFile && it.name.endsWith(".dll", ignoreCase = true) }
                .sortedBy { it.absolutePath }
                .forEach { file ->
                    val key = file.name.lowercase()
                    if (!bySimpleName.containsKey(key)) {
                        bySimpleName[key] = file.absolutePath
                    }
                }
        }

        if (appFirst) {
            addDllsFrom(appDir, recursive = false)
            addDllsFrom(bclDir, recursive = false)
            addDllsFrom(File(appDir, "Libraries"), recursive = true)
        } else {
            addDllsFrom(bclDir, recursive = false)
            addDllsFrom(appDir, recursive = false)
            addDllsFrom(File(appDir, "Libraries"), recursive = true)
        }

        return bySimpleName.values.joinToString(File.pathSeparator)
    }

    fun runAssembly(
        coreClrDir: File,
        nativeLibDir: File,
        workingDir: File,
        entryAssembly: File,
        bclDir: File,
        tmlInstallDir: File,
        args: List<String>,
        is32BitRuntime: Boolean,
        gcHeapHardLimitHex: String? = null,
        invariantGlobalization: Boolean = true,
        appFirstTpa: Boolean = false,
        callback: CoreClrOutputCallback,
    ): Int {
        if (!ensureLoaded()) {
            callback.onOutputLine("[CoreCLR] ${lastLoadError ?: "Failed to load native host"}", true)
            return -1
        }

        val tpa = buildTpaList(bclDir, tmlInstallDir, appFirst = appFirstTpa)
        val appPaths = listOf(
            tmlInstallDir.absolutePath,
            bclDir.absolutePath,
            workingDir.absolutePath,
        ).distinct().joinToString(File.pathSeparator)

        val nativeSearchDirs = buildList {
            add(coreClrDir.absolutePath)
            if (nativeLibDir.absolutePath != coreClrDir.absolutePath) {
                add(nativeLibDir.absolutePath)
            }
            add(tmlInstallDir.absolutePath)
            val tmlNativeDir = File(tmlInstallDir, "Libraries/Native/Linux")
            if (tmlNativeDir.isDirectory) add(tmlNativeDir.absolutePath)
        }.joinToString(File.pathSeparator)

        val props = linkedMapOf(
            "TRUSTED_PLATFORM_ASSEMBLIES" to tpa,
            "APP_PATHS" to appPaths,
            "APP_NI_PATHS" to appPaths,
            "APP_CONTEXT_BASE_DIRECTORY" to (tmlInstallDir.absolutePath + File.separator),
            "NATIVE_DLL_SEARCH_DIRECTORIES" to nativeSearchDirs,
            "System.GC.Server" to if (is32BitRuntime) "false" else "true",
            "System.GC.Concurrent" to "true",
            "System.Globalization.Invariant" to if (invariantGlobalization) "true" else "false",
        )

        val tmpDir = File(workingDir, "tmp").apply { mkdirs() }
        val env = linkedMapOf(
            "HOME" to workingDir.absolutePath,
            "TMPDIR" to tmpDir.absolutePath,
            "TERM" to "dumb",
            "TML_DEDICATED_SERVER" to "1",
            "DOTNET_EnableWriteXorExecute" to "0",
            "DOTNET_CLI_TELEMETRY_OPTOUT" to "1",
            "DOTNET_ROLL_FORWARD" to "Major",
            "DOTNET_ROLL_FORWARD_ON_NO_CANDIDATE_FX" to "2",
            "DOTNET_SYSTEM_GLOBALIZATION_INVARIANT" to if (invariantGlobalization) "1" else "0",
            "DOTNET_SYSTEM_GLOBALIZATION_PREDEFINED_CULTURES_ONLY" to "0",
            "DOTNET_Thread_DefaultStackSize" to "100000",
            "DOTNET_GCConserveMemory" to "5",
        )

        if (!gcHeapHardLimitHex.isNullOrBlank()) {
            env["DOTNET_GCHeapHardLimit"] = gcHeapHardLimitHex
        }

        if (is32BitRuntime) {
            env["DOTNET_TieredCompilation"] = "0"
            env["COMPlus_TieredCompilation"] = "0"
            env["DOTNET_GCHeapHardLimitPercent"] = "65"
        }

        return nativeRunAssembly(
            nativeLibDir = coreClrDir.absolutePath,
            workingDir = workingDir.absolutePath,
            assemblyPath = entryAssembly.absolutePath,
            args = args.toTypedArray(),
            propKeys = props.keys.toTypedArray(),
            propValues = props.values.toTypedArray(),
            envKeys = env.keys.toTypedArray(),
            envValues = env.values.toTypedArray(),
            callback = callback,
        )
    }

    fun sendStdinLine(line: String): Boolean {
        if (!loaded) return false
        return nativeWriteStdinLine(line)
    }

    fun closeStdin() {
        if (loaded) {
            nativeCloseStdin()
        }
    }

    @JvmStatic
    private external fun nativeProbeRuntime(nativeLibDir: String): String?

    @JvmStatic
    private external fun nativeRunAssembly(
        nativeLibDir: String,
        workingDir: String,
        assemblyPath: String,
        args: Array<String>,
        propKeys: Array<String>,
        propValues: Array<String>,
        envKeys: Array<String>,
        envValues: Array<String>,
        callback: CoreClrOutputCallback,
    ): Int

    @JvmStatic
    private external fun nativeWriteStdinLine(line: String): Boolean

    @JvmStatic
    private external fun nativeCloseStdin()
}
