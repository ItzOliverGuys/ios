package com.tml.pockethoster.linux

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

/**
 * Looks up guest paths (as the distribution sees them, e.g. /usr/lib/aarch64-linux-gnu/libz.so.1)
 * in a root filesystem on the Android side, following symbolic links the way the guest would:
 * absolute targets are taken relative to the root filesystem, never to the Android root. Only
 * reads; never executes or loads anything.
 */
class GuestFs(val rootfs: File) {
    private val rootPath: String = rootfs.absolutePath.trimEnd('/')

    /** Returns the host file a guest path finally points to, or null if it does not exist. */
    fun resolve(guestPath: String, maxLinks: Int = 40): File? {
        var parts = guestPath.split('/').filter { it.isNotEmpty() && it != "." }.toMutableList()
        var resolved = mutableListOf<String>()
        var links = 0
        while (parts.isNotEmpty()) {
            val part = parts.removeAt(0)
            if (part == "..") {
                if (resolved.isNotEmpty()) resolved.removeAt(resolved.size - 1)
                continue
            }
            val candidate = File(rootfs, (resolved + part).joinToString("/"))
            val path = candidate.toPath()
            if (Files.isSymbolicLink(path)) {
                if (++links > maxLinks) return null
                var target = runCatching { Files.readSymbolicLink(path).toString() }.getOrNull() ?: return null
                // PRoot's link2symlink stores hard links as links to files under the rootfs
                // written with the host path; map those back into the guest.
                if (target.startsWith("$rootPath/")) target = target.removePrefix(rootPath)
                val targetParts = target.split('/').filter { it.isNotEmpty() && it != "." }
                if (target.startsWith("/")) resolved = mutableListOf()
                parts = (targetParts + parts).toMutableList()
                continue
            }
            if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return null
            resolved += part
        }
        return File(rootfs, resolved.joinToString("/"))
    }

    fun exists(guestPath: String): Boolean = resolve(guestPath) != null

    /** First match of [name] in [dirs] (guest paths). */
    fun findIn(dirs: List<String>, name: String): Pair<String, File>? {
        for (dir in dirs) {
            val guest = "${dir.trimEnd('/')}/$name"
            resolve(guest)?.takeIf { it.isFile }?.let { return guest to it }
        }
        return null
    }

    companion object {
        /** Where the aarch64 dynamic loader and Debian/Ubuntu multiarch look for libraries. */
        val LIBRARY_DIRS = listOf(
            "/lib/aarch64-linux-gnu",
            "/usr/lib/aarch64-linux-gnu",
            "/lib",
            "/usr/lib",
            "/usr/local/lib",
            "/lib64",
        )
    }
}
