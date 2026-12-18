package com.tml.pockethoster.data

import java.io.IOException

/**
 * Plain-Kotlin storage logic used by the Storage Access Framework (SAF) code. It takes no
 * Android types, so it runs in JVM unit tests with fakes; [SafDocumentStore] and
 * [SharedStorageManager] pass in the real DocumentsContract and ContentResolver calls.
 */

/** A persisted URI permission, as reported by `ContentResolver.getPersistedUriPermissions()`. */
data class UriGrant(
    val uri: String,
    val read: Boolean,
    val write: Boolean,
)

internal object StorageAccess {
    /**
     * Whether the chosen folder [treeUri] still has a persisted read and write grant. A missing
     * folder, a revoked grant or a read-only grant all mean the app has no access.
     */
    fun hasReadWriteAccess(grants: List<UriGrant>, treeUri: String?): Boolean {
        if (treeUri.isNullOrBlank()) return false
        return grants.any { it.uri == treeUri && it.read && it.write }
    }

    /** Persisted grants for folders other than [keepTreeUri]; released after a new folder is chosen. */
    fun staleGrants(grants: List<UriGrant>, keepTreeUri: String): List<String> =
        grants.map { it.uri }.filter { it != keepTreeUri }.distinct()

    /**
     * Picks the managed "tML Pocket Hoster" folder inside the folder the user chose with the
     * system picker, so an existing folder is adopted instead of duplicated:
     * - the chosen folder itself when it is named "tML Pocket Hoster" (for example the folder an
     *   earlier version created at the top of shared storage),
     * - otherwise its existing "tML Pocket Hoster" child,
     * - otherwise a new "tML Pocket Hoster" folder created inside it.
     * Picking the managed `servers` folder by mistake is refused rather than nesting a second
     * copy inside it. Nothing is ever deleted or overwritten.
     */
    fun adoptManagedRoot(store: SharedDocumentStore, pickedId: String, pickedName: String): String {
        if (pickedName == SharedStorageRepository.APP_DIR_NAME) return pickedId
        val existing = store.findChild(pickedId, SharedStorageRepository.APP_DIR_NAME)
        if (existing != null) {
            if (!existing.isDirectory) {
                throw IOException("“${SharedStorageRepository.APP_DIR_NAME}” in that folder is a file, not a folder")
            }
            return existing.id
        }
        if (pickedName == SharedStorageRepository.SERVERS_DIR_NAME &&
            store.listChildren(pickedId).any { it.isDirectory && SharedStorageRepository.isValidServerId(it.name) }
        ) {
            throw IOException(
                "That is the servers folder. Choose the “${SharedStorageRepository.APP_DIR_NAME}” folder above it.",
            )
        }
        return store.createDirectory(pickedId, SharedStorageRepository.APP_DIR_NAME).id
    }

    /**
     * Renames a document through a storage provider and reports success only once the rename
     * is confirmed.
     *
     * `DocumentsContract.renameDocument()` returns null both when a provider renamed the
     * document in place (its ID did not change) and, on some Android versions, when the rename
     * failed. The returned value is therefore never trusted on its own: the document is read
     * back and must carry [newName] and be found under that name in its own folder.
     *
     * @param performRename runs the provider rename and returns the new document ID, or null
     *   when the provider returned none.
     * @param readDocument reads a document by ID, or returns null when it cannot be read.
     * @param findInParent looks a name up in the document's folder.
     * @throws SecurityException when storage permission was revoked.
     * @throws IOException with a readable message when the rename failed or was not confirmed.
     */
    fun verifiedRename(
        documentId: String,
        oldName: String,
        newName: String,
        performRename: () -> String?,
        readDocument: (String) -> SharedDocument?,
        findInParent: (String) -> SharedDocument?,
    ): SharedDocument {
        val returnedId = try {
            performRename()
        } catch (error: SecurityException) {
            throw error
        } catch (error: IOException) {
            throw IOException("Could not rename “$oldName”: ${failureMessage(error)}", error)
        } catch (error: Exception) {
            throw IOException("This storage location cannot rename “$oldName”", error)
        }

        val renamed = runCatching { readDocument(returnedId ?: documentId) }.getOrNull()
        val inFolder = findInParent(newName)
        if (renamed != null && renamed.name == newName) {
            if (inFolder == null) {
                throw IOException("“$newName” could not be found in its folder after renaming")
            }
            return renamed
        }
        // A provider may give the document a new ID without returning it. Accept that only when
        // the folder now holds the new name and no longer holds the old one.
        if (returnedId == null && inFolder != null && findInParent(oldName) == null) {
            return inFolder
        }
        if (renamed != null && renamed.name != oldName) {
            throw IOException("The storage provider named the item “${renamed.name}” instead of “$newName”")
        }
        throw IOException("The storage provider did not rename “$oldName”. Its name is unchanged.")
    }
}
