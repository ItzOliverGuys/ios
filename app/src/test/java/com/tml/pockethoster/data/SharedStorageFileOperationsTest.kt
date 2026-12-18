package com.tml.pockethoster.data

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.zip.ZipFile
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SharedStorageFileOperationsTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    /** Delegating store that lets a test inject provider failures. */
    private open class ForwardingStore(private val delegate: SharedDocumentStore) : SharedDocumentStore by delegate

    private class Fixture(
        val repository: SharedStorageRepository,
        val root: File,
        val serverId: String,
    ) {
        val server get() = listOf("servers", serverId)
        fun file(relative: String) = File(root, "servers/$serverId/$relative")
        fun write(relative: String, content: String) {
            val target = file(relative)
            target.parentFile?.mkdirs()
            target.writeText(content)
        }
        fun path(vararg segments: String) = server + segments.toList()
    }

    private fun prepare(wrap: (SharedDocumentStore) -> SharedDocumentStore = { it }): Fixture {
        val root = tempFolder.newFolder("shared")
        val serverId = UUID.randomUUID().toString()
        SharedStorageRepository(DirectFileDocumentStore(root), root.absolutePath).apply {
            ensureBaseDirectories()
            ensureServerDirectory(serverId)
        }
        // Ordinary folders, as an older version of the app created them for existing servers.
        listOf("world", "config", "mods", "logs").forEach { File(root, "servers/$serverId/$it").mkdirs() }
        val repository = SharedStorageRepository(wrap(DirectFileDocumentStore(root)), root.absolutePath)
        return Fixture(repository, root, serverId)
    }

    // --- Folder and text file creation -------------------------------------------------------

    @Test
    fun createsRealFolderAndEmptyTextFile() {
        val f = prepare()
        val folder = f.repository.createDirectory(f.server, "backups")
        assertEquals("backups", folder.name)
        assertTrue(folder.isDirectory)
        assertTrue(f.file("backups").isDirectory)

        val text = f.repository.createTextFile(f.server, "notes.txt")
        assertEquals("notes.txt", text.name)
        assertFalse(text.isDirectory)
        assertTrue(f.file("notes.txt").isFile)
        assertEquals(0L, f.file("notes.txt").length())

        // Created inside nested folders too.
        f.repository.createTextFile(f.path("backups"), "inner.txt")
        assertTrue(f.file("backups/inner.txt").isFile)
    }

    @Test
    fun duplicateNamesAreRejectedWithoutOverwriting() {
        val f = prepare()
        f.write("existing.txt", "keep me")
        assertThrows(NameConflictException::class.java) {
            f.repository.createTextFile(f.server, "existing.txt")
        }
        assertThrows(NameConflictException::class.java) {
            f.repository.createDirectory(f.server, "existing.txt")
        }
        assertThrows(NameConflictException::class.java) {
            f.repository.createDirectory(f.server, "world")
        }
        assertEquals("keep me", f.file("existing.txt").readText())
    }

    @Test
    fun invalidFileNamesAreRejected() {
        val f = prepare()
        val invalid = listOf(
            "", "   ", ".", "..", "a/b", "a\\b", "../escape", "bad\nname", "tab\tname",
            "ends.", "ends ", " starts", "col:on", "star*", "q?", "quote\"", "<lt", "gt>", "pi|pe",
            "x".repeat(256),
        )
        invalid.forEach { name ->
            assertThrows("folder '$name'", IllegalArgumentException::class.java) {
                f.repository.createDirectory(f.server, name)
            }
            assertThrows("file '$name'", IllegalArgumentException::class.java) {
                f.repository.createTextFile(f.server, name)
            }
            assertTrue(SharedStorageRepository.fileNameProblem(name) != null)
        }
        assertNull(SharedStorageRepository.fileNameProblem("Server config (1).json"))
        // Nothing escaped the managed directory.
        assertFalse(File(f.root, "servers/escape").exists())
        assertFalse(File(f.root.parentFile, "escape").exists())
    }

    @Test
    fun itemsCannotBeCreatedDirectlyInServersFolder() {
        val f = prepare()
        assertThrows(InvalidDestinationException::class.java) {
            f.repository.createDirectory(listOf("servers"), "stray")
        }
        assertFalse(File(f.root, "servers/stray").exists())
    }

    // --- Rename and delete ---------------------------------------------------------------------

    @Test
    fun renamesFilesAndFolders() {
        val f = prepare()
        f.write("old.txt", "data")
        f.write("folder/inner.txt", "x")

        val renamed = f.repository.renameItem(f.path("old.txt"), "new.txt")
        assertEquals("new.txt", renamed.name)
        assertFalse(f.file("old.txt").exists())
        assertEquals("data", f.file("new.txt").readText())

        val folder = f.repository.renameItem(f.path("folder"), "kept")
        assertEquals("kept", folder.name)
        assertEquals("x", f.file("kept/inner.txt").readText())
    }

    @Test
    fun renameRejectsDuplicatesInvalidNamesAndProtectedItems() {
        val f = prepare()
        f.write("a.txt", "A")
        f.write("b.txt", "B")
        assertThrows(NameConflictException::class.java) {
            f.repository.renameItem(f.path("a.txt"), "b.txt")
        }
        assertEquals("A", f.file("a.txt").readText())
        assertEquals("B", f.file("b.txt").readText())

        assertThrows(IllegalArgumentException::class.java) {
            f.repository.renameItem(f.path("a.txt"), "../evil.txt")
        }
        assertThrows(ProtectedItemException::class.java) {
            f.repository.renameItem(f.server, "renamed")
        }
        assertThrows(ProtectedItemException::class.java) {
            f.repository.renameItem(listOf("servers"), "renamed")
        }
        assertTrue(f.file("").isDirectory)
    }

    @Test
    fun formerLayoutFoldersCanBeRenamedMovedAndDeleted() {
        val f = prepare()
        f.write("world/Main.wld", "w")
        val renamed = f.repository.renameItem(f.path("world"), "worlds")
        assertEquals("worlds", renamed.name)
        assertFalse(f.file("world").exists())
        assertEquals("w", f.file("worlds/Main.wld").readText())
        f.repository.moveItem(f.path("mods"), f.path("config"))
        assertTrue(f.file("config/mods").isDirectory)
        f.repository.deleteItems(listOf(f.path("logs")))
        assertFalse(f.file("logs").exists())
    }

    @Test
    fun deletesSelectedItemsAndProtectsStructure() {
        val f = prepare()
        f.write("one.txt", "1")
        f.write("dir/two.txt", "2")
        f.repository.deleteItems(listOf(f.path("one.txt"), f.path("dir")))
        assertFalse(f.file("one.txt").exists())
        assertFalse(f.file("dir").exists())

        listOf(listOf("servers"), f.server).forEach { protected ->
            assertThrows(ProtectedItemException::class.java) {
                f.repository.deleteItems(listOf(protected))
            }
        }
        assertTrue(f.file("").isDirectory)
    }

    @Test
    fun deleteOfMissingItemFailsAndProtectedPathAbortsWholeBatch() {
        val f = prepare()
        f.write("keep.txt", "keep")
        val missing = f.repository.deleteItems(listOf(f.path("ghost.txt")))
        assertTrue(missing.allFailed)
        assertEquals("ghost.txt", missing.failed.single().name)
        assertTrue(missing.failed.single().error is IOException)
        // A batch containing a protected item is rejected before anything is deleted.
        assertThrows(ProtectedItemException::class.java) {
            f.repository.deleteItems(listOf(f.path("keep.txt"), f.server))
        }
        assertEquals("keep", f.file("keep.txt").readText())
    }

    // --- Copy ------------------------------------------------------------------------------------

    @Test
    fun copiesFilesAndFoldersPreservingContents() {
        val f = prepare()
        f.write("source.txt", "hello")
        f.write("sub/inner.txt", "nested")
        File(f.file("sub/deeper"), "leaf.bin").apply { parentFile?.mkdirs(); writeBytes(byteArrayOf(1, 2, 3)) }
        f.file("sub/empty").mkdirs()

        val fileCopy = f.repository.copyItem(f.path("source.txt"), f.path("config"))
        assertEquals("source.txt", fileCopy.name)
        assertEquals("hello", f.file("config/source.txt").readText())
        assertEquals("hello", f.file("source.txt").readText())

        val folderCopy = f.repository.copyItem(f.path("sub"), f.path("config"))
        assertEquals("sub", folderCopy.name)
        assertEquals("nested", f.file("config/sub/inner.txt").readText())
        assertArrayEquals(byteArrayOf(1, 2, 3), f.file("config/sub/deeper/leaf.bin").readBytes())
        assertTrue(f.file("config/sub/empty").isDirectory)
        assertTrue(f.file("sub/inner.txt").isFile)
    }

    @Test
    fun copyResolvesNameConflictsWithoutOverwriting() {
        val f = prepare()
        f.write("source.txt", "hello")
        f.write("sub/inner.txt", "nested")
        f.write("archive.tar.gz", "gz")

        assertEquals("source (1).txt", f.repository.copyItem(f.path("source.txt"), f.server).name)
        assertEquals("source (2).txt", f.repository.copyItem(f.path("source.txt"), f.server).name)
        assertEquals("sub (1)", f.repository.copyItem(f.path("sub"), f.server).name)
        assertEquals("archive.tar (1).gz", f.repository.copyItem(f.path("archive.tar.gz"), f.server).name)
        assertEquals("hello", f.file("source.txt").readText())
        assertEquals("hello", f.file("source (2).txt").readText())
        assertEquals("nested", f.file("sub (1)/inner.txt").readText())
    }

    @Test
    fun copyIntoItselfOrDescendantIsRejected() {
        val f = prepare()
        f.write("dir/deep/file.txt", "x")
        assertThrows(InvalidDestinationException::class.java) {
            f.repository.copyItem(f.path("dir"), f.path("dir"))
        }
        assertThrows(InvalidDestinationException::class.java) {
            f.repository.copyItem(f.path("dir"), f.path("dir", "deep"))
        }
        assertEquals(listOf("deep"), f.file("dir").list()!!.toList())
    }

    @Test
    fun failedCopyRemovesPartialDestinationAndKeepsSource() {
        val f = prepare { store ->
            object : ForwardingStore(store) {
                override fun openInputStream(documentId: String): InputStream {
                    if (documentId.endsWith("broken.bin")) throw IOException("Disk read error")
                    return store.openInputStream(documentId)
                }
            }
        }
        f.write("dir/ok.txt", "ok")
        f.write("dir/broken.bin", "bad")
        assertThrows(IOException::class.java) {
            f.repository.copyItem(f.path("dir"), f.path("config"))
        }
        assertFalse(f.file("config/dir").exists())
        assertEquals("ok", f.file("dir/ok.txt").readText())
        assertEquals("bad", f.file("dir/broken.bin").readText())
    }

    // --- Move ------------------------------------------------------------------------------------

    @Test
    fun movesFilesAndFolders() {
        val f = prepare()
        f.write("move.txt", "payload")
        f.write("dir/a.txt", "A")
        f.write("dir/deep/b.txt", "B")

        val movedFile = f.repository.moveItem(f.path("move.txt"), f.path("config"))
        assertEquals("move.txt", movedFile.name)
        assertFalse(f.file("move.txt").exists())
        assertEquals("payload", f.file("config/move.txt").readText())

        val movedFolder = f.repository.moveItem(f.path("dir"), f.path("world"))
        assertEquals("dir", movedFolder.name)
        assertFalse(f.file("dir").exists())
        assertEquals("A", f.file("world/dir/a.txt").readText())
        assertEquals("B", f.file("world/dir/deep/b.txt").readText())
    }

    @Test
    fun moveResolvesConflictsWithoutOverwriting() {
        val f = prepare()
        f.write("note.txt", "new")
        f.write("config/note.txt", "old")
        val moved = f.repository.moveItem(f.path("note.txt"), f.path("config"))
        assertEquals("note (1).txt", moved.name)
        assertEquals("old", f.file("config/note.txt").readText())
        assertEquals("new", f.file("config/note (1).txt").readText())
        assertFalse(f.file("note.txt").exists())
    }

    @Test
    fun moveRejectsInvalidDestinations() {
        val f = prepare()
        f.write("dir/deep/b.txt", "B")
        f.write("file.txt", "x")
        assertThrows(InvalidDestinationException::class.java) {
            f.repository.moveItem(f.path("dir"), f.path("dir"))
        }
        assertThrows(InvalidDestinationException::class.java) {
            f.repository.moveItem(f.path("dir"), f.path("dir", "deep"))
        }
        assertThrows(InvalidDestinationException::class.java) {
            f.repository.moveItem(f.path("file.txt"), f.server)
        }
        assertThrows(InvalidDestinationException::class.java) {
            f.repository.moveItem(f.path("file.txt"), listOf("servers"))
        }
        assertThrows(IOException::class.java) {
            f.repository.moveItem(f.path("file.txt"), f.path("file.txt"))
        }
        assertThrows(IOException::class.java) {
            f.repository.moveItem(f.path("file.txt"), f.path("missing"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            f.repository.moveItem(f.path("file.txt"), listOf("servers", "not-a-uuid"))
        }
        assertThrows(ProtectedItemException::class.java) {
            f.repository.moveItem(f.server, f.path("world"))
        }
        assertEquals("B", f.file("dir/deep/b.txt").readText())
        assertEquals("x", f.file("file.txt").readText())
    }

    @Test
    fun moveFallsBackToCopyThenDeleteWhenNativeMoveUnsupported() {
        val f = prepare { store ->
            object : ForwardingStore(store) {
                override fun moveDocument(documentId: String, sourceParentId: String, targetParentId: String): SharedDocument? = null
            }
        }
        f.write("dir/a.txt", "A")
        f.write("dir/deep/b.txt", "B")
        val moved = f.repository.moveItem(f.path("dir"), f.path("config"))
        assertEquals("dir", moved.name)
        assertFalse(f.file("dir").exists())
        assertEquals("A", f.file("config/dir/a.txt").readText())
        assertEquals("B", f.file("config/dir/deep/b.txt").readText())
    }

    @Test
    fun failedFallbackMoveKeepsOriginal() {
        val f = prepare { store ->
            object : ForwardingStore(store) {
                override fun moveDocument(documentId: String, sourceParentId: String, targetParentId: String): SharedDocument? = null
                override fun openOutputStream(documentId: String): OutputStream =
                    throw IOException("No space left on device")
            }
        }
        f.write("dir/a.txt", "A")
        assertThrows(IOException::class.java) {
            f.repository.moveItem(f.path("dir"), f.path("config"))
        }
        assertEquals("A", f.file("dir/a.txt").readText())
        assertFalse(f.file("config/dir").exists())
    }

    @Test
    fun moveKeepsOriginalWhenSourceCannotBeRemoved() {
        val f = prepare { store ->
            object : ForwardingStore(store) {
                override fun moveDocument(documentId: String, sourceParentId: String, targetParentId: String): SharedDocument? = null
                override fun deleteDocument(documentId: String): Boolean =
                    if (documentId.endsWith("/locked.txt") && !documentId.contains("/config/")) {
                        false
                    } else {
                        store.deleteDocument(documentId)
                    }
            }
        }
        f.write("locked.txt", "L")
        assertThrows(IOException::class.java) {
            f.repository.moveItem(f.path("locked.txt"), f.path("config"))
        }
        assertEquals("L", f.file("locked.txt").readText())
        assertFalse(f.file("config/locked.txt").exists())
    }

    // --- ZIP -------------------------------------------------------------------------------------

    @Test
    fun zipPreservesDirectoryStructureAndContents() {
        val f = prepare()
        f.write("archive/one.txt", "one")
        f.write("archive/two/three.txt", "three")

        val zip = f.repository.zipItem(f.path("archive"), f.server)
        assertEquals("archive.zip", zip.name)
        ZipFile(f.file("archive.zip")).use { zf ->
            assertEquals(
                setOf("archive/", "archive/one.txt", "archive/two/", "archive/two/three.txt"),
                zf.entries().toList().map { it.name }.toSet(),
            )
            assertEquals("three", zf.getInputStream(zf.getEntry("archive/two/three.txt")).reader().readText())
        }
    }

    @Test
    fun zipOfSeveralItemsAndDuplicateArchiveNames() {
        val f = prepare()
        f.write("a.txt", "A")
        f.write("b/c.txt", "C")
        val first = f.repository.zipItems(listOf(f.path("a.txt"), f.path("b")), f.server)
        assertEquals("Archive.zip", first.archive?.name)
        assertEquals(listOf("a.txt", "b"), first.items.succeeded)
        assertTrue(first.items.isComplete)
        ZipFile(f.file("Archive.zip")).use { zf ->
            assertEquals(setOf("a.txt", "b/", "b/c.txt"), zf.entries().toList().map { it.name }.toSet())
        }
        val second = f.repository.zipItems(listOf(f.path("a.txt"), f.path("b")), f.server)
        assertEquals("Archive (1).zip", second.archive?.name)

        assertEquals("a.zip", f.repository.zipItem(f.path("a.txt"), f.server).name)
        assertEquals("a (1).zip", f.repository.zipItem(f.path("a.txt"), f.server).name)
    }

    @Test
    fun zipRejectsInvalidDestinationAndCleansUpOnFailure() {
        val f = prepare { store ->
            object : ForwardingStore(store) {
                override fun openInputStream(documentId: String): InputStream {
                    if (documentId.endsWith("unreadable.bin")) throw SecurityException("Permission revoked")
                    return store.openInputStream(documentId)
                }
            }
        }
        f.write("archive/one.txt", "one")
        f.write("bad/unreadable.bin", "x")
        assertThrows(InvalidDestinationException::class.java) {
            f.repository.zipItem(f.path("archive"), f.path("archive"))
        }
        assertThrows(SecurityException::class.java) {
            f.repository.zipItem(f.path("bad"), f.server)
        }
        assertFalse(f.file("bad.zip").exists())
        assertFalse(f.file("archive/archive.zip").exists())
    }

    // --- Import / export ----------------------------------------------------------------------

    private class FileImportSource(private val file: File) : ImportSource {
        override val name: String = file.name
        override val isDirectory: Boolean = file.isDirectory
        override fun children(): List<ImportSource> =
            file.listFiles().orEmpty().sortedBy { it.name }.map { FileImportSource(it) }
        override fun openInputStream(): InputStream = file.inputStream()
    }

    private class FileExportFolder(private val dir: File) : ExportFolder {
        override fun exists(name: String) = File(dir, name).exists()
        override fun createFolder(name: String): ExportFolder {
            val child = File(dir, name)
            if (child.exists()) throw NameConflictException(name)
            check(child.mkdir())
            return FileExportFolder(child)
        }
        override fun createFile(name: String): OutputStream {
            val child = File(dir, name)
            if (child.exists()) throw NameConflictException(name)
            return FileOutputStream(child)
        }
    }

    @Test
    fun importsFilesAndFoldersPreservingStructure() {
        val f = prepare()
        val phone = tempFolder.newFolder("phone")
        File(phone, "MyMod/Content/item.png").apply { parentFile?.mkdirs(); writeBytes(byteArrayOf(9, 8)) }
        File(phone, "MyMod/build.txt").writeText("build")
        File(phone, "single.tmod").writeText("mod")
        f.write("mods/single.tmod", "existing")

        val progress = mutableListOf<Pair<Int, Int>>()
        val created = f.repository.importItems(
            listOf(FileImportSource(File(phone, "MyMod")), FileImportSource(File(phone, "single.tmod"))),
            f.path("mods"),
        ) { done, total -> progress += done to total }

        assertEquals(listOf("MyMod", "single (1).tmod"), created.map { it.name })
        assertArrayEquals(byteArrayOf(9, 8), f.file("mods/MyMod/Content/item.png").readBytes())
        assertEquals("build", f.file("mods/MyMod/build.txt").readText())
        assertEquals("existing", f.file("mods/single.tmod").readText())
        assertEquals("mod", f.file("mods/single (1).tmod").readText())
        assertEquals(5 to 5, progress.last())
    }

    @Test
    fun importRejectsUnsafeNamesAndCleansUpFailedImport() {
        val f = prepare()
        val evil = object : ImportSource {
            override val name = "../../escape.txt"
            override val isDirectory = false
            override fun children() = emptyList<ImportSource>()
            override fun openInputStream(): InputStream = ByteArrayInputStream(byteArrayOf())
        }
        assertThrows(IllegalArgumentException::class.java) {
            f.repository.importItems(listOf(evil), f.server)
        }
        val failing = object : ImportSource {
            override val name = "folder"
            override val isDirectory = true
            override fun children(): List<ImportSource> = listOf(
                object : ImportSource {
                    override val name = "broken.bin"
                    override val isDirectory = false
                    override fun children() = emptyList<ImportSource>()
                    override fun openInputStream(): InputStream = throw IOException("Read failed")
                },
            )
            override fun openInputStream(): InputStream = throw IOException("Not a file")
        }
        assertThrows(IOException::class.java) {
            f.repository.importItems(listOf(failing), f.server)
        }
        assertFalse(f.file("folder").exists())
        assertFalse(File(f.root, "escape.txt").exists())
    }

    @Test
    fun exportsFilesAndFoldersWithoutOverwritingDestination() {
        val f = prepare()
        f.write("world/Main.wld", "world")
        f.write("config/a.json", "{}")
        val out = tempFolder.newFolder("export")
        File(out, "Main.wld").writeText("existing")

        f.repository.exportItems(listOf(f.path("world", "Main.wld"), f.path("config")), FileExportFolder(out))
        assertEquals("existing", File(out, "Main.wld").readText())
        assertEquals("world", File(out, "Main (1).wld").readText())
        assertEquals("{}", File(out, "config/a.json").readText())

        val buffer = ByteArrayOutputStream()
        f.repository.exportFile(f.path("world", "Main.wld"), buffer)
        assertEquals("world", buffer.toString(Charsets.UTF_8.name()))
        assertThrows(IOException::class.java) {
            f.repository.exportFile(f.path("config"), ByteArrayOutputStream())
        }
    }

    // --- Search ----------------------------------------------------------------------------------

    @Test
    fun searchFindsNestedItemsCaseInsensitively() {
        val f = prepare()
        f.write("world/Main.wld", "x")
        f.write("config/MainConfig.json", "x")
        f.write("other.txt", "x")
        val results = f.repository.search(f.server, "main")
        assertEquals(
            setOf(f.path("world", "Main.wld"), f.path("config", "MainConfig.json")),
            results.map { it.path }.toSet(),
        )
        assertTrue(f.repository.search(f.server, "   ").isEmpty())
        assertEquals(1, f.repository.search(f.server, "a", limit = 1).size)
    }

    // --- Safety ----------------------------------------------------------------------------------

    @Test
    fun rejectsTraversalOutsideManagedDirectory() {
        val f = prepare()
        val outside = File(f.root.parentFile, "outside.txt").apply { writeText("secret") }
        f.write("file.txt", "x")
        listOf(
            listOf("servers", f.serverId, "..", "..", "outside.txt"),
            listOf("..", "outside.txt"),
            listOf("servers", f.serverId, "/etc/passwd"),
            listOf("servers", f.serverId, "a\\..\\b"),
        ).forEach { path ->
            assertThrows(IllegalArgumentException::class.java) { f.repository.copyItem(path, f.server) }
            assertThrows(IllegalArgumentException::class.java) { f.repository.deleteItems(listOf(path)) }
            assertThrows(IllegalArgumentException::class.java) { f.repository.listDirectory(path) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            f.repository.copyItem(f.path("file.txt"), listOf("servers", f.serverId, ".."))
        }
        assertThrows(IOException::class.java) {
            f.repository.copyItem(f.path("missing.txt"), f.server)
        }
        assertEquals("secret", outside.readText())
    }

    @Test
    fun directStoreRejectsIdsOutsideRoot() {
        val root = tempFolder.newFolder("root")
        val outside = tempFolder.newFolder("elsewhere")
        val store = DirectFileDocumentStore(root)
        assertThrows(IOException::class.java) { store.listChildren(outside.absolutePath) }
        assertThrows(IOException::class.java) { store.createFile(outside.absolutePath, "x.txt") }
        assertThrows(IOException::class.java) { store.listChildren(File(root, "../elsewhere").path) }
        assertFalse(store.deleteDocument(outside.absolutePath))
        assertTrue(outside.isDirectory)
    }

    @Test
    fun permissionFailuresPropagateAndLeaveNoPartialFiles() {
        val f = prepare { store ->
            object : ForwardingStore(store) {
                override fun createFile(parentId: String, name: String): SharedDocument =
                    throw SecurityException("Permission Denial: tree access revoked")
                override fun createDirectory(parentId: String, name: String): SharedDocument =
                    throw SecurityException("Permission Denial: tree access revoked")
            }
        }
        f.write("file.txt", "x")
        assertThrows(SecurityException::class.java) { f.repository.createTextFile(f.server, "new.txt") }
        assertThrows(SecurityException::class.java) { f.repository.createDirectory(f.server, "new") }
        assertThrows(SecurityException::class.java) { f.repository.copyItem(f.path("file.txt"), f.path("config")) }
        assertThrows(SecurityException::class.java) { f.repository.zipItem(f.path("file.txt"), f.server) }
        assertFalse(f.file("new.txt").exists())
        assertFalse(f.file("config/file.txt").exists())
        assertEquals("x", f.file("file.txt").readText())
    }

    @Test
    fun protectedPathsAndCreationRules() {
        val id = UUID.randomUUID().toString()
        assertTrue(SharedStorageRepository.isProtectedPath(emptyList()))
        assertTrue(SharedStorageRepository.isProtectedPath(listOf("servers")))
        assertTrue(SharedStorageRepository.isProtectedPath(listOf("servers", id)))
        assertFalse(SharedStorageRepository.isProtectedPath(listOf("servers", id, "world")))
        assertFalse(SharedStorageRepository.isProtectedPath(listOf("servers", id, "world", "Main.wld")))
        assertFalse(SharedStorageRepository.isProtectedPath(listOf("servers", id, "notes.txt")))
        assertFalse(SharedStorageRepository.canCreateIn(listOf("servers")))
        assertTrue(SharedStorageRepository.canCreateIn(listOf("servers", id)))
        assertFalse(SharedStorageRepository.canCreateIn(emptyList()))
        assertFalse(SharedStorageRepository.canCreateIn(listOf("servers", "not-a-uuid")))
        assertTrue(SharedStorageRepository.canCreateIn(listOf("servers", id, "world")))
    }
}
