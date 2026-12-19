package com.tml.pockethoster.linux

import java.io.File

/**
 * Finds every process started under a PRoot process, from /proc, so a force stop can kill the
 * whole tree (PRoot, the dotnet server and anything it started). Android lets an app read and
 * signal only its own processes, which is exactly this tree. Parsing is pure and unit-tested.
 */
object ProcessTree {
    /** pid -> parent pid from the text of /proc/<pid>/stat ("pid (comm) state ppid ..."). */
    fun parentOf(statLine: String): Int? {
        // comm may contain spaces and parentheses; the fields after the last ')' are fixed.
        val close = statLine.lastIndexOf(')')
        if (close < 0) return null
        val fields = statLine.substring(close + 1).trim().split(' ')
        return fields.getOrNull(1)?.toIntOrNull()
    }

    /** All descendants of [root] in [parents] (pid -> ppid), deepest first, without [root]. */
    fun descendants(root: Int, parents: Map<Int, Int>): List<Int> {
        val children = parents.entries.groupBy({ it.value }, { it.key })
        val out = mutableListOf<Int>()
        fun visit(pid: Int, depth: Int) {
            if (depth > 64) return
            children[pid].orEmpty().forEach { child ->
                if (child != root && child !in out) {
                    visit(child, depth + 1)
                    out += child
                }
            }
        }
        visit(root, 0)
        return out
    }

    /** pid -> ppid for every process this app can see in [proc]. */
    fun snapshot(proc: File = File("/proc")): Map<Int, Int> {
        val map = HashMap<Int, Int>()
        proc.listFiles()?.forEach { dir ->
            val pid = dir.name.toIntOrNull() ?: return@forEach
            val line = runCatching { File(dir, "stat").readText() }.getOrNull() ?: return@forEach
            parentOf(line)?.let { map[pid] = it }
        }
        return map
    }

    /** The command line of [pid] with NULs as spaces, or null when it is gone. */
    fun commandLine(pid: Int, proc: File = File("/proc")): String? =
        runCatching { File(proc, "$pid/cmdline").readText().replace('\u0000', ' ').trim() }.getOrNull()?.takeIf { it.isNotEmpty() }
}
