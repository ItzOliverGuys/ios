package com.tml.pockethoster.linux

import java.io.File

/**
 * Pure Linux `/proc` telemetry, Terraria/tModLoader player presence parsing, crash watchdog
 * loop guard, and uptime formatting. Unit-tested on the JVM without Android dependencies.
 */
object ServerTelemetry {
    private val VM_RSS_REGEX = Regex("""^VmRSS:\s+(\d+)\s*kB""", RegexOption.MULTILINE)
    private val ANSI_REGEX = Regex("""\u001B\[[0-9;]*[A-Za-z]""")
    private val LEADING_PREFIX_REGEX = Regex("""^(?:\[\d{2}:\d{2}:\d{2}(?:\.\d+)?]\s*|\[[^\]]+]\s*|:\s*)+""")
    private val JOIN_REGEX = Regex("""^(.+?)\s+has joined\.?$""")
    private val LEAVE_REGEX = Regex("""^(.+?)\s+has left\.?$""")

    /** Parses `VmRSS: <N> kB` from `/proc/<pid>/status` and returns bytes, or null if absent. */
    fun parseVmRssBytes(statusText: String): Long? {
        val match = VM_RSS_REGEX.find(statusText) ?: return null
        val kb = match.groupValues[1].toLongOrNull() ?: return null
        return kb * 1024L
    }

    /**
     * Sums resident memory (`VmRSS`) across [rootPid] and all its visible descendant processes
     * under PRoot. Returns 0 when the process has already exited.
     */
    fun readProcessTreeRssBytes(rootPid: Int, proc: File = File("/proc")): Long {
        if (rootPid <= 0) return 0L
        val parents = ProcessTree.snapshot(proc)
        val pids = buildSet {
            add(rootPid)
            addAll(ProcessTree.descendants(rootPid, parents))
        }
        var total = 0L
        for (pid in pids) {
            val status = runCatching { File(proc, "$pid/status").readText() }.getOrNull() ?: continue
            total += parseVmRssBytes(status) ?: 0L
        }
        return total
    }

    /** Strips ANSI color sequences and leading console timestamps/tags from a server line. */
    fun cleanConsoleLine(rawLine: String): String {
        val noAnsi = ANSI_REGEX.replace(rawLine, "").trim().trimStart('\uFEFF')
        return LEADING_PREFIX_REGEX.replace(noAnsi, "").trim()
    }

    /** Compact human-readable uptime: `"42s"`, `"12m"`, `"2h 15m"`, `"1d 4h"`. */
    fun formatUptime(elapsedMillis: Long): String {
        val totalSec = (elapsedMillis / 1000L).coerceAtLeast(0L)
        val days = totalSec / 86_400L
        val hours = (totalSec % 86_400L) / 3_600L
        val mins = (totalSec % 3_600L) / 60L
        val secs = totalSec % 60L
        return when {
            days > 0L -> "${days}d ${hours}h"
            hours > 0L -> "${hours}h ${mins}m"
            mins > 0L -> "${mins}m"
            else -> "${secs}s"
        }
    }

    /** Tracks online players from Terraria and tModLoader stdout lines. */
    class PlayerPresenceTracker {
        private val players = LinkedHashSet<String>()

        @Synchronized
        fun reset() {
            players.clear()
        }

        @Synchronized
        fun snapshot(): List<String> = players.toList()

        @Synchronized
        fun count(): Int = players.size

        @Synchronized
        fun onLine(rawLine: String): Boolean {
            val clean = cleanConsoleLine(rawLine)
            if (clean.isEmpty()) return false
            if (clean.equals("No players connected.", ignoreCase = true)) {
                val changed = players.isNotEmpty()
                players.clear()
                return changed
            }
            JOIN_REGEX.matchEntire(clean)?.let { m ->
                val name = m.groupValues[1].trim()
                if (name.isNotEmpty() && name.length <= 40) {
                    return players.add(name)
                }
            }
            LEAVE_REGEX.matchEntire(clean)?.let { m ->
                val name = m.groupValues[1].trim()
                if (name.isNotEmpty()) {
                    return players.remove(name)
                }
            }
            return false
        }
    }

    /**
     * Sliding-window crash loop guard for the auto-restart watchdog.
     * Allows at most [maxRestarts] automatic restarts within [windowMillis].
     */
    class CrashRestartGuard(
        val maxRestarts: Int = 3,
        val windowMillis: Long = 10L * 60L * 1000L,
    ) {
        private val timestamps = ArrayDeque<Long>()

        @Synchronized
        fun reset() {
            timestamps.clear()
        }

        @Synchronized
        fun recentCrashCount(nowMillis: Long): Int {
            prune(nowMillis)
            return timestamps.size
        }

        @Synchronized
        fun recordCrashAndAllowRestart(nowMillis: Long): Int? {
            prune(nowMillis)
            if (timestamps.size >= maxRestarts) return null
            timestamps.addLast(nowMillis)
            return timestamps.size
        }

        private fun prune(nowMillis: Long) {
            while (timestamps.isNotEmpty() && nowMillis - timestamps.first() > windowMillis) {
                timestamps.removeFirst()
            }
        }
    }
}
