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
    fun onlyFreefrpComIsUsed() {
        val config = PublicIpConfig(enabled = true, remotePort = 42713)
        assertEquals("140.238.31.98", config.effectiveAddr())
        assertEquals(8000, config.effectiveControlPort())
        assertEquals("public.freefrp.com", config.effectiveToken())
        assertEquals("140.238.31.98:42713", config.publicEndpoint())
        assertEquals(10000..60000, FreeFrpRelay.PORT_RANGE)
        assertEquals("0.68.0", FreeFrpRelay.FRPS_VERSION)
    }

    @Test
    fun validatorChecksEnabledFieldsAndIgnoresDisabledOnes() {
        assertTrue(ServerConfigValidator.validatePublicIp(PublicIpConfig(enabled = false, remotePort = null)).isEmpty())
        val missing = ServerConfigValidator.validatePublicIp(PublicIpConfig(enabled = true, remotePort = null))
        assertTrue(ValidationIssue.FRP_REMOTE_PORT_OUT_OF_RANGE in missing)
        assertTrue(ServerConfigValidator.validatePublicIp(PublicIpConfig(enabled = true, remotePort = 42713)).isEmpty())
        assertTrue(ValidationIssue.FRP_PORT_OUTSIDE_RELAY_RANGE in ServerConfigValidator.validatePublicIp(PublicIpConfig(enabled = true, remotePort = 7777)))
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
                port = 42713,
                publicIp = PublicIpConfig(enabled = true, remotePort = 42713),
            ),
        )
        val tml = repo.createServer(
            ServerDraft(
                name = "Modded",
                software = ServerSoftware.TMODLOADER,
                worldName = "W2",
                port = 32147,
            ),
        )

        val updatedTml = repo.setPublicIp(
            tml.id,
            PublicIpConfig(
                enabled = true,
                // Ignored: the relay's public port is always the server's own port.
                remotePort = 40001,
            ),
        )
        // Editing general server settings preserves Public IP settings, and the public port
        // follows the server's single port.
        repo.updateServer(
            terraria.id,
            ServerDraft(
                name = "Vanilla Renamed",
                software = ServerSoftware.TERRARIA,
                worldName = "W1",
                port = 42719,
            ),
        )

        val reloaded = ServerRepository(filesDir)
        val reloadedTerraria = reloaded.loadServer(terraria.id)!!
        val reloadedTml = reloaded.loadServer(tml.id)!!

        assertTrue(reloadedTerraria.publicIp.enabled)
        assertEquals("140.238.31.98:42719", reloadedTerraria.publicIp.publicEndpoint())
        assertEquals(42719, reloadedTerraria.world.port)

        assertTrue(reloadedTml.publicIp.enabled)
        assertEquals("140.238.31.98:32147", reloadedTml.publicIp.publicEndpoint())
        assertEquals(32147, updatedTml.publicIp.remotePort)
        assertNull(PublicIpConfig(enabled = true, remotePort = null).publicEndpoint())

        // Legacy relay profiles (wo25, freefrp_net, custom) load as freefrp.com: their stored
        // address, control port and token are ignored.
        val propsFile = File(filesDir, "profiles/${tml.id}/server.properties")
        for (legacyKey in listOf("wo25", "freefrp_net", "custom")) {
            val props = Properties().apply { propsFile.inputStream().use(::load) }
            props.setProperty("publicIpPreset", legacyKey)
            props.setProperty("publicIpAddr", "old.dead.relay")
            props.setProperty("publicIpControlPort", "27100")
            props.setProperty("publicIpToken", "dead-token")
            propsFile.outputStream().use { props.store(it, null) }

            val migrated = ServerRepository(filesDir).loadServer(tml.id)!!
            assertEquals(FreeFrpRelay.HOST, migrated.publicIp.effectiveAddr())
            assertEquals(FreeFrpRelay.CONTROL_PORT, migrated.publicIp.effectiveControlPort())
            assertEquals(FreeFrpRelay.TOKEN, migrated.publicIp.effectiveToken())
            assertTrue(migrated.world.port in FreeFrpRelay.PORT_RANGE)
            assertEquals(migrated.world.port, migrated.publicIp.remotePort)
        }
    }

    @Test
    fun portInputAcceptsValidPortsAndRejectsOnlyRealNonsense() {
        // Regression: valid ports were flagged "Port must be between 1 and 65535".
        assertEquals(7777, PortInput.parse("7777"))
        assertEquals(27100, PortInput.parse("27100"))
        assertEquals(27100, PortInput.parse(" 27100 "))
        assertEquals(27100, PortInput.parse("27\u00A0100"))
        assertEquals(1, PortInput.parse("1"))
        assertEquals(65535, PortInput.parse("65535"))
        assertNull(PortInput.parse(""))
        assertNull(PortInput.parse("abc"))
        assertNull(PortInput.parse("-1"))
        assertNull(PortInput.parse("7777a"))
        assertNull(PortInput.parse("123456"))

        val off = PublicIpConfig()
        assertNull(UnifiedPort.issue("7777", off))
        assertNull(UnifiedPort.issue("27100", off))
        assertEquals(ValidationIssue.PORT_OUT_OF_RANGE, UnifiedPort.issue("0", off))
        assertEquals(ValidationIssue.PORT_OUT_OF_RANGE, UnifiedPort.issue("65536", off))
        assertEquals(ValidationIssue.PORT_OUT_OF_RANGE, UnifiedPort.issue("", off))
    }

    @Test
    fun singlePortMustFitFreefrpComWhilePublicIpIsOn() {
        val freefrp = PublicIpConfig(enabled = true)
        assertNull(UnifiedPort.issue("27100", freefrp))
        assertEquals(ValidationIssue.FRP_PORT_OUTSIDE_RELAY_RANGE, UnifiedPort.issue("7777", freefrp))
        assertEquals(10000..60000, UnifiedPort.allowedRange(freefrp))
        assertEquals(1..65535, UnifiedPort.allowedRange(PublicIpConfig()))

        assertEquals(27100, UnifiedPort.fit(27100, freefrp, Random(1)))
        val fitted = UnifiedPort.fit(7777, freefrp, Random(1))
        assertTrue(fitted in 10000..60000)

        val issues = ServerConfigValidator.validatePublicIp(freefrp, 7777)
        assertTrue(ValidationIssue.FRP_PORT_OUTSIDE_RELAY_RANGE in issues)
        assertTrue(ServerConfigValidator.validatePublicIp(freefrp, 27100).isEmpty())
    }

    /** Writes a profile the way builds with several relays saved it. */
    private fun writeLegacy(propsFile: java.io.File, preset: String, addr: String, controlPort: String, token: String, remotePort: String?, port: String) {
        val props = java.util.Properties().apply { propsFile.inputStream().use(::load) }
        props.setProperty("publicIpEnabled", "true")
        props.setProperty("publicIpPreset", preset)
        props.setProperty("publicIpAddr", addr)
        props.setProperty("publicIpControlPort", controlPort)
        props.setProperty("publicIpToken", token)
        if (remotePort != null) props.setProperty("publicIpRemotePort", remotePort) else props.remove("publicIpRemotePort")
        props.setProperty("port", port)
        propsFile.outputStream().use { props.store(it, null) }
    }

    @Test
    fun legacyRelayProfilesMigrateToFreefrpComWithAPortInItsRange() {
        val filesDir = tempFolder.newFolder("legacy-files")
        val repo = ServerRepository(filesDir)
        val created = repo.createServer(
            ServerDraft(name = "Legacy", software = ServerSoftware.TMODLOADER, worldName = "W", port = 7777),
        )
        val propsFile = java.io.File(filesDir, "profiles/${created.id}/server.properties")

        fun assertFreefrp(server: ServerConfig) {
            assertTrue(server.publicIp.enabled)
            assertEquals("140.238.31.98", server.publicIp.effectiveAddr())
            assertEquals(8000, server.publicIp.effectiveControlPort())
            assertEquals("public.freefrp.com", server.publicIp.effectiveToken())
            assertTrue(server.world.port in FreeFrpRelay.PORT_RANGE)
            assertEquals(server.world.port, server.publicIp.remotePort)
            assertTrue(ServerConfigValidator.validatePublicIp(server.publicIp, server.world.port).isEmpty())
        }

        // frp.wo25.net with a separate public port in freefrp.com's range: that port is kept.
        writeLegacy(propsFile, "wo25", "frp.wo25.net", "27100", "xqzr", "32147", "7777")
        val wo25 = ServerRepository(filesDir).loadServer(created.id)!!
        assertFreefrp(wo25)
        assertEquals(32147, wo25.world.port)

        // freefrp.net (10001–50000 fits inside 10000–60000): the port is kept.
        writeLegacy(propsFile, "freefrp_net", "frp.freefrp.net", "7000", "freefrp.net", "45001", "45001")
        val net = ServerRepository(filesDir).loadServer(created.id)!!
        assertFreefrp(net)
        assertEquals(45001, net.world.port)

        // A custom relay on 7777: re-picked inside 10000–60000, the same on every load.
        writeLegacy(propsFile, "custom", "my-relay.example.org", "7100", "secret", "7777", "7777")
        val custom = ServerRepository(filesDir).loadServer(created.id)!!
        val customAgain = ServerRepository(filesDir).loadServer(created.id)!!
        assertFreefrp(custom)
        assertEquals(custom.world.port, customAgain.world.port)

        // Custom relay, no stored public port, game port outside the range: also re-picked.
        writeLegacy(propsFile, "custom", "my-relay.example.org", "7100", "", null, "80")
        assertFreefrp(ServerRepository(filesDir).loadServer(created.id)!!)

        // Saving again writes freefrp.com and drops the old relay keys.
        val saved = ServerRepository(filesDir).let { it.setPublicIp(created.id, PublicIpConfig(enabled = true)) }
        assertFreefrp(saved)
        val props = java.util.Properties().apply { propsFile.inputStream().use(::load) }
        assertEquals("freefrp", props.getProperty("publicIpPreset"))
        assertNull(props.getProperty("publicIpAddr"))
        assertNull(props.getProperty("publicIpToken"))
        assertNull(props.getProperty("publicIpControlPort"))
    }

    @Test
    fun legacyStorageKeysAreRecognized() {
        assertTrue(FreeFrpRelay.isLegacyStorageKey("wo25"))
        assertTrue(FreeFrpRelay.isLegacyStorageKey("WO25"))
        assertTrue(FreeFrpRelay.isLegacyStorageKey("freefrp_net"))
        assertTrue(FreeFrpRelay.isLegacyStorageKey(" custom "))
        assertFalse(FreeFrpRelay.isLegacyStorageKey("freefrp"))
        assertFalse(FreeFrpRelay.isLegacyStorageKey(null))
    }

    @Test
    fun issueTextNamesTheRelayRange() {
        val freefrp = PublicIpConfig(enabled = true)
        val text = PublicIpIssueText.describe(listOf(ValidationIssue.FRP_PORT_OUTSIDE_RELAY_RANGE), freefrp, 7777)
        assertTrue(text.contains("7777"))
        assertTrue(text.contains("10000–60000"))
    }
}
