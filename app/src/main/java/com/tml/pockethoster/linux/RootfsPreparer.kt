package com.tml.pockethoster.linux

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption

/**
 * The minimal host-side setup an extracted distribution needs before apt can run under PRoot.
 * Each step is the one termux/proot-distro performs for a normal container (proot-distro 5.11.0,
 * commit 97fca3bf, proot_distro/helpers/rootfs.py and operations/install.py), plus apt options
 * for running as PRoot's fake root:
 *
 *  1. `/etc/resolv.conf` replaced by a plain file with public name servers
 *     (`write_resolv_conf`: nameserver 8.8.8.8 / 8.8.4.4). Images may ship it as a symlink into
 *     /run/systemd, which does not exist without systemd, so DNS would fail.
 *  2. `/etc/hosts` written with localhost entries (`write_hosts`; some images ship a symlink).
 *  3. `/tmp` present (it is bound to an app cache folder) and `/root` present (HOME).
 *  4. `/etc/apt/apt.conf.d/99tml-pocket-hoster`: `APT::Sandbox::User "root"` because PRoot's fake
 *     root cannot really switch to the `_apt` user for downloads; `Dpkg::Use-Pty "0"` because
 *     there is no terminal; `Acquire::Retries "3"`; `APT::Install-Recommends "false"`.
 *  5. `/usr/sbin/policy-rc.d` returning 101, so package scripts never try to start services
 *     (there is no init system).
 *
 * proot-distro also adds Android user/group ids to passwd/group (`register_android_ids_at`); that
 * is only needed when logging in as the Android user, and this app always runs as fake root, so
 * it is not replicated. Files are written atomically; a symlink at a target is replaced, never
 * followed, so nothing outside the root filesystem can be written.
 */
object RootfsPreparer {
    const val APT_CONF_NAME = "99tml-pocket-hoster"

    val RESOLV_CONF = "nameserver 8.8.8.8\nnameserver 8.8.4.4\n"

    val HOSTS = """
        |# IPv4.
        |127.0.0.1   localhost.localdomain localhost
        |
        |# IPv6.
        |::1         localhost.localdomain localhost ip6-localhost ip6-loopback
        |fe00::0     ip6-localnet
        |ff00::0     ip6-mcastprefix
        |ff02::1     ip6-allnodes
        |ff02::2     ip6-allrouters
        |ff02::3     ip6-allhosts
        |""".trimMargin()

    val APT_CONF = """
        |// Written by tML Pocket Hoster: apt runs under PRoot as fake root, without a terminal.
        |APT::Sandbox::User "root";
        |Dpkg::Use-Pty "0";
        |Acquire::Retries "3";
        |APT::Install-Recommends "false";
        |APT::Install-Suggests "false";
        |""".trimMargin()

    const val POLICY_RC_D = "#!/bin/sh\n# Written by tML Pocket Hoster: no init system under PRoot.\nexit 101\n"

    data class Result(val changed: List<String>)

    fun prepare(rootfs: File): Result {
        if (!File(rootfs, "etc").isDirectory) throw IOException("Not a root filesystem: no etc/")
        val changed = mutableListOf<String>()
        if (writeIfDifferent(rootfs, "etc/resolv.conf", RESOLV_CONF, 0b110_100_100)) changed += "/etc/resolv.conf"
        if (writeIfDifferent(rootfs, "etc/hosts", HOSTS, 0b110_100_100)) changed += "/etc/hosts"
        if (ensureDir(rootfs, "tmp")) changed += "/tmp"
        if (ensureDir(rootfs, "root")) changed += "/root"
        if (File(rootfs, "etc/apt").isDirectory) {
            ensureDir(rootfs, "etc/apt/apt.conf.d")
            if (writeIfDifferent(rootfs, "etc/apt/apt.conf.d/$APT_CONF_NAME", APT_CONF, 0b110_100_100)) {
                changed += "/etc/apt/apt.conf.d/$APT_CONF_NAME"
            }
        }
        if (File(rootfs, "usr/sbin").isDirectory && writeIfDifferent(rootfs, "usr/sbin/policy-rc.d", POLICY_RC_D, 0b111_101_101)) {
            changed += "/usr/sbin/policy-rc.d"
        }
        return Result(changed)
    }

    /** Resolves [relative] inside [rootfs] without passing through any symlinked folder. */
    private fun inside(rootfs: File, relative: String): File {
        var current = rootfs
        val parts = relative.split('/').filter { it.isNotEmpty() }
        parts.dropLast(1).forEach { part ->
            require(part != "..") { "Invalid path" }
            current = File(current, part)
            if (Files.isSymbolicLink(current.toPath())) throw IOException("Refusing to write through a link: $relative")
        }
        return File(current, parts.last())
    }

    private fun writeIfDifferent(rootfs: File, relative: String, content: String, mode: Int): Boolean {
        val target = inside(rootfs, relative)
        val path = target.toPath()
        val isLink = Files.isSymbolicLink(path)
        if (!isLink && target.isFile && runCatching { target.readText() }.getOrNull() == content) return false
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, ".${target.name}.tml-tmp")
        temp.writeText(content)
        setMode(temp, mode)
        if (isLink || Files.exists(path, LinkOption.NOFOLLOW_LINKS)) Files.delete(path)
        if (!temp.renameTo(target)) {
            temp.delete()
            throw IOException("Could not write /$relative")
        }
        return true
    }

    private fun ensureDir(rootfs: File, relative: String): Boolean {
        val target = inside(rootfs, relative)
        if (Files.isSymbolicLink(target.toPath())) return false
        if (target.isDirectory) return false
        if (!target.mkdirs()) throw IOException("Could not create /$relative")
        return true
    }

    private fun setMode(file: File, mode: Int) {
        file.setReadable(true, false)
        file.setWritable(true, true)
        file.setExecutable(mode and 0b001_001_001 != 0, false)
    }
}
