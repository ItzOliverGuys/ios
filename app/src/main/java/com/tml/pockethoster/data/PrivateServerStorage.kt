package com.tml.pockethoster.data

import com.tml.pockethoster.storage.ServerStorageLayout
import java.io.File

/**
 * Where server data lives inside the app's private storage (`Context.filesDir`).
 *
 * ```
 * <filesDir>/
 *   servers/<server-uuid>/...   server files only; the one tree exposed to other apps through
 *                               the system file picker (see ServerDocumentsProvider)
 *   profiles/<server-uuid>/server.properties   server profiles (never exposed)
 *   migration/                  journal and staging area for moving old shared-storage files
 * ```
 *
 * Nothing but server files may be written below `servers/`: profiles, settings, caches and
 * migration state all live beside it, so the document provider can expose `servers/` whole.
 */
object PrivateServerStorage {
    const val SERVERS_DIR_NAME = SharedStorageRepository.SERVERS_DIR_NAME
    const val PROFILES_DIR_NAME = ServerStorageLayout.PROFILES_DIR_NAME
    const val MIGRATION_DIR_NAME = "migration"

    fun serversDir(filesDir: File): File = File(filesDir, SERVERS_DIR_NAME)
    fun profilesDir(filesDir: File): File = File(filesDir, PROFILES_DIR_NAME)
    fun migrationDir(filesDir: File): File = File(filesDir, MIGRATION_DIR_NAME)

    /**
     * The repository the in-app Files screen works through. It reads and writes the same real
     * files the document provider exposes; there is no second copy and nothing to sync. Its
     * store is confined to `servers/`, so it can never reach profiles or other private data.
     */
    fun repository(filesDir: File): SharedStorageRepository {
        val root = filesDir.canonicalFile
        serversDir(root).mkdirs()
        return SharedStorageRepository(
            DirectFileDocumentStore(root, onlyChild = SERVERS_DIR_NAME),
            root.absolutePath,
        )
    }
}
