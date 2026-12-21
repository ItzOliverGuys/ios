package com.tml.pockethoster.domain

import com.tml.pockethoster.data.ServerRepository
import java.io.File
import java.util.Properties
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

        // Switching to CUSTOM clears preset host/token and keeps port inside 1024..65535.
        val custom = start.withPreset(FrpRelayPreset.CUSTOM, rng)
        assertEquals("", custom.effectiveAddr())
        assertEquals(7000, custom.effectiveControlPort())
        assertEquals("", custom.effectiveToken())
        assertEquals(42713, custom.remotePort)

        // Switching back from an out-of-range custom port re-rolls into FREEFRP's 10000..60000 range.
        val outOfRangeCustom = custom.copy(remotePort = 2048)
        val back = outOfRangeCustom.withPreset(FrpRelayPreset.FREEFRP, rng)
        assertTrue(back.remotePort!! in FrpRelayPreset.FREEFRP.portRange)
        assertEquals("140.238.31.98", back.effectiveAddr())
        assertEquals(8000, back.effectiveControlPort())
        assertEquals("public.freefrp.com", back.effectiveToken())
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
    fun repositoryPersistsPublicIpAndMigratesLegacyBrokenRelays() {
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
                preset = FrpRelayPreset.CUSTOM,
                serverAddr = "relay.example.org",
                serverPort = 7000,
                authToken = "secret-token",
                remotePort = 32147,
            ),
        )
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
        assertEquals(FrpRelayPreset.CUSTOM, reloadedTml.publicIp.preset)
        assertEquals("relay.example.org:32147", reloadedTml.publicIp.publicEndpoint())
        assertNotNull(updatedTml)
        assertNull(PublicIpConfig(enabled = true, remotePort = null).publicEndpoint())

        // Verify legacy wo25 and freefrp_net profiles auto-migrate cleanly to FREEFRP
        val propsFile = File(filesDir, "profiles/${tml.id}/server.properties")
        for (legacyKey in listOf("wo25", "freefrp_net")) {
            val props = Properties().apply { propsFile.inputStream().use(::load) }
            props.setProperty("publicIpPreset", legacyKey)
            props.setProperty("publicIpAddr", "old.dead.relay")
            props.setProperty("publicIpControlPort", "27100")
            props.setProperty("publicIpToken", "dead-token")
            propsFile.outputStream().use { props.store(it, null) }

            val migrated = ServerRepository(filesDir).loadServer(tml.id)!!
            assertEquals(FrpRelayPreset.FREEFRP, migrated.publicIp.preset)
            assertEquals(FrpRelayPreset.FREEFRP.serverAddr, migrated.publicIp.serverAddr)
            assertEquals(FrpRelayPreset.FREEFRP.serverPort, migrated.publicIp.serverPort)
            assertEquals(FrpRelayPreset.FREEFRP.authToken, migrated.publicIp.authToken)
        }
    }
}
