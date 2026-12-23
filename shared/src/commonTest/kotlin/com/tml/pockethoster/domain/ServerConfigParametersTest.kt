package com.tml.pockethoster.domain

import com.tml.pockethoster.linux.FrpLogEvent
import com.tml.pockethoster.linux.FrpLogParser
import com.tml.pockethoster.linux.isSessionLost
import com.tml.pockethoster.storage.ServerProfileCodec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ServerConfigParametersTest {
    private val id = "0f8fad5b-d9cb-469f-a165-70867728950e"
    private val server = ServerConfig(
        id = id, name = "Pocket", software = ServerSoftware.TMODLOADER, version = "2025.01",
        world = WorldSettings("My World", WorldSize.SMALL, WorldDifficulty.JOURNEY, "", 8, 7777),
        createdAt = 1L,
    )

    private fun lines(s: ServerConfig) = TerrariaServerConfigText.build(s, "/w/My World.wld", "/w", "/m").lines()

    @Test
    fun catalogCoversRequiredKeysAndNoManagedOnes() {
        val keys = ServerConfigParameters.ALL.map { it.key }
        assertEquals(keys.size, keys.toSet().size, "unique keys")
        listOf("worldrollbackstokeep", "language", "banlist", "npcstream", "secure", "priority", "slowliquids").forEach {
            assertNotNull(ServerConfigParameters.byKey(it), it)
        }
        val journey = keys.filter { it.startsWith("journeypermission_") }
        assertEquals(15, journey.size)
        journey.forEach { assertEquals("2", ServerConfigParameters.byKey(it)!!.defaultValue) }
        assertTrue(keys.none { it in ServerConfigParameters.MANAGED_KEYS })
        assertEquals("2", ServerConfigParameters.byKey("worldrollbackstokeep")!!.defaultValue)
        assertEquals("1", ServerConfigParameters.byKey("priority")!!.defaultValue)
        ServerConfigParameters.ALL.forEach { assertNull(it.validate(it.defaultValue), "default of ${it.key} is valid") }
    }

    @Test
    fun validatesAndSanitizes() {
        val p = ServerConfigParameters.byKey("npcstream")!!
        assertNull(p.validate("30"))
        assertNotNull(p.validate("-1"))
        assertNotNull(p.validate("abc"))
        assertNotNull(ServerConfigParameters.byKey("priority")!!.validate("6"))
        assertNotNull(ServerConfigParameters.byKey("language")!!.validate("xx-XX"))
        assertNotNull(ServerConfigParameters.byKey("banlist")!!.validate("a\nb"))
        val clean = ServerConfigParameters.sanitize(
            mapOf(
                "npcstream" to " 30 ", "priority" to "9", "port" to "1234", "bogus" to "1",
                "secure" to "1", "language" to "de-DE",
            ),
        )
        assertEquals(mapOf("language" to "de-DE", "npcstream" to "30"), clean)
    }

    @Test
    fun searchMatchesLabelKeyAndDescription() {
        assertTrue(ServerConfigParameters.search("godmode").any { it.key == "journeypermission_godmode" })
        assertTrue(ServerConfigParameters.search("Ban list").any { it.key == "banlist" })
        assertTrue(ServerConfigParameters.search("CPU").any { it.key == "slowliquids" })
        assertTrue(ServerConfigParameters.search("", ServerConfigCategory.JOURNEY).all { it.category == ServerConfigCategory.JOURNEY })
    }

    @Test
    fun secureIsTheAntiCheatSwitch() {
        assertEquals("0", ServerConfigParameters.editorValues(server)["secure"])
        val on = ServerConfigParameters.applyEditorValues(server, mapOf("secure" to "1", "language" to "fr-FR"))
        assertTrue(on.automation.antiCheat)
        assertEquals(mapOf("language" to "fr-FR"), on.customConfig)
        assertEquals("1", ServerConfigParameters.editorValues(on)["secure"])
        val off = ServerConfigParameters.applyEditorValues(on, mapOf("secure" to "0"))
        assertFalse(off.automation.antiCheat)
        assertTrue(off.customConfig.isEmpty())
    }

    @Test
    fun codecRoundTripsCustomConfigAndDropsInvalidEntries() {
        val custom = server.copy(
            customConfig = mapOf("language" to "pt-BR", "journeypermission_godmode" to "1", "priority" to "4", "banlist" to "bans/my list.txt"),
            automation = ServerAutomationConfig(antiCheat = true),
        )
        val text = ServerProfileCodec.encode(custom)
        assertTrue("cfg.language=pt-BR" in text.lines())
        assertEquals(custom, ServerProfileCodec.decode(text, id))
        val tampered = text + "cfg.priority=9\ncfg.port=1\ncfg.nonsense=x\ncfg.secure=1\n"
        val decoded = ServerProfileCodec.decode(tampered, id)!!
        assertEquals(mapOf("language" to "pt-BR", "banlist" to "bans/my list.txt", "journeypermission_godmode" to "1"), decoded.customConfig)
        assertTrue(ServerProfileCodec.encode(server).lines().none { it.startsWith("cfg.") })
    }

    @Test
    fun configTextWritesCustomEntriesLastAndOverridesDefaults() {
        val plain = lines(server)
        assertTrue("secure=0" in plain)
        assertTrue("priority=1" in plain)
        assertTrue(plain.none { it.startsWith("#") && "Custom" in it })
        assertTrue("secure=1" in lines(server.copy(automation = ServerAutomationConfig(antiCheat = true))))

        val custom = server.copy(customConfig = mapOf("priority" to "3", "language" to "ru-RU", "journeypermission_setspawnrate" to "0"))
        val out = lines(custom)
        assertEquals(1, out.count { it.startsWith("priority=") })
        val header = out.indexOf("# Custom parameters (Server config editor)")
        assertTrue(header > out.indexOf("secure=0"))
        assertTrue(out.indexOf("priority=3") > header)
        assertTrue(out.indexOf("language=ru-RU") > header)
        assertTrue("journeypermission_setspawnrate=0" in out)
        assertTrue("modpath=/m" in out)
    }

    @Test
    fun frpcNeverReconnectsOnItsOwn() {
        val toml = FrpcConfigText.build(server.copy(publicIp = PublicIpConfig(true, remotePort = 27183)), 27183)
        assertTrue("loginFailExit = true" in toml.lines())
        val heartbeat = FrpLogParser.parse("2026/12/20 04:01:00 [W] [client/control.go:272] heartbeat timeout")
        assertTrue(heartbeat is FrpLogEvent.SessionTrouble && heartbeat.sessionLost)
        assertTrue(heartbeat.isSessionLost(loggedIn = true))
        assertFalse(heartbeat.isSessionLost(loggedIn = false))
        assertTrue(FrpLogEvent.Connecting.isSessionLost(loggedIn = true))
        assertFalse(FrpLogEvent.ProxyStarted.isSessionLost(loggedIn = true))
    }
}
