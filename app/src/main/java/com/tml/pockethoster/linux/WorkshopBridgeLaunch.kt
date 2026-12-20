package com.tml.pockethoster.linux

import java.io.File

/**
 * Builds the PRoot command that runs the Steam Workshop bridge (workshop-bridge/, SteamKit2,
 * built framework-dependent for net8.0) with the shared .NET 8 linux runtime inside the
 * Linux distribution.
 *
 * Uses a tight fixed GC heap cap (192 MiB on 64-bit, 160 MiB on 32-bit) plus aggressive GC
 * conservation and glibc arena limits so browsing/downloading mods never wastes gigabytes
 * of RAM needed by the game server.
 */
object WorkshopBridgeLaunch {
    const val BRIDGE_GUEST_DIR = "/opt/tml-pocket-hoster/workshop"
    const val ENTRY_DLL = "PocketHoster.Workshop.dll"
    const val GC_LIMIT_MB_64 = 192
    const val GC_LIMIT_MB_32 = 160

    fun gcHeapHardLimit(is32Bit: Boolean = false): String =
        MemoryAllocation.hex(if (is32Bit) GC_LIMIT_MB_32 else GC_LIMIT_MB_64)

    fun guestEnv(totalRamBytes: Long?, is32Bit: Boolean = false): Map<String, String> = linkedMapOf(
        "DOTNET_ROOT" to ProotCommandBuilder.DOTNET_GUEST_DIR,
        "DOTNET_GCHeapHardLimit" to gcHeapHardLimit(is32Bit),
        "DOTNET_gcServer" to "0",
        "DOTNET_GCConserveMemory" to "9",
        "DOTNET_GCHighMemPercent" to "0x46",
        "DOTNET_TieredPGO" to "0",
        "DOTNET_CLI_TELEMETRY_OPTOUT" to "1",
        "DOTNET_NOLOGO" to "1",
        "DOTNET_SYSTEM_GLOBALIZATION_INVARIANT" to "1",
        "MALLOC_ARENA_MAX" to "2",
        "MALLOC_TRIM_THRESHOLD_" to "65536",
    )

    fun build(
        base: ProotEnvironment,
        dotnetDir: File,
        bridgeDir: File,
        ipcDir: File,
        downloadsDir: File,
        socketFile: File,
        secret: String,
        totalRamBytes: Long?,
        is32Bit: Boolean = false,
    ): ProotInvocation {
        require(socketFile.parentFile?.absolutePath == ipcDir.absolutePath) { "The socket must be in the IPC folder" }
        val binds = listOf(
            DotnetProbe.bind(dotnetDir),
            Bind(bridgeDir.absolutePath, BRIDGE_GUEST_DIR),
            Bind(ipcDir.absolutePath),
            Bind(downloadsDir.absolutePath),
        )
        val env = base.copy(extraBinds = base.extraBinds + binds)
        val command = listOf(
            DotnetProbe.HOST,
            "$BRIDGE_GUEST_DIR/$ENTRY_DLL",
            downloadsDir.absolutePath,
            secret,
            socketFile.absolutePath,
        )
        return ProotCommandBuilder.build(env, command, guestEnv(totalRamBytes, is32Bit), workDir = BRIDGE_GUEST_DIR)
    }
}
