package com.tml.pockethoster.install

import org.junit.Assert.assertEquals
import org.junit.Test

class CreateAutoStartTest {
    private fun decide(tml: Boolean = true, gate: LinuxStartGate = LinuxStartGate.START, other: Boolean = false) =
        CreateAutoStart.decide(isTModLoaderServer = tml, startGate = gate, anotherServerActive = other)

    @Test
    fun readyTModLoaderServerStartsAndOpensConsole() {
        assertEquals(AfterCreate.START_AND_OPEN_CONSOLE, decide())
    }

    @Test
    fun missingLinuxComponentsShowTheSetupInstead() {
        assertEquals(AfterCreate.SETUP_INCOMPLETE, decide(gate = LinuxStartGate.INSTALL_COMPONENTS))
        // Setup wins over another running server: the dialog explains what is missing first.
        assertEquals(AfterCreate.SETUP_INCOMPLETE, decide(gate = LinuxStartGate.INSTALL_COMPONENTS, other = true))
    }

    @Test
    fun missingTModLoaderShowsTheExistingMessage() {
        assertEquals(AfterCreate.TMODLOADER_MISSING, decide(gate = LinuxStartGate.INSTALL_TMODLOADER))
    }

    @Test
    fun anotherRunningServerIsNotInterrupted() {
        assertEquals(AfterCreate.OTHER_SERVER_RUNNING, decide(other = true))
    }

    @Test
    fun nonTModLoaderServersAreNotStarted() {
        for (gate in LinuxStartGate.entries) assertEquals(AfterCreate.NOTHING, decide(tml = false, gate = gate))
    }

    @Test
    fun matchesTheStartGateUsedByStart() {
        // The same LinuxSetup.startGate Start uses decides what Create does.
        assertEquals(
            AfterCreate.SETUP_INCOMPLETE,
            decide(gate = LinuxSetup.startGate(isTModLoaderServer = true, allInstalled = false, hasTModLoaderInstalled = true)),
        )
        assertEquals(
            AfterCreate.START_AND_OPEN_CONSOLE,
            decide(gate = LinuxSetup.startGate(isTModLoaderServer = true, allInstalled = true, hasTModLoaderInstalled = true)),
        )
    }
}
