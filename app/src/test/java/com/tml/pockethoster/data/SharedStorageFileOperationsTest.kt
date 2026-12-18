package com.tml.pockethoster.data

import java.io.File
import java.util.UUID
import java.util.zip.ZipFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SharedStorageFileOperationsTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun newSharedRepo(root: File) =
        SharedStorageRepository(DirectFileDocumentStore(root), root.absolutePath)

    private fun prepare(): Triple<SharedStorageRepository, File, String> {
        val root = tempFolder.newFolder("shared")
        val repository = newSharedRepo(root)
        repository.ensureBaseDirectories()
        val serverId = UUID.randomUUID().toString()
        repository.ensureServerDirectory(serverId)
        return Triple(repository, root, serverId)
    }

    private fun File.writeRelative(relative: String, content: String) {
        val file = File(this, relative)
        file.parentFile?.mkdirs()
        file.writeText(content)
    }

    @Test
    fun createsFolderAndEmptyTextFileAndRejectsDuplicatesAndInvalidNames() {
        val (repository, root, serverId) = prepare()
        val current = listOf("servers", serverId)

        val folder = repository.createDirectory(current, "world")
        assertEquals("world", folder.name)
        assertTrue(File(root, "servers/$serverId/world").isDirectory)

        val file = repository.createTextFile(current, "settings.txt")
        assertEquals("settings.txt", file.name)
        assertFalse(file.isDirectory)
        assertEquals(0L, file.sizeBytes ?: -1)

        assertThrows(IOException::class.java) {
            repository.createDirectory(current, "world")
        }
        assertThrows(IOException::class.java) {
            repository.createTextFile(current, "settings.txt")
        }
        listOf("", "   ", ".", "..", "a/b", "a\\b", "bad\nname").forEach { invalid ->
            assertThrows(IllegalArgumentException::class.java) {
                repository.createDirectory(current, invalid)
            }
            assertThrows(IllegalArgumentException::class.java) {
                repository.createTextFile(current, invalid)
            }
        }

        // Renaming onto an existing name is rejected.
        assertThrows(IOException::class.java) {
            repository.renameItem(current, "settings.txt", "world")
        }
    }

    @Test
    fun copiesFilesAndFoldersPreservingContentsAndResolvingConflicts() {
        val (repository, root, serverId) = prepare()
        val server = listOf("servers", serverId)
        File(root, "servers/$serverId/source.txt").writeText("hello")
        File(root, "servers/$serverId/sub/inner.txt").writeText("nested")
        File(root, "servers/$serverId/sub/deeper/leaf.bin").writeBytes(byteArrayOf(1, 2, 3))

        val copiedFile = repository.copyItem(listOf("servers", serverId, "source.txt"), server)
        assertEquals("source.txt", copiedFile.name)
        assertEquals("hello", File(root, "servers/$serverId/source (1).txt").readText())

        val copiedFolder = repository.copyItem(listOf("servers", serverId, "sub"), server)
        assertEquals("sub (1)", copiedFolder.name)
        assertEquals(
            "nested",
            File(root, "servers/$serverId/sub (1)/inner.txt").readText(),
        )
        assertEquals(
            byteArrayOf(1, 2, 3),
            File(root, "servers/$serverId/sub (1)/deeper/leaf.bin").readBytes(),
        )

        // Re-copying into the same folder must not overwrite the original.
        repository.copyItem(listOf("servers", serverId, "source.txt"), server)
        assertEquals("hello", File(root, "servers/$serverId/source.txt").readText())
        assertEquals("hello", File(root, "servers/$serverId/source (2).txt").readText())
    }

    @Test
    fun movesFilesAndFoldersAndRejectsMoveIntoDescendant() {
        val (repository, root, serverId) = prepare()
        val server = listOf("servers", serverId)
        File(root, "servers/$serverId/move.txt").writeText("payload")
        File(root, "servers/$serverId/dir/a.txt").writeText("A")
        File(root, "servers/$serverId/dir/deep/b.txt").writeText("B")

        val movedFile = repository.moveItem(listOf("servers", serverId, "move.txt"), server)
        assertEquals("move.txt", movedFile.name)
        assertFalse(File(root, "servers/$serverId/move.txt").exists())
        assertEquals("payload", File(root, "servers/$serverId/move.txt").readText())

        val movedFolder = repository.moveItem(listOf("servers", serverId, "dir"), server)
        assertEquals("dir", movedFolder.name)
        assertTrue(File(root, "servers/$serverId/dir/a.txt").isFile)
        assertFalse(File(root, "servers/$serverId/sub").exists())

        // Moving a folder into its own descendant is rejected and leaves it intact.
        assertThrows(IOException::class.java) {
            repository.moveItem(listOf("servers", serverId, "dir"), listOf("servers", serverId, "dir", "deep"))
        }
        assertTrue(File(root, "servers/$serverId/dir/deep/b.txt").isFile)

        // Moving a folder into itself is rejected.
        assertThrows(IOException::class.java) {
            repository.moveItem(listOf("servers", serverId, "dir"), listOf("servers", serverId, "dir"))
        }
    }

    @Test
    fun renamesAndDeletesItems() {
        val (repository, root, serverId) = prepare()
        val server = listOf("servers", serverId)
        File(root, "servers/$serverId/old.txt").writeText("data")
        File(root, "servers/$serverId/doomed/inner.txt").writeText("x")

        val renamed = repository.renameItem(listOf("servers", serverId, "old.txt"), "new.txt")
        assertEquals("new.txt", renamed.name)
        assertFalse(File(root, "servers/$serverId/old.txt").exists())
        assertEquals("data", File(root, "servers/$serverId/new.txt").readText())

        // Rename the folder root is not allowed (would escape); renaming a folder works.
        val folderRenamed = repository.renameItem(listOf("servers", serverId, "doomed"), "kept")
        assertEquals("kept", folderRenamed.name)

        repository.deleteItems(listOf(listOf("servers", serverId, "new.txt"), listOf("servers", serverId, "kept")))
        assertFalse(File(root, "servers/$serverId/new.txt").exists())
        assertFalse(File(root, "servers/$serverId/kept").exists())

        // Deleting the managed root or servers root is rejected.
        assertThrows(IOException::class.java) {
            repository.deleteItems(listOf(listOf("servers", serverId, "..")))
        }
        assertThrows(IOException::class.java) {
            repository.deleteItems(listOf(listOf("servers", "..")))
        }
    }

    @Test
    fun zipPreservesDirectoryStructureAndResolvesDuplicateNames() {
        val (repository, root, serverId) = prepare()
        val server = listOf("servers", serverId)
        File(root, "servers/$serverId/archive/one.txt").writeText("one")
        File(root, "servers/$serverId/archive/two/three.txt").writeText("three")

        val zip = repository.zipItem(listOf("servers", serverId, "archive"), server)
        assertEquals("archive.zip", zip.name)
        ZipFile(File(root, "servers/$serverId/archive.zip")).use { zf ->
            assertEquals(setOf("archive/", "archive/one.txt", "archive/two/", "archive/two/three.txt"), zf.entries().map { it.name }.toSet())
        }

        // A second archive of the same folder gets a unique name.
        val zip2 = repository.zipItem(listOf("servers", serverId, "archive"), server)
        assertEquals("archive (1).zip", zip2.name)

        // Zipping a folder into its own destination is rejected.
        assertThrows(IOException::class.java) {
            repository.zipItem(listOf("servers", serverId, "archive"), listOf("servers", serverId, "archive"))
        }
    }

    @Test
    fun rejectsTraversalAndMissingSourcesAndInvalidDestinations() {
        val (repository, root, serverId) = prepare()
        val server = listOf("servers", serverId)
        File(root, "servers/$serverId/file.txt").writeText("x")

        listOf(
            listOf("servers", serverId, "..", "..", "outside.txt"),
            listOf("servers", serverId, "/etc/passwd"),
        ).forEach { path ->
            assertThrows(IllegalArgumentException::class.java) {
                repository.copyItem(path, server)
            }
        }

        assertThrows(IOException::class.java) {
            repository.copyItem(listOf("servers", serverId, "missing.txt"), server)
        }
        assertThrows(IOException::class.java) {
            repository.moveItem(listOf("servers", serverId, "file.txt"), listOf("servers", "not-a-uuid"))
        }
        assertThrows(IOException::class.java) {
            repository.renameItem(listOf("servers", serverId, "file.txt"), "../evil")
        }
        assertThrows(IOException::class.java) {
            repository.deleteItems(listOf(listOf("servers", serverId, "..")))
        }
    }

    @Test
    fun deletingMissingItemThrowsAndLeavesExistingFilesIntact() {
        val (repository, root, serverId) = prepare()
        val server = listOf("servers", serverId)
        File(root, "servers/$serverId/keep.txt").writeText("keep")

        assertThrows(IOException::class.java) {
            repository.deleteItems(listOf(listOf("servers", serverId, "ghost.txt")))
        }
        assertTrue(File(root, "servers/$serverId/keep.txt").isFile)
        assertEquals("keep", File(root, "servers/$serverId/keep.txt").readText())
    }
}