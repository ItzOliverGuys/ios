package com.tml.pockethoster.storage

import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.domain.WorldDifficulty
import com.tml.pockethoster.domain.WorldSettings
import com.tml.pockethoster.domain.WorldSize
import java.io.ByteArrayOutputStream
import java.io.StringReader
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals

/** The iOS profile writer and Android's java.util.Properties read and write the same files. */
class ServerProfileJavaPropertiesTest {
    private val id = "0f8fad5b-d9cb-469f-a165-70867728950e"
    private val server = ServerConfig(
        id = id, name = " Pocket: #1 = \u00dcn\u00efcode \u4e16", software = ServerSoftware.TERRARIA, version = "1.4.4.9",
        world = WorldSettings("My World!", WorldSize.LARGE, WorldDifficulty.MASTER, "s\\eed", 16, 7778),
        createdAt = 42L, password = "p=w:d", motd = "tab\tless? no: hi",
    )

    @Test
    fun javaReadsWhatKotlinWrites() {
        val loaded = Properties().apply { load(StringReader(ServerProfileCodec.encode(server))) }
        val expected = ServerProfileCodec.toMap(server)
        assertEquals(expected, loaded.stringPropertyNames().associateWith { loaded.getProperty(it) })
    }

    @Test
    fun kotlinReadsWhatJavaWrites() {
        val properties = Properties()
        ServerProfileCodec.toMap(server).forEach { (k, v) -> properties.setProperty(k, v) }
        val bytes = ByteArrayOutputStream().also { properties.store(it, null) }.toByteArray()
        assertEquals(ServerProfileCodec.toMap(server), HashMap(PropertiesText.read(String(bytes, Charsets.ISO_8859_1))))
    }
}
