package com.tml.pockethoster.linux

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ServerTelemetryTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun parsesVmRssAndSumsProcessTreeMemory() {
        val statusSample = """
            Name:   dotnet
            VmSize:  2097152 kB
            VmRSS:    512000 kB
            Threads: 24
        """.trimIndent()
        assertEquals(512_000L * 1024L, ServerTelemetry.parseVmRssBytes(statusSample))
        assertNull(ServerTelemetry.parseVmRssBytes("Name: zombie\nState: Z\n"))

        // Synthetic /proc tree: root PID 100 -> child PID 101 -> grandchild PID 102, unrelated PID 200
        val fakeProc = tempFolder.newFolder("proc")
        fun writeProc(pid: Int, ppid: Int, rssKb: Long) {
            val d = File(fakeProc, pid.toString()).apply { mkdirs() }
            File(d, "stat").writeText("$pid (proc$pid) S $ppid 1 1 0 0")
            File(d, "status").writeText("Name:\tproc$pid\nVmRSS:\t$rssKb kB\n")
        }
        writeProc(100, 1, 10_000)
        writeProc(101, 100, 200_000)
        writeProc(102, 101, 50_000)
        writeProc(200, 1, 999_999)

        val total = ServerTelemetry.readProcessTreeRssBytes(100, proc = fakeProc)
        assertEquals((10_000L + 200_000L + 50_000L) * 1024L, total)
    }

    @Test
    fun tracksPlayersAcrossJoinLeaveAndEmptyMessages() {
        val tracker = ServerTelemetry.PlayerPresenceTracker()
        assertEquals(0, tracker.count())

        assertTrue(tracker.onLine("[12:00:01] [Server/INFO]: Tiki has joined."))
        assertTrue(tracker.onLine(": Shizu has joined."))
        assertEquals(listOf("Tiki", "Shizu"), tracker.snapshot())
        assertEquals(2, tracker.count())

        // Duplicate join does not double-count
        assertFalse(tracker.onLine("Tiki has joined."))
        assertEquals(2, tracker.count())

        assertTrue(tracker.onLine("Tiki has left."))
        assertEquals(listOf("Shizu"), tracker.snapshot())

        assertTrue(tracker.onLine("No players connected."))
        assertEquals(0, tracker.count())
    }

    @Test
    fun crashRestartGuardLimitsRestartsWithinSlidingWindow() {
        val guard = ServerTelemetry.CrashRestartGuard(maxRestarts = 3, windowMillis = 600_000L)
        val t0 = 1_000_000L
        assertEquals(1, guard.recordCrashAndAllowRestart(t0))
        assertEquals(2, guard.recordCrashAndAllowRestart(t0 + 60_000L))
        assertEquals(3, guard.recordCrashAndAllowRestart(t0 + 120_000L))
        // 4th crash inside 10-minute window is blocked
        assertNull(guard.recordCrashAndAllowRestart(t0 + 180_000L))
        // Once the first crash ages past the window, restart is allowed again
        assertEquals(3, guard.recordCrashAndAllowRestart(t0 + 601_000L))
    }

    @Test
    fun formatsUptimeCompactly() {
        assertEquals("45s", ServerTelemetry.formatUptime(45_000L))
        assertEquals("14m", ServerTelemetry.formatUptime(14 * 60_000L))
        assertEquals("2h 5m", ServerTelemetry.formatUptime((2 * 3600 + 5 * 60) * 1000L))
        assertEquals("1d 3h", ServerTelemetry.formatUptime((27 * 3600) * 1000L))
    }
}
