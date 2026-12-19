package com.tml.pockethoster.linux

import java.io.File

/** A host folder made visible inside the guest at [guestPath]. */
data class Bind(val hostPath: String, val guestPath: String = hostPath) {
    val argument: String get() = if (hostPath == guestPath) "--bind=$hostPath" else "--bind=$hostPath:$guestPath"
}

/**
 * Everything PRoot needs to start one command inside an installed distribution.
 *
 * [prootBinary] and [loaderBinary] live in the app's nativeLibraryDir (extracted from the APK,
 * the only app folder Android lets an app execute files from), [rootfs] is the distribution's
 * folder under filesDir/linux/distros, [tmpDir] is a folder in the app's cache used as PRoot's
 * temporary directory and as the guest's /tmp.
 */
data class ProotEnvironment(
    val prootBinary: File,
    val loaderBinary: File,
    val rootfs: File,
    val tmpDir: File,
    /** Extra binds, e.g. the shared .NET runtime at /opt/dotnet. */
    val extraBinds: List<Bind> = emptyList(),
    /** True when the host has no /dev/fd (Android); PRoot then maps it to /proc/self/fd. */
    val bindDevFd: Boolean = true,
)

/** The argv and process environment for one PRoot run, and the command the guest runs. */
data class ProotInvocation(val argv: List<String>, val processEnv: Map<String, String>, val guestCommand: List<String>)

/**
 * Builds PRoot command lines. Pure (no Android APIs) so the exact arguments are unit-tested.
 *
 * The options mirror what termux/proot-distro passes for a normal (non-termux) container on
 * Android (proot_distro/session_command.py, `build_proot_args`, `_add_proot_extensions`,
 * `_add_termux_dev_binds`, proot-distro 5.11.0 commit 97fca3bf):
 *  - `--kill-on-exit`: every guest process dies with PRoot, so a cancelled run leaves nothing.
 *  - `--link2symlink`: hard links (dpkg uses them) become symlinks, since Android app storage
 *    refuses link().
 *  - `-L`: report symlink sizes correctly ("Fix lstat for dpkg symlink warnings").
 *  - `-0` (`--root-id`): fake root, so apt and dpkg may chown/chmod as root (proot-distro logs in
 *    as root with `--change-id=0:0`, which is the same extension).
 *  - binds `/dev`, `/proc`, `/sys`, `/dev/urandom` as `/dev/random`, `/proc/self/fd` as
 *    `/dev/fd`, and a private `/tmp`.
 * The guest command runs under `/usr/bin/env -i` so no Android variable (LD_PRELOAD,
 * BOOTCLASSPATH, …) leaks into the distribution.
 */
object ProotCommandBuilder {
    const val GUEST_ENV = "/usr/bin/env"
    const val GUEST_PATH = "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"
    const val DOTNET_GUEST_DIR = "/opt/dotnet"

    /** Variables every guest command gets. */
    fun baseGuestEnv(): LinkedHashMap<String, String> = linkedMapOf(
        "PATH" to GUEST_PATH,
        "HOME" to "/root",
        "USER" to "root",
        "LANG" to "C.UTF-8",
        "LC_ALL" to "C.UTF-8",
        "TERM" to "dumb",
        "TMPDIR" to "/tmp",
        "DEBIAN_FRONTEND" to "noninteractive",
        "DEBCONF_NONINTERACTIVE_SEEN" to "true",
    )

    fun build(
        env: ProotEnvironment,
        command: List<String>,
        guestEnv: Map<String, String> = emptyMap(),
        workDir: String = "/root",
    ): ProotInvocation {
        require(command.isNotEmpty()) { "No command" }
        require(command.none { it.contains('\u0000') }) { "NUL in command" }
        val argv = mutableListOf(
            env.prootBinary.absolutePath,
            "--kill-on-exit",
            "--link2symlink",
            "-L",
            "-0",
            "--rootfs=${env.rootfs.absolutePath}",
            "--cwd=$workDir",
            "--bind=/dev",
            "--bind=/proc",
            "--bind=/sys",
            "--bind=/dev/urandom:/dev/random",
        )
        if (env.bindDevFd) argv += "--bind=/proc/self/fd:/dev/fd"
        argv += Bind(env.tmpDir.absolutePath, "/tmp").argument
        env.extraBinds.forEach { argv += it.argument }
        val vars = baseGuestEnv()
        guestEnv.forEach { (k, v) ->
            require(k.isNotEmpty() && !k.contains('=') && !k.contains('\u0000')) { "Invalid variable name" }
            vars[k] = v
        }
        argv += GUEST_ENV
        argv += "-i"
        vars.forEach { (k, v) -> argv += "$k=$v" }
        argv += command
        val processEnv = linkedMapOf(
            // Unbundled loader (built with PROOT_UNBUNDLE_LOADER); must be executable, so it is
            // the copy in nativeLibraryDir.
            "PROOT_LOADER" to env.loaderBinary.absolutePath,
            "PROOT_TMP_DIR" to env.tmpDir.absolutePath,
            "HOME" to env.tmpDir.absolutePath,
            "PATH" to "/system/bin:/system/xbin",
            "LANG" to "C.UTF-8",
        )
        return ProotInvocation(argv, processEnv, command)
    }
}
