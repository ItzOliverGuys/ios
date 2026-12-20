package com.tml.pockethoster.linux

import java.io.File

/**
 * Builds the PRoot command that runs the Steam Workshop bridge (workshop-bridge/, SteamKit2,
 * built framework-dependent for net8.0) with the shared .NET 8 linux-arm64 runtime inside the
 * Linux distribution. The socket folder and the downloads folder are bound at their own host
 * paths, so the paths the bridge creates and returns are the same on both sides: the app
 * connects to the Unix socket and reads downloaded files at those paths. Pure; unit-tested.
 */
object WorkshopBridgeLaunch {
    const val BRIDGE_GUEST_DIR = "/opt/tml-pocket-hoster/workshop"
    const val ENTRY_DLL = "PocketHoster.Workshop.dll"

    fun guestEnv(totalRamBytes: Long?, is32Bit: Boolean = false): Map<String, String> = linkedMapOf(
        "DOTNET_ROOT" to ProotCommandBuilder.DOTNET_GUEST_DIR,
        // Smaller than the server's: the bridge only queries Steam and downloads files.
        "DOTNET_GCHeapHardLimit" to DotnetProbe.gcHeapHardLimit(totalRamBytes, is32Bit),
        "DOTNET_gcServer" to "0",
        "DOTNET_CLI_TELEMETRY_OPTOUT" to "1",
        "DOTNET_NOLOGO" to "1",
        "DOTNET_SYSTEM_GLOBALIZATION_INVARIANT" to "1",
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
