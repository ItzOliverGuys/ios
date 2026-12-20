package com.tml.pockethoster.engine

import com.tml.pockethoster.install.EnqueueResult
import com.tml.pockethoster.linux.ProotAvailability
import com.tml.pockethoster.service.ConsoleLine
import com.tml.pockethoster.service.ServerRunState
import com.tml.pockethoster.service.ServerRunStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProotEngineMappingTest {
    @Test
    fun everyRunStateMapsToTheSameEngineState() {
        ServerRunState.entries.forEach { assertEquals(it.name, it.toEngineRunState().name) }
    }

    @Test
    fun statusMapsIdsDetailAndExitCode() {
        val status = ServerRunStatus(
            activeServerId = "id", activeServerName = "Pocket", state = ServerRunState.ERROR,
            statusDetail = "Server process ended", lastExitCode = 134,
        )
        assertEquals(EngineState(EngineRunState.ERROR, "id", "Pocket", "Server process ended", 134), status.toEngineState())
    }

    @Test
    fun consoleLinesAndAvailabilityMap() {
        assertEquals(EngineConsoleLine("12:00:00", "hi", true), ConsoleLine("12:00:00", "hi", true).toEngineLine())
        assertEquals(EngineAvailability.Available, ProotAvailability.Available.toEngineAvailability())
        assertEquals(EngineAvailability.Unavailable("no proot"), ProotAvailability.Unavailable("no proot").toEngineAvailability())
    }

    @Test
    fun refusedInstallIsAFailure() {
        val result = EnqueueResult.NotInstallable("Not for this ABI").toEngineResult()
        assertTrue(result is EngineResult.Failed)
        assertEquals("Not for this ABI", (result as EngineResult.Failed).reason)
    }
}
