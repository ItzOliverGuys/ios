package com.tml.pockethoster.data

import com.tml.pockethoster.domain.ServerDraft
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.domain.WorldDifficulty
import com.tml.pockethoster.domain.WorldSize
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SharedStorageRepositoryTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun newSharedRepo(root: File) =
        SharedStorageRepository(FileDocumentStore(root), root.absolutePath)

    private fun draft(name: String = "Sample Server") = ServerDraft(
        name = name,
        software = ServerSoftware.TERRARIA,
        worldName = "Main World",
        worldSize = WorldSize.SMALL,
        difficulty = WorldDifficulty.NORMAL,
        seed = "",
        maxPlayers = 8,
        port = 7777,
    )

    @Test
    fun createsRecommendedDirectoriesAndListsThem() {
        val root = tempFolder.newFolder("shared")
        val repository = newSharedRepo(root)
        val serverId = UUID.randomUUID().toString()

        repository.ensureBaseDirectories()
        repository.ensureServerDirectory(serverId)

        assertTrue(File(root, "servers").isDirectory)
        SharedStorageRepository.SERVER_SUBDIRECTORIES.forEach { subdirectory ->
            assertTrue(File(root, "servers/$serverId/$subdirectory").isDirectory)
        }

        assertEquals(listOf("servers"), repository.listDirectory(emptyList()).map { it.name })
        assertEquals(
            listOf(serverId),
            repository.listDirectory(listOf("servers")).map { it.name },
        )
        val serverChildren = repository.listDirectory(listOf("servers", serverId))
        assertEquals(listOf("config", "logs", "mods", "world"), serverChildren.map { it.name })
        assertTrue(serverChildren.all { it.isDirectory })

        val worldFile = File(root, "servers/$serverId/world/Example.wld")
        worldFile.writeText("world-data")
        val worldEntries = repository.listDirectory(listOf("servers", serverId, "world"))
        assertEquals(listOf("Example.wld"), worldEntries.map { it.name })
        assertEquals(worldFile.length(), worldEntries.single().sizeBytes)
    }

    @Test
    fun serverDirectoriesAreIsolatedAndDeletionLeavesOtherServersUntouched() {
        val root = tempFolder.newFolder("shared")
        val repository = newSharedRepo(root)
        val firstId = UUID.randomUUID().toString()
        val secondId = UUID.randomUUID().toString()

        repository.ensureServerDirectory(firstId)
        repository.ensureServerDirectory(secondId)
        File(root, "servers/$firstId/world/First.wld").writeText("first")
        File(root, "servers/$secondId/world/Second.wld").writeText("second")

        repository.deleteServerDirectory(firstId)

        assertFalse(File(root, "servers/$firstId").exists())
        assertEquals("second", File(root, "servers/$secondId/world/Second.wld").readText())
        assertEquals(
            listOf(secondId),
            repository.listDirectory(listOf("servers")).map { it.name },
        )
    }

    @Test
    fun rejectsInvalidServerIdsAndPathTraversal() {
        val root = tempFolder.newFolder("shared")
        val repository = newSharedRepo(root)
        val serverId = UUID.randomUUID().toString()
        repository.ensureBaseDirectories()

        assertFalse(SharedStorageRepository.isValidServerId("not-a-uuid"))
        assertFalse(SharedStorageRepository.isValidServerId("../outside"))
        assertTrue(SharedStorageRepository.isValidServerId(serverId))

        listOf(
            "not-a-uuid",
            "..",
            "../outside",
            "$serverId/../outside",
        ).forEach { invalidId ->
            assertThrows(IllegalArgumentException::class.java) {
                repository.ensureServerDirectory(invalidId)
            }
        }

        listOf(
            listOf(".."),
            listOf("servers", ".."),
            listOf("servers", "not-a-uuid"),
            listOf("servers", serverId, ".."),
            listOf("servers/$serverId"),
            listOf("servers\\$serverId"),
            listOf(""),
        ).forEach { path ->
            assertThrows(IllegalArgumentException::class.java) {
                repository.listDirectory(path)
            }
        }
    }

    @Test
    fun missingDirectoriesAreHandledSafely() {
        val root = tempFolder.newFolder("shared")
        val repository = newSharedRepo(root)
        val serverId = UUID.randomUUID().toString()
        repository.ensureBaseDirectories()

        assertThrows(IOException::class.java) {
            repository.listDirectory(listOf("servers", serverId))
        }
        assertThrows(IOException::class.java) {
            repository.listDirectory(listOf("missing"))
        }

        repository.deleteServerDirectory(serverId)
        assertFalse(File(root, "servers/$serverId").exists())

        File(root, "servers/not-a-directory").writeText("file")
        assertThrows(IOException::class.java) {
            repository.listDirectory(listOf("not-a-directory"))
        }

        File(root, "servers").deleteRecursively()
        assertThrows(IOException::class.java) {
            repository.listDirectory(listOf("servers"))
        }
    }

    @Test
    fun migratesLegacyFilesWithoutOverwritingOrDeletingExistingData() {
        val root = tempFolder.newFolder("shared")
        val privateRoot = tempFolder.newFolder("private")
        val serverId = UUID.randomUUID().toString()
        val legacyDir = File(privateRoot, "servers/$serverId").apply { mkdirs() }
        File(legacyDir, "server.properties").writeText("metadata")
        File(legacyDir, "server.properties.tmp").writeText("metadata-temp")
        File(legacyDir, "world.wld").writeText("legacy world")
        File(legacyDir, "config").mkdirs()
        File(legacyDir, "config/server.cfg").writeText("legacy config")
        File(legacyDir, "config/new.cfg").writeText("new config")
        File(legacyDir, "mods").mkdirs()
        File(legacyDir, "mods/addon.tmod").writeText("mod")

        val repository = newSharedRepo(root)
        repository.ensureServerDirectory(serverId)
        File(root, "servers/$serverId/world.wld").writeText("existing shared world")
        File(root, "servers/$serverId/config/server.cfg").writeText("existing shared config")

        repository.migrateLegacyFiles(serverId, legacyDir)

        assertEquals(
            "existing shared world",
            File(root, "servers/$serverId/world.wld").readText(),
        )
        assertEquals(
            "existing shared config",
            File(root, "servers/$serverId/config/server.cfg").readText(),
        )
        assertEquals(
            "new config",
            File(root, "servers/$serverId/config/new.cfg").readText(),
        )
        assertEquals(
            "mod",
            File(root, "servers/$serverId/mods/addon.tmod").readText(),
        )
        assertFalse(File(root, "servers/$serverId/server.properties").exists())
        assertFalse(File(root, "servers/$serverId/server.properties.tmp").exists())

        assertEquals("metadata", File(legacyDir, "server.properties").readText())
        assertEquals("legacy world", File(legacyDir, "world.wld").readText())
        assertEquals("legacy config", File(legacyDir, "config/server.cfg").readText())
    }

    @Test
    fun existingProfilesRemainCompatibleAndCreationUsesSharedStorage() {
        val filesDir = tempFolder.newFolder("files")
        val originalRepository = ServerRepository(filesDir)
        val existing = originalRepository.createServer(draft(name = "Existing"))
        val legacyWorld = File(filesDir, "servers/${existing.id}/world.wld")
        legacyWorld.writeText("old world")

        val root = tempFolder.newFolder("shared")
        val sharedRepository = newSharedRepo(root)
        val repository = ServerRepository(filesDir) { sharedRepository }

        repository.syncSharedServerDirectories()

        assertEquals(listOf(existing), repository.loadServers())
        assertEquals(existing, repository.loadServer(existing.id))
        assertTrue(File(root, "servers/${existing.id}/world").isDirectory)
        assertEquals(
            "old world",
            File(root, "servers/${existing.id}/world.wld").readText(),
        )
        assertTrue(legacyWorld.isFile)
        assertEquals("old world", legacyWorld.readText())

        val created = repository.createServer(draft(name = "Created"))
        assertTrue(File(filesDir, "servers/${created.id}/server.properties").isFile)
        assertFalse(File(root, "servers/${created.id}/server.properties").exists())
        assertTrue(File(root, "servers/${created.id}/world").isDirectory)

        repository.deleteServer(created.id)
        assertFalse(File(filesDir, "servers/${created.id}").exists())
        assertFalse(File(root, "servers/${created.id}").exists())
        assertEquals(existing, repository.loadServer(existing.id))
    }
}

