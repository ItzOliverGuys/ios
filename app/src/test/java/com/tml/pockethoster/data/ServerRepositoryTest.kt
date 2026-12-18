package com.tml.pockethoster.data

import com.tml.pockethoster.domain.ServerDraft
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.domain.WorldDifficulty
import com.tml.pockethoster.domain.WorldSize
import java.io.File
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test
    fun loadServerReturnsSavedProfileAndNullForMissingOrCorruptProfile() {
        val filesDir = tempFolder.newFolder("files")
        val repository = ServerRepository(filesDir)
        val created = repository.createServer(draft())
        val corrupt = repository.createServer(draft(name = "Corrupt"))

        assertEquals(created, repository.loadServer(created.id))
        assertNull(repository.loadServer("missing"))
        assertNull(repository.loadServer("../outside"))

        File(filesDir, "servers/${corrupt.id}/server.properties").writeText("not a valid config")
        assertNull(repository.loadServer(corrupt.id))
    }

    @Test
    fun updateServerPersistsChangesPreservingIdentityDataDirectoryAndOtherProfiles() {
        val filesDir = tempFolder.newFolder("files")
        val repository = ServerRepository(filesDir)
        val original = repository.createServer(draft(name = "Original", worldName = "Old World"))
        val other = repository.createServer(draft(name = "Other", software = ServerSoftware.TMODLOADER))

        val marker = File(filesDir, "servers/${original.id}/world.wld")
        marker.writeText("existing world data")

        val updated = repository.updateServer(
            original.id,
            draft(
                name = "  Updated Server  ",
                worldName = "  New World  ",
            ).copy(
                worldSize = WorldSize.SMALL,
                difficulty = WorldDifficulty.JOURNEY,
                seed = "new-seed",
                maxPlayers = 20,
                port = 9999,
            ),
        )

        assertEquals(original.id, updated.id)
        assertEquals(original.createdAt, updated.createdAt)
        assertEquals("Updated Server", updated.name)
        assertEquals(ServerSoftware.TERRARIA, updated.software)
        assertEquals("New World", updated.world.worldName)
        assertEquals(WorldSize.SMALL, updated.world.worldSize)
        assertEquals(WorldDifficulty.JOURNEY, updated.world.difficulty)
        assertEquals("new-seed", updated.world.seed)
        assertEquals(20, updated.world.maxPlayers)
        assertEquals(9999, updated.world.port)
        assertEquals("existing world data", marker.readText())

        val reloadedRepository = ServerRepository(filesDir)
        assertEquals(updated, reloadedRepository.loadServer(original.id))
        assertEquals(other, reloadedRepository.loadServer(other.id))
        assertEquals(2, reloadedRepository.loadServers().size)
    }

    @Test
    fun serverSettingsLoadAndSavePreserveIdentitySoftwareVersionAndOtherProfiles() {
        val filesDir = tempFolder.newFolder("files")
        val repository = ServerRepository(filesDir)
        val terraria = repository.createServer(
            draft(name = "Terraria", software = ServerSoftware.TERRARIA, worldName = "Alpha")
                .copy(version = "1.4.4.9"),
        )
        val tmodloader = repository.createServer(
            draft(name = "tModLoader", software = ServerSoftware.TMODLOADER, worldName = "Beta")
                .copy(version = "2026.1"),
        )
        val marker = File(filesDir, "servers/${terraria.id}/world.wld")
        marker.writeText("keep")

        val loaded = requireNotNull(ServerRepository(filesDir).loadServer(terraria.id))
        assertNotNull(loaded)
        assertEquals("1.4.4.9", loaded.version)

        val saved = repository.updateServer(
            loaded.id,
            ServerDraft(
                name = "Terraria Settings Updated",
                software = loaded.software,
                version = loaded.version,
                worldName = "Gamma",
                worldSize = WorldSize.MEDIUM,
                difficulty = WorldDifficulty.EXPERT,
                seed = "settings-seed",
                maxPlayers = 24,
                port = 7778,
            ),
        )

        assertEquals(loaded.id, saved.id)
        assertEquals(loaded.createdAt, saved.createdAt)
        assertEquals(loaded.software, saved.software)
        assertEquals(loaded.version, saved.version)
        assertEquals("Terraria Settings Updated", saved.name)
        assertEquals("Gamma", saved.world.worldName)
        assertEquals(WorldSize.MEDIUM, saved.world.worldSize)
        assertEquals(WorldDifficulty.EXPERT, saved.world.difficulty)
        assertEquals("settings-seed", saved.world.seed)
        assertEquals(24, saved.world.maxPlayers)
        assertEquals(7778, saved.world.port)
        assertEquals("keep", marker.readText())

        val reloaded = ServerRepository(filesDir)
        assertEquals(saved, reloaded.loadServer(terraria.id))
        assertEquals(tmodloader, reloaded.loadServer(tmodloader.id))
        assertEquals(2, reloaded.loadServers().size)
    }

    @Test
    fun updateServerRejectsSoftwareChangeAndPreservesStoredSoftware() {
        val filesDir = tempFolder.newFolder("files")
        val repository = ServerRepository(filesDir)
        val terraria = repository.createServer(draft(name = "Terraria", software = ServerSoftware.TERRARIA))
        val tmodloader = repository.createServer(
            draft(name = "tModLoader", software = ServerSoftware.TMODLOADER),
        )

        assertThrows(IllegalArgumentException::class.java) {
            repository.updateServer(
                terraria.id,
                draft(name = "Renamed", software = ServerSoftware.TMODLOADER),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            repository.updateServer(
                tmodloader.id,
                draft(name = "Renamed", software = ServerSoftware.TERRARIA),
            )
        }

        val reloadedRepository = ServerRepository(filesDir)
        assertEquals(terraria, reloadedRepository.loadServer(terraria.id))
        assertEquals(tmodloader, reloadedRepository.loadServer(tmodloader.id))
    }

    @Test
    fun updateServerRejectsInvalidConfigurationAndLeavesProfileUnchanged() {
        val filesDir = tempFolder.newFolder("files")
        val repository = ServerRepository(filesDir)
        val original = repository.createServer(draft())

        assertThrows(IllegalArgumentException::class.java) {
            repository.updateServer(
                original.id,
                draft(name = " ", worldName = "bad/world").copy(maxPlayers = 0, port = 70000),
            )
        }

        assertEquals(original, ServerRepository(filesDir).loadServer(original.id))
    }

    @Test
    fun updateServerFailsSafelyForMissingOrCorruptedProfile() {
        val filesDir = tempFolder.newFolder("files")
        val repository = ServerRepository(filesDir)
        val corrupt = repository.createServer(draft(name = "Corrupt"))
        val corruptFile = File(filesDir, "servers/${corrupt.id}/server.properties")
        corruptFile.writeText("not a valid config")

        assertThrows(IOException::class.java) {
            repository.updateServer(corrupt.id, draft(name = "Renamed"))
        }
        assertEquals("not a valid config", corruptFile.readText())

        assertThrows(IOException::class.java) {
            repository.updateServer("missing", draft(name = "Renamed"))
        }
        assertFalse(File(filesDir, "servers/missing").exists())
    }

    @Test
    fun deleteServerRemovesOnlySelectedProfileAndItsDirectory() {
        val filesDir = tempFolder.newFolder("files")
        val repository = ServerRepository(filesDir)
        val selected = repository.createServer(draft(name = "Selected"))
        val other = repository.createServer(draft(name = "Other"))
        val selectedDir = File(filesDir, "servers/${selected.id}")
        File(selectedDir, "world.wld").writeText("data to delete")

        repository.deleteServer(selected.id)

        assertFalse(selectedDir.exists())
        assertNull(repository.loadServer(selected.id))
        assertEquals(other, repository.loadServer(other.id))
        assertTrue(File(filesDir, "servers/${other.id}").isDirectory)
        assertEquals(listOf(other), repository.loadServers())
    }

    @Test
    fun deleteServerRejectsUnsafeIdsAndDoesNotDeleteOutsideServersDirectory() {
        val filesDir = tempFolder.newFolder("files")
        val repository = ServerRepository(filesDir)
        val outside = File(filesDir, "outside").apply { mkdirs() }
        val marker = File(outside, "keep.txt").apply { writeText("keep") }

        listOf(
            "",
            ".",
            "..",
            "../outside",
            "nested/server",
            outside.absolutePath,
        ).forEach { unsafeId ->
            assertThrows(IllegalArgumentException::class.java) {
                repository.deleteServer(unsafeId)
            }
        }

        assertTrue(outside.isDirectory)
        assertEquals("keep", marker.readText())
    }

    @Test
    fun deleteServerOnMissingProfileIsNoOpAndLeavesOtherProfilesUntouched() {
        val filesDir = tempFolder.newFolder("files")
        val repository = ServerRepository(filesDir)
        val other = repository.createServer(draft(name = "Other"))

        repository.deleteServer("missing")

        assertEquals(other, repository.loadServer(other.id))
    }
}
