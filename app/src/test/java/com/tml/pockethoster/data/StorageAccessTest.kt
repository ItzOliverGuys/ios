package com.tml.pockethoster.data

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

/**
 * The Storage Access Framework logic that does not need Android: confirming renames,
 * persisted-permission checks and finding the old shared `servers` folder to migrate from.
 */
class StorageAccessTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    /** A fake provider folder: the documents it holds, by ID. */
    private class FakeFolder(vararg initial: SharedDocument) {
        val documents = LinkedHashMap<String, SharedDocument>()

        init {
            initial.forEach { documents[it.id] = it }
        }

        fun read(id: String): SharedDocument? = documents[id]
        fun find(name: String): SharedDocument? = documents.values.firstOrNull { it.name == name }
        fun rename(id: String, newName: String, newId: String = id) {
            val old = documents.remove(id)!!
            documents[newId] = old.copy(id = newId, name = newName)
        }
    }

    private fun file(id: String, name: String) = SharedDocument(id, name, false, 4L)

    private fun rename(folder: FakeFolder, newName: String = "new.txt", perform: () -> String?) =
        StorageAccess.verifiedRename(
            documentId = "doc-1",
            oldName = "old.txt",
            newName = newName,
            performRename = perform,
            readDocument = folder::read,
            findInParent = folder::find,
        )

    // --- Rename ------------------------------------------------------------------------------

    @Test
    fun renameReturningNullWithoutRenamingIsAFailureNotASuccess() {
        val folder = FakeFolder(file("doc-1", "old.txt"))
        val error = assertThrows(IOException::class.java) { rename(folder) { null } }
        assertTrue(error.message!!.contains("did not rename"))
        assertEquals("old.txt", folder.read("doc-1")?.name)
        assertEquals(null, folder.find("new.txt"))
    }

    @Test
    fun renameReturningNullAfterAnInPlaceRenameIsConfirmedByReadingItBack() {
        val folder = FakeFolder(file("doc-1", "old.txt"))
        val renamed = rename(folder) {
            folder.rename("doc-1", "new.txt")
            null
        }
        assertEquals("doc-1", renamed.id)
        assertEquals("new.txt", renamed.name)
    }

    @Test
    fun renameReturningNullWithAnUnreportedNewIdIsConfirmedByTheFolder() {
        val folder = FakeFolder(file("doc-1", "old.txt"))
        val renamed = rename(folder) {
            folder.rename("doc-1", "new.txt", newId = "doc-2")
            null
        }
        assertEquals("doc-2", renamed.id)
        assertEquals("new.txt", renamed.name)
    }

    @Test
    fun renameReturningANewIdIsVerified() {
        val folder = FakeFolder(file("doc-1", "old.txt"))
        val renamed = rename(folder) {
            folder.rename("doc-1", "new.txt", newId = "doc-2")
            "doc-2"
        }
        assertEquals("doc-2", renamed.id)
        assertEquals("new.txt", renamed.name)
    }

    @Test
    fun renameThrowingGivesAClearErrorAndLeavesTheItem() {
        val folder = FakeFolder(file("doc-1", "old.txt"))
        val unsupported = assertThrows(IOException::class.java) {
            rename(folder) { throw UnsupportedOperationException("Rename not supported") }
        }
        assertTrue(unsupported.message!!.contains("cannot rename"))
        assertTrue(unsupported.cause is UnsupportedOperationException)

        val providerError = assertThrows(IOException::class.java) {
            rename(folder) { throw IOException("Provider crashed") }
        }
        assertTrue(providerError.message!!.contains("Provider crashed"))

        val illegalState = assertThrows(IOException::class.java) {
            rename(folder) { throw IllegalStateException("Failed to rename") }
        }
        assertTrue(illegalState.message!!.contains("old.txt"))
        assertEquals("old.txt", folder.read("doc-1")?.name)
    }

    @Test
    fun renameWithRevokedPermissionReportsThePermissionError() {
        val folder = FakeFolder(file("doc-1", "old.txt"))
        assertThrows(SecurityException::class.java) {
            rename(folder) { throw SecurityException("Permission Denial") }
        }
        assertEquals("old.txt", folder.read("doc-1")?.name)
    }

    @Test
    fun renameToADifferentNameThanRequestedIsReported() {
        val folder = FakeFolder(file("doc-1", "old.txt"))
        val error = assertThrows(IOException::class.java) {
            rename(folder) {
                folder.rename("doc-1", "new (1).txt")
                null
            }
        }
        assertTrue(error.message!!.contains("new (1).txt"))
    }

    @Test
    fun renamedDocumentMissingFromItsFolderIsNotConfirmed() {
        val folder = FakeFolder(file("doc-1", "old.txt"))
        val elsewhere = file("doc-9", "new.txt")
        val error = assertThrows(IOException::class.java) {
            StorageAccess.verifiedRename(
                documentId = "doc-1",
                oldName = "old.txt",
                newName = "new.txt",
                performRename = { "doc-9" },
                readDocument = { id -> if (id == "doc-9") elsewhere else folder.read(id) },
                findInParent = folder::find,
            )
        }
        assertTrue(error.message!!.contains("could not be found in its folder"))
    }

    // --- Persisted permissions ----------------------------------------------------------------

    @Test
    fun missingRevokedOrReadOnlyGrantsMeanNoAccess() {
        val tree = "content://com.android.externalstorage.documents/tree/primary%3AtML%20Pocket%20Hoster"
        val other = "content://com.android.externalstorage.documents/tree/primary%3ADocuments"
        // No folder chosen yet.
        assertFalse(StorageAccess.hasReadWriteAccess(listOf(UriGrant(tree, true, true)), null))
        assertFalse(StorageAccess.hasReadWriteAccess(emptyList(), ""))
        // Chosen, but the grant was revoked.
        assertFalse(StorageAccess.hasReadWriteAccess(emptyList(), tree))
        assertFalse(StorageAccess.hasReadWriteAccess(listOf(UriGrant(other, true, true)), tree))
        // Read-only or write-only is not enough.
        assertFalse(StorageAccess.hasReadWriteAccess(listOf(UriGrant(tree, true, false)), tree))
        assertFalse(StorageAccess.hasReadWriteAccess(listOf(UriGrant(tree, false, true)), tree))
        // Still granted across restarts.
        assertTrue(StorageAccess.hasReadWriteAccess(listOf(UriGrant(other, true, true), UriGrant(tree, true, true)), tree))
    }

    @Test
    fun readAccessNeedsAPersistedReadGrantForThatFolder() {
        val tree = "content://com.android.externalstorage.documents/tree/primary%3AtML%20Pocket%20Hoster"
        assertFalse(StorageAccess.hasReadAccess(emptyList(), tree))
        assertFalse(StorageAccess.hasReadAccess(listOf(UriGrant(tree, true, true)), null))
        assertFalse(StorageAccess.hasReadAccess(listOf(UriGrant(tree, false, true)), tree))
        assertTrue(StorageAccess.hasReadAccess(listOf(UriGrant(tree, true, false)), tree))
    }

    // --- Finding the old servers folder in a picked folder -----------------------------------

    private fun existingLayout(): Triple<File, File, String> {
        val storage = tempFolder.newFolder("storage")
        val app = File(storage, SharedStorageRepository.APP_DIR_NAME)
        val serverId = UUID.randomUUID().toString()
        File(app, "servers/$serverId/world").mkdirs()
        File(app, "servers/$serverId/world/Main.wld").writeText("world")
        return Triple(storage.canonicalFile, app.canonicalFile, serverId)
    }

    @Test
    fun oldServersFolderIsFoundWhicheverLevelIsPicked() {
        val (storage, app, _) = existingLayout()
        val servers = File(app, "servers")
        val store = DirectFileDocumentStore(storage)
        assertEquals(servers.absolutePath, StorageAccess.findLegacyServersFolder(store, app.absolutePath, app.name))
        assertEquals(servers.absolutePath, StorageAccess.findLegacyServersFolder(store, storage.absolutePath, storage.name))
        assertEquals(servers.absolutePath, StorageAccess.findLegacyServersFolder(store, servers.absolutePath, "servers"))
    }

    @Test
    fun aFolderWithoutOldServerFilesIsNotUsedAndNothingIsCreated() {
        val documents = tempFolder.newFolder("Documents").canonicalFile
        File(documents, "notes.txt").writeText("mine")
        File(documents, SharedStorageRepository.APP_DIR_NAME).writeText("a file, not a folder")
        val store = DirectFileDocumentStore(documents)
        assertEquals(null, StorageAccess.findLegacyServersFolder(store, documents.absolutePath, "Documents"))
        assertEquals(setOf("notes.txt", SharedStorageRepository.APP_DIR_NAME), documents.list()!!.toSet())
    }
}
