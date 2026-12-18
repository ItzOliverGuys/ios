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
    fun openInputStream(documentId: String): java.io.InputStream
    fun openOutputStream(documentId: String): OutputStream
    /** Renames [documentId] within [parentId] to [newName]. */
    fun renameDocument(documentId: String, parentId: String, newName: String): SharedDocument
    /** Moves [documentId] into [newParentId] with [newName]. */
    fun moveDocument(documentId: String, newParentId: String, newName: String): SharedDocument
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

    /**
     * Creates a real directory. Existing names are rejected rather than overwritten.
     */
    fun createDirectory(parentPath: List<String>, name: String): SharedDocument {
        validateFileName(name)
        val parent = resolveDirectory(parentPath)
        if (store.findChild(parent.id, name) != null) {
            throw IOException("An item with that name already exists: $name")
        }
        return store.createDirectory(parent.id, name)
    }

    /**
     * Creates a real empty text file. Existing names are rejected rather than overwritten.
     */
    fun createTextFile(parentPath: List<String>, name: String): SharedDocument {
        validateFileName(name)
        val parent = resolveDirectory(parentPath)
        if (store.findChild(parent.id, name) != null) {
            throw IOException("An item with that name already exists: $name")
        }
        return store.createFile(parent.id, name)
    }

    /**
     * Renames the item at [sourcePath] (parent is its last segment's parent) to
     * [newName] within the same directory. Duplicate names are rejected, never
     * overwritten. Path traversal is rejected by [resolveDocument].
     */
    fun renameItem(sourcePath: List<String>, newName: String): SharedDocument {
        validateFileName(newName)
        val (parentPath, currentName) = splitParent(sourcePath)
        val parent = resolveDirectory(parentPath)
        if (store.findChild(parent.id, newName) != null) {
            throw IOException("An item with that name already exists: $newName")
        }
        val current = findChildOrThrow(parent, currentName)
        return store.renameDocument(current.id, parent.id, newName)
    }

    /**
     * Copies the item at [sourcePath] into the directory [targetPath]. Folders are
     * copied with their contents. If the target name is taken, a ` (1)` suffix is
     * used so nothing is overwritten. On failure any partial destination is removed.
     */
    fun copyItem(sourcePath: List<String>, targetPath: List<String>): SharedDocument {
        val target = resolveDirectory(targetPath)
        val (sourceParentPath, sourceName) = splitParent(sourcePath)
        val source = resolveDocument(sourceParentPath, sourceName)
        val uniqueName = allocateUniqueName(target, source.name)
        val destination = store.findChild(target.id, uniqueName)
            ?: throw IOException("Unable to allocate a destination name")
        try {
            copyEntry(source, destination.id)
        } catch (error: Exception) {
            runCatching { store.deleteDocument(destination.id) }
            throw error
        }
        return destination
    }

    /**
     * Moves the item at [sourcePath] into the directory [targetPath]. Moving a folder
     * into itself or one of its descendants is rejected. The source is removed only
     * after a successful move. Name conflicts are resolved with a ` (1)` suffix
     * rather than overwriting.
     */
    fun moveItem(sourcePath: List<String>, targetPath: List<String>): SharedDocument {
        val target = resolveDirectory(targetPath)
        val (sourceParentPath, sourceName) = splitParent(sourcePath)
        val sourceParent = resolveDirectory(sourceParentPath)
        val source = findChildOrThrow(sourceParent, sourceName)
        if (source.id == target.id) throw IOException("Cannot move an item into itself")
        // Reject moving a folder into itself or a descendant by checking the target
        // path is not inside the source path.
        if (source.isDirectory && isPathInside(targetPath, sourcePath)) {
            throw IOException("Cannot move a folder into itself or one of its descendants")
        }
        val uniqueName = allocateUniqueName(target, source.name)
        return store.moveDocument(source.id, target.id, uniqueName)
    }

    /**
     * Deletes the item(s) at the given paths. Missing entries are skipped. The root
     * managed directory is never deleted.
     */
    fun deleteItems(paths: List<List<String>>) {
        paths.forEach { path ->
            if (path.isEmpty() || path == listOf(SERVERS_DIR_NAME)) return@forEach
            val (parentPath, name) = splitParent(path)
            val parent = resolveDirectory(parentPath)
            val entry = findChildOrThrow(parent, name)
            if (entry.id == rootDocumentId) throw IOException("Cannot delete the managed root")
            if (!store.deleteDocument(entry.id)) throw IOException("Unable to delete item: $name")
        }
    }

    /**
     * Creates a real ZIP archive of the item at [sourcePath] inside [targetPath],
     * preserving directory structure. Returns the archive document. If an archive
     * with the generated name exists, a unique name is used.
     */
    fun zipItem(sourcePath: List<String>, targetPath: List<String>): SharedDocument {
        val target = resolveDirectory(targetPath)
        val (sourceParentPath, sourceName) = splitParent(sourcePath)
        val source = resolveDocument(sourceParentPath, sourceName)
        if (source.isDirectory && isPathInside(targetPath, sourcePath)) {
            throw IOException("Cannot archive a folder into itself")
        }
        val baseName = if (source.isDirectory) {
            sourceName
        } else {
            sourceName.substringBeforeLast('.', sourceName)
        }
        val archiveName = allocateUniqueName(target, "$baseName.zip")
        val archive = store.createFile(target.id, archiveName)
        try {
            store.openOutputStream(archive.id).use { output ->
                java.util.zip.ZipOutputStream(output).use { zip ->
                    addEntry(zip, source, sourceName)
                }
            }
        } catch (error: Exception) {
            runCatching { store.deleteDocument(archive.id) }
            throw error
        }
        return archive
    }

    private fun copyEntry(source: SharedDocument, destinationId: String) {
        if (source.isDirectory) {
            val sourceChildren = store.listChildren(source.id)
            for (child in sourceChildren) {
                val newChild = store.createDirectory(destinationId, child.name)
                copyEntry(child, newChild.id)
            }
        } else {
            store.openInputStream(source.id).use { input ->
                store.openOutputStream(destinationId).use { output ->
                    input.copyTo(output)
                }
            }
        }
    }

    private fun addEntry(
        zip: java.util.zip.ZipOutputStream,
        source: SharedDocument,
        archiveName: String,
    ) {
        val normalized = archiveName.trim('/')
        if (source.isDirectory) {
            if (normalized.isNotEmpty()) {
                zip.putNextEntry(java.util.zip.ZipEntry("$normalized/"))
                zip.closeEntry()
            }
            store.listChildren(source.id).forEach { child ->
                addEntry(zip, child, "$normalized/${child.name}")
            }
        } else {
            zip.putNextEntry(java.util.zip.ZipEntry(normalized))
            store.openInputStream(source.id).use { input ->
                input.copyTo(zip)
            }
            zip.closeEntry()
        }
    }

    private fun allocateUniqueName(parent: SharedDocument, name: String): String {
        if (store.findChild(parent.id, name) == null) return name
        val base = name.substringBeforeLast('.', name)
        val extension = name.substringAfter('.', "")
        var suffix = 1
        while (true) {
            val candidate = if (extension.isEmpty()) "$base ($suffix)" else "$base ($suffix).$extension"
            if (store.findChild(parent.id, candidate) == null) return candidate
            suffix++
        }
    }

    private fun splitParent(path: List<String>): Pair<List<String>, String> {
        require(path.isNotEmpty()) { "Invalid path" }
        require(path.dropLast(1).all { isSafeSegment(it) }) { "Invalid path" }
        return path.dropLast(1) to path.last()
    }

    private fun resolveDocument(parentPath: List<String>, name: String): SharedDocument {
        val parent = resolveDirectory(parentPath)
        return findChildOrThrow(parent, name)
    }

    private fun findChildOrThrow(parent: SharedDocument, name: String): SharedDocument {
        if (!isSafeSegment(name)) throw IllegalArgumentException("Invalid path segment")
        return store.findChild(parent.id, name)
            ?: throw IOException("Item not found: $name")
    }

    private fun isPathInside(outer: List<String>, inner: List<String>): Boolean {
        if (inner.size > outer.size) return false
        return inner.indices.all { outer[it] == inner[it] }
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

        fun validateFileName(name: String) {
            require(
                name.isNotBlank() &&
                    name != "." &&
                    name != ".." &&
                    !name.contains('/') &&
                    !name.contains('\\') &&
                    name.none { it.isISOControl() } &&
                    !name.endsWith('.') &&
                    !name.endsWith(' ') &&
                    name.length <= 255,
            ) { "Invalid filename" }
        }
    }
}
