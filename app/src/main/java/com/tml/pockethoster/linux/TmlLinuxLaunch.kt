package com.tml.pockethoster.linux

import java.io.File

/**
 * Builds the PRoot command that runs a tModLoader dedicated server from the server's own copy of
 * tModLoader, inside the server's Linux distribution, with the shared .NET 8 runtime.
 *
 * Inside the guest:
 * - the server's folder (filesDir/servers/<id>, holding its own tModLoader copy, SaveData,
 *   logs and serverconfig.txt) is at [SERVER_GUEST_DIR] and is the working directory;
 * - the shared .NET 8 linux-arm64 runtime is at /opt/dotnet (the same bind the .NET check uses);
 * - hide_android.so is at [SHIM_GUEST_PATH] and preloaded, so MonoMod sees Linux, not Android
 *   (it treats "/data" + "/system/build.prop" as Android and throws NotImplementedException).
 *
 * The guest command is exactly what was proven on a phone under PRoot:
 * `dotnet tModLoader.dll -server -nosteam -config <server>/serverconfig.txt
 *  -tmlsavedirectory <server>/SaveData`. Pure: no Android APIs, so it is unit-tested.
 */
object TmlLinuxLaunch {
    const val SERVER_GUEST_DIR = "/srv/server"
    const val SHIM_GUEST_DIR = "/opt/tml-pocket-hoster/shim"
    const val SHIM_FILE = "hide_android.so"
    const val SHIM_GUEST_PATH = "$SHIM_GUEST_DIR/$SHIM_FILE"
    const val ENTRY_DLL = "tModLoader.dll"
    const val CONFIG_FILE = "serverconfig.txt"
    const val SAVE_DIR = "SaveData"

    /** The guest path of a file or folder inside the server's folder. */
    fun guestPath(relative: String): String =
        if (relative.isEmpty()) SERVER_GUEST_DIR else "$SERVER_GUEST_DIR/${relative.trimStart('/')}"

    /** The command the guest runs, from the server's own folder. */
    fun guestCommand(): List<String> = listOf(
        DotnetProbe.HOST,
        ENTRY_DLL,
        "-server",
        "-nosteam",
        "-config", guestPath(CONFIG_FILE),
        "-tmlsavedirectory", guestPath(SAVE_DIR),
    )

    /**
     * GC heap limit for the server: half of the device's RAM, rounded down to 256 MiB, kept
     * between 768 MiB and 4 GiB (2 GiB when the RAM is unknown). Under PRoot on Android the GC
     * must have a hard limit or its initial reservation fails (0x8007000E); the server itself
     * uses about 600-750 MB without mods, so 768 MiB is the floor, and half the RAM leaves the
     * rest for Android, PRoot and the app. Returned as the hex string .NET expects.
     */
    fun gcHeapHardLimit(totalRamBytes: Long?): String {
        val mib = 1024L * 1024
        val half = (totalRamBytes?.takeIf { it > 0 } ?: (4096L * mib)) / 2
        val rounded = (half / (256 * mib)) * 256 * mib
        val clamped = rounded.coerceIn(768 * mib, 4096 * mib)
        return "0x" + java.lang.Long.toHexString(clamped)
    }

    /** Variables for the server process inside the guest (added to the builder's base ones). */
    fun guestEnv(totalRamBytes: Long?): Map<String, String> = linkedMapOf(
        "DOTNET_ROOT" to ProotCommandBuilder.DOTNET_GUEST_DIR,
        "DOTNET_GCHeapHardLimit" to gcHeapHardLimit(totalRamBytes),
        "DOTNET_gcServer" to "0",
        "DOTNET_CLI_TELEMETRY_OPTOUT" to "1",
        "DOTNET_NOLOGO" to "1",
        // Output goes to a pipe, not a terminal: no colours or cursor movement.
        "TERM" to "dumb",
        "LD_PRELOAD" to SHIM_GUEST_PATH,
    )

    /** The folders bound into the guest for one server run. */
    fun binds(serverDir: File, dotnetDir: File, shimDir: File): List<Bind> = listOf(
        DotnetProbe.bind(dotnetDir),
        Bind(shimDir.absolutePath, SHIM_GUEST_DIR),
        Bind(serverDir.absolutePath, SERVER_GUEST_DIR),
    )

    /**
     * The full invocation. [base] carries PRoot, its loader, the distribution's rootfs and tmp
     * folder; the server, runtime and shim binds are added to it here.
     */
    fun build(
        base: ProotEnvironment,
        serverDir: File,
        dotnetDir: File,
        shimDir: File,
        totalRamBytes: Long?,
    ): ProotInvocation {
        val env = base.copy(extraBinds = base.extraBinds + binds(serverDir, dotnetDir, shimDir))
        return ProotCommandBuilder.build(env, guestCommand(), guestEnv(totalRamBytes), workDir = SERVER_GUEST_DIR)
    }

    /** One readable line for the console and logs, e.g. for "[Pocket Hoster] Command: …". */
    fun describe(invocation: ProotInvocation): String = invocation.argv.joinToString(" ") { quote(it) }

    private fun quote(arg: String): String =
        if (arg.isNotEmpty() && arg.all { it.isLetterOrDigit() || it in "-_./=:,+@%" }) arg else "'" + arg.replace("'", "'\\''") + "'"
}
