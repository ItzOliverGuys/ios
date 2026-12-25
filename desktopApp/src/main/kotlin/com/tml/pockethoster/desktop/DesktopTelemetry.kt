package com.tml.pockethoster.desktop

import java.io.File
import java.util.concurrent.TimeUnit

object DesktopTelemetry {
    private val JOINED = Regex("""^(?:\[[^\]]*]\s*)?(.+?)\s+has joined\.$""")
    private val LEFT = Regex("""^(?:\[[^\]]*]\s*)?(.+?)\s+has left\.$""")
    private val PLAYING_COUNT = Regex("""^(\d+)\s+players?\s+connected\.?$""", RegexOption.IGNORE_CASE)
    private val PLAYING_ENTRY = Regex("""^(.+?)\s+\(\d{1,3}(?:\.\d{1,3}){3}(?::\d+)?\)$""")
    private val LINUX_VM_RSS = Regex("""^VmRSS:\s+(\d+)\s+kB$""")

    fun readProcessTreeRssBytes(proc: Process?, os: DesktopOs): Long {
        if (proc == null || !proc.isAlive) return 0L
        val pids = buildList {
            runCatching { add(proc.pid()) }
            runCatching { proc.toHandle().descendants().forEach { add(it.pid()) } }
        }.distinct()
        if (pids.isEmpty()) return 0L
        return when (os) {
            DesktopOs.LINUX -> pids.sumOf { readLinuxProcRssBytes(it) }
            DesktopOs.WINDOWS -> pids.sumOf { readWindowsTasklistRssBytes(it) }
            DesktopOs.MACOS -> 0L
        }
    }

    private fun readLinuxProcRssBytes(pid: Long): Long = runCatching {
        val status = File("/proc/$pid/status")
        if (!status.isFile) return 0L
        status.useLines { lines ->
            for (line in lines) {
                val m = LINUX_VM_RSS.matchEntire(line.trim())
                if (m != null) return m.groupValues[1].toLong() * 1024L
            }
        }
        0L
    }.getOrDefault(0L)

    private fun readWindowsTasklistRssBytes(pid: Long): Long = runCatching {
        val p = ProcessBuilder("tasklist", "/FI", "PID eq $pid", "/FO", "CSV", "/NH")
            .redirectErrorStream(true)
            .start()
        val out = p.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        p.waitFor(2, TimeUnit.SECONDS)
        val line = out.lineSequence().firstOrNull { it.startsWith("\"") } ?: return 0L
        val cols = line.split("\",\"").map { it.trim('"') }
        val memStr = cols.lastOrNull() ?: return 0L
        val kb = memStr.filter { it.isDigit() }.toLongOrNull() ?: return 0L
        kb * 1024L
    }.getOrDefault(0L)

    class PlayerTracker {
        private val names = LinkedHashSet<String>()
        private var countOverride: Int? = null

        @Synchronized
        fun reset() {
            names.clear()
            countOverride = null
        }

        @Synchronized
        fun onLine(rawLine: String): Boolean {
            val line = rawLine.trim().trimStart('\uFEFF', ':', ' ')
            if (line.isEmpty()) return false
            JOINED.matchEntire(line)?.let { m ->
                val player = m.groupValues[1].trim()
                if (player.isNotEmpty() && !player.equals("Server", ignoreCase = true)) {
                    names.add(player)
                    countOverride = null
                    return true
                }
            }
            LEFT.matchEntire(line)?.let { m ->
                val player = m.groupValues[1].trim()
                val removed = names.removeIf { it.equals(player, ignoreCase = true) }
                if (removed) {
                    countOverride = null
                    return true
                }
            }
            PLAYING_ENTRY.matchEntire(line)?.let { m ->
                val player = m.groupValues[1].trim()
                if (player.isNotEmpty()) {
                    names.add(player)
                    return true
                }
            }
            PLAYING_COUNT.matchEntire(line)?.let { m ->
                val c = m.groupValues[1].toIntOrNull() ?: return false
                if (c == 0) names.clear()
                countOverride = c
                return true
            }
            return false
        }

        @Synchronized
        fun snapshot(): Pair<Int, List<String>> {
            val list = names.toList()
            val count = maxOf(list.size, countOverride ?: 0)
            return count to list
        }
    }

    class LowMemoryGuard(
        private val highRssRatio: Double = 0.85,
        private val requiredConsecutive: Int = 2,
        private val cooldownMs: Long = 180_000L,
    ) {
        private var streak = 0
        private var lastSaveAt = Long.MIN_VALUE

        @Synchronized
        fun reset() {
            streak = 0
            lastSaveAt = Long.MIN_VALUE
        }

        @Synchronized
        fun evaluate(rssBytes: Long, memoryLimitMb: Int, nowMs: Long): Boolean {
            if (rssBytes <= 0L || memoryLimitMb <= 0) {
                streak = 0
                return false
            }
            val limitBytes = memoryLimitMb.toLong() * 1024L * 1024L
            if (rssBytes.toDouble() / limitBytes.toDouble() < highRssRatio) {
                streak = 0
                return false
            }
            streak++
            if (streak < requiredConsecutive) return false
            if (lastSaveAt != Long.MIN_VALUE && (nowMs - lastSaveAt) < cooldownMs) return false
            lastSaveAt = nowMs
            streak = 0
            return true
        }
    }
}
