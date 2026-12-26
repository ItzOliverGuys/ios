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

    /** True when the CA bundle is in place and at least one sources file names HTTPS mirrors. */
    fun enable(rootfs: File, log: (String) -> Unit, caDirs: List<String> = ANDROID_CA_DIRS): Boolean {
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
}
