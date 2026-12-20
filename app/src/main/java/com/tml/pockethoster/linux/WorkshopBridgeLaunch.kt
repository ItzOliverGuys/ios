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
    const val SECRET_ENV_VAR = "POCKETHOSTER_WORKSHOP_SECRET"
    const val GC_LIMIT_MB_64 = 192
    const val GC_LIMIT_MB_32 = 160

    fun gcHeapHardLimit(is32Bit: Boolean = false): String =
        MemoryAllocation.hex(if (is32Bit) GC_LIMIT_MB_32 else GC_LIMIT_MB_64)

    fun guestEnv(
        totalRamBytes: Long?,
        is32Bit: Boolean = false,
        secret: String? = null,
    ): Map<String, String> = linkedMapOf<String, String>().apply {
        put("DOTNET_ROOT", ProotCommandBuilder.DOTNET_GUEST_DIR)
        put("DOTNET_GCHeapHardLimit", gcHeapHardLimit(is32Bit))
        put("DOTNET_gcServer", "0")
        put("DOTNET_GCConserveMemory", "9")
        put("DOTNET_GCHighMemPercent", "0x46")
        put("DOTNET_TieredPGO", "0")
        put("DOTNET_CLI_TELEMETRY_OPTOUT", "1")
        put("DOTNET_NOLOGO", "1")
        put("DOTNET_SYSTEM_GLOBALIZATION_INVARIANT", "1")
        put("MALLOC_ARENA_MAX", "2")
        put("MALLOC_TRIM_THRESHOLD_", "65536")
        if (!secret.isNullOrEmpty()) {
            put(SECRET_ENV_VAR, secret)
        }
    }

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
        // Pass secret via environment variable (not CLI argv) so it never appears in guestCommand.
        val command = listOf(
            DotnetProbe.HOST,
            "$BRIDGE_GUEST_DIR/$ENTRY_DLL",
            downloadsDir.absolutePath,
            socketFile.absolutePath,
        )
        return ProotCommandBuilder.build(
            env,
            command,
            guestEnv(totalRamBytes, is32Bit, secret = secret),
            workDir = BRIDGE_GUEST_DIR,
        )
    }
}
