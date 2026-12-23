package com.tml.pockethoster.storage

import com.tml.pockethoster.domain.PublicIpConfig
import com.tml.pockethoster.domain.ServerAutomationConfig
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.domain.WorldDifficulty
import com.tml.pockethoster.domain.WorldSettings
import com.tml.pockethoster.domain.WorldSize
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ServerProfileCodecTest {
    private val id = "0f8fad5b-d9cb-469f-a165-70867728950e"
    private val server = ServerConfig(
        id = id, name = " Pocket: #1 = Ünïcode ", software = ServerSoftware.TERRARIA, version = "1.4.4.9",
        world = WorldSettings("My World!", WorldSize.MEDIUM, WorldDifficulty.EXPERT, "seed\\x", 8, 7777),
        createdAt = 1_700_000_000_000L, password = "p=w:d", motd = "Hi\u00e9",
    )

    @Test
    fun roundTrips() {
        val text = ServerProfileCodec.encode(server)
        assertTrue(text.all { it.code in 0x0A..0x7E }, "ASCII only")
        assertEquals(server, ServerProfileCodec.decode(text, id))
        // One port: with Public IP on, the game port and the relay port are the same number.
        val custom = server.copy(
            world = server.world.copy(port = 23456),
            publicIp = PublicIpConfig(true, remotePort = 23456),
            automation = ServerAutomationConfig(autoRestartOnCrash = true, autoSaveIntervalMinutes = 15),
        )
        assertEquals(custom, ServerProfileCodec.decode(ServerProfileCodec.encode(custom), id))
    }

    @Test
    fun rejectsAnotherFoldersProfileAndBrokenOnes() {
        assertNull(ServerProfileCodec.decode(ServerProfileCodec.encode(server), "other"))
        assertNull(ServerProfileCodec.decode("id=$id\nname=x\n"))
    }

    @Test
    fun readsJavaPropertiesSyntax() {
        val text = "#Sun Dec 20 12:00:00 UTC 2026\n! comment\n  key1 = a\\\n    b\nkey\\ 2:c\\u0041\nkey3 d\n"
        val map = PropertiesText.read(text)
        assertEquals("ab", map["key1"])
        assertEquals("cA", map["key 2"])
        assertEquals("d", map["key3"])
    }

    @Test
    fun serverIdsAndSegments() {
        assertTrue(ServerStorageLayout.isValidServerId(id))
        assertFalse(ServerStorageLayout.isValidServerId("ci-trial"))
        assertFalse(ServerStorageLayout.isSafeSegment(".."))
        assertFalse(ServerStorageLayout.isSafeSegment("a/b"))
        assertEquals("/r/servers/$id/SaveData/Worlds", ServerStorageLayout.worldsDir("/r/", id))
    }
}
