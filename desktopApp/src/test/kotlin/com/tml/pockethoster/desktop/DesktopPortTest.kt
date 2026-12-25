package com.tml.pockethoster.desktop

import com.tml.pockethoster.domain.PublicIpConfig
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.domain.WorldDifficulty
import com.tml.pockethoster.domain.WorldSettings
import com.tml.pockethoster.domain.WorldSize
import com.tml.pockethoster.ui.app.TextFileResult
import java.io.File
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DesktopPortTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun detectsOsAndBuildsPlatformPaths() {
        assertEquals(DesktopOs.WINDOWS, DesktopOs.detect("Windows 11"))
        assertEquals(DesktopOs.LINUX, DesktopOs.detect("Linux"))
        assertEquals(DesktopOs.MACOS, DesktopOs.detect("Mac OS X"))

        val winPaths = DesktopPaths.default(
            os = DesktopOs.WINDOWS,
            arch = DesktopArch.X64,
            env = mapOf("APPDATA" to "/fake/AppData/Roaming"),
            userHome = "/fake/home",
        )
        assertEquals("win-x64", winPaths.dotnetRid())
        assertEquals("windows_amd64", winPaths.frpPlatformKey())
        assertEquals("frpc.exe", winPaths.frpBinary.name)
        assertEquals("dotnet.exe", winPaths.dotnetBinary.name)

        val linPaths = DesktopPaths.default(
            os = DesktopOs.LINUX,
            arch = DesktopArch.X64,
            env = mapOf("XDG_DATA_HOME" to "/fake/xdg"),
            userHome = "/fake/home",
        )
        assertEquals("linux-x64", linPaths.dotnetRid())
        assertEquals("linux_amd64", linPaths.frpPlatformKey())
        assertEquals("frpc", linPaths.frpBinary.name)
        assertEquals("dotnet", linPaths.dotnetBinary.name)
    }

    @Test
    fun launchBuilderAppliesDotnetGcTuningAndHeapLimit() {
        val root = tempFolder.newFolder("launch")
        val server = sampleServer(memoryLimitMb = 4096)
        val spec = DesktopLaunchBuilder.buildTmlLaunch(
            server = server,
            dotnetBinary = File(root, "dotnet"),
            tmlDir = File(root, "tml"),
            configFile = File(root, "serverconfig.txt"),
            os = DesktopOs.LINUX,
        )
        assertTrue(spec.command.contains("-server"))
        assertTrue(spec.command.contains("-nosteam"))
        assertEquals("7", spec.envOverrides["DOTNET_GCConserveMemory"])
        assertEquals("4B", spec.envOverrides["DOTNET_GCHighMemPercent"])
        assertEquals("0", spec.envOverrides["DOTNET_TieredPGO"])
        assertEquals("100000000", spec.envOverrides["DOTNET_GCHeapHardLimit"])
        assertEquals("2", spec.envOverrides["MALLOC_ARENA_MAX"])
    }

    @Test
    fun platformPersistsProfilesConfinesFilesAndManagesSnapshots() {
        val root = tempFolder.newFolder("desktop-root")
        val paths = DesktopPaths(root, DesktopOs.LINUX, DesktopArch.X64)
        val platform = DesktopAppPlatform(paths)

        val server = sampleServer(memoryLimitMb = 4096)
        assertNull(platform.saveServer(server))

        val loaded = platform.loadServers()
        assertEquals(1, loaded.size)
        assertEquals(server.name, loaded.first().name)
        assertEquals(4096, loaded.first().memoryLimitMb)

        // File creation, reading, and path-traversal confinement
        assertNull(platform.createFolder(server.id, emptyList(), "SaveData"))
        assertNull(platform.writeTextFile(server.id, listOf("SaveData", "note.txt"), "hello pc"))
        val read = platform.readTextFile(server.id, listOf("SaveData", "note.txt"))
        assertTrue(read is TextFileResult.Text && read.text == "hello pc")
        assertNull(platform.resolveConfined(server.id, listOf("..", "profiles")))

        // World snapshots create -> modify -> restore -> delete
        val worldsDir = paths.worldsDir(server.id).apply { mkdirs() }
        val wld = File(worldsDir, "TestWorld.wld")
        wld.writeText("original-world-bytes")
        assertTrue(platform.worldFileExists(server))
        assertNull(platform.createWorldSnapshot(server, automatic = false))

        val snaps = platform.listWorldSnapshots(server)
        assertEquals(1, snaps.size)
        assertFalse(snaps.first().automatic)

        wld.writeText("corrupted-world-bytes")
        assertNull(platform.restoreWorldSnapshot(server, snaps.first().id))
        assertEquals("original-world-bytes", wld.readText())

        assertNull(platform.deleteWorldSnapshot(server, snaps.first().id))
        assertTrue(platform.listWorldSnapshots(server).isEmpty())

        assertNull(platform.deleteServer(server.id))
        assertTrue(platform.loadServers().isEmpty())
        assertNotNull(platform.lanEndpoint(7777))
    }

    private fun sampleServer(memoryLimitMb: Int?): ServerConfig = ServerConfig(
        id = UUID.randomUUID().toString(),
        name = "Calamity PC",
        software = ServerSoftware.TMODLOADER,
        version = "tModLoader",
        world = WorldSettings(
            worldName = "TestWorld",
            worldSize = WorldSize.LARGE,
            difficulty = WorldDifficulty.EXPERT,
            seed = "",
            maxPlayers = 8,
            port = 27777,
        ),
        createdAt = System.currentTimeMillis(),
        memoryLimitMb = memoryLimitMb,
        publicIp = PublicIpConfig(enabled = true, remotePort = 27777),
    )
}
