package com.tml.pockethoster.data

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.zip.ZipFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Multi-item copy, move, delete and ZIP: per-item results, cleanup and keeping originals safe. */
class BatchOperationsTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private open class ForwardingStore(private val delegate: SharedDocumentStore) : SharedDocumentStore by delegate

    /** Forces the copy-verify-delete path that SAF providers without native move use. */
    private open class NoNativeMoveStore(delegate: SharedDocumentStore) : ForwardingStore(delegate) {
        override fun moveDocument(documentId: String, sourceParentId: String, targetParentId: String): SharedDocument? = null
    }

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
        val root = tempFolder.newFolder("shared").canonicalFile
        val serverId = UUID.randomUUID().toString()
        SharedStorageRepository(DirectFileDocumentStore(root), root.absolutePath).apply {
            ensureBaseDirectories()
            ensureServerDirectory(serverId)
        }
        File(root, "servers/$serverId/dest").mkdirs()
        val repository = SharedStorageRepository(wrap(DirectFileDocumentStore(root)), root.absolutePath)
        return Fixture(repository, root, serverId)
    }

    // --- Copy ------------------------------------------------------------------------------------

    @Test
    fun multiItemCopyWithPartialFailureKeepsTheItemsThatWorked() {
        val f = prepare { store ->
            object : ForwardingStore(store) {
                override fun openInputStream(documentId: String): InputStream {
                    if (documentId.endsWith("/bad.bin")) throw IOException("Disk read error")
                    return store.openInputStream(documentId)
                }
            }
        }
        f.write("a.txt", "A")
        f.write("bad.bin", "B")
        f.write("dir/c.txt", "C")

        val result = f.repository.copyItems(listOf(f.path("a.txt"), f.path("bad.bin"), f.path("dir")), f.path("dest"))

        assertTrue(result.isPartial)
        assertEquals(3, result.total)
        assertEquals(listOf("a.txt", "dir"), result.succeeded.map { it.name })
        assertEquals("bad.bin", result.failed.single().name)
        assertEquals("Disk read error", result.failed.single().message)
        assertEquals("A", f.file("dest/a.txt").readText())
        assertEquals("C", f.file("dest/dir/c.txt").readText())
        // The failed item left nothing behind and every source is untouched.
        assertFalse(f.file("dest/bad.bin").exists())
        assertEquals("B", f.file("bad.bin").readText())
        assertEquals("A", f.file("a.txt").readText())
        assertEquals("C", f.file("dir/c.txt").readText())
    }

    @Test
    fun failedFolderCopyIsCleanedUpWhileOtherItemsStillCopy() {
        val f = prepare { store ->
            object : ForwardingStore(store) {
                override fun openOutputStream(documentId: String): OutputStream {
                    if (documentId.endsWith("/broken.bin")) throw IOException("No space left on device")
                    return store.openOutputStream(documentId)
                }
            }
        }
        f.write("dir/ok.txt", "ok")
        f.write("dir/sub/broken.bin", "x")
        f.write("single.txt", "s")

        val result = f.repository.copyItems(listOf(f.path("dir"), f.path("single.txt")), f.path("dest"))

        assertEquals(listOf("single.txt"), result.succeeded.map { it.name })
        assertEquals(listOf("dir"), result.failed.map { it.name })
        assertFalse(f.file("dest/dir").exists())
        assertEquals("s", f.file("dest/single.txt").readText())
        assertEquals("ok", f.file("dir/ok.txt").readText())
        assertEquals("x", f.file("dir/sub/broken.bin").readText())
    }

    @Test
    fun copyNeverOverwritesExistingFiles() {
        val f = prepare()
        f.write("a.txt", "new")
        f.write("dest/a.txt", "old")
        val result = f.repository.copyItems(listOf(f.path("a.txt"), f.path("a.txt")), f.path("dest"))
        assertEquals(listOf("a (1).txt", "a (2).txt"), result.succeeded.map { it.name })
        assertEquals("old", f.file("dest/a.txt").readText())
    }

    // --- Move ------------------------------------------------------------------------------------

    @Test
    fun multiItemMoveWithPartialFailureKeepsFailedOriginals() {
        val f = prepare { store ->
            object : NoNativeMoveStore(store) {
                override fun openOutputStream(documentId: String): OutputStream {
                    if (documentId.endsWith("/big.bin")) throw IOException("No space left on device")
                    return store.openOutputStream(documentId)
                }
            }
        }
        f.write("a.txt", "A")
        f.write("big.bin", "BIG")
        f.write("dir/c.txt", "C")

        val result = f.repository.moveItems(listOf(f.path("a.txt"), f.path("big.bin"), f.path("dir")), f.path("dest"))

        assertTrue(result.isPartial)
        assertEquals(listOf("a.txt", "dir"), result.succeeded.map { it.name })
        assertEquals("big.bin", result.failed.single().name)
        assertFalse(f.file("a.txt").exists())
        assertFalse(f.file("dir").exists())
        assertEquals("A", f.file("dest/a.txt").readText())
        assertEquals("C", f.file("dest/dir/c.txt").readText())
        // The failed item stays where it was, complete, with no partial copy.
        assertEquals("BIG", f.file("big.bin").readText())
        assertFalse(f.file("dest/big.bin").exists())
    }

    @Test
    fun moveKeepsTheOriginalWhenTheCopyCannotBeVerified() {
        val f = prepare { store ->
            object : NoNativeMoveStore(store) {
                // A provider that accepts the write but stores nothing.
                override fun openOutputStream(documentId: String): OutputStream =
                    if (documentId.endsWith("/data.bin")) {
                        object : OutputStream() {
                            override fun write(b: Int) = Unit
                        }
                    } else {
                        store.openOutputStream(documentId)
                    }
            }
        }
        f.write("data.bin", "0123456789")
        f.write("dir/data.bin", "0123456789")

        val result = f.repository.moveItems(listOf(f.path("data.bin"), f.path("dir")), f.path("dest"))

        assertTrue(result.allFailed)
        assertTrue(result.failed.all { it.message.contains("incomplete") && it.message.contains("original was kept") })
        assertEquals("0123456789", f.file("data.bin").readText())
        assertEquals("0123456789", f.file("dir/data.bin").readText())
        assertFalse(f.file("dest/data.bin").exists())
        assertFalse(f.file("dest/dir").exists())
    }

    @Test
    fun moveKeepsBothCopiesWhenTheOriginalIsOnlyPartlyDeleted() {
        lateinit var sourceDir: File
        val f = prepare { store ->
            object : NoNativeMoveStore(store) {
                override fun deleteDocument(documentId: String): Boolean {
                    if (File(documentId) == sourceDir) {
                        File(sourceDir, "a.txt").delete()
                        return false
                    }
                    return store.deleteDocument(documentId)
                }
            }
        }
        sourceDir = f.file("dir")
        f.write("dir/a.txt", "A")
        f.write("dir/b.txt", "B")

        val result = f.repository.moveItems(listOf(f.path("dir")), f.path("dest"))

        assertTrue(result.allFailed)
        assertTrue(result.failed.single().message.contains("Both are kept"))
        // Nothing is lost: the verified copy is complete and the rest of the original remains.
        assertEquals("A", f.file("dest/dir/a.txt").readText())
        assertEquals("B", f.file("dest/dir/b.txt").readText())
        assertEquals("B", f.file("dir/b.txt").readText())
    }

    @Test
    fun invalidBatchesChangeNothing() {
        val f = prepare()
        f.write("a.txt", "A")
        // A protected item in a move rejects the whole request before anything moves.
        assertThrows(ProtectedItemException::class.java) {
            f.repository.moveItems(listOf(f.path("a.txt"), f.server), f.path("dest"))
        }
        assertEquals("A", f.file("a.txt").readText())
        assertFalse(f.file("dest/a.txt").exists())

        // A source in another server rejects the whole copy.
        val other = UUID.randomUUID().toString()
        f.repository.ensureServerDirectory(other)
        File(f.root, "servers/$other/secret.txt").writeText("other")
        assertThrows(InvalidDestinationException::class.java) {
            f.repository.copyItems(listOf(f.path("a.txt"), listOf("servers", other, "secret.txt")), f.path("dest"))
        }
        assertFalse(f.file("dest/a.txt").exists())
        assertFalse(f.file("dest/secret.txt").exists())

        // Traversal in any path rejects the batch.
        assertThrows(IllegalArgumentException::class.java) {
            f.repository.deleteItems(listOf(f.path("a.txt"), f.path("..", "..", "outside")))
        }
        assertEquals("A", f.file("a.txt").readText())

        // A folder into itself.
        f.write("dir/x.txt", "x")
        assertThrows(InvalidDestinationException::class.java) {
            f.repository.moveItems(listOf(f.path("a.txt"), f.path("dir")), f.path("dir"))
        }
        assertEquals("A", f.file("a.txt").readText())
    }

    // --- Delete ----------------------------------------------------------------------------------

    @Test
    fun multiItemDeleteReportsItemsThatCouldNotBeDeleted() {
        val f = prepare { store ->
            object : ForwardingStore(store) {
                override fun deleteDocument(documentId: String): Boolean =
                    if (documentId.endsWith("/locked.txt")) false else store.deleteDocument(documentId)
            }
        }
        f.write("one.txt", "1")
        f.write("locked.txt", "L")
        f.write("dir/two.txt", "2")

        val result = f.repository.deleteItems(listOf(f.path("one.txt"), f.path("locked.txt"), f.path("dir"), f.path("ghost")))

        assertEquals(listOf("one.txt", "dir"), result.succeeded)
        assertEquals(listOf("locked.txt", "ghost"), result.failed.map { it.name })
        assertFalse(f.file("one.txt").exists())
        assertFalse(f.file("dir").exists())
        assertEquals("L", f.file("locked.txt").readText())
    }

    @Test
    fun permissionRevokedPartWayThroughIsReportedAsAPermissionFailure() {
        var revoked = false
        val f = prepare { store ->
            object : ForwardingStore(store) {
                override fun findChild(parentId: String, name: String): SharedDocument? {
                    if (revoked) throw SecurityException("Permission Denial: tree access revoked")
                    return store.findChild(parentId, name)
                }
                override fun deleteDocument(documentId: String): Boolean {
                    val deleted = store.deleteDocument(documentId)
                    revoked = true
                    return deleted
                }
            }
        }
        f.write("one.txt", "1")
        f.write("two.txt", "2")
        f.write("three.txt", "3")

        val result = f.repository.deleteItems(listOf(f.path("one.txt"), f.path("two.txt"), f.path("three.txt")))

        assertEquals(listOf("one.txt"), result.succeeded)
        assertTrue(result.hasPermissionFailure)
        assertTrue(result.failed.all { it.error is SecurityException })
        assertEquals("storage permission was denied or revoked", result.failed.first().message)
        assertEquals("2", f.file("two.txt").readText())
        assertEquals("3", f.file("three.txt").readText())
    }

    @Test
    fun missingOrRevokedAccessFailsEveryOperationWithoutChangingFiles() {
        val f = prepare { store ->
            object : ForwardingStore(store) {
                override fun findChild(parentId: String, name: String): SharedDocument? =
                    throw SecurityException("Permission Denial: no persisted grant")
                override fun listChildren(parentId: String): List<SharedDocument> =
                    throw SecurityException("Permission Denial: no persisted grant")
            }
        }
        f.write("a.txt", "A")
        val files = ServerFiles(f.repository, f.serverId)
        assertThrows(SecurityException::class.java) { files.listEntries(emptyList()) }
        assertThrows(SecurityException::class.java) { files.copy(listOf(listOf("a.txt")), listOf("dest")) }
        assertThrows(SecurityException::class.java) { files.move(listOf(listOf("a.txt")), listOf("dest")) }
        assertThrows(SecurityException::class.java) { files.zip(listOf(listOf("a.txt")), emptyList()) }
        assertThrows(SecurityException::class.java) { files.createDirectory(emptyList(), "new") }
        assertThrows(SecurityException::class.java) { files.rename(listOf("a.txt"), "b.txt") }
        val deleted = files.delete(listOf(listOf("a.txt")))
        assertTrue(deleted.allFailed && deleted.hasPermissionFailure)
        assertEquals("A", f.file("a.txt").readText())
        assertNull(f.file("dest").list()!!.firstOrNull())
    }

    // --- ZIP -------------------------------------------------------------------------------------

    @Test
    fun zipLeavesOutUnreadableItemsAndArchivesTheRest() {
        val f = prepare { store ->
            object : ForwardingStore(store) {
                override fun openInputStream(documentId: String): InputStream {
                    if (documentId.endsWith("/secret.bin")) throw SecurityException("Permission Denial")
                    return store.openInputStream(documentId)
                }
            }
        }
        f.write("a.txt", "A")
        f.write("locked/secret.bin", "S")
        f.write("b/c.txt", "C")

        val result = f.repository.zipItems(listOf(f.path("a.txt"), f.path("locked"), f.path("b")), f.server)

        assertEquals("Archive.zip", result.archive?.name)
        assertEquals(listOf("a.txt", "b"), result.items.succeeded)
        assertEquals("locked", result.items.failed.single().name)
        assertTrue(result.items.hasPermissionFailure)
        ZipFile(f.file("Archive.zip")).use { zip ->
            assertEquals(setOf("a.txt", "b/", "b/c.txt"), zip.entries().toList().map { it.name }.toSet())
        }
        assertEquals("S", f.file("locked/secret.bin").readText())
    }

    @Test
    fun zipOfOnlyUnreadableItemsCreatesNothing() {
        val f = prepare { store ->
            object : ForwardingStore(store) {
                override fun openInputStream(documentId: String): InputStream =
                    throw IOException("Read failed")
            }
        }
        f.write("a.txt", "A")
        f.write("b.txt", "B")
        val result = f.repository.zipItems(listOf(f.path("a.txt"), f.path("b.txt")), f.server)
        assertNull(result.archive)
        assertTrue(result.items.allFailed)
        assertEquals(2, result.items.failed.size)
        assertFalse(f.file("Archive.zip").exists())
    }

    @Test
    fun zipReportsSameNamedItemsInsteadOfDroppingThemSilently() {
        val f = prepare()
        f.write("one/x.txt", "1")
        f.write("two/x.txt", "2")
        val result = f.repository.zipItems(listOf(f.path("one", "x.txt"), f.path("two", "x.txt")), f.server)
        assertEquals(listOf("x.txt"), result.items.succeeded)
        assertEquals("x.txt", result.items.failed.single().name)
        ZipFile(f.file("Archive.zip")).use { zip ->
            assertEquals(listOf("x.txt"), zip.entries().toList().map { it.name })
            assertEquals("1", zip.getInputStream(zip.getEntry("x.txt")).reader().readText())
        }
    }

    @Test
    fun zipWriteFailureRemovesTheIncompleteArchive() {
        val f = prepare { store ->
            object : ForwardingStore(store) {
                override fun openOutputStream(documentId: String): OutputStream =
                    throw IOException("No space left on device")
            }
        }
        f.write("a.txt", "A")
        assertThrows(IOException::class.java) {
            f.repository.zipItems(listOf(f.path("a.txt")), f.server)
        }
        assertFalse(f.file("a.zip").exists())
        assertEquals("A", f.file("a.txt").readText())
    }

    // --- Result summaries --------------------------------------------------------------------------

    @Test
    fun batchResultFlagsAndFailureSummary() {
        val failures = listOf(
            BatchFailure("a.txt", "No space left on device"),
            BatchFailure("b", "Item not found: b"),
            BatchFailure("c.bin", "storage permission was denied or revoked", SecurityException()),
        )
        val partial = BatchResult(listOf("x", "y"), failures)
        assertTrue(partial.isPartial)
        assertFalse(partial.isComplete)
        assertFalse(partial.allFailed)
        assertEquals(5, partial.total)
        assertTrue(partial.hasPermissionFailure)
        assertEquals(
            "a.txt (No space left on device), b (Item not found: b) and 1 more",
            describeFailures(failures),
        )
        assertEquals("a.txt (No space left on device)", describeFailures(failures.take(1)))
        assertEquals("", describeFailures(emptyList()))
        assertTrue(BatchResult(listOf(1), emptyList()).isComplete)
        assertTrue(BatchResult(emptyList<Int>(), failures).allFailed)
        assertEquals("storage permission was denied or revoked", failureMessage(SecurityException("x")))
        assertEquals("Disk", failureMessage(IOException("Disk")))
    }
}
