package com.tml.pockethoster.data

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Server-scoped file access: everything stays inside one server's own folder. */
class ServerFilesTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private class Fixture(
        val root: File,
        val repository: SharedStorageRepository,
        val serverA: String,
        val serverB: String,
    ) {
        val filesA = ServerFiles(repository, serverA)
        fun a(relative: String) = File(root, "servers/$serverA/$relative")
        fun b(relative: String) = File(root, "servers/$serverB/$relative")
        fun write(file: File, content: String) {
            file.parentFile?.mkdirs()
            file.writeText(content)
        }
    }

    private fun prepare(): Fixture {
        val root = tempFolder.newFolder("shared")
        val repository = SharedStorageRepository(DirectFileDocumentStore(root), root.absolutePath)
        val serverA = UUID.randomUUID().toString()
        val serverB = UUID.randomUUID().toString()
        repository.ensureBaseDirectories()
        repository.ensureServerDirectory(serverA)
        repository.ensureServerDirectory(serverB)
        // Ordinary folders, as an older version of the app created them for existing servers.
        listOf(serverA, serverB).forEach { id ->
            OLD_LAYOUT_FOLDERS.forEach { File(root, "servers/$id/$it").mkdirs() }
        }
        return Fixture(root, repository, serverA, serverB)
    }

    @Test
    fun newServerFolderIsCreatedEmpty() {
        val root = tempFolder.newFolder("fresh")
        val repository = SharedStorageRepository(DirectFileDocumentStore(root), root.absolutePath)
        val id = UUID.randomUUID().toString()
        repository.ensureServerDirectory(id)
        assertTrue(File(root, "servers/$id").isDirectory)
        assertEquals(0, File(root, "servers/$id").list()!!.size)
        assertEquals(emptyList<DirectoryEntry>(), ServerFiles(repository, id).listEntries(emptyList()))
        assertEquals(0, repository.serverDirectorySummary(id)?.childCount)
    }

    @Test
    fun serverRootListsTheServersOwnFolder() {
        val f = prepare()
        f.write(f.a("eula.txt"), "eula=true")
        val names = f.filesA.listEntries(emptyList()).map { it.document.name }.toSet()
        assertEquals(setOf("world", "config", "mods", "logs", "eula.txt"), names)
        // Neither the shared servers folder nor another server's ID is ever listed.
        assertFalse(names.contains("servers"))
        assertFalse(names.contains(f.serverB))
    }

    @Test
    fun listingCountsFolderChildrenAndReportsDates() {
        val f = prepare()
        f.write(f.a("config/a.json"), "{}")
        f.write(f.a("config/b.json"), "{}")
        val config = f.filesA.listEntries(emptyList()).single { it.document.name == "config" }
        assertEquals(2, config.childCount)
        assertTrue((config.document.lastModified ?: 0L) > 0L)
        val file = f.filesA.listEntries(listOf("config")).first()
        assertNull(file.childCount)
        assertEquals(2L, file.document.sizeBytes)
    }

    @Test
    fun serverSummaryCountsItemsWithoutCreatingAnything() {
        val f = prepare()
        f.write(f.a("eula.txt"), "x")
        assertEquals(5, f.repository.serverDirectorySummary(f.serverA)?.childCount)
        val missing = UUID.randomUUID().toString()
        assertNull(f.repository.serverDirectorySummary(missing))
        assertFalse(File(f.root, "servers/$missing").exists())
        assertThrows(IllegalArgumentException::class.java) {
            f.repository.serverDirectorySummary("../escape")
        }
    }

    @Test
    fun pathsAreConfinedToTheServerFolder() {
        val f = prepare()
        assertEquals(listOf("servers", f.serverA, "world"), f.filesA.resolve(listOf("world")))
        listOf(
            listOf(".."),
            listOf("..", f.serverB),
            listOf("world", "..", ".."),
            listOf("a/b"),
            listOf("a\\b"),
            listOf(""),
        ).forEach { escape ->
            assertThrows(IllegalArgumentException::class.java) { f.filesA.resolve(escape) }
            assertThrows(IllegalArgumentException::class.java) { f.filesA.listEntries(escape) }
            assertThrows(IllegalArgumentException::class.java) { f.filesA.createDirectory(escape, "x") }
        }
        assertThrows(IllegalArgumentException::class.java) { ServerFiles(f.repository, "servers") }
        assertThrows(IllegalArgumentException::class.java) { ServerFiles(f.repository, "../${f.serverB}") }
    }

    @Test
    fun navigationNeverLeavesTheServerRoot() {
        assertNull(ServerFiles.parentOf(emptyList()))
        assertEquals(emptyList<String>(), ServerFiles.parentOf(listOf("world")))
        assertEquals(listOf("world"), ServerFiles.parentOf(listOf("world", "backups")))
    }

    @Test
    fun anotherServersFolderIsNotReachableByName() {
        val f = prepare()
        f.write(f.b("secret.txt"), "B only")
        f.write(f.a("note.txt"), "A")
        // Inside server A, a segment named after server B is just a missing folder.
        assertThrows(IOException::class.java) { f.filesA.listEntries(listOf(f.serverB)) }
        assertThrows(IOException::class.java) { f.filesA.copy(listOf(listOf("note.txt")), listOf(f.serverB)) }
        assertThrows(IOException::class.java) { f.filesA.move(listOf(listOf("note.txt")), listOf(f.serverB)) }
        assertFalse(f.b("note.txt").exists())
        assertEquals("A", f.a("note.txt").readText())
        assertEquals("B only", f.b("secret.txt").readText())
    }

    @Test
    fun moveAndCopyDestinationsOutsideTheServerAreRejected() {
        val f = prepare()
        f.write(f.a("note.txt"), "A")
        val outside = listOf(listOf(".."), listOf("..", f.serverB), listOf("world", "..", ".."))
        outside.forEach { target ->
            assertThrows(IllegalArgumentException::class.java) { f.filesA.move(listOf(listOf("note.txt")), target) }
            assertThrows(IllegalArgumentException::class.java) { f.filesA.copy(listOf(listOf("note.txt")), target) }
            assertThrows(IllegalArgumentException::class.java) { f.filesA.zip(listOf(listOf("note.txt")), target) }
        }
        assertEquals("A", f.a("note.txt").readText())
        assertEquals(setOf("world", "config", "mods", "logs"), f.b("").list()!!.toSet())
    }

    @Test
    fun repositoryRefusesCrossServerCopiesMovesAndArchives() {
        val f = prepare()
        f.write(f.a("note.txt"), "A")
        val source = listOf("servers", f.serverA, "note.txt")
        val otherServer = listOf("servers", f.serverB, "config")
        assertThrows(InvalidDestinationException::class.java) { f.repository.copyItem(source, otherServer) }
        assertThrows(InvalidDestinationException::class.java) { f.repository.moveItem(source, otherServer) }
        assertThrows(InvalidDestinationException::class.java) { f.repository.zipItems(listOf(source), otherServer) }
        assertThrows(InvalidDestinationException::class.java) { f.repository.copyItem(source, emptyList()) }
        assertThrows(InvalidDestinationException::class.java) { f.repository.createDirectory(emptyList(), "stray") }
        assertFalse(f.b("config/note.txt").exists())
        assertFalse(File(f.root, "stray").exists())
        assertEquals("A", f.a("note.txt").readText())
    }

    @Test
    fun operationsInsideTheServerWork() {
        val f = prepare()
        f.write(f.a("note.txt"), "A")
        f.filesA.createDirectory(emptyList(), "backups")
        f.filesA.createTextFile(listOf("backups"), "todo.txt")
        assertTrue(f.a("backups/todo.txt").isFile)
        f.filesA.copy(listOf(listOf("note.txt")), listOf("config"))
        assertEquals("A", f.a("config/note.txt").readText())
        f.filesA.move(listOf(listOf("note.txt")), listOf("backups"))
        assertFalse(f.a("note.txt").exists())
        assertEquals("A", f.a("backups/note.txt").readText())
        f.filesA.rename(listOf("backups", "note.txt"), "renamed.txt")
        assertTrue(f.a("backups/renamed.txt").isFile)
        val archive = f.filesA.zip(listOf(listOf("backups")), emptyList())
        assertEquals("backups.zip", archive.archive?.name)
        val out = ByteArrayOutputStream()
        f.filesA.exportFile(listOf("backups", "renamed.txt"), out)
        assertEquals("A", out.toString(Charsets.UTF_8.name()))
        f.filesA.delete(listOf(listOf("backups")))
        assertFalse(f.a("backups").exists())
    }

    @Test
    fun importLandsInsideTheServer() {
        val f = prepare()
        val source = object : ImportSource {
            override val name = "map.wld"
            override val isDirectory = false
            override fun children() = emptyList<ImportSource>()
            override fun openInputStream(): InputStream = "world".byteInputStream()
        }
        f.filesA.importItems(listOf(source), listOf("world"))
        assertEquals("world", f.a("world/map.wld").readText())
        assertFalse(f.b("world/map.wld").exists())
        assertThrows(IllegalArgumentException::class.java) {
            f.filesA.importItems(listOf(source), listOf("..", f.serverB, "world"))
        }
        assertFalse(f.b("world/map.wld").exists())
    }

    @Test
    fun onlyTheServerRootIsProtected() {
        val f = prepare()
        assertTrue(ServerFiles.isProtected(emptyList()))
        OLD_LAYOUT_FOLDERS.forEach { name -> assertFalse(ServerFiles.isProtected(listOf(name))) }
        assertFalse(ServerFiles.isProtected(listOf("world", "Main.wld")))
        assertFalse(ServerFiles.isProtected(listOf("notes.txt")))
        // Folders named like the old layout are ordinary folders now.
        f.write(f.a("world/Main.wld"), "w")
        f.filesA.rename(listOf("world"), "worlds")
        assertFalse(f.a("world").exists())
        assertEquals("w", f.a("worlds/Main.wld").readText())
        f.filesA.move(listOf(listOf("mods")), listOf("config"))
        assertTrue(f.a("config/mods").isDirectory)
        f.filesA.delete(listOf(listOf("logs")))
        assertFalse(f.a("logs").exists())
        // A user can create a folder called "world" again and remove it.
        f.filesA.createDirectory(emptyList(), "world")
        f.filesA.delete(listOf(listOf("world")))
        assertFalse(f.a("world").exists())
        // The server root itself cannot be removed or treated as an item.
        assertThrows(IllegalArgumentException::class.java) { f.filesA.delete(listOf(emptyList())) }
        assertTrue(f.a("").isDirectory)
    }

    @Test
    fun searchIsScopedToTheServerAndReturnsServerRelativePaths() {
        val f = prepare()
        f.write(f.a("world/Main.wld"), "a")
        f.write(f.a("config/main.json"), "a")
        f.write(f.b("world/Main.wld"), "b")
        f.write(f.b("mainB.txt"), "b")
        val results = f.filesA.search(emptyList(), "main").map { it.path }.toSet()
        assertEquals(setOf(listOf("world", "Main.wld"), listOf("config", "main.json")), results)
        assertTrue(results.none { it.contains("servers") || it.contains(f.serverA) || it.contains(f.serverB) })
        assertEquals(
            listOf(listOf("world", "Main.wld")),
            f.filesA.search(listOf("world"), "main").map { it.path },
        )
    }

    @Test
    fun sortModesKeepFoldersFirst() {
        fun file(name: String, size: Long, modified: Long) =
            DirectoryEntry(SharedDocument(name, name, false, size, lastModified = modified), null)
        fun folder(name: String, children: Int, modified: Long) =
            DirectoryEntry(SharedDocument(name, name, true, null, lastModified = modified), children)
        val entries = listOf(
            file("b.txt", 10, 300),
            folder("world", 1, 100),
            file("a.txt", 500, 100),
            folder("config", 3, 200),
            file("c.txt", 50, 200),
        )
        assertEquals(
            listOf("config", "world", "a.txt", "b.txt", "c.txt"),
            ServerFiles.sort(entries, FileSortMode.Name).map { it.document.name },
        )
        assertEquals(
            listOf("config", "world", "b.txt", "c.txt", "a.txt"),
            ServerFiles.sort(entries, FileSortMode.Newest).map { it.document.name },
        )
        assertEquals(
            listOf("config", "world", "a.txt", "c.txt", "b.txt"),
            ServerFiles.sort(entries, FileSortMode.Largest).map { it.document.name },
        )
    }

    private companion object {
        val OLD_LAYOUT_FOLDERS = listOf("world", "config", "mods", "logs")
    }
}
