package com.tml.pockethoster.linux

import java.net.InetAddress
import java.net.ServerSocket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FrpRelayProbeTest {
    @Test
    fun reportsReachableForListeningLoopbackSocket() {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            val result = FrpRelayProbe.probe("127.0.0.1", server.localPort, timeoutMs = 1_500)
            assertTrue("Expected Reachable, got $result", result is RelayProbeResult.Reachable)
            val ok = result as RelayProbeResult.Reachable
            assertEquals("127.0.0.1", ok.host)
            assertEquals(server.localPort, ok.port)
            assertTrue(ok.latencyMs >= 1L)
        }
    }

    @Test
    fun reportsUnreachableForInvalidInputOrClosedPort() {
        val invalid = FrpRelayProbe.probe("", 7000)
        assertTrue(invalid is RelayProbeResult.Unreachable)

        val closedPort = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort }
        val closed = FrpRelayProbe.probe("127.0.0.1", closedPort, timeoutMs = 1_000)
        assertTrue("Expected Unreachable for closed port, got $closed", closed is RelayProbeResult.Unreachable)
    }
}
