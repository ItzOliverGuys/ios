package com.tml.pockethoster.service

import com.tml.pockethoster.domain.PublicIpConfig
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.domain.WorldDifficulty
import com.tml.pockethoster.domain.WorldSettings
import com.tml.pockethoster.domain.WorldSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** One address per server: live public > configured public > LAN. */
class ServerAddressTest {
    private val port = 7777

    private fun server(publicIp: PublicIpConfig = PublicIpConfig()) = ServerConfig(
        id = "s1",
        name = "Test server",
        software = ServerSoftware.TMODLOADER,
        version = null,
        world = WorldSettings(
            worldName = "World",
            worldSize = WorldSize.SMALL,
            difficulty = WorldDifficulty.NORMAL,
            seed = "",
            maxPlayers = 8,
            port = port,
        ),
        createdAt = 0L,
        publicIp = publicIp,
    )

    private fun status(
        activeServerId: String? = "s1",
        publicAddress: String? = null,
        tunnelState: TunnelState = TunnelState.OFF,
    ) = ServerRunStatus(
        activeServerId = activeServerId,
        publicAddress = publicAddress,
        tunnelState = tunnelState,
    )

    @Test
    fun `lan endpoint when public ip is off`() {
        val endpoint = ServerAddress.of(server(), status())
        assertEquals(ServerAddress.Kind.LAN, endpoint.kind)
        assertTrue(endpoint.text.endsWith(":$port"))
    }

    @Test
    fun `configured public endpoint when public ip is on`() {
        val endpoint = ServerAddress.of(server(PublicIpConfig(enabled = true, remotePort = port)), status())
        assertEquals(ServerAddress.Kind.PUBLIC, endpoint.kind)
        assertEquals("140.238.31.98:$port", endpoint.text)
    }

    @Test
    fun `live tunnel address wins while this server runs`() {
        val endpoint = ServerAddress.of(
            server(PublicIpConfig(enabled = true, remotePort = port)),
            status(publicAddress = "203.0.113.9:12345", tunnelState = TunnelState.CONNECTED),
        )
        assertEquals(ServerAddress.Kind.LIVE_PUBLIC, endpoint.kind)
        assertTrue(endpoint.isLive)
        assertEquals("203.0.113.9:12345", endpoint.text)
    }

    @Test
    fun `another server's run does not leak into this one`() {
        val endpoint = ServerAddress.of(
            server(PublicIpConfig(enabled = true, remotePort = port)),
            status(activeServerId = "other", publicAddress = "203.0.113.9:12345", tunnelState = TunnelState.CONNECTED),
        )
        assertEquals(ServerAddress.Kind.PUBLIC, endpoint.kind)
        assertEquals("140.238.31.98:$port", endpoint.text)
    }

    @Test
    fun `tunnel that is not connected yet shows the configured address`() {
        val endpoint = ServerAddress.of(
            server(PublicIpConfig(enabled = true, remotePort = port)),
            status(publicAddress = "203.0.113.9:12345", tunnelState = TunnelState.CONNECTING),
        )
        assertEquals(ServerAddress.Kind.PUBLIC, endpoint.kind)
        assertEquals("140.238.31.98:$port", endpoint.text)
    }
}
