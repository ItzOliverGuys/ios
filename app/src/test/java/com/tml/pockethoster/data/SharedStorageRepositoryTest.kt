package com.tml.pockethoster.data

import com.tml.pockethoster.domain.ServerDraft
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.domain.WorldDifficulty
import com.tml.pockethoster.domain.WorldSize
import java.io.File
import java.io.IOException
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
        SharedStorageRepository(DirectFileDocumentStore(root), root.absolutePath)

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
    fun createsAnEmptyServerDirectoryAndListsIt() {
        val root = tempFolder.newFolder("shared")
        val repository = newSharedRepo(root)
        val serverId = UUID.randomUUID().toString()

        repository.ensureBaseDirectories()
        repository.ensureServerDirectory(serverId)

        assertTrue(File(root, "servers").isDirectory)
        assertTrue(File(root, "servers/$serverId").isDirectory)
        assertEquals(0, File(root, "servers/$serverId").list()!!.size)

        assertEquals(listOf("servers"), repository.listDirectory(emptyList()).map { it.name })
        assertEquals(
            listOf(serverId),
            repository.listDirectory(listOf("servers")).map { it.name },
        )
        assertEquals(emptyList<SharedDocument>(), repository.listDirectory(listOf("servers", serverId)))

        // Calling it again for an existing folder keeps whatever the user put there.
        File(root, "servers/$serverId/world").mkdirs()
        repository.ensureServerDirectory(serverId)
        val serverChildren = repository.listDirectory(listOf("servers", serverId))
        assertEquals(listOf("world"), serverChildren.map { it.name })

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
        File(root, "servers/$firstId/world").mkdirs()
        File(root, "servers/$secondId/world").mkdirs()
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
    fun privateStorageRepositoryWorksOnServerFoldersCreatedWithProfiles() {
        val filesDir = tempFolder.newFolder("files")
        val profiles = ServerRepository(filesDir)
        val created = profiles.createServer(draft(name = "Created"))
        val storage = PrivateServerStorage.repository(filesDir)

        // The profile lives outside the exposed tree; the server folder starts empty.
        assertTrue(File(filesDir, "profiles/${created.id}/server.properties").isFile)
        assertTrue(File(filesDir, "servers/${created.id}").isDirectory)
        assertEquals(0, File(filesDir, "servers/${created.id}").list()!!.size)
        assertEquals(listOf("servers"), storage.listDirectory(emptyList()).map { it.name })

        val files = ServerFiles(storage, created.id)
        files.createDirectory(emptyList(), "world")
        files.createTextFile(listOf("world"), "notes.txt")
        assertTrue(File(filesDir, "servers/${created.id}/world/notes.txt").isFile)
        assertEquals(1, storage.serverDirectorySummary(created.id)!!.childCount)

        profiles.deleteServer(created.id)
        assertFalse(File(filesDir, "servers/${created.id}").exists())
        assertFalse(File(filesDir, "profiles/${created.id}").exists())
    }

    @Test
    fun privateStorageStoreCannotReachProfilesOrOtherPrivateData() {
        val filesDir = tempFolder.newFolder("files").canonicalFile
        val profile = File(filesDir, "profiles/p/server.properties").apply {
            parentFile!!.mkdirs()
            writeText("secret")
        }
        File(filesDir, "settings.txt").writeText("private")
        val store = DirectFileDocumentStore(filesDir, onlyChild = "servers")
        File(filesDir, "servers").mkdirs()

        // The root lists only servers/.
        assertEquals(listOf("servers"), store.listChildren(filesDir.absolutePath).map { it.name })
        assertEquals(null, store.findChild(filesDir.absolutePath, "profiles"))
        assertEquals(null, store.findChild(filesDir.absolutePath, "settings.txt"))
        assertThrows(IOException::class.java) { store.listChildren(profile.parentFile!!.absolutePath) }
        assertThrows(IOException::class.java) { store.openInputStream(profile.absolutePath) }
        assertThrows(IOException::class.java) { store.openOutputStream(File(filesDir, "settings.txt").absolutePath) }
        assertThrows(IOException::class.java) { store.createDirectory(filesDir.absolutePath, "profiles2") }
        assertThrows(IOException::class.java) { store.createFile(filesDir.absolutePath, "new.txt") }
        assertFalse(store.deleteDocument(profile.absolutePath))
        assertEquals("secret", profile.readText())

        // A link inside servers/ that points at the profiles cannot be followed.
        val serverId = UUID.randomUUID().toString()
        val serverDir = File(filesDir, "servers/$serverId").apply { mkdirs() }
        val link = File(serverDir, "escape")
        val linked = runCatching {
            java.nio.file.Files.createSymbolicLink(link.toPath(), profile.parentFile!!.toPath())
        }.isSuccess
        if (linked) {
            assertTrue(store.listChildren(serverDir.absolutePath).none { it.name == "escape" })
            assertThrows(IOException::class.java) { store.listChildren(link.absolutePath) }
        }
    }

    @Test
    fun directFileStoreRejectsEscapesAndInvalidNamesAndDeletesWithinRoot() {
        val outside = tempFolder.newFolder("outside")
        val root = tempFolder.newFolder("shared")
        val store = DirectFileDocumentStore(root)

        assertThrows(IllegalArgumentException::class.java) {
            store.findChild(root.absolutePath, "../outside")
        }
        assertThrows(IOException::class.java) {
            store.listChildren(outside.absolutePath)
        }
        assertThrows(IOException::class.java) {
            store.openOutputStream(File(outside, "outside.txt").absolutePath)
        }

        val created = store.createDirectory(root.absolutePath, "servers")
        val file = store.createFile(created.id, "config.txt")
        store.openOutputStream(file.id).use { it.write("data".toByteArray()) }
        assertEquals(listOf("config.txt"), store.listChildren(created.id).map { it.name })
        assertTrue(store.deleteDocument(created.id))
        assertFalse(File(root, "servers").exists())
        assertFalse(store.deleteDocument(root.absolutePath))
    }
}
