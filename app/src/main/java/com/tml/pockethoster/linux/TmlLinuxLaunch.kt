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
     * The automatic GC heap limit (see [MemoryAllocation.automaticMb]): half of the device's RAM,
     * rounded down to 256 MiB, kept between 768 MiB and 4 GiB (2 GiB when the RAM is unknown).
     * Returned as the hex string .NET expects.
     */
    fun gcHeapHardLimit(totalRamBytes: Long?, is32Bit: Boolean = false): String =
        MemoryAllocation.hex(MemoryAllocation.automaticMb(totalRamBytes, is32Bit))

    /**
     * GC memory conservation level (1..9). Non-zero enables automatic Large Object Heap (LOH)
     * compaction in .NET 8, which recovers fragmented RAM after large mod loads (e.g. Calamity)
     * and WorldGen passes. Uses 8 on 32-bit or <= 4 GiB devices and 7 on higher-RAM devices.
     */
    fun gcConserveMemoryLevel(totalRamBytes: Long?, is32Bit: Boolean = false): String {
        val fourGib = 4L * 1024 * MemoryAllocation.MIB
        return if (is32Bit || (totalRamBytes != null && totalRamBytes <= fourGib)) "8" else "7"
    }

    /**
     * Variables for the server process inside the guest (added to the builder's base ones).
     * [memoryLimitMb] is the server's RAM allocation; null uses the automatic limit.
     *
     * Tuned for heavy modded tModLoader loads (e.g. Calamity) inside Android PRoot:
     * - `DOTNET_GCConserveMemory=7|8`: aggressively compacts fragmented LOH & keeps heap tight.
     * - `DOTNET_GCHighMemPercent=0x4B` (75%): compacts well before Android lmkd kills `:server`.
     * - `DOTNET_TieredPGO=0`: avoids ~60-150 MB of Dynamic PGO profiling/re-JIT native overhead.
     * - `MALLOC_ARENA_MAX=2` + `MALLOC_TRIM_THRESHOLD_=131072`: stops glibc inside Debian PRoot
     *   from spawning dozens of 64 MB per-thread arenas on 8-core phones.
     */
    fun guestEnv(totalRamBytes: Long?, memoryLimitMb: Int? = null, is32Bit: Boolean = false): Map<String, String> = linkedMapOf(
        "DOTNET_ROOT" to ProotCommandBuilder.DOTNET_GUEST_DIR,
        "DOTNET_GCHeapHardLimit" to MemoryAllocation.hex(MemoryAllocation.effectiveMb(memoryLimitMb, totalRamBytes, is32Bit)),
        "DOTNET_gcServer" to "0",
        "DOTNET_GCConserveMemory" to gcConserveMemoryLevel(totalRamBytes, is32Bit),
        "DOTNET_GCHighMemPercent" to "0x4B",
        "DOTNET_TieredPGO" to "0",
        "DOTNET_CLI_TELEMETRY_OPTOUT" to "1",
        "DOTNET_NOLOGO" to "1",
        "MALLOC_ARENA_MAX" to "2",
        "MALLOC_TRIM_THRESHOLD_" to "131072",
        // Output goes to a pipe, not a terminal: no colours or cursor movement.
        "TERM" to "dumb",
        "LD_PRELOAD" to SHIM_GUEST_PATH,
        // The shim prints "[hide_android] active …" once per process, so the console proves it loaded.
        HIDE_ANDROID_DEBUG to "1",
    )

    const val HIDE_ANDROID_DEBUG = "HIDE_ANDROID_DEBUG"

    /**
     * The paths under which the kernel may name [dir] in /proc/<pid>/maps: its absolute path, its
     * canonical path, and the /data/user/0 <-> /data/data twin (one is usually a link to the
     * other on Android). PRoot does not translate /proc/<pid>/maps, so a guest program reading
     * its own maps sees these host paths, not the guest ones.
     */
    fun hostAliases(dir: File): List<String> {
        val out = LinkedHashSet<String>()
        fun add(path: String?) {
            val p = path?.trimEnd('/')?.takeIf { it.startsWith("/") && it.length > 1 } ?: return
            out += p
            when {
                p.startsWith(USER0_PREFIX) -> out += DATA_DATA_PREFIX + p.removePrefix(USER0_PREFIX)
                p.startsWith(DATA_DATA_PREFIX) -> out += USER0_PREFIX + p.removePrefix(DATA_DATA_PREFIX)
            }
        }
        add(dir.absolutePath)
        add(runCatching { dir.canonicalPath }.getOrNull())
        return out.toList()
    }

    private const val USER0_PREFIX = "/data/user/0/"
    private const val DATA_DATA_PREFIX = "/data/data/"

    /**
     * Binds [dir] at each of its [hostAliases] too. MonoMod (tModLoader's hooking library) finds
     * libclrjit.so by reading /proc/self/maps and then dlopen()s the path it read; under PRoot
     * that is the host path (e.g. /data/data/com.tml.pockethoster/files/runtimes/dotnet/…),
     * which does not exist in the guest unless it is bound there, and every hook then fails with
     * "PlatformNotSupportedException: Could not open clrjit library" (LoggingHooks.Init is the
     * first hook tModLoader makes). Termux's proot-distro avoids this by binding its whole
     * $PREFIX. Nothing is bound at /system, so MonoMod still cannot mistake the guest for Android.
     */
    fun hostPathBinds(dir: File): List<Bind> = hostAliases(dir).map { Bind(dir.absolutePath, it) }

    /** The folders bound into the guest for one server run. */
    fun binds(serverDir: File, dotnetDir: File, shimDir: File): List<Bind> {
        val main = listOf(
            DotnetProbe.bind(dotnetDir),
            Bind(shimDir.absolutePath, SHIM_GUEST_DIR),
            Bind(serverDir.absolutePath, SERVER_GUEST_DIR),
        )
        val aliases = (hostPathBinds(dotnetDir) + hostPathBinds(shimDir) + hostPathBinds(serverDir))
            .filter { alias -> main.none { it.guestPath == alias.guestPath } }
            .distinctBy { it.guestPath }
        return main + aliases
    }

    /** [base] with the server, runtime and shim binds (also used for the startup diagnostics). */
    fun environment(base: ProotEnvironment, serverDir: File, dotnetDir: File, shimDir: File): ProotEnvironment =
        base.copy(extraBinds = base.extraBinds + binds(serverDir, dotnetDir, shimDir))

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
        memoryLimitMb: Int? = null,
        is32Bit: Boolean = false,
    ): ProotInvocation {
        val env = environment(base, serverDir, dotnetDir, shimDir)
        return ProotCommandBuilder.build(env, guestCommand(), guestEnv(totalRamBytes, memoryLimitMb, is32Bit), workDir = SERVER_GUEST_DIR)
    }

    /**
     * A short shell script run in the same guest (same binds) just before the server, whose
     * output goes to the console prefixed "[Pocket Hoster]": the CPU, what the guest sees at
     * /data and /system/build.prop (MonoMod's Android test), whether the shim exists and
     * preloads, whether the host path the kernel reports for a preloaded library is reachable
     * in the guest (the clrjit check MonoMod makes), and the first lines of `dotnet --info`.
     * It runs without LD_PRELOAD itself, so the "without shim" answers are the real view.
     */
    fun diagnosticScript(dotnetVersion: String?): String {
        val p = "[Pocket Hoster]"
        val jit = dotnetVersion?.let { "${ProotCommandBuilder.DOTNET_GUEST_DIR}/shared/Microsoft.NETCore.App/$it/libclrjit.so" }
        return buildString {
            appendLine("P='$p'")
            appendLine("echo \"${'$'}P CPU (uname -m): ${'$'}(uname -m 2>&1)\"")
            appendLine("for f in /data /system/build.prop; do if [ -e \"${'$'}f\" ]; then echo \"${'$'}P Guest sees ${'$'}f: yes\"; else echo \"${'$'}P Guest sees ${'$'}f: no\"; fi; done")
            appendLine("S='$SHIM_GUEST_PATH'")
            appendLine("if [ -r \"${'$'}S\" ]; then echo \"${'$'}P Shim present: ${'$'}S\"; else echo \"${'$'}P Shim MISSING: ${'$'}S\"; fi")
            // Preload the shim into a tiny program: its constructor prints "[hide_android] active",
            // a failed preload makes ld.so print "ERROR: ld.so: object … cannot be preloaded".
            appendLine("LD_PRELOAD=\"${'$'}S\" $HIDE_ANDROID_DEBUG=1 /bin/true 2>&1 | sed \"s|^|${'$'}P Shim preload: |\"")
            appendLine("for f in /data /system/build.prop; do if LD_PRELOAD=\"${'$'}S\" /bin/sh -c \"[ -e ${'$'}f ]\" 2>/dev/null; then echo \"${'$'}P With shim, ${'$'}f: visible\"; else echo \"${'$'}P With shim, ${'$'}f: hidden\"; fi; done")
            // The kernel names a mapped library by its host path; MonoMod dlopen()s that path.
            appendLine("M=${'$'}(LD_PRELOAD=\"${'$'}S\" cat /proc/self/maps 2>/dev/null | grep -o '/[^ ]*hide_android.so' | head -n 1)")
            appendLine("if [ -n \"${'$'}M\" ]; then if [ -r \"${'$'}M\" ]; then echo \"${'$'}P Host path in /proc/self/maps reachable in guest: yes (${'$'}M)\"; else echo \"${'$'}P Host path in /proc/self/maps reachable in guest: NO (${'$'}M)\"; fi; fi")
            if (jit != null) {
                appendLine("if [ -r '$jit' ]; then echo \"${'$'}P libclrjit.so present: $jit\"; else echo \"${'$'}P libclrjit.so MISSING: $jit\"; fi")
            }
            appendLine("${DotnetProbe.HOST} --info 2>&1 | head -n 6 | sed \"s|^|${'$'}P dotnet --info: |\"")
            append("exit 0")
        }
    }

    fun diagnosticCommand(dotnetVersion: String?): List<String> = listOf("/bin/sh", "-c", diagnosticScript(dotnetVersion))

    /** Guest variables for the diagnostics: the server's, minus LD_PRELOAD (the script sets it per check). */
    fun diagnosticEnv(totalRamBytes: Long?, memoryLimitMb: Int?, is32Bit: Boolean = false): Map<String, String> =
        guestEnv(totalRamBytes, memoryLimitMb, is32Bit).filterKeys { it != "LD_PRELOAD" && it != HIDE_ANDROID_DEBUG }

    /** True for the line glibc prints when LD_PRELOAD names a library it cannot load. */
    fun isPreloadFailure(line: String): Boolean =
        line.contains("ld.so: object") && line.contains("cannot be preloaded")

    /**
     * From the end of tModLoader's server.log, the first exception and the lines after it (at most
     * [maxLines]), so the console shows why the server stopped without opening the log.
     */
    fun exceptionExcerpt(logTail: List<String>, maxLines: Int = 14): List<String> {
        val start = logTail.indexOfFirst { EXCEPTION_LINE.containsMatchIn(it) }
        if (start < 0) return emptyList()
        return logTail.drop(start).take(maxLines)
    }

    private val EXCEPTION_LINE = Regex("""\b[A-Za-z0-9_.]+(Exception|Error)\b(:|\s*$|\s+--->)""")

    /** One readable line for the console and logs, e.g. for "[Pocket Hoster] Command: …". */
    fun describe(invocation: ProotInvocation): String = invocation.argv.joinToString(" ") { quote(it) }

    private fun quote(arg: String): String =
        if (arg.isNotEmpty() && arg.all { it.isLetterOrDigit() || it in "-_./=:,+@%" }) arg else "'" + arg.replace("'", "'\\''") + "'"
}
