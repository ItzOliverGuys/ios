package com.tml.pockethoster.linux

import java.net.InetAddress

/** Keep a useful cause in job summaries, not just apt's generic exit status and argv. */
object AptDiagnostics {
    private val failedList = Regex("""(?im)^\s*(E:|Err:\d+|W: (Failed to fetch|Some index files failed))""")
    private val credential = Regex("""(?i)(https?://)[^\s/]+@""")
    private val query = Regex("""(?i)(https?://[^\s?]+)\?\S+""")
    private val control = Regex("""[\p{Cc}\p{Cf}]""")
    private val ipv6Unreachable = Regex("""(?i)(network is unreachable|no route to host|cannot assign requested address)""")
    private val ipv6Address = Regex("""(?i)\b[0-9a-f]{1,4}:[0-9a-f]{0,4}:""")
    private val causes = listOf(
        Regex("no space left|disk quota exceeded", RegexOption.IGNORE_CASE) to "Free up storage, then retry.",
        Regex("not valid yet|release file .*expired|certificate .*expired", RegexOption.IGNORE_CASE) to "Check automatic date and time, then retry.",
        Regex("failure resolving|could not resolve|name or service not known", RegexOption.IGNORE_CASE) to "DNS lookup failed. Check your connection or try another network.",
        Regex("403\\s+Forbidden|470\\s+|407\\s+|network is unreachable|could not connect|connection (timed out|failed|refused)|no route to host", RegexOption.IGNORE_CASE) to "Check network access to the Debian mirror or switch networks.",
        Regex("NO_PUBKEY|signature|not signed|certificate verification|hash sum mismatch", RegexOption.IGNORE_CASE) to "Repository verification failed. Check the clock and network, then retry.",
        Regex("could not (get|open) lock|unable to acquire .*lock", RegexOption.IGNORE_CASE) to "Wait for other installs to finish, then retry.",
        Regex("permission denied|operation not permitted|proot error|sub-process .*error code", RegexOption.IGNORE_CASE) to "See the Debian self-test and job details in Installations.",
    )

    fun updateFailed(r: GuestResult): Boolean = !r.ok || failedList.containsMatchIn(r.stderr) || failedList.containsMatchIn(r.stdout)

    private val stale = Regex("""(?i)(release file .* is expired|file has unexpected size|hash sum mismatch|mirror sync in progress)""")

    private val tls = Regex("""(?i)(certificate verify failed|ssl connection failed|server certificate verification failed)""")

    /** apt could not verify an HTTPS mirror's certificate. */
    fun tlsVerifyFailed(r: GuestResult): Boolean = !r.timedOut && !r.cancelled && r.startError == null &&
        (tls.containsMatchIn(r.stderr) || tls.containsMatchIn(r.stdout))

    /** apt got an out-of-date index from the mirror path (usually a caching proxy on plain HTTP). */
    fun staleIndex(r: GuestResult): Boolean = !r.timedOut && !r.cancelled && r.startError == null &&
        (stale.containsMatchIn(r.stderr) || stale.containsMatchIn(r.stdout))

    fun ipv6RouteFailed(r: GuestResult): Boolean = !r.timedOut && !r.cancelled && r.startError == null &&
        (r.stderr.lineSequence() + r.stdout.lineSequence()).any { ipv6Unreachable.containsMatchIn(it) && ipv6Address.containsMatchIn(it) }

    fun sanitize(text: String): String = query.replace(credential.replace(text, "$1[redacted]@"), "$1")

    fun summary(output: String): String? {
        val lines = output.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("==") }.toList()
        val cause = causes.firstNotNullOfOrNull { (pattern, hint) ->
            lines.firstOrNull { pattern.containsMatchIn(it) }?.let { it to hint }
        }
        val detail = cause?.first ?: lines.firstOrNull { it.startsWith("E:") || it.startsWith("dpkg: error") }
            ?: lines.firstOrNull { failedList.containsMatchIn(it) } ?: return null
        val clean = control.replace(sanitize(detail), " ").take(220)
        return listOfNotNull(clean, cause?.second).joinToString("\n")
    }

    fun failure(what: String, r: GuestResult): DependencyInstallException {
        val tail = (r.stdout.lines().takeLast(40) + r.stderr.lines().takeLast(40)).filter { it.isNotBlank() }.joinToString("\n")
        val reason = when {
            r.startError != null -> sanitize(r.startError).take(200)
            r.timedOut -> "Timed out. Check your connection and retry."
            else -> summary(r.stderr + "\n" + r.stdout) ?: "Open the failed job in Installations to see the package log."
        }
        val code = r.exitCode?.takeIf { it != 0 }?.let { " (exit $it)" }.orEmpty()
        return DependencyInstallException("$what$code: $reason", sanitize(tail))
    }
}

/** Resolve only standard mirror names through Android (including Private DNS and DNS64).
 * Bind the result for one apt process; never pin addresses in a user's distribution. */
object DebianMirrorHosts {
    private val mirrors = listOf("deb.debian.org", "security.debian.org")

    fun generate(resolve: (String) -> Array<InetAddress> = InetAddress::getAllByName): String? {
        val entries = mirrors.flatMap { host ->
            runCatching { resolve(host).toList() }.getOrDefault(emptyList())
                .filterNot { it.isAnyLocalAddress || it.isLoopbackAddress || it.isLinkLocalAddress || it.isMulticastAddress }
                .mapNotNull { it.hostAddress?.takeIf { addr -> '%' !in addr } }.distinct().take(8)
                .map { "$it $host" }
        }
        if (entries.isEmpty()) return null
        return RootfsPreparer.HOSTS + "\n" + entries.joinToString("\n", postfix = "\n")
    }
}
