package com.tml.pockethoster.data

import java.io.IOException

/**
 * Plain-Kotlin storage logic used by the Storage Access Framework (SAF) code. It takes no
 * Android types, so it runs in JVM unit tests with fakes; [SafDocumentStore] and
 * [LegacyStorageMigration] pass in the real DocumentsContract and ContentResolver calls.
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

    /** Whether [treeUri] still has a persisted read grant (enough to copy old files out). */
    fun hasReadAccess(grants: List<UriGrant>, treeUri: String?): Boolean {
        if (treeUri.isNullOrBlank()) return false
        return grants.any { it.uri == treeUri && it.read }
    }

    /**
     * Finds the old `servers` folder inside a folder the user picked, so "Import from old
     * location" works whichever level they pick:
     * - the picked folder itself when it is named `servers`,
     * - its `servers` child (they picked "tML Pocket Hoster"),
     * - `tML Pocket Hoster/servers` below it (they picked the folder containing it).
     * Returns null when none exists. Nothing is created or changed.
     */
    fun findLegacyServersFolder(store: SharedDocumentStore, pickedId: String, pickedName: String): String? {
        if (pickedName == SharedStorageRepository.SERVERS_DIR_NAME) return pickedId
        store.findChild(pickedId, SharedStorageRepository.SERVERS_DIR_NAME)
            ?.takeIf { it.isDirectory }
            ?.let { return it.id }
        val app = store.findChild(pickedId, SharedStorageRepository.APP_DIR_NAME)
            ?.takeIf { it.isDirectory } ?: return null
        return store.findChild(app.id, SharedStorageRepository.SERVERS_DIR_NAME)?.takeIf { it.isDirectory }?.id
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
