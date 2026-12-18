package com.tml.pockethoster.data

import com.tml.pockethoster.domain.ServerDraft
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.domain.WorldDifficulty
import com.tml.pockethoster.domain.WorldSize
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ServerRepositoryTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun draft(
        name: String = "Sample Server",
        software: ServerSoftware = ServerSoftware.TERRARIA,
        worldName: String = "Main World",
    ) = ServerDraft(
        name = name,
        software = software,
        worldName = worldName,
        worldSize = WorldSize.LARGE,
        difficulty = WorldDifficulty.MASTER,
        seed = "lime-seed",
        maxPlayers = 12,
        port = 7850,
    )

    @Test
    fun createdServerPersistsAcrossRepositoryInstances() {
        val filesDir = tempFolder.newFolder("files")
        val repository = ServerRepository(filesDir)

        val created = repository.createServer(draft(name = "  My Terraria Server  "))

        assertTrue(created.id.isNotBlank())
        assertEquals("My Terraria Server", created.name)
        assertEquals(ServerSoftware.TERRARIA, created.software)
        assertNull(created.version)
        assertEquals("Main World", created.world.worldName)
        assertEquals(WorldSize.LARGE, created.world.worldSize)
        assertEquals(WorldDifficulty.MASTER, created.world.difficulty)
        assertEquals("lime-seed", created.world.seed)
        assertEquals(12, created.world.maxPlayers)
        assertEquals(7850, created.world.port)

        val serverDir = File(filesDir, "servers/${created.id}")
        assertTrue(serverDir.isDirectory)
        assertTrue(File(serverDir, "server.properties").isFile)

        val reloaded = ServerRepository(filesDir).loadServers()
        assertEquals(listOf(created), reloaded)
    }

    @Test
    fun createsAndLoadsBothSoftwareTypesWithUniqueIds() {
        val filesDir = tempFolder.newFolder("files")
        val repository = ServerRepository(filesDir)

        val terraria = repository.createServer(draft(name = "Terraria", software = ServerSoftware.TERRARIA))
        val tmodloader = repository.createServer(
            draft(name = "tModLoader", software = ServerSoftware.TMODLOADER, worldName = "Modded World"),
        )

        assertTrue(terraria.id != tmodloader.id)

        val reloaded = ServerRepository(filesDir).loadServers()
        assertEquals(2, reloaded.size)
        assertEquals(setOf(ServerSoftware.TERRARIA, ServerSoftware.TMODLOADER), reloaded.map { it.software }.toSet())
        assertNotNull(reloaded.firstOrNull { it.id == terraria.id && it.name == "Terraria" })
        assertNotNull(reloaded.firstOrNull { it.id == tmodloader.id && it.name == "tModLoader" })
    }

    @Test
    fun invalidDraftIsRejectedWithoutCreatingServerDirectory() {
        val filesDir = tempFolder.newFolder("files")
        val repository = ServerRepository(filesDir)

        assertThrows(IllegalArgumentException::class.java) {
            repository.createServer(draft(name = " ", worldName = ""))
        }

        assertTrue(repository.loadServers().isEmpty())
        assertTrue(!File(filesDir, "servers").exists())
    }

    @Test
    fun corruptOrForeignDirectoryIsIgnoredDuringLoad() {
        val filesDir = tempFolder.newFolder("files")
        val repository = ServerRepository(filesDir)
        val created = repository.createServer(draft())

        val brokenDir = File(filesDir, "servers/broken").apply { mkdirs() }
        File(brokenDir, "server.properties").writeText("not a valid config")

        val reloaded = repository.loadServers()
        assertEquals(listOf(created), reloaded)
    }
}
