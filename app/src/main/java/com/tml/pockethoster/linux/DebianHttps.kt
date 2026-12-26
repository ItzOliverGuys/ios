package com.tml.pockethoster.linux

import java.io.File

/**
 * Switches a Debian root filesystem's apt sources from http:// to https:// for deb.debian.org and
 * security.debian.org, so a caching proxy on the phone's network can no longer hand apt stale
 * package indexes. Debian's ca-certificates may not be installed yet (it is one of the packages
 * being installed), so a CA bundle is built from Android's own system certificates first.
 */
object DebianHttps {
    const val BUNDLE_GUEST_PATH = "/etc/ssl/certs/tml-pocket-hoster-ca.crt"
    private val ANDROID_CA_DIRS = listOf("/apex/com.android.conscrypt/cacerts", "/system/etc/security/cacerts")
    private val PEM = Regex("-----BEGIN CERTIFICATE-----[\\s\\S]+?-----END CERTIFICATE-----")
    private val MIRRORS = Regex("http://(deb\\.debian\\.org|security\\.debian\\.org)")

    private const val CONF_NAME = "98tml-pocket-hoster-https"

    /**
     * Before every apt run: when the sources already name HTTPS mirrors (an earlier [enable]), make sure
     * the CA bundle and the apt setting that points at it are still in place, so later runs verify too.
     */
    fun ensure(rootfs: File, log: (String) -> Unit, caDirs: List<String> = ANDROID_CA_DIRS) {
        if (sourceFiles(rootfs).none { f -> f.readText().let { "https://deb.debian.org" in it || "https://security.debian.org" in it } }) return
        writeBundle(rootfs, log, caDirs)
    }

    private fun sourceFiles(rootfs: File): List<File> =
        (listOf(File(rootfs, "etc/apt/sources.list")) +
            File(rootfs, "etc/apt/sources.list.d").listFiles()?.filter { it.name.endsWith(".sources") || it.name.endsWith(".list") }.orEmpty())
            .filter { it.isFile }

    /** Writes the CA bundle (if missing) and the apt.conf.d entry naming it. False when no Android CA was readable. */
    private fun writeBundle(rootfs: File, log: (String) -> Unit, caDirs: List<String>): Boolean {
        val bundle = File(rootfs, BUNDLE_GUEST_PATH.removePrefix("/"))
        if (!bundle.isFile || bundle.length() == 0L) {
            val pems = caDirs.map(::File).firstOrNull { it.isDirectory && !it.listFiles().isNullOrEmpty() }
                ?.listFiles()?.sortedBy { it.name }
                ?.flatMap { f -> runCatching { PEM.findAll(f.readText()).map { it.value }.toList() }.getOrDefault(emptyList()) }
                .orEmpty()
            if (pems.isEmpty()) {
                log("No Android CA certificates were readable; HTTPS mirrors are not possible")
                return false
            }
            bundle.parentFile?.mkdirs()
            bundle.writeText(pems.joinToString("\n", postfix = "\n"))
            log("Wrote ${pems.size} Android CA certificates for apt over HTTPS")
        }
        val conf = File(rootfs, "etc/apt/apt.conf.d/$CONF_NAME")
        val text = "// Written by tML Pocket Hoster: Debian mirrors over HTTPS, verified with Android's CA certificates.\n" +
            "Acquire::https::CAInfo \"$BUNDLE_GUEST_PATH\";\n"
        if (!conf.isFile || conf.readText() != text) {
            conf.parentFile?.mkdirs()
            conf.writeText(text)
        }
        return true
    }

    /** True when the CA bundle is in place and at least one sources file names HTTPS mirrors. */
    fun enable(rootfs: File, log: (String) -> Unit, caDirs: List<String> = ANDROID_CA_DIRS): Boolean {
        if (!writeBundle(rootfs, log, caDirs)) return false
        val sources = listOf(File(rootfs, "etc/apt/sources.list")) +
            (File(rootfs, "etc/apt/sources.list.d").listFiles()?.filter { it.name.endsWith(".sources") || it.name.endsWith(".list") }.orEmpty())
        var https = false
        for (file in sources.filter { it.isFile }) {
            val text = file.readText()
            val updated = MIRRORS.replace(text) { "https://${it.groupValues[1]}" }
            if (updated != text) file.writeText(updated)
            if (updated.contains("https://deb.debian.org") || updated.contains("https://security.debian.org")) https = true
        }
        if (https) log("apt now uses HTTPS Debian mirrors") else log("No Debian mirror entries found in apt sources")
        return https
    }

    /** Puts the mirrors back on plain HTTP (HTTPS could not be verified on this device or network). */
    fun disable(rootfs: File, log: (String) -> Unit) {
        val back = Regex("https://(deb\\.debian\\.org|security\\.debian\\.org)")
        for (file in sourceFiles(rootfs)) {
            val text = file.readText()
            val updated = back.replace(text) { "http://${it.groupValues[1]}" }
            if (updated != text) file.writeText(updated)
        }
        log("HTTPS to the Debian mirrors could not be verified; back to HTTP")
    }
}
