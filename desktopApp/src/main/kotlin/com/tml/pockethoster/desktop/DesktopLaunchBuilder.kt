package com.tml.pockethoster.desktop

import com.tml.pockethoster.domain.ServerConfig
import java.io.File
import java.nio.charset.Charset

data class DesktopProcessSpec(
    val command: List<String>,
    val workingDir: File,
    val envOverrides: Map<String, String>,
)

/**
 * Builds native OS process specs and `.NET 8` / glibc memory-optimization environment variables
 * for Windows and Linux dedicated servers. Pure JVM; unit-tested.
 */
object DesktopLaunchBuilder {
    private const val MIB = 1024L * 1024L

    fun buildTmlLaunch(
        server: ServerConfig,
        dotnetBinary: File,
        tmlDir: File,
        configFile: File,
        os: DesktopOs,
    ): DesktopProcessSpec {
        val tmlDll = File(tmlDir, "tModLoader.dll")
        val command = listOf(
            dotnetBinary.absolutePath,
            tmlDll.absolutePath,
            "-server",
            "-nosteam",
            "-config",
            configFile.absolutePath,
        )
        val env = LinkedHashMap<String, String>()
        // Same .NET 8 GC tuning proven on heavy Calamity / Fargo's Souls modpacks:
        // compacts the LOH, avoids tiered PGO memory bloat, and respects the chosen RAM cap.
        env["DOTNET_GCConserveMemory"] = "7"
        env["DOTNET_GCHighMemPercent"] = "4B"
        env["DOTNET_TieredPGO"] = "0"
        env["DOTNET_CLI_TELEMETRY_OPTOUT"] = "1"
        env["DOTNET_EnableWriteXorExecute"] = "1"

        val limitMb = server.memoryLimitMb
        if (limitMb != null && limitMb > 0) {
            val bytes = limitMb.toLong() * MIB
            env["DOTNET_GCHeapHardLimit"] = bytes.toString(16)
        }

        if (os == DesktopOs.LINUX) {
            env["MALLOC_ARENA_MAX"] = "2"
            env["MALLOC_TRIM_THRESHOLD_"] = "131072"
        }

        return DesktopProcessSpec(
            command = command,
            workingDir = tmlDir,
            envOverrides = env,
        )
    }

    fun buildTerrariaLaunch(
        entryBinary: File,
        configFile: File,
        os: DesktopOs,
    ): DesktopProcessSpec {
        val isExeOnUnix = os != DesktopOs.WINDOWS && entryBinary.name.endsWith(".exe", ignoreCase = true)
        val command = if (isExeOnUnix) {
            listOf("mono", entryBinary.absolutePath, "-nogns", "-config", configFile.absolutePath)
        } else {
            listOf(entryBinary.absolutePath, "-nogns", "-config", configFile.absolutePath)
        }
        val env = LinkedHashMap<String, String>()
        if (os == DesktopOs.LINUX) {
            env["MALLOC_ARENA_MAX"] = "2"
        }
        return DesktopProcessSpec(
            command = command,
            workingDir = entryBinary.parentFile ?: File("."),
            envOverrides = env,
        )
    }

    fun buildFrpcLaunch(frpcBinary: File, configFile: File): DesktopProcessSpec =
        DesktopProcessSpec(
            command = listOf(frpcBinary.absolutePath, "-c", configFile.absolutePath),
            workingDir = configFile.parentFile ?: frpcBinary.parentFile ?: File("."),
            envOverrides = emptyMap(),
        )

    /**
     * Terraria and tModLoader set `Console.InputEncoding = Encoding.Unicode` (UTF-16LE) on Windows
     * and `Encoding.UTF8` on Linux/macOS (`Terraria.Program.LaunchGame`). Writing UTF-8 to a Windows
     * pipe prevents `Console.ReadLine()` from ever seeing UTF-16 newlines (`0x000D`/`0x000A`).
     */
    fun stdinCharset(os: DesktopOs): Charset =
        if (os == DesktopOs.WINDOWS) Charsets.UTF_16LE else Charsets.UTF_8
}
