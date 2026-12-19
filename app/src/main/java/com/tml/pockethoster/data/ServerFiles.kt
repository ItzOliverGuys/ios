package com.tml.pockethoster.data

import java.io.OutputStream

/** How the Files screen orders a folder's items. Folders are always listed before files. */
enum class FileSortMode { Name, Newest, Largest }

/**
 * The files of one server, confined to that server's own folder.
 *
 * Every path taken or returned here is relative to the server's folder: an empty list is the
 * server's own folder. Paths are joined onto
 * `servers/<serverId>` only after each segment is validated, so nothing reached through this
 * class can leave the server: not the shared `servers` folder, not another server's folder and
 * not the managed root. The repository additionally refuses copies and moves between servers.
 */
class ServerFiles(
    private val repository: SharedStorageRepository,
    serverId: String,
) {
    val serverId: String = SharedStorageRepository.requireValidServerId(serverId)

    private val base = listOf(SharedStorageRepository.SERVERS_DIR_NAME, this.serverId)

    /** Joins a server-relative [path] onto the server's folder after validating every segment. */
    fun resolve(path: List<String>): List<String> {
        require(path.all { SharedStorageRepository.isSafeSegment(it) }) { "Invalid path segment" }
        return base + path
    }

    /** Creates the server's own folder when it is missing. Nothing is created inside it. */
    fun ensureExists() {
        repository.ensureServerDirectory(serverId)
    }

    fun listEntries(path: List<String>): List<DirectoryEntry> =
        repository.listDirectoryEntries(resolve(path))

    fun listFolders(path: List<String>): List<SharedDocument> =
        repository.listDirectory(resolve(path)).filter { it.isDirectory }

    fun createDirectory(parentPath: List<String>, name: String): SharedDocument =
        repository.createDirectory(resolve(parentPath), name)

    fun createTextFile(parentPath: List<String>, name: String): SharedDocument =
        repository.createTextFile(resolve(parentPath), name)

    fun rename(path: List<String>, newName: String): SharedDocument {
        requireModifiable(path)
        return repository.renameItem(resolve(path), newName)
    }

    /** Copies items one by one; see [SharedStorageRepository.copyItems]. */
    fun copy(sources: List<List<String>>, targetPath: List<String>): BatchResult<SharedDocument> {
        val target = resolve(targetPath)
        val resolved = sources.map { requireItem(it); resolve(it) }
        return repository.copyItems(resolved, target)
    }

    /** Moves items one by one; see [SharedStorageRepository.moveItems]. */
    fun move(sources: List<List<String>>, targetPath: List<String>): BatchResult<SharedDocument> {
        sources.forEach { requireModifiable(it) }
        val target = resolve(targetPath)
        return repository.moveItems(sources.map { resolve(it) }, target)
    }

    /** Deletes items one by one; see [SharedStorageRepository.deleteItems]. */
    fun delete(paths: List<List<String>>): BatchResult<String> {
        paths.forEach { requireModifiable(it) }
        return repository.deleteItems(paths.map { resolve(it) })
    }

    /** Archives items, leaving out unreadable ones; see [SharedStorageRepository.zipItems]. */
    fun zip(sources: List<List<String>>, targetPath: List<String>): ZipResult {
        sources.forEach { requireItem(it) }
        return repository.zipItems(sources.map { resolve(it) }, resolve(targetPath))
    }

    fun importItems(
        sources: List<ImportSource>,
        targetPath: List<String>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): List<SharedDocument> = repository.importItems(sources, resolve(targetPath), onProgress)

    fun exportFile(path: List<String>, output: OutputStream) {
        requireItem(path)
        repository.exportFile(resolve(path), output)
    }

    fun exportItems(paths: List<List<String>>, destination: ExportFolder) {
        paths.forEach { requireItem(it) }
        repository.exportItems(paths.map { resolve(it) }, destination)
    }

    /** Reads a file for the text editor; see [SharedStorageRepository.readTextFile]. */
    fun readText(path: List<String>, maxBytes: Long = TextFiles.MAX_EDITABLE_BYTES): TextFileRead {
        requireItem(path)
        return repository.readTextFile(resolve(path), maxBytes)
    }

    /**
     * Saves editor [text] to the existing file at [path] in [format], replacing it atomically;
     * see [SharedStorageRepository.replaceFileContents].
     */
    fun writeText(path: List<String>, text: String, format: TextFormat): SharedDocument {
        requireModifiable(path)
        val bytes = TextFiles.encode(text, format)
        if (bytes.size > TextFiles.MAX_EDITABLE_BYTES) {
            throw java.io.IOException("The file is larger than the editor allows")
        }
        return repository.replaceFileContents(resolve(path), bytes)
    }

    /** Searches below [path] inside this server only. Result paths are server-relative. */
    fun search(path: List<String>, query: String, limit: Int = 200): List<SearchResult> =
        repository.search(resolve(path), query, limit)
            .filter { it.path.size > base.size && it.path.take(base.size) == base }
            .map { it.copy(path = it.path.drop(base.size)) }

    private fun requireItem(path: List<String>) {
        require(path.isNotEmpty()) { "Select an item inside the server" }
    }

    private fun requireModifiable(path: List<String>) {
        requireItem(path)
        if (isProtected(path)) throw ProtectedItemException(path.last())
    }

    companion object {
        /**
         * True only for the server's own folder (the empty path), which can be opened but never
         * renamed, moved or deleted. Every item inside it can be changed freely.
         */
        fun isProtected(path: List<String>): Boolean = path.isEmpty()

        /** The folder above [path], or null at the server root: navigation never leaves the server. */
        fun parentOf(path: List<String>): List<String>? =
            if (path.isEmpty()) null else path.dropLast(1)

        /** Orders entries for display. Folders come first in every mode. */
        fun sort(entries: List<DirectoryEntry>, mode: FileSortMode): List<DirectoryEntry> {
            val byName = compareBy<DirectoryEntry> { it.document.name.lowercase() }
                .thenBy { it.document.name }
            val foldersFirst = compareByDescending<DirectoryEntry> { it.document.isDirectory }
            val comparator = when (mode) {
                FileSortMode.Name -> foldersFirst.then(byName)
                FileSortMode.Newest -> foldersFirst
                    .thenByDescending { it.document.lastModified ?: Long.MIN_VALUE }
                    .then(byName)
                FileSortMode.Largest -> foldersFirst
                    .thenByDescending {
                        if (it.document.isDirectory) {
                            (it.childCount ?: -1).toLong()
                        } else {
                            it.document.sizeBytes ?: -1L
                        }
                    }
                    .then(byName)
            }
            return entries.sortedWith(comparator)
        }
    }
}
