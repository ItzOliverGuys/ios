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
                preset = FrpRelayPreset.FREEFRP_NET,
                serverAddr = FrpRelayPreset.FREEFRP_NET.serverAddr,
                serverPort = FrpRelayPreset.FREEFRP_NET.serverPort,
                authToken = FrpRelayPreset.FREEFRP_NET.authToken,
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
        assertEquals(FrpRelayPreset.FREEFRP_NET, reloadedTml.publicIp.preset)
        assertEquals("frp.freefrp.net:32147", reloadedTml.publicIp.publicEndpoint())
        assertEquals(32147, updatedTml.publicIp.remotePort)
        assertNull(PublicIpConfig(enabled = true, remotePort = null).publicEndpoint())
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
    fun singlePortMustFitASharedRelayButAnyPortWorksForACustomRelay() {
        val freefrp = PublicIpConfig(enabled = true)
        assertNull(UnifiedPort.issue("27100", freefrp))
        assertEquals(ValidationIssue.FRP_PORT_OUTSIDE_RELAY_RANGE, UnifiedPort.issue("7777", freefrp))
        assertEquals(10000..60000, UnifiedPort.allowedRange(freefrp))

        val custom = PublicIpConfig(enabled = true, preset = FrpRelayPreset.CUSTOM, serverAddr = "relay.example.com", authToken = "")
        assertNull(UnifiedPort.issue("7777", custom))
        assertNull(UnifiedPort.issue("80", custom))

        assertEquals(27100, UnifiedPort.fit(27100, freefrp, Random(1)))
        val fitted = UnifiedPort.fit(7777, freefrp, Random(1))
        assertTrue(fitted in 10000..60000)
        assertEquals(7777, UnifiedPort.fit(7777, custom, Random(1)))

        val issues = ServerConfigValidator.validatePublicIp(freefrp, 7777)
        assertTrue(ValidationIssue.FRP_PORT_OUTSIDE_RELAY_RANGE in issues)
        assertTrue(ServerConfigValidator.validatePublicIp(freefrp, 27100).isEmpty())
        assertTrue(ServerConfigValidator.validatePublicIp(custom, 7777).isEmpty())
    }

    @Test
    fun relayAddressParsingSplitsHostAndPortAndCleansTokens() {
        assertEquals(RelayAddress.Parsed("relay.example.com", null), RelayAddress.parse("relay.example.com"))
        assertEquals(RelayAddress.Parsed("relay.example.com", 7100), RelayAddress.parse("relay.example.com:7100"))
        assertEquals(RelayAddress.Parsed("relay.example.com", 7100), RelayAddress.parse("  frp://relay.example.com:7100/  "))
        assertEquals(RelayAddress.Parsed("203.0.113.5", 7000), RelayAddress.parse("tcp://203.0.113.5:7000"))
        assertEquals(RelayAddress.Parsed("2001:db8::1", 7000), RelayAddress.parse("[2001:db8::1]:7000"))
        assertEquals(RelayAddress.Parsed("2001:db8::1", null), RelayAddress.parse("2001:db8::1"))

        assertEquals("abc", RelayAddress.cleanToken("  abc \n"))
        assertEquals("abc", RelayAddress.cleanToken("\"abc\""))
        assertEquals("abc", RelayAddress.cleanToken("'abc'"))
        assertEquals("", RelayAddress.cleanToken("   "))

        val typed = PublicIpConfig(
            enabled = true,
            preset = FrpRelayPreset.CUSTOM,
            serverAddr = "relay.example.com:7100",
            serverPort = 7000,
            authToken = " \"tok\" ",
            remotePort = 7777,
        ).normalizedCustom()
        assertEquals("relay.example.com", typed.effectiveAddr())
        assertEquals(7100, typed.effectiveControlPort())
        assertEquals("tok", typed.effectiveToken())

        // Presets are never rewritten.
        val preset = PublicIpConfig(enabled = true, remotePort = 27100)
        assertEquals(preset, preset.normalizedCustom())
        assertEquals("[2001:db8::1]:7777", PublicIpConfig(enabled = true, preset = FrpRelayPreset.CUSTOM, serverAddr = "2001:db8::1").publicEndpoint(7777))
    }

    @Test
    fun repositorySavesCustomRelaySettingsAsTyped() {
        val filesDir = tempFolder.newFolder("custom-files")
        val repo = ServerRepository(filesDir)
        val created = repo.createServer(
            ServerDraft(name = "Own relay", software = ServerSoftware.TMODLOADER, worldName = "W", port = 7777),
        )
        repo.setPublicIp(
            created.id,
            PublicIpConfig(
                enabled = true,
                preset = FrpRelayPreset.CUSTOM,
                serverAddr = "my-relay.example.org:7100",
                serverPort = 7000,
                authToken = "\"secret-token\"",
                remotePort = null,
            ),
        )
        val reloaded = ServerRepository(filesDir).loadServer(created.id)!!
        assertEquals(FrpRelayPreset.CUSTOM, reloaded.publicIp.preset)
        assertEquals("my-relay.example.org", reloaded.publicIp.effectiveAddr())
        assertEquals(7100, reloaded.publicIp.effectiveControlPort())
        assertEquals("secret-token", reloaded.publicIp.effectiveToken())
        assertEquals(7777, reloaded.world.port)
        assertEquals("my-relay.example.org:7777", reloaded.publicIp.publicEndpoint())
    }

    @Test
    fun legacyProfilesMigrateWo25AndFoldTheSeparateRemotePortIntoOnePort() {
        val filesDir = tempFolder.newFolder("legacy-files")
        val repo = ServerRepository(filesDir)
        val created = repo.createServer(
            ServerDraft(name = "Legacy", software = ServerSoftware.TMODLOADER, worldName = "W", port = 7777),
        )
        val propsFile = java.io.File(filesDir, "profiles/${created.id}/server.properties")
        val props = java.util.Properties().apply { propsFile.inputStream().use(::load) }
        // What a profile saved with the old frp.wo25.net preset and two port fields looks like.
        props.setProperty("publicIpEnabled", "true")
        props.setProperty("publicIpPreset", "wo25")
        props.setProperty("publicIpAddr", "frp.wo25.net")
        props.setProperty("publicIpControlPort", "27100")
        props.setProperty("publicIpToken", "xqzr")
        props.setProperty("publicIpRemotePort", "32147")
        propsFile.outputStream().use { props.store(it, null) }

        val migrated = ServerRepository(filesDir).loadServer(created.id)!!
        assertEquals(FrpRelayPreset.FREEFRP, migrated.publicIp.preset)
        assertEquals(FrpRelayPreset.FREEFRP.serverAddr, migrated.publicIp.effectiveAddr())
        assertEquals(FrpRelayPreset.FREEFRP.serverPort, migrated.publicIp.effectiveControlPort())
        assertEquals(FrpRelayPreset.FREEFRP.authToken, migrated.publicIp.effectiveToken())
        // The public port players already had wins and becomes the single port.
        assertEquals(32147, migrated.world.port)
        assertEquals("140.238.31.98:32147", migrated.publicIp.publicEndpoint())

        // A stored public port the relay cannot open falls back to a fitting port, the same on every load.
        props.setProperty("publicIpRemotePort", "27100")
        props.setProperty("publicIpPreset", "freefrp_net")
        props.setProperty("publicIpAddr", "frp.freefrp.net")
        props.setProperty("publicIpControlPort", "7000")
        props.setProperty("publicIpToken", "freefrp.net")
        props.setProperty("port", "7777")
        propsFile.outputStream().use { props.store(it, null) }
        val first = ServerRepository(filesDir).loadServer(created.id)!!
        val second = ServerRepository(filesDir).loadServer(created.id)!!
        assertEquals(27100, first.world.port)

        props.setProperty("publicIpRemotePort", "55555")
        propsFile.outputStream().use { props.store(it, null) }
        val refit = ServerRepository(filesDir).loadServer(created.id)!!
        val again = ServerRepository(filesDir).loadServer(created.id)!!
        assertTrue(refit.world.port in 10001..50000)
        assertEquals(refit.world.port, again.world.port)
        assertEquals(refit.world.port, refit.publicIp.remotePort)
        assertEquals(first.world.port, second.world.port)
    }

    @Test
    fun unknownPresetKeysFallBackToFreefrp() {
        assertTrue(FrpRelayPreset.isRetired("wo25"))
        assertTrue(FrpRelayPreset.isRetired("WO25"))
        assertFalse(FrpRelayPreset.isRetired("freefrp_net"))
        assertEquals(FrpRelayPreset.FREEFRP, FrpRelayPreset.fromStorageKey("wo25"))
        assertEquals(FrpRelayPreset.FREEFRP_NET, FrpRelayPreset.fromStorageKey("freefrp_net"))
        assertEquals(FrpRelayPreset.CUSTOM, FrpRelayPreset.fromStorageKey("custom"))
        assertFalse(FrpRelayPreset.entries.any { it.serverAddr.contains("wo25") })
    }

    @Test
    fun issueTextNamesTheRelayRange() {
        val freefrp = PublicIpConfig(enabled = true)
        val text = PublicIpIssueText.describe(listOf(ValidationIssue.FRP_PORT_OUTSIDE_RELAY_RANGE), freefrp, 7777)
        assertTrue(text.contains("7777"))
        assertTrue(text.contains("10000–60000"))
    }
}
