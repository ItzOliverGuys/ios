package com.tml.pockethoster.desktop

import com.sun.management.OperatingSystemMXBean
import com.tml.pockethoster.domain.ServerConfig
import java.io.File
import java.lang.management.ManagementFactory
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
    private const val LOW_RAM_THRESHOLD_BYTES = 6L * 1024L * MIB

    /** Reads actual installed physical RAM in bytes (excluding Windows pagefile/commit limit). */
    fun detectSystemRamBytes(): Long = runCatching {
        val bean = ManagementFactory.getOperatingSystemMXBean() as? OperatingSystemMXBean
        bean?.totalMemorySize?.takeIf { it > 0L } ?: 0L
    }.getOrDefault(0L)

    /**
     * Computes a safe maximum server RAM slider cap in MB based on real physical RAM so a 4 GB
     * laptop cannot accidentally set a 16 GB heap and thrash disk swap.
     */
    fun computeMaxServerMemoryMb(totalPhysicalBytes: Long, os: DesktopOs): Int {
        if (totalPhysicalBytes <= 0L) return 8192
        val totalMb = (totalPhysicalBytes / MIB).toInt()
        val osReserveMb = when (os) {
            DesktopOs.WINDOWS -> maxOf(1536, totalMb / 4)
            DesktopOs.LINUX, DesktopOs.MACOS -> maxOf(768, totalMb / 5)
        }
        val usableMb = (totalMb - osReserveMb).coerceAtLeast(1024)
        val snapped = (usableMb / 256) * 256
        return snapped.coerceIn(1024, 16384)
    }

    /** True when the host PC has <= 6 GB of real physical RAM and should use Workstation GC. */
    fun isLowRamHost(totalPhysicalBytes: Long): Boolean =
        totalPhysicalBytes in 1L..LOW_RAM_THRESHOLD_BYTES

    fun buildTmlLaunch(
        server: ServerConfig,
        dotnetBinary: File,
        tmlDir: File,
        configFile: File,
        os: DesktopOs,
        totalSystemRamBytes: Long = detectSystemRamBytes(),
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
        // Adaptive .NET 8 GC tuning:
        // - <= 6 GB physical RAM: Workstation GC (single compact heap), max memory conservation (9),
        //   and 65% (0x41) high-memory compaction threshold to avoid Windows disk swapping.
        // - > 6 GB physical RAM: Server GC + DATAS (Dynamic Adaptation To Application Sizes) so
        //   multi-core GC scales heap count back down after WorldGen or boss fights.
        if (isLowRamHost(totalSystemRamBytes)) {
            env["DOTNET_gcServer"] = "0"
            env["DOTNET_GCConserveMemory"] = "9"
            env["DOTNET_GCHighMemPercent"] = "41"
        } else {
            env["DOTNET_gcServer"] = "1"
            env["DOTNET_GCDynamicAdaptationMode"] = "1"
            env["DOTNET_GCConserveMemory"] = "7"
            env["DOTNET_GCHighMemPercent"] = "4B"
        }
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
