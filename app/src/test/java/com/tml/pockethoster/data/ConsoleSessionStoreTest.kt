package com.tml.pockethoster.data

import com.tml.pockethoster.service.ConsoleLine
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ConsoleSessionStoreTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun eachRunSavesItsOwnSessionAndServersStayIsolated() {
        val serverALogs = tempFolder.newFolder("serverA_logs")
        val serverBLogs = tempFolder.newFolder("serverB_logs")

        val storeA = ConsoleSessionStore(serverALogs)
        val storeB = ConsoleSessionStore(serverBLogs)

        val run1 = storeA.startSession(startedAtMillis = 1_700_000_000_000L)
        run1.writeLine(ConsoleLine("12:00:01", "Server A boot"))
        run1.writeLine(ConsoleLine("12:00:02", "Oops warning", isError = true))
        run1.finish(exitCode = 0, summary = "Stopped (exit 0)")

        val run2 = storeA.startSession(startedAtMillis = 1_700_000_060_000L)
        run2.writeLine(ConsoleLine("12:01:01", "Server A second run"))
        run2.finish(exitCode = 1, summary = "Exited with code 1")

        // Server B has zero sessions from Server A
        assertTrue(storeB.listSessions().isEmpty())

        val sessionsA = storeA.listSessions()
        assertEquals(2, sessionsA.size)
        assertEquals(run2.sessionId, sessionsA[0].id)
        assertEquals(1, sessionsA[0].exitCode)
        assertEquals(run1.sessionId, sessionsA[1].id)
        assertEquals(0, sessionsA[1].exitCode)

        val run1Lines = storeA.readSessionLines(run1.sessionId)
        assertEquals(2, run1Lines.size)
        assertEquals("Server A boot", run1Lines[0].text)
        assertFalse(run1Lines[0].isError)
        assertEquals("Oops warning", run1Lines[1].text)
        assertTrue(run1Lines[1].isError)

        // latest.log mirrors the most recent run for backwards compatibility
        val latestFile = File(serverALogs, "latest.log")
        assertTrue(latestFile.isFile)
        assertTrue(latestFile.readText().contains("Server A second run"))

        // Deleting one session leaves the other intact
        assertTrue(storeA.deleteSession(run1.sessionId))
        assertEquals(listOf(run2.sessionId), storeA.listSessions().map { it.id })
    }

    @Test
    fun ensureEnabledFileExistsWritesEmptyArrayForStrictPerServerMods() {
        val modsDir = tempFolder.newFolder("strict_mods")
        val repo = ModRepository(modsDir)
        repo.ensureEnabledFileExists()

        val enabledFile = File(modsDir, "enabled.json")
        assertTrue(enabledFile.isFile)
        assertTrue(repo.readEnabledIds().isEmpty())
    }
}
