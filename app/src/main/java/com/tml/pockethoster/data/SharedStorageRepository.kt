package com.tml.pockethoster.data

import com.tml.pockethoster.storage.ServerStorageLayout
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class SharedDocument(
    val id: String,
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long?,
    /** Whether the storage provider reports that this item can be renamed. */
    val canRename: Boolean = true,
    /** Whether the storage provider reports that this item can be deleted. */
    val canDelete: Boolean = true,
    /** Last modification time in epoch milliseconds, when the provider reports one. */
    val lastModified: Long? = null,
)

/** A listed item plus, for folders, how many direct children it has (null when unknown). */
data class DirectoryEntry(
    val document: SharedDocument,
    val childCount: Int?,
)

interface SharedDocumentStore {
    fun findChild(parentId: String, name: String): SharedDocument?
    fun createDirectory(parentId: String, name: String): SharedDocument
    fun createFile(parentId: String, name: String): SharedDocument
    fun listChildren(parentId: String): List<SharedDocument>
    fun openInputStream(documentId: String): InputStream
    fun openOutputStream(documentId: String): OutputStream

    /** Renames [documentId] (a child of [parentId]) to [newName]. Never overwrites. */
    fun renameDocument(documentId: String, parentId: String, newName: String): SharedDocument

    /**
     * Moves [documentId] from [sourceParentId] into [targetParentId] keeping its name, using the
     * provider's native move. Returns null when the provider does not support native moves, in
     * which case the caller falls back to copy-then-delete. Never overwrites.
     */
    fun moveDocument(documentId: String, sourceParentId: String, targetParentId: String): SharedDocument?

    fun deleteDocument(documentId: String): Boolean

    /**
     * Replaces the contents of [targetId] (a file in [parentId]) with those of the file
     * [replacementId] in the same folder, and removes [replacementId]. Stores that can rename
     * over an existing file do this atomically; the default copies the bytes across and then
     * deletes the replacement, which is the best a generic provider allows.
     */
    fun replaceDocument(replacementId: String, targetId: String, parentId: String) {
        openInputStream(replacementId).use { input ->
            openOutputStream(targetId).use { output -> input.copyTo(output) }
        }
        deleteDocument(replacementId)
    }
}

/** Thrown when an operation would overwrite an existing item. */
class NameConflictException(name: String) :
    IOException("An item with that name already exists: $name")

/** Thrown when a destination is not valid for an operation (e.g. a folder into itself). */
class InvalidDestinationException(message: String) : IOException(message)

/** Thrown when an item belongs to the managed storage structure and must not be changed. */
class ProtectedItemException(name: String) :
    IOException("$name is part of the managed storage structure and cannot be changed")

/** A file or folder outside the managed directory that can be imported (e.g. picked via SAF). */
interface ImportSource {
    val name: String
    val isDirectory: Boolean
    fun children(): List<ImportSource>
    fun openInputStream(): InputStream
}

/** A writable folder outside the managed directory used as an export destination. */
interface ExportFolder {
    fun exists(name: String): Boolean
    fun createFolder(name: String): ExportFolder
    fun createFile(name: String): OutputStream
}

data class SearchResult(
    val path: List<String>,
    val document: SharedDocument,
)

/**
 * Manages user-visible server files below a managed root that holds `servers/<uuid>/`.
 *
 * Since Phase 3.5 the managed root is the app's private `filesDir` (see
 * [PrivateServerStorage.repository]); the store behind it is confined to `servers/`, so profiles
 * and settings are never reachable here. The name is kept from when the root was a folder in
 * shared storage; the same logic also reads that old folder during migration.
 *
 * All paths are lists of segments relative to the managed root.
 * Every segment is validated, so path traversal outside the managed root is rejected.
 */
