package com.tml.pockethoster.linux

import java.io.File

/**
 * Builds the PRoot command that runs a vanilla Terraria dedicated server from the server's own
 * copy of the official managed server files, inside the server's Linux distribution, with the
 * distribution's Mono (apt packages, see [DependencySets] MONO).
 *
 * Inside the guest the server's folder (filesDir/servers/<id>, holding TerrariaServer.exe,
 * FNA.dll and their configs, OpenNAT.dll when the version has it, SaveData/Worlds, logs and
 * serverconfig.txt) is at [SERVER_GUEST_DIR] and is the working directory. Nothing else from
 * the official package is there: its bundled System.dll, mscorlib.dll… do not match the
 * distribution's Mono and must not be found next to TerrariaServer.exe, and its
 * TerrariaServer.bin.x86_64 and lib64 are x86-64.
 *
 * The guest command is `mono TerrariaServer.exe -nogns -config <server>/serverconfig.txt`:
 *  - `-nogns` keeps Terraria from loading libGNS_Wrapper.so (Steam networking sockets), which
 *    only exists for x86-64;
 *  - the config holds `world=`, `autocreate=`, `worldname=`, `port=` and the rest, so a missing
 *    world is generated on the first Start. `-world <file>` is not passed: with a file that does
 *    not exist yet Terraria 1.4.6.2 crashes in Main.SetWorld (FileNotFoundException) instead of
 *    creating it.
 *
 * No LD_PRELOAD: the hide_android shim exists for MonoMod in tModLoader, which vanilla Terraria
 * does not use. Pure, so it is unit-tested.
 */
object TerrariaLinuxLaunch {
    const val SERVER_GUEST_DIR = TmlLinuxLaunch.SERVER_GUEST_DIR
    const val MONO = "/usr/bin/mono"
    const val ENTRY_EXE = "TerrariaServer.exe"
    const val CONFIG_FILE = TmlLinuxLaunch.CONFIG_FILE

    fun guestPath(relative: String): String = TmlLinuxLaunch.guestPath(relative)

    /** The command the guest runs, from the server's own folder. */
    fun guestCommand(): List<String> = listOf(
        MONO,
        ENTRY_EXE,
        "-nogns",
        "-config", guestPath(CONFIG_FILE),
    )

    /**
     * Variables for the server process inside the guest (added to the builder's base ones).
     * [memoryLimitMb] is the server's RAM allocation (null = automatic, see [MemoryAllocation]);
     * it becomes the Mono SGen GC's `max-heap-size`. `major=marksweep` disables the concurrent
     * major collector (`marksweep-conc`), which can abort in `sgen-gc.c:2259`
     * (`!sgen_concurrent_collection_in_progress`) under PRoot during Terraria world generation.
     */
    fun guestEnv(totalRamBytes: Long?, memoryLimitMb: Int? = null, is32Bit: Boolean = false): Map<String, String> = linkedMapOf(
        "MONO_GC_PARAMS" to "major=marksweep,max-heap-size=${MemoryAllocation.effectiveMb(memoryLimitMb, totalRamBytes, is32Bit)}m",
        "MALLOC_ARENA_MAX" to "2",
        "MALLOC_TRIM_THRESHOLD_" to "131072",
        // Output goes to a pipe, not a terminal: no colours or cursor movement.
        "TERM" to "dumb",
    )

    /** Only the server folder is bound; Mono comes from the distribution itself. */
    fun binds(serverDir: File): List<Bind> = listOf(Bind(serverDir.absolutePath, SERVER_GUEST_DIR))

    fun environment(base: ProotEnvironment, serverDir: File): ProotEnvironment =
        base.copy(extraBinds = base.extraBinds + binds(serverDir))

    fun build(
        base: ProotEnvironment,
        serverDir: File,
        totalRamBytes: Long?,
        memoryLimitMb: Int? = null,
        is32Bit: Boolean = false,
    ): ProotInvocation =
        ProotCommandBuilder.build(environment(base, serverDir), guestCommand(), guestEnv(totalRamBytes, memoryLimitMb, is32Bit), workDir = SERVER_GUEST_DIR)

    /**
     * True for the line vanilla Terraria prints once it listens: "Listening on port 7777"
     * (followed by "Type 'help' for a list of commands."). Older and newer versions print the
     * same text; a leading ": " prompt or byte-order marks are ignored.
     */
    fun isReadyLine(text: String): Boolean = READY.containsMatchIn(text.trim().trimStart('\uFEFF', ':', ' '))

    private val READY = Regex("""^Listening on port \d+""")
}
