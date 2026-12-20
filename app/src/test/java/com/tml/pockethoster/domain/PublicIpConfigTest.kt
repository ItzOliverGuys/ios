package com.tml.pockethoster.domain

import com.tml.pockethoster.data.ServerRepository
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PublicIpConfigTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun nonRoundPortAvoidsRoundMultiplesAndStaysInRange() {
        val rng = Random(42)
        val range = 10000..60000
        repeat(50) {
            val p = PublicIpPorts.pickNonRoundPort(range, rng)
            assertTrue(p in range)
            assertTrue(PublicIpPorts.isNonRound(p))
        }
        assertFalse(PublicIpPorts.isNonRound(17777))
        assertFalse(PublicIpPorts.isNonRound(10000))
        assertFalse(PublicIpPorts.isNonRound(42700))
        assertFalse(PublicIpPorts.isNonRound(42710))
        assertFalse(PublicIpPorts.isNonRound(22222))
        assertTrue(PublicIpPorts.isNonRound(42713))
    }

    @Test
    fun presetSwitchingPreservesOrRerollsRemotePort() {
        val rng = Random(7)
        val start = PublicIpConfig(enabled = true, remotePort = 42713)
        assertEquals("140.238.31.98:42713", start.publicEndpoint())

        val highPort = PublicIpConfig(enabled = true, remotePort = 55123)
        // 55123 is outside freefrp.net's 10001..50000 range, so it re-rolls inside 10001..50000.
        val net = highPort.withPreset(FrpRelayPreset.FREEFRP_NET, rng)
        assertEquals("frp.freefrp.net", net.effectiveAddr())
        assertEquals(7000, net.effectiveControlPort())
        assertEquals("freefrp.net", net.effectiveToken())
        assertTrue(net.remotePort!! in 10001..50000)

        // Switching back to freefrp.com keeps the port since 10001..50000 is inside 10000..60000.
        val back = net.withPreset(FrpRelayPreset.FREEFRP, rng)
        assertEquals(net.remotePort, back.remotePort)
        assertEquals("140.238.31.98", back.effectiveAddr())
    }

    @Test
    fun validatorChecksEnabledFieldsAndIgnoresDisabledOnes() {
        val disabledBad = PublicIpConfig(enabled = false, preset = FrpRelayPreset.CUSTOM, serverAddr = "", serverPort = 0, remotePort = null)
        assertTrue(ServerConfigValidator.validatePublicIp(disabledBad).isEmpty())

        val badCustom = PublicIpConfig(
            enabled = true,
            preset = FrpRelayPreset.CUSTOM,
            serverAddr = "bad host\"",
            serverPort = 70000,
            authToken = "bad\ntoken",
            remotePort = null,
        )
        val issues = ServerConfigValidator.validatePublicIp(badCustom)
        assertTrue(ValidationIssue.FRP_SERVER_ADDR_INVALID in issues)
        assertTrue(ValidationIssue.FRP_CONTROL_PORT_OUT_OF_RANGE in issues)
        assertTrue(ValidationIssue.FRP_REMOTE_PORT_OUT_OF_RANGE in issues)
        assertTrue(ValidationIssue.FRP_TOKEN_INVALID in issues)

        val validCustomNoToken = PublicIpConfig(
            enabled = true,
            preset = FrpRelayPreset.CUSTOM,
            serverAddr = "relay.example.com",
            serverPort = 7000,
            authToken = "",
            remotePort = 42713,
        )
        assertTrue(ServerConfigValidator.validatePublicIp(validCustomNoToken).isEmpty())
    }

    @Test
    fun repositoryPersistsPublicIpForTerrariaAndTmodloader() {
        val filesDir = tempFolder.newFolder("files")
        val repo = ServerRepository(filesDir)

        val terraria = repo.createServer(
            ServerDraft(
                name = "Vanilla",
                software = ServerSoftware.TERRARIA,
                worldName = "W1",
                publicIp = PublicIpConfig(enabled = true, remotePort = 42713),
            ),
        )
        val tml = repo.createServer(
            ServerDraft(
                name = "Modded",
                software = ServerSoftware.TMODLOADER,
                worldName = "W2",
            ),
        )

        val updatedTml = repo.setPublicIp(
            tml.id,
            PublicIpConfig(
                enabled = true,
                preset = FrpRelayPreset.FREEFRP_NET,
                serverAddr = FrpRelayPreset.FREEFRP_NET.serverAddr,
                serverPort = FrpRelayPreset.FREEFRP_NET.serverPort,
                authToken = FrpRelayPreset.FREEFRP_NET.authToken,
                remotePort = 32147,
            ),
        )
        // Editing general server settings preserves Public IP settings.
        repo.updateServer(
            terraria.id,
            ServerDraft(
                name = "Vanilla Renamed",
                software = ServerSoftware.TERRARIA,
                worldName = "W1",
                port = 7778,
            ),
        )

        val reloaded = ServerRepository(filesDir)
        val reloadedTerraria = reloaded.loadServer(terraria.id)!!
        val reloadedTml = reloaded.loadServer(tml.id)!!

        assertTrue(reloadedTerraria.publicIp.enabled)
        assertEquals("140.238.31.98:42713", reloadedTerraria.publicIp.publicEndpoint())
        assertEquals(7778, reloadedTerraria.world.port)

        assertTrue(reloadedTml.publicIp.enabled)
        assertEquals(FrpRelayPreset.FREEFRP_NET, reloadedTml.publicIp.preset)
        assertEquals("frp.freefrp.net:32147", reloadedTml.publicIp.publicEndpoint())
        assertNotNull(updatedTml)
        assertNull(PublicIpConfig(enabled = true, remotePort = null).publicEndpoint())
    }
}
