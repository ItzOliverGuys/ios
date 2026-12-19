package com.tml.pockethoster.domain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TerrariaServerConfigGeneratorTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun generatesExpectedTerrariaAndTmodLoaderFields() {
        val worlds = tempFolder.newFolder("Worlds")
        val mods = tempFolder.newFolder("Mods")

        val server = ServerConfig(
            id = "srv-1",
            name = "Modded",
            software = ServerSoftware.TMODLOADER,
            version = "v2026.10.3.1",
            world = WorldSettings(
                worldName = "Calamity Arena",
                worldSize = WorldSize.MEDIUM,
                difficulty = WorldDifficulty.EXPERT,
                seed = "for the worthy",
                maxPlayers = 8,
                port = 7777,
            ),
            createdAt = 1234L,
        )

        val output = TerrariaServerConfigGenerator.buildConfigText(server, worlds, mods)
        assertTrue(output.contains("autocreate=2"))
        assertTrue(output.contains("difficulty=1"))
        assertTrue(output.contains("worldname=Calamity Arena"))
        assertTrue(output.contains("seed=for the worthy"))
        assertTrue(output.contains("maxplayers=8"))
        assertTrue(output.contains("port=7777"))
        assertTrue(output.contains("modpath=${mods.absolutePath}"))
        assertTrue(output.contains("noupnp=1"))
    }

    @Test
    fun omitsModpathForVanillaTerraria() {
        val worlds = tempFolder.newFolder("WorldsVanilla")
        val mods = tempFolder.newFolder("ModsVanilla")

        val server = ServerConfig(
            id = "srv-2",
            name = "Vanilla",
            software = ServerSoftware.TERRARIA,
            version = null,
            world = WorldSettings(
                worldName = "Classic",
                worldSize = WorldSize.SMALL,
                difficulty = WorldDifficulty.NORMAL,
                seed = "",
                maxPlayers = 4,
                port = 7777,
            ),
            createdAt = 5678L,
        )

        val output = TerrariaServerConfigGenerator.buildConfigText(server, worlds, mods)
        assertFalse(output.contains("modpath="))
        assertFalse(output.contains("seed="))
        assertFalse(output.contains("motd="))
        val withMotd = TerrariaServerConfigGenerator.buildConfigText(server.copy(motd = "Welcome"), worlds, mods)
        assertTrue(withMotd.contains("motd=Welcome\n"))
        assertTrue(withMotd.contains("world=${worlds.absolutePath}/Classic.wld\n"))
        assertTrue(withMotd.contains("autocreate=1\n"))
    }

    @Test
    fun writesThePasswordOrAnEmptyOne() {
        val worlds = tempFolder.newFolder("WorldsPass")
        val mods = tempFolder.newFolder("ModsPass")
        val base = ServerConfig(
            id = "srv-3",
            name = "Locked",
            software = ServerSoftware.TMODLOADER,
            version = "v2026.10.3.1",
            world = WorldSettings("Locked World", WorldSize.SMALL, WorldDifficulty.NORMAL, "", 8, 7777),
            createdAt = 1L,
        )
        assertTrue(TerrariaServerConfigGenerator.buildConfigText(base, worlds, mods).lines().contains("password="))
        val locked = base.copy(password = "s3cret pass")
        assertTrue(TerrariaServerConfigGenerator.buildConfigText(locked, worlds, mods).lines().contains("password=s3cret pass"))
    }
}
