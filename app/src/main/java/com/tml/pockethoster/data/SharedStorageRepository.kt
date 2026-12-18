package com.tml.pockethoster.data

import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.UUID

data class SharedDocument(
    val id: String,
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long?,
)

interface SharedDocumentStore {
    fun findChild(parentId: String, name: String): SharedDocument?
    fun createDirectory(parentId: String, name: String): SharedDocument
    fun createFile(parentId: String, name: String): SharedDocument
    fun listChildren(parentId: String): List<SharedDocument>
    fun openOutputStream(documentId: String): OutputStream
    fun deleteDocument(documentId: String): Boolean
}

/**
 * Manages user-visible server files inside the app-chosen shared-storage directory.
 * Metadata is never stored here; it remains in private app storage.
 */
class SharedStorageRepository(
    private val store: SharedDocumentStore,
    private val rootDocumentId: String,
) {
    fun ensureBaseDirectories() {
        findOrCreateDirectory(rootDocumentId, SERVERS_DIR_NAME)
    }

    fun ensureServerDirectory(serverId: String): SharedDocument {
        val id = requireValidServerId(serverId)
        val serversDir = findOrCreateDirectory(rootDocumentId, SERVERS_DIR_NAME)
        val serverDir = findOrCreateDirectory(serversDir.id, id)
        SERVER_SUBDIRECTORIES.forEach { name ->
            findOrCreateDirectory(serverDir.id, name)
        }
        return serverDir
    }

    fun listDirectory(path: List<String>): List<SharedDocument> {
        val directory = resolveDirectory(path)
        return store.listChildren(directory.id)
            .filter { it.name != "." && it.name != ".." }
            .sortedWith(
                compareByDescending<SharedDocument> { it.isDirectory }
                    .thenBy { it.name.lowercase() },
            )
    }

    fun migrateLegacyFiles(serverId: String, legacyDir: File) {
        if (!legacyDir.isDirectory) return
        val serverDir = ensureServerDirectory(serverId)
        val canonicalLegacyDir = runCatching { legacyDir.canonicalFile }.getOrNull() ?: return

        legacyDir.walkTopDown().forEach { source ->
            if (!source.isFile) return@forEach
            val relative = runCatching { source.relativeTo(legacyDir) }.getOrNull()
                ?: return@forEach
            val relativePath = relative.invariantSeparatorsPath
            if (relativePath == "server.properties" || relativePath == "server.properties.tmp") {
                return@forEach
            }
            val canonicalSource = runCatching { source.canonicalFile }.getOrNull()
                ?: return@forEach
            if (!canonicalSource.toPath().startsWith(canonicalLegacyDir.toPath())) {
                return@forEach
            }

            val segments = relativePath.split('/')
            if (segments.isEmpty() || segments.any { !isSafeSegment(it) }) {
                return@forEach
            }

            var parentId = serverDir.id
            for (segment in segments.dropLast(1)) {
                parentId = findOrCreateDirectory(parentId, segment).id
            }
            val fileName = segments.last()
            if (store.findChild(parentId, fileName) != null) {
                return@forEach
            }
            val target = store.createFile(parentId, fileName)
            try {
                source.inputStream().use { input ->
                    store.openOutputStream(target.id).use { output ->
                        input.copyTo(output)
                    }
                }
            } catch (error: Exception) {
                runCatching { store.deleteDocument(target.id) }
                throw if (error is IOException) error else IOException("Unable to migrate server files", error)
            }
        }
    }

    fun deleteServerDirectory(serverId: String) {
        val id = requireValidServerId(serverId)
        val serversDir = store.findChild(rootDocumentId, SERVERS_DIR_NAME) ?: return
        if (!serversDir.isDirectory) {
            throw IOException("Servers storage entry is not a directory")
        }
        val serverDir = store.findChild(serversDir.id, id) ?: return
        if (!serverDir.isDirectory) {
            throw IOException("Server storage entry is not a directory")
        }
        if (!store.deleteDocument(serverDir.id)) {
            throw IOException("Unable to delete server directory")
        }
    }

    private fun resolveDirectory(path: List<String>): SharedDocument {
        if (path.any { !isSafeSegment(it) }) {
            throw IllegalArgumentException("Invalid path segment")
        }
        if (path.firstOrNull() == SERVERS_DIR_NAME &&
            path.size >= 2 &&
            !isValidServerId(path[1])
        ) {
            throw IllegalArgumentException("Invalid server ID")
        }

        var currentId = rootDocumentId
        var current = SharedDocument(rootDocumentId, APP_DIR_NAME, true, null)
        for (segment in path) {
            val child = store.findChild(currentId, segment)
                ?: throw IOException("Folder not found: $segment")
            if (!child.isDirectory) {
                throw IOException("Not a folder: $segment")
            }
            current = child
            currentId = child.id
        }
        return current
    }

    private fun findOrCreateDirectory(parentId: String, name: String): SharedDocument {
        if (!isSafeSegment(name)) {
            throw IllegalArgumentException("Invalid directory name")
        }
        val existing = store.findChild(parentId, name)
        if (existing != null) {
            if (!existing.isDirectory) {
                throw IOException("Storage entry is not a directory: $name")
            }
            return existing
        }
        return store.createDirectory(parentId, name)
    }

    companion object {
        const val APP_DIR_NAME = "tML Pocket Hoster"
        const val SERVERS_DIR_NAME = "servers"
        val SERVER_SUBDIRECTORIES = listOf("world", "config", "mods", "logs")

        fun isValidServerId(serverId: String): Boolean {
            if (serverId.length != 36) return false
            return runCatching { UUID.fromString(serverId).toString() == serverId }
                .getOrDefault(false)
        }

        fun requireValidServerId(serverId: String): String {
            require(isValidServerId(serverId)) { "Invalid server ID" }
            return serverId
        }

        private fun isSafeSegment(segment: String): Boolean {
            return segment.isNotBlank() &&
                segment != "." &&
                segment != ".." &&
                !segment.contains('/') &&
                !segment.contains('\\') &&
                segment.none { it.isISOControl() }
        }
    }
}
