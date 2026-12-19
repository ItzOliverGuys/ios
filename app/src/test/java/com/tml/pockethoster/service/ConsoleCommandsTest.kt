package com.tml.pockethoster.service

import com.tml.pockethoster.service.ConsoleCommandAction.Hint
import com.tml.pockethoster.service.ConsoleCommandAction.SendToServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConsoleCommandsTest {
    private fun run(input: String, state: ServerRunState, active: Boolean = true, hasRestart: Boolean = false) =
        ConsoleCommands.interpret(input, state, active, hasRestart)

    @Test
    fun startStartsOnlyAStoppedServer() {
        assertEquals(ConsoleCommandAction.StartServer, run("start", ServerRunState.STOPPED))
        assertEquals(ConsoleCommandAction.StartServer, run("  START ", ServerRunState.ERROR))
        // Not the active server: it is stopped from its own point of view.
        assertEquals(ConsoleCommandAction.StartServer, run("start", ServerRunState.RUNNING, active = false))
        // Running: `start` is an ordinary line for the server.
        assertEquals(SendToServer("start"), run("start", ServerRunState.RUNNING))
    }

    @Test
    fun restartIsInterceptedOnlyWhileRunning() {
        assertEquals(ConsoleCommandAction.RestartServer, run("restart", ServerRunState.RUNNING))
        assertEquals(Hint(ConsoleCommands.HINT_RESTART_STOPPED), run("restart", ServerRunState.STOPPED))
        assertEquals(Hint(ConsoleCommands.HINT_RESTART_STOPPED), run("restart", ServerRunState.ERROR))
        assertEquals(Hint(ConsoleCommands.HINT_BUSY), run("restart", ServerRunState.STOPPING))
        // A server that reports its own restart command gets the line.
        assertEquals(SendToServer("restart"), run("restart", ServerRunState.RUNNING, hasRestart = true))
    }

    @Test
    fun otherLinesGoToStdinWhileRunningOrStarting() {
        assertEquals(SendToServer("save"), run(" save ", ServerRunState.RUNNING))
        assertEquals(SendToServer("say hi there"), run("say hi there", ServerRunState.RUNNING))
        assertEquals(SendToServer("playing"), run("playing", ServerRunState.STARTING))
        assertEquals(Hint(ConsoleCommands.HINT_NOT_RUNNING), run("save", ServerRunState.STOPPED))
        assertEquals(Hint(ConsoleCommands.HINT_BUSY), run("save", ServerRunState.STOPPING))
        assertEquals(Hint(ConsoleCommands.HINT_BUSY), run("start", ServerRunState.STARTING))
        assertEquals(ConsoleCommandAction.Ignore, run("   ", ServerRunState.RUNNING))
    }

    @Test
    fun hintsAreMarkedAsAppMessages() {
        listOf(ConsoleCommands.HINT_BUSY, ConsoleCommands.HINT_NOT_RUNNING, ConsoleCommands.HINT_RESTART_STOPPED, ConsoleCommands.HINT_OTHER_RUNNING)
            .forEach { assertTrue(it.startsWith("[Pocket Hoster] ")) }
    }

    @Test
    fun detectsAServerRestartCommandInHelpOutput() {
        assertTrue(ConsoleCommands.reportsRestartCommand("restart - Restarts the server"))
        assertTrue(ConsoleCommands.reportsRestartCommand(": restart"))
        assertFalse(ConsoleCommands.reportsRestartCommand("exit - Shutdown the server and save."))
        assertFalse(ConsoleCommands.reportsRestartCommand("Server will restart soon"))
    }

    @Test
    fun recognisesWorldGenProgressAndServerStarted() {
        assertTrue(ConsoleOutput.isProgressLine("0.0% - Generating world terrain - 2.1%"))
        assertTrue(ConsoleOutput.isProgressLine("100.0% - Final clean up - 99.9%"))
        assertTrue(ConsoleOutput.isProgressLine("0.0% -  - 0.0%"))
        assertFalse(ConsoleOutput.isProgressLine("Listening on port 7777"))
        assertTrue(ConsoleOutput.isServerStartedLine("Server started"))
        assertTrue(ConsoleOutput.isServerStartedLine(": Server started"))
        assertFalse(ConsoleOutput.isServerStartedLine("Server starting"))
    }
}
