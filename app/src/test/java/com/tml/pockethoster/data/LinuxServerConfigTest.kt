package com.tml.pockethoster.data

import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.domain.WorldDifficulty
import com.tml.pockethoster.domain.WorldSettings
import com.tml.pockethoster.domain.WorldSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LinuxServerConfigTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun configUsesGuestPathsWorldPathAndAutocreate() {
        val filesDir = temp.newFolder("files")
        val id = "0d6f5a52-2b4e-4d7e-9f00-3c1a6f2b9e11"
        val server = ServerConfig(
            id = id, name = "Pocket", software = ServerSoftware.TMODLOADER, version = null,
            world = WorldSettings("My World", WorldSize.SMALL, WorldDifficulty.NORMAL, "", 8, 7777),
            createdAt = 1L,
        )
        val file = ServerRuntimePaths.writeTerrariaServerConfig(filesDir, server, "/srv/server")
        assertEquals(ServerRuntimePaths.serverConfigTxtFile(filesDir, id), file)
        val lines = file.readLines()
        assertTrue("world=/srv/server/SaveData/Worlds/My World.wld" in lines)
        assertTrue("worldpath=/srv/server/SaveData/Worlds" in lines)
        assertTrue("worldname=My World" in lines)
        assertTrue("autocreate=1" in lines)
        assertTrue("difficulty=0" in lines)
        assertTrue("maxplayers=8" in lines)
        assertTrue("port=7777" in lines)
        assertTrue("modpath=/srv/server/SaveData/Mods" in lines)
        assertFalse(lines.any { it.contains(filesDir.absolutePath) })
        // The real folders the guest paths point at exist on the app side.
        assertTrue(ServerRuntimePaths.worldsDir(filesDir, id).isDirectory)
        assertTrue(ServerRuntimePaths.modsDir(filesDir, id).isDirectory)
    }
}