private class FileDocumentStore(private val root: File) : SharedDocumentStore {
    override fun findChild(parentId: String, name: String): SharedDocument? =
        listChildren(parentId).firstOrNull { it.name == name }

    override fun createDirectory(parentId: String, name: String): SharedDocument {
        val parent = requireDirectory(parentId)
        val target = File(parent, name)
        if (!target.mkdir()) throw IOException("Unable to create directory")
        return target.toSharedDocument()
    }

    override fun createFile(parentId: String, name: String): SharedDocument {
        val parent = requireDirectory(parentId)
        val target = File(parent, name)
        if (!target.createNewFile()) throw IOException("Unable to create file")
        return target.toSharedDocument()
    }

    override fun listChildren(parentId: String): List<SharedDocument> {
        val parent = requireDirectory(parentId)
        val children = parent.listFiles() ?: throw IOException("Unable to list directory")
        return children.map { it.toSharedDocument() }
    }

    override fun openOutputStream(documentId: String): OutputStream {
        return FileOutputStream(File(documentId))
    }

    override fun deleteDocument(documentId: String): Boolean {
        return File(documentId).deleteRecursively()
    }

    private fun requireDirectory(parentId: String): File {
        val parent = File(parentId)
        if (!parent.isDirectory) throw IOException("Directory not found")
        return parent
    }

    private fun File.toSharedDocument() = SharedDocument(
        id = absolutePath,
        name = name,
        isDirectory = isDirectory,
        sizeBytes = if (isFile) length() else null,
    )
}