class SharedStorageRepository(
    private val store: SharedDocumentStore,
    private val rootDocumentId: String,
) {
    fun ensureBaseDirectories() {
        findOrCreateDirectory(rootDocumentId, SERVERS_DIR_NAME)
    }

    /**
     * Creates `servers/<serverId>/` when missing and returns it. A new server folder is left
     * empty: its contents come from the server files themselves, not from the app. Anything
     * already inside an existing folder is left untouched.
     */
    fun ensureServerDirectory(serverId: String): SharedDocument {
        val id = requireValidServerId(serverId)
        val serversDir = findOrCreateDirectory(rootDocumentId, SERVERS_DIR_NAME)
        return findOrCreateDirectory(serversDir.id, id)
    }

    fun listDirectory(path: List<String>): List<SharedDocument> {
        val directory = resolveDirectory(path)
        return sorted(store.listChildren(directory.id))
    }

    /**
     * Lists [path] like [listDirectory] and also counts the direct children of each folder.
     * A folder whose children cannot be read gets a null count instead of failing the listing.
     */
    fun listDirectoryEntries(path: List<String>): List<DirectoryEntry> =
        listDirectory(path).map { document ->
            DirectoryEntry(
                document = document,
                childCount = if (document.isDirectory) {
                    runCatching { visibleChildCount(document.id) }.getOrNull()
                } else {
                    null
                },
            )
        }

    /**
     * Returns the server's own directory with its item count, or null when it does not exist
     * yet. Never creates anything.
     */
    fun serverDirectorySummary(serverId: String): DirectoryEntry? {
        val id = requireValidServerId(serverId)
        val serversDir = store.findChild(rootDocumentId, SERVERS_DIR_NAME) ?: return null
        if (!serversDir.isDirectory) return null
        val serverDir = store.findChild(serversDir.id, id) ?: return null
        if (!serverDir.isDirectory) return null
        return DirectoryEntry(serverDir, runCatching { visibleChildCount(serverDir.id) }.getOrNull())
    }

    private fun visibleChildCount(directoryId: String): Int =
        store.listChildren(directoryId).count { isSafeSegment(it.name) }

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

    /** Creates a real directory. Existing names are rejected rather than overwritten. */
    fun createDirectory(parentPath: List<String>, name: String): SharedDocument {
        validateFileName(name)
        val parent = resolveWritableDirectory(parentPath)
        if (store.findChild(parent.id, name) != null) throw NameConflictException(name)
        return store.createDirectory(parent.id, name)
    }

    /** Creates a real empty text file. Existing names are rejected rather than overwritten. */
    fun createTextFile(parentPath: List<String>, name: String): SharedDocument {
        validateFileName(name)
        val parent = resolveWritableDirectory(parentPath)
        if (store.findChild(parent.id, name) != null) throw NameConflictException(name)
        return store.createFile(parent.id, name)
    }

    /**
     * Reads the file at [path] for the text editor. Files larger than [maxBytes] are refused
     * without being read, and bytes that are not strict UTF-8 come back as [TextFileRead.NotText].
     */
    fun readTextFile(path: List<String>, maxBytes: Long = TextFiles.MAX_EDITABLE_BYTES): TextFileRead {
        val (parentPath, name) = splitParent(path)
        val document = resolveDocument(parentPath, name)
        if (document.isDirectory) throw IOException("Not a file: $name")
        val size = document.sizeBytes
        if (size != null && size > maxBytes) return TextFileRead.TooLarge(size, maxBytes)
        val bytes = store.openInputStream(document.id).use { input ->
            val buffer = java.io.ByteArrayOutputStream()
            val chunk = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val read = input.read(chunk)
                if (read < 0) break
                total += read
                // The size was unknown or the file grew: stop as soon as it is too big.
                if (total > maxBytes) return TextFileRead.TooLarge(total, maxBytes)
                buffer.write(chunk, 0, read)
            }
            buffer.toByteArray()
        }
        val decoded = TextFiles.decodeUtf8(bytes) ?: return TextFileRead.NotText
        return TextFileRead.Loaded(decoded.text, decoded.format, bytes.size.toLong(), document.lastModified)
    }

    /**
     * Replaces the contents of the existing file at [path] with [bytes] without ever leaving a
     * half-written file behind: the bytes go to a hidden temporary file next to it first, which
     * then replaces the original (atomically where the store supports it). On failure the
     * temporary file is removed and the original is untouched.
     */
    fun replaceFileContents(path: List<String>, bytes: ByteArray): SharedDocument {
        requireModifiable(path)
        val (parentPath, name) = splitParent(path)
        if (!canCreateIn(parentPath)) {
            throw InvalidDestinationException("Only files inside a server's folder can be edited")
        }
        val parent = resolveDirectory(parentPath)
        val target = findChildOrThrow(parent, name)
        if (target.isDirectory) throw IOException("Not a file: $name")
        val tempName = allocateUniqueName(parent.id, TextFiles.tempNameFor(name))
        val temp = store.createFile(parent.id, tempName)
        try {
            store.openOutputStream(temp.id).use { output ->
                output.write(bytes)
                output.flush()
                (output as? java.io.FileOutputStream)?.fd?.sync()
            }
            val written = store.findChild(parent.id, tempName)?.sizeBytes
            if (written != null && written != bytes.size.toLong()) {
                throw IOException("The file could not be written completely")
            }
            store.replaceDocument(temp.id, target.id, parent.id)
        } catch (error: Throwable) {
            runCatching { store.deleteDocument(temp.id) }
            throw error
        }
        return store.findChild(parent.id, name) ?: throw IOException("Item not found: $name")
    }

    /**
     * Renames the item at [sourcePath] to [newName] within the same directory. Duplicate names
     * are rejected, never overwritten.
     */
    fun renameItem(sourcePath: List<String>, newName: String): SharedDocument {
        validateFileName(newName)
        requireModifiable(sourcePath)
        val (parentPath, currentName) = splitParent(sourcePath)
        val parent = resolveDirectory(parentPath)
        val current = findChildOrThrow(parent, currentName)
        if (newName == currentName) return current
        if (store.findChild(parent.id, newName) != null) throw NameConflictException(newName)
        return store.renameDocument(current.id, parent.id, newName)
    }

    /**
     * Copies the item at [sourcePath] into the directory [targetPath]. Folders are copied with
     * their contents. If the name is taken a " (1)" style suffix is used so nothing is
     * overwritten. On failure any partial destination is removed and the source is untouched.
     */
    fun copyItem(sourcePath: List<String>, targetPath: List<String>): SharedDocument {
        val (sourceParentPath, sourceName) = splitParent(sourcePath)
        requireSameServer(sourcePath, targetPath)
        val source = resolveDocument(sourceParentPath, sourceName)
        val target = resolveWritableDirectory(targetPath)
        if (source.isDirectory && isPathInside(targetPath, sourcePath)) {
            throw InvalidDestinationException("Cannot copy a folder into itself or one of its subfolders")
        }
        val name = allocateUniqueName(target.id, source.name)
        return copyInto(source, target.id, name)
    }

    /**
     * Copies several items into [targetPath], one at a time. The request is validated as a whole
     * first (paths, same server, destination), so an invalid request writes nothing. After that
     * each item succeeds or fails on its own: a failed item's partial copy is removed and the
     * other items still complete. Nothing is ever overwritten.
     */
    fun copyItems(sourcePaths: List<List<String>>, targetPath: List<String>): BatchResult<SharedDocument> {
        sourcePaths.forEach { path ->
            splitParent(path)
            requireSameServer(path, targetPath)
            if (isPathInside(targetPath, path)) {
                throw InvalidDestinationException("Cannot copy a folder into itself or one of its subfolders")
            }
        }
        resolveWritableDirectory(targetPath)
        return runBatch(sourcePaths) { copyItem(it, targetPath) }
    }

    /**
     * Moves the item at [sourcePath] into the directory [targetPath]. Moving a folder into
     * itself or one of its descendants is rejected. Name conflicts get a unique suffix rather
     * than overwriting. When the provider cannot move natively the item is copied and the
     * original is deleted only after the copy succeeded.
     */
    fun moveItem(sourcePath: List<String>, targetPath: List<String>): SharedDocument {
        requireModifiable(sourcePath)
        requireSameServer(sourcePath, targetPath)
        val (sourceParentPath, sourceName) = splitParent(sourcePath)
        val sourceParent = resolveDirectory(sourceParentPath)
        val source = findChildOrThrow(sourceParent, sourceName)
        val target = resolveWritableDirectory(targetPath)
        if (source.id == target.id ||
            (source.isDirectory && isPathInside(targetPath, sourcePath))
        ) {
            throw InvalidDestinationException("Cannot move a folder into itself or one of its subfolders")
        }
        if (sourceParent.id == target.id) {
            throw InvalidDestinationException("The item is already in this folder")
        }
        val name = allocateUniqueName(target.id, source.name)
        if (name == source.name) {
            store.moveDocument(source.id, sourceParent.id, target.id)?.let { return it }
        }
        // Copy, verify the copy against the original, and only then remove the original.
        val copy = copyInto(source, target.id, name)
        val problem = try {
            val freshSource = store.findChild(sourceParent.id, source.name)
                ?: throw IOException("the original disappeared while copying")
            val freshCopy = store.findChild(target.id, name)
                ?: throw IOException("the copy could not be found")
            copyMismatch(freshSource, freshCopy, source.name)
        } catch (error: Exception) {
            "the copy could not be verified (${failureMessage(error)})"
        }
        if (problem != null) {
            runCatching { store.deleteDocument(copy.id) }
            throw IOException("Could not move ${source.name}: $problem. The original was kept.")
        }
        val originalRemoved = runCatching { store.deleteDocument(source.id) }.getOrDefault(false)
        if (!originalRemoved) {
            // Remove the copy only when the original is still complete, so no data is lost
            // when a folder was partly deleted before the provider gave up.
            val originalIntact = runCatching {
                val remaining = store.findChild(sourceParent.id, source.name)
                val freshCopy = store.findChild(target.id, name)
                remaining != null && freshCopy != null && copyMismatch(remaining, freshCopy, source.name) == null
            }.getOrDefault(false)
            if (originalIntact) {
                runCatching { store.deleteDocument(copy.id) }
                throw IOException("Unable to remove the original after copying: ${source.name}. Nothing was moved.")
            }
            throw IOException(
                "Copied ${source.name} to its new folder as $name, but the original could only be " +
                    "partly removed. Both are kept.",
            )
        }
        return copy
    }

    /**
     * Moves several items into [targetPath], one at a time. The request is validated as a whole
     * first, so an invalid request (protected item, other server, bad destination) changes
     * nothing. Each item is then moved on its own; an original is removed only after its copy
     * was fully written and verified, and items that fail stay where they were.
     */
    fun moveItems(sourcePaths: List<List<String>>, targetPath: List<String>): BatchResult<SharedDocument> {
        sourcePaths.forEach { path ->
            requireModifiable(path)
            requireSameServer(path, targetPath)
            if (isPathInside(targetPath, path)) {
                throw InvalidDestinationException("Cannot move a folder into itself or one of its subfolders")
            }
        }
        resolveWritableDirectory(targetPath)
        return runBatch(sourcePaths) { moveItem(it, targetPath) }
    }

    /**
     * Deletes the items at the given paths. The managed root and the managed server structure
     * are never deleted: a request that includes one is rejected before anything is deleted.
     * Each other item is deleted on its own; missing or undeletable items are reported as
     * failed while the rest are still deleted. Returns the names of the deleted items.
     */
    fun deleteItems(paths: List<List<String>>): BatchResult<String> {
        paths.forEach { requireModifiable(it) }
        return runBatch(paths) { path ->
            val (parentPath, name) = splitParent(path)
            val parent = resolveDirectory(parentPath)
            val entry = findChildOrThrow(parent, name)
            if (entry.id == rootDocumentId) throw ProtectedItemException(name)
            if (!store.deleteDocument(entry.id)) throw IOException("Unable to delete item: $name")
            name
        }
    }

    /** Creates a real ZIP archive of a single item, or throws why it could not. See [zipItems]. */
    fun zipItem(sourcePath: List<String>, targetPath: List<String>): SharedDocument {
        val result = zipItems(listOf(sourcePath), targetPath)
        result.archive?.let { return it }
        val failure = result.items.failed.firstOrNull()
        throw failure?.error ?: IOException(failure?.message ?: "Unable to create archive")
    }

    /**
     * Creates a real ZIP archive containing [sourcePaths] inside [targetPath], preserving
     * directory structure. A single item is named after itself; several items produce
     * "Archive.zip". Duplicate archive names get a unique suffix.
     *
     * Every item is read through before the archive is created: an item that cannot be listed
     * or read is left out and reported in [ZipResult.items], and the others are archived. When
     * no item can be read nothing is created. A failure while writing the archive itself
     * removes the incomplete archive and is thrown.
     */
    fun zipItems(sourcePaths: List<List<String>>, targetPath: List<String>): ZipResult {
        require(sourcePaths.isNotEmpty()) { "Nothing to archive" }
        sourcePaths.forEach { path ->
            splitParent(path)
            requireSameServer(path, targetPath)
            if (isPathInside(targetPath, path)) {
                throw InvalidDestinationException("Cannot archive a folder into itself")
            }
        }
        val target = resolveWritableDirectory(targetPath)

        val plans = ArrayList<Pair<SharedDocument, List<ZipPlanEntry>>>()
        val failed = ArrayList<BatchFailure>()
        val usedNames = HashSet<String>()
        for (path in sourcePaths) {
            val name = path.last()
            try {
                if (name in usedNames) {
                    throw NameConflictException("$name (another selected item has the same name)")
                }
                val (parentPath, _) = splitParent(path)
                val document = resolveDocument(parentPath, name)
                val entries = ArrayList<ZipPlanEntry>()
                planZip(document, document.name, entries)
                usedNames += name
                plans += document to entries
            } catch (error: Exception) {
                failed += BatchFailure(name, failureMessage(error), error)
            }
        }
        if (plans.isEmpty()) return ZipResult(null, BatchResult(emptyList(), failed))

        val baseName = if (sourcePaths.size == 1) {
            val single = plans.single().first
            if (single.isDirectory) single.name else single.name.substringBeforeLast('.', single.name)
        } else {
            DEFAULT_ARCHIVE_NAME
        }
        val archiveName = allocateUniqueName(target.id, "$baseName.zip")
        val archive = store.createFile(target.id, archiveName)
        try {
            store.openOutputStream(archive.id).use { output ->
                ZipOutputStream(output).use { zip ->
                    plans.forEach { (_, entries) -> entries.forEach { writeZipEntry(zip, it, archive.id) } }
                }
            }
        } catch (error: Exception) {
            runCatching { store.deleteDocument(archive.id) }
            throw error
        }
        return ZipResult(archive, BatchResult(plans.map { it.first.name }, failed))
    }

    /**
     * Imports [sources] (files or whole folders) into [targetPath], preserving folder
     * structure. Name conflicts at the top level get a unique suffix; nothing is overwritten.
     * The whole source tree is read before anything is written, so importing a folder that
     * contains the destination cannot recurse forever. Returns the created top-level items.
     */
    fun importItems(
        sources: List<ImportSource>,
        targetPath: List<String>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): List<SharedDocument> {
        val target = resolveWritableDirectory(targetPath)
        val plans = sources.map { snapshotImport(it, 0) }
        val total = plans.sumOf { it.count() }
        var done = 0
        val created = ArrayList<SharedDocument>()
        for (plan in plans) {
            val name = allocateUniqueName(target.id, plan.name)
            val document = try {
                writeImport(plan, target.id, name) {
                    done++
                    onProgress(done, total)
                }
            } catch (error: Exception) {
                throw if (error is IOException || error is SecurityException) {
                    error
                } else {
                    IOException("Unable to import ${plan.name}", error)
                }
            }
            created += document
        }
        return created
    }

    /** Writes the single file at [path] to [output]. Used for exporting through the system picker. */
    fun exportFile(path: List<String>, output: OutputStream) {
        val (parentPath, name) = splitParent(path)
        val document = resolveDocument(parentPath, name)
        if (document.isDirectory) throw IOException("Not a file: $name")
        store.openInputStream(document.id).use { input -> input.copyTo(output) }
    }

    /**
     * Exports the items at [paths] (files and folders) into [destination], a folder chosen with
     * the system picker. Existing names at the destination get a unique suffix.
     */
    fun exportItems(paths: List<List<String>>, destination: ExportFolder) {
        val documents = paths.map { path ->
            val (parentPath, name) = splitParent(path)
            resolveDocument(parentPath, name)
        }
        documents.forEach { document ->
            exportInto(document, destination, uniqueExportName(destination, document.name))
        }
    }

    /**
     * Searches names below [path] (recursively) for [query], case-insensitively. Results are
     * capped at [limit] and the walk at [maxDepth] levels.
     */
    fun search(
        path: List<String>,
        query: String,
        limit: Int = 200,
        maxDepth: Int = 12,
    ): List<SearchResult> {
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) return emptyList()
        val start = resolveDirectory(path)
        val results = ArrayList<SearchResult>()
        val queue = ArrayDeque<Pair<SharedDocument, List<String>>>()
        queue += start to path
        while (queue.isNotEmpty() && results.size < limit) {
            val (directory, directoryPath) = queue.removeFirst()
            val children = runCatching { sorted(store.listChildren(directory.id)) }.getOrNull()
                ?: continue
            for (child in children) {
                if (!isSafeSegment(child.name)) continue
                val childPath = directoryPath + child.name
                if (child.name.lowercase().contains(needle)) {
                    results += SearchResult(childPath, child)
                    if (results.size >= limit) break
                }
                if (child.isDirectory && childPath.size - path.size < maxDepth) {
                    queue += child to childPath
                }
            }
        }
        return results
    }

    private fun copyInto(source: SharedDocument, targetParentId: String, name: String): SharedDocument {
        return if (source.isDirectory) {
            val children = store.listChildren(source.id)
            val directory = store.createDirectory(targetParentId, name)
            try {
                children.forEach { child ->
                    if (!isSafeSegment(child.name)) return@forEach
                    copyInto(child, directory.id, child.name)
                }
            } catch (error: Exception) {
                runCatching { store.deleteDocument(directory.id) }
                throw error
            }
            directory
        } else {
            val file = store.createFile(targetParentId, name)
            try {
                store.openInputStream(source.id).use { input ->
                    store.openOutputStream(file.id).use { output -> input.copyTo(output) }
                }
            } catch (error: Exception) {
                runCatching { store.deleteDocument(file.id) }
                throw error
            }
            file
        }
    }

    private class ZipPlanEntry(val entryName: String, val document: SharedDocument)

    /** Lists everything [source] would add to an archive and checks each file can be opened. */
    private fun planZip(source: SharedDocument, entryName: String, out: MutableList<ZipPlanEntry>) {
        val normalized = entryName.trim('/')
        if (source.isDirectory) {
            out += ZipPlanEntry("$normalized/", source)
            sorted(store.listChildren(source.id)).forEach { child ->
                if (!isSafeSegment(child.name)) return@forEach
                planZip(child, "$normalized/${child.name}", out)
            }
        } else {
            store.openInputStream(source.id).close()
            out += ZipPlanEntry(normalized, source)
        }
    }

    private fun writeZipEntry(zip: ZipOutputStream, entry: ZipPlanEntry, archiveId: String) {
        if (entry.document.id == archiveId) return
        if (entry.document.isDirectory) {
            zip.putNextEntry(ZipEntry(entry.entryName))
            zip.closeEntry()
        } else {
            store.openInputStream(entry.document.id).use { input ->
                zip.putNextEntry(ZipEntry(entry.entryName))
                input.copyTo(zip)
                zip.closeEntry()
            }
        }
    }

    /**
     * Compares a finished copy with its original: same type, same file sizes where the provider
     * reports them, and the same items in every folder. Returns what differs, or null.
     */
    private fun copyMismatch(source: SharedDocument, copy: SharedDocument, label: String): String? {
        if (source.isDirectory != copy.isDirectory) return "$label was copied as the wrong type"
        if (!source.isDirectory) {
            val expected = source.sizeBytes
            val actual = copy.sizeBytes
            return if (expected != null && actual != null && expected != actual) {
                "$label is incomplete ($actual of $expected bytes)"
            } else {
                null
            }
        }
        val sourceChildren = store.listChildren(source.id).filter { isSafeSegment(it.name) }.associateBy { it.name }
        val copyChildren = store.listChildren(copy.id).filter { isSafeSegment(it.name) }.associateBy { it.name }
        if (sourceChildren.keys != copyChildren.keys) {
            return "$label has ${copyChildren.size} of ${sourceChildren.size} items"
        }
        for ((childName, child) in sourceChildren) {
            copyMismatch(child, copyChildren.getValue(childName), "$label/$childName")?.let { return it }
        }
        return null
    }

    /** Runs [operation] for each path, collecting each item's success or failure. */
    private inline fun <T> runBatch(
        paths: List<List<String>>,
        operation: (List<String>) -> T,
    ): BatchResult<T> {
        val succeeded = ArrayList<T>()
        val failed = ArrayList<BatchFailure>()
        for (path in paths) {
            try {
                succeeded += operation(path)
            } catch (error: Exception) {
                failed += BatchFailure(path.lastOrNull() ?: "item", failureMessage(error), error)
            }
        }
        return BatchResult(succeeded, failed)
    }

    private class ImportPlan(
        val name: String,
        val source: ImportSource,
        val children: List<ImportPlan>?,
    ) {
        fun count(): Int = 1 + (children?.sumOf { it.count() } ?: 0)
    }

    private fun snapshotImport(source: ImportSource, depth: Int): ImportPlan {
        val name = source.name
        if (!isSafeSegment(name)) throw IllegalArgumentException("Invalid filename: $name")
        if (depth > MAX_IMPORT_DEPTH) throw IOException("Folder structure is too deep to import")
        if (!source.isDirectory) return ImportPlan(name, source, null)
        val children = source.children().map { snapshotImport(it, depth + 1) }
        return ImportPlan(name, source, children)
    }

    private fun writeImport(
        plan: ImportPlan,
        parentId: String,
        name: String,
        onItem: () -> Unit,
    ): SharedDocument {
        val children = plan.children
        return if (children != null) {
            val directory = store.createDirectory(parentId, name)
            try {
                onItem()
                val used = HashSet<String>()
                children.forEach { child ->
                    if (!used.add(child.name)) return@forEach
                    writeImport(child, directory.id, child.name, onItem)
                }
            } catch (error: Exception) {
                runCatching { store.deleteDocument(directory.id) }
                throw error
            }
            directory
        } else {
            val file = store.createFile(parentId, name)
            try {
                plan.source.openInputStream().use { input ->
                    store.openOutputStream(file.id).use { output -> input.copyTo(output) }
                }
                onItem()
            } catch (error: Exception) {
                runCatching { store.deleteDocument(file.id) }
                throw error
            }
            file
        }
    }

    private fun exportInto(source: SharedDocument, destination: ExportFolder, name: String) {
        if (source.isDirectory) {
            val folder = destination.createFolder(name)
            sorted(store.listChildren(source.id)).forEach { child ->
                if (!isSafeSegment(child.name)) return@forEach
                exportInto(child, folder, uniqueExportName(folder, child.name))
            }
        } else {
            store.openInputStream(source.id).use { input ->
                destination.createFile(name).use { output -> input.copyTo(output) }
            }
        }
    }

    private fun uniqueExportName(folder: ExportFolder, name: String): String =
        uniqueName(name) { !folder.exists(it) }

    private fun allocateUniqueName(parentId: String, name: String): String =
        uniqueName(name) { store.findChild(parentId, it) == null }

    private fun sorted(children: List<SharedDocument>): List<SharedDocument> =
        children
            .filter { it.name != "." && it.name != ".." }
            .sortedWith(
                compareByDescending<SharedDocument> { it.isDirectory }
                    .thenBy { it.name.lowercase() },
            )

    private fun resolveWritableDirectory(path: List<String>): SharedDocument {
        if (path.any { !isSafeSegment(it) }) throw IllegalArgumentException("Invalid path segment")
        if (!canCreateIn(path)) {
            throw InvalidDestinationException("Items can only be added inside a server's folder")
        }
        return resolveDirectory(path)
    }

    /** Copies, moves and archives never cross from one server's folder into another's. */
    private fun requireSameServer(sourcePath: List<String>, targetPath: List<String>) {
        if (sourcePath.any { !isSafeSegment(it) } || targetPath.any { !isSafeSegment(it) }) {
            throw IllegalArgumentException("Invalid path segment")
        }
        listOf(sourcePath, targetPath).forEach { path ->
            if (path.size >= 2 && path[0] == SERVERS_DIR_NAME && !isValidServerId(path[1])) {
                throw IllegalArgumentException("Invalid server ID")
            }
        }
        val sourceServer = serverIdOf(sourcePath)
        val targetServer = serverIdOf(targetPath)
        if (sourceServer == null || targetServer == null || sourceServer != targetServer) {
            throw InvalidDestinationException("Items can only be copied or moved within the same server")
        }
    }

    private fun requireModifiable(path: List<String>) {
        splitParent(path)
        if (isProtectedPath(path)) throw ProtectedItemException(path.last())
    }

    private fun splitParent(path: List<String>): Pair<List<String>, String> {
        require(path.isNotEmpty()) { "Invalid path" }
        require(path.all { isSafeSegment(it) }) { "Invalid path segment" }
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

        var current = SharedDocument(rootDocumentId, APP_DIR_NAME, true, null)
        for (segment in path) {
            val child = store.findChild(current.id, segment)
                ?: throw IOException("Folder not found: $segment")
            if (!child.isDirectory) {
                throw IOException("Not a folder: $segment")
            }
            current = child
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
        const val APP_DIR_NAME = ServerStorageLayout.APP_DIR_NAME
        const val SERVERS_DIR_NAME = ServerStorageLayout.SERVERS_DIR_NAME
        const val DEFAULT_ARCHIVE_NAME = "Archive"
        private const val MAX_IMPORT_DEPTH = 64

        fun isValidServerId(serverId: String): Boolean {
            if (serverId.length != 36) return false
            return runCatching { UUID.fromString(serverId).toString() == serverId }
                .getOrDefault(false)
        }

        fun requireValidServerId(serverId: String): String {
            require(isValidServerId(serverId)) { "Invalid server ID" }
            return serverId
        }

        /** The server ID when [path] is a server's folder or something inside it, else null. */
        fun serverIdOf(path: List<String>): String? {
            if (path.size < 2 || path[0] != SERVERS_DIR_NAME) return null
            return path[1].takeIf { isValidServerId(it) }
        }

        /**
         * Whether new items may be created directly in [path]. Only a server's own folder (or a
         * folder inside it) may receive new items; the managed root and `servers/` hold only
         * app-managed structure.
         */
        fun canCreateIn(path: List<String>): Boolean = serverIdOf(path) != null

        /**
         * True for items that make up the managed layout: the managed root, `servers/` and each
         * `servers/<uuid>/` folder. They may be browsed, copied, zipped and exported but never
         * renamed, moved or deleted from the Files screen. Everything inside a server's folder
         * belongs to the user and can be changed freely.
         */
        fun isProtectedPath(path: List<String>): Boolean {
            if (path.isEmpty()) return true
            if (path.first() != SERVERS_DIR_NAME) return false
            return path.size <= 2
        }

        internal fun isSafeSegment(segment: String): Boolean {
            return segment.isNotBlank() &&
                segment != "." &&
                segment != ".." &&
                !segment.contains('/') &&
                !segment.contains('\\') &&
                segment.none { it.isISOControl() }
        }

        /** Returns true when [inner] equals [outer] or is one of its ancestors. */
        fun isPathInside(outer: List<String>, inner: List<String>): Boolean {
            if (inner.size > outer.size) return false
            return inner.indices.all { outer[it] == inner[it] }
        }

        /** Returns [name] or the first free "name (n).ext" variant according to [isFree]. */
        internal fun uniqueName(name: String, isFree: (String) -> Boolean): String {
            if (isFree(name)) return name
            val dot = name.lastIndexOf('.')
            val hasExtension = dot > 0 && dot < name.length - 1
            val base = if (hasExtension) name.substring(0, dot) else name
            val extension = if (hasExtension) name.substring(dot) else ""
            var suffix = 1
            while (suffix < 10_000) {
                val candidate = "$base ($suffix)$extension"
                if (isFree(candidate)) return candidate
                suffix++
            }
            throw NameConflictException(name)
        }

        /** Returns a user-facing reason [name] is invalid, or null when it is a valid filename. */
        fun fileNameProblem(name: String): String? = when {
            name.isBlank() -> "Enter a name"
            name == "." || name == ".." -> "That name is reserved"
            name.contains('/') || name.contains('\\') -> "Names cannot contain / or \\"
            name.any { it.isISOControl() } -> "Names cannot contain control characters"
            name.any { it in INVALID_NAME_CHARS } -> "Names cannot contain : * ? \" < > |"
            name.endsWith('.') || name.endsWith(' ') -> "Names cannot end with a dot or space"
            name.startsWith(' ') -> "Names cannot start with a space"
            name.toByteArray(Charsets.UTF_8).size > 255 -> "That name is too long"
            else -> null
        }

        private const val INVALID_NAME_CHARS = ":*?\"<>|"

        fun validateFileName(name: String) {
            val problem = fileNameProblem(name)
            require(problem == null) { problem ?: "Invalid filename" }
        }
    }
}
