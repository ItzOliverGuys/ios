package com.tml.pockethoster.engine

import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.domain.WorldDifficulty
import com.tml.pockethoster.domain.WorldSettings
import com.tml.pockethoster.domain.WorldSize
import com.tml.pockethoster.storage.ServerProfileCodec
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID

/** Profiles persist in Android's format; files live in Documents/tML Pocket Hoster/servers/<uuid>/. */
class DarwinServerStoreTest {
    private val root = NSTemporaryDirectory().trimEnd('/') + "/tph-store-" + NSUUID().UUIDString
    private val paths = DarwinPaths(bundleDir = "/nonexistent", frameworksDir = "/nonexistent", dataDir = "$root/support", documentsDir = "$root/Documents")
    private val id = "0f8fad5b-d9cb-469f-a165-70867728950e"
    private val server = ServerConfig(
        id = id, name = "Pocket", software = ServerSoftware.TERRARIA, version = "1.4.4.9",
        world = WorldSettings("World", WorldSize.SMALL, WorldDifficulty.NORMAL, "", 8, 7777), createdAt = 5,
    )

    @AfterTest
    fun cleanUp() {
        DarwinFs.remove(root)
    }

    @Test
    fun savesLoadsAndDeletes() {
        val store = DarwinServerStore(paths)
        store.save(server)
        assertEquals("$root/Documents/tML Pocket Hoster/servers/$id", paths.serverDir(id))
        assertTrue(DarwinFs.isDirectory(paths.serverDir(id)))
        val text = DarwinFs.read(paths.profileFile(id))!!.decodeToString()
        assertEquals(server, ServerProfileCodec.decode(text, id))
        assertEquals(listOf(server), DarwinServerStore(paths).load())
        store.delete(id)
        assertFalse(DarwinFs.exists(paths.serverDir(id)))
        assertEquals(emptyList(), DarwinServerStore(paths).load())
    }

    @Test
    fun migratesOldApplicationSupportFolders() {
        DarwinFs.write("${paths.legacyWorldsDir}/old-id/World.wld", byteArrayOf(1, 2))
        DarwinFs.write("${paths.legacyTerrariaSaveDir}/favorites.json", "{}".encodeToByteArray())
        DarwinFs.write("${paths.legacyConfigDir}/old-id.txt", "x".encodeToByteArray())
        DarwinServerStore(paths).load()
        assertTrue(DarwinFs.exists("${paths.recoveredDir}/Worlds/old-id/World.wld"))
        assertTrue(DarwinFs.exists("${paths.recoveredDir}/terraria-save/favorites.json"))
        assertFalse(DarwinFs.exists(paths.legacyWorldsDir))
        assertFalse(DarwinFs.exists(paths.legacyConfigDir))
    }
}
