package com.tml.pockethoster.provider

import com.tml.pockethoster.data.FileTrees
import com.tml.pockethoster.data.SharedStorageRepository
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption

/**
 * One document as the system file picker sees it. Built here without Android types so it can be
 * unit tested; [ServerDocumentsProvider] turns it into a cursor row and its permissions into
 * `DocumentsContract.Document.FLAG_*` bits.
 */
data class DocumentRow(
    val documentId: String,
    val displayName: String,
    val mimeType: String,
    /** Size in bytes for files; null for folders. */
    val size: Long?,
    /** Last modification time in epoch milliseconds, or null when unknown. */
    val lastModified: Long?,
    val isDirectory: Boolean,
    val canWrite: Boolean,
    val canDelete: Boolean,
    val canRename: Boolean,
    val canCreateChildren: Boolean,
    val canMove: Boolean,
    val canCopy: Boolean,
)

/** A document ID that is malformed, outside the servers tree, or names nothing. */
class DocumentNotFoundException(message: String) : FileNotFoundException(message)

/** An operation the servers tree does not allow on that document (e.g. deleting a server folder). */
class DocumentOperationNotAllowedException(message: String) : IOException(message)

/**
 * The plain-Kotlin core of [ServerDocumentsProvider]: maps document IDs to files below the
 * private `servers/` directory and performs every operation on them. It never trusts an ID:
 *
 * - IDs look like `servers` (the root) or `servers/<server-uuid>/<path…>`. Every segment is
 *   checked (no empty, `.`, `..`, `/`, `\` or control characters) and the second segment must be
 *   a server UUID, so the root lists only server folders.
 * - The resolved file's canonical path must stay inside the canonical `servers/` directory, and
 *   no part of the path below `servers/` may be a symbolic link, so neither `..` nor a link can
 *   reach profiles, settings or anything else in private storage.
 * - Server folders themselves can be browsed and filled but not renamed, moved or deleted from
 *   outside the app: they belong to server profiles. Everything inside them can be changed.
 * - Copies and moves stay inside one server, the same rule the in-app Files screen follows.
 * - Nothing is ever overwritten: new, renamed, copied and moved items get a free "name (1)" name.
 *
 * @param serverName the display name for a server UUID (the server's name), or null to show
 *   the UUID itself.
 * @param mimeForExtension the platform MIME lookup for a lower-case extension, or null.
 * @param extensionForMime the platform extension lookup for a MIME type, or null.
 */
class ServerDocumentTree(
    serversDir: File,
    private val serverName: (String) -> String? = { null },
    private val mimeForExtension: (String) -> String? = { null },
    private val extensionForMime: (String) -> String? = { null },
) {
    private val serversDir: File = serversDir.absoluteFile

    private fun canonicalServersDir(): File = serversDir.canonicalFile

    // --- IDs ---------------------------------------------------------------------------------

    /**
     * Splits [documentId] into its segments below `servers/`, or throws when it is not a
     * well-formed ID for this tree. An empty list is the root.
     */
    fun parse(documentId: String): List<String> {
        if (documentId == ROOT_DOCUMENT_ID) return emptyList()
        if (!documentId.startsWith("$ROOT_DOCUMENT_ID/")) throw invalid(documentId)
        val segments = documentId.substring(ROOT_DOCUMENT_ID.length + 1).split('/')
        if (segments.any { !SharedStorageRepository.isSafeSegment(it) }) {
            throw invalid(documentId)
        }
        if (!SharedStorageRepository.isValidServerId(segments.first())) throw invalid(documentId)
        return segments
    }

    fun documentIdOf(segments: List<String>): String =
        if (segments.isEmpty()) ROOT_DOCUMENT_ID else ROOT_DOCUMENT_ID + "/" + segments.joinToString("/")

    /** The ID of [documentId]'s folder, or null for the root. */
    fun parentIdOf(documentId: String): String? {
        val segments = parse(documentId)
        if (segments.isEmpty()) return null
        return documentIdOf(segments.dropLast(1))
    }

    /** The file [documentId] names, checked to stay inside `servers/`. It may not exist. */
    fun locate(documentId: String): File {
        val segments = parse(documentId)
        val base = canonicalServersDir()
        var current = base
        for (segment in segments) {
            current = File(current, segment)
            // A link anywhere below servers/ could point outside it or into another server.
            if (FileTrees.isSymlink(current)) throw invalid(documentId)
        }
        val canonical = try {
            current.canonicalFile
        } catch (_: IOException) {
            throw invalid(documentId)
        }
        if (canonical != base && !canonical.toPath().startsWith(base.toPath())) throw invalid(documentId)
        if (canonical.toPath() != current.toPath()) throw invalid(documentId)
        return canonical
    }

    /** Like [locate], but the file must exist. */
    fun resolve(documentId: String): File {
        val file = locate(documentId)
        if (!Files.exists(file.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            throw DocumentNotFoundException("No such document: $documentId")
        }
        return file
    }

    /**
     * Whether [documentId] is [parentDocumentId] or lies below it. Both IDs are validated
     * and must stay inside `servers/`; an invalid ID is never a child of anything.
     */
    fun isChildDocument(parentDocumentId: String, documentId: String): Boolean {
        val parent = runCatching { parse(parentDocumentId) }.getOrNull() ?: return false
        val child = runCatching { parse(documentId) }.getOrNull() ?: return false
        if (runCatching { locate(documentId) }.isFailure) return false
        return child.size >= parent.size && child.subList(0, parent.size) == parent
    }

    // --- Rows --------------------------------------------------------------------------------

    fun queryDocument(documentId: String): DocumentRow {
        val segments = parse(documentId)
        val file = resolve(documentId)
        return row(segments, file)
    }

    fun queryChildDocuments(parentDocumentId: String): List<DocumentRow> {
        val segments = parse(parentDocumentId)
        val directory = resolve(parentDocumentId)
        if (!directory.isDirectory) throw DocumentNotFoundException("Not a folder: $parentDocumentId")
        val children = directory.listFiles() ?: throw IOException("Unable to list folder")
        return children
            .filter { isVisibleChild(segments, it) }
            .sortedBy { it.name.lowercase() }
            .mapNotNull { child -> runCatching { row(segments + child.name, child) }.getOrNull() }
    }

    /** Server folders below the root, i.e. folders named with a server UUID. */
    fun serverFolderCount(): Int =
        canonicalServersDir().listFiles()?.count { isVisibleChild(emptyList(), it) } ?: 0

    /** Names below [parentDocumentId] containing [query] (case-insensitive), at most [limit]. */
    fun search(parentDocumentId: String, query: String, limit: Int = 100): List<DocumentRow> {
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) return emptyList()
        val start = parse(parentDocumentId)
        resolve(parentDocumentId)
        val results = ArrayList<DocumentRow>()
        val queue = ArrayDeque<List<String>>()
        queue += start
        while (queue.isNotEmpty() && results.size < limit) {
            val segments = queue.removeFirst()
            val directory = runCatching { resolve(documentIdOf(segments)) }.getOrNull() ?: continue
            val children = directory.listFiles() ?: continue
            for (child in children.sortedBy { it.name.lowercase() }) {
                if (!isVisibleChild(segments, child)) continue
                val childSegments = segments + child.name
                if (segments.isNotEmpty() && child.name.lowercase().contains(needle)) {
                    runCatching { row(childSegments, child) }.getOrNull()?.let { results += it }
                    if (results.size >= limit) break
                }
                if (child.isDirectory && childSegments.size < MAX_SEARCH_DEPTH) queue += childSegments
            }
        }
        return results
    }

    private fun isVisibleChild(parentSegments: List<String>, child: File): Boolean {
        if (FileTrees.isSymlink(child)) return false
        if (!SharedStorageRepository.isSafeSegment(child.name)) return false
        if (parentSegments.isEmpty()) {
            return child.isDirectory && SharedStorageRepository.isValidServerId(child.name)
        }
        return true
    }

    private fun row(segments: List<String>, file: File): DocumentRow {
        val isDirectory = file.isDirectory
        val depth = segments.size
        val inServer = depth >= 2
        val displayName = when (depth) {
            0 -> ROOT_DISPLAY_NAME
            1 -> serverName(segments[0])?.takeIf { it.isNotBlank() } ?: segments[0]
            else -> file.name
        }
        return DocumentRow(
            documentId = documentIdOf(segments),
            displayName = displayName,
            mimeType = if (isDirectory) MIME_TYPE_DIR else mimeTypeOf(file.name),
            size = if (isDirectory) null else file.length(),
            lastModified = file.lastModified().takeIf { it > 0L },
            isDirectory = isDirectory,
            canWrite = !isDirectory && inServer && file.canWrite(),
            canDelete = inServer,
            canRename = inServer,
            canCreateChildren = isDirectory && depth >= 1,
            canMove = inServer,
            canCopy = inServer,
        )
    }

    fun mimeTypeOf(name: String): String {
        val dot = name.lastIndexOf('.')
        if (dot <= 0 || dot == name.length - 1) return GENERIC_MIME_TYPE
        val extension = name.substring(dot + 1).lowercase()
        return mimeForExtension(extension)?.takeIf { it.isNotBlank() }
            ?: KNOWN_MIME_TYPES[extension]
            ?: GENERIC_MIME_TYPE
    }

    // --- Opening -----------------------------------------------------------------------------

    /**
     * The regular file [documentId] names, for opening with [mode] ("r", "w", "wt", "wa",
     * "rw" or "rwt"). Folders and the server folders themselves cannot be opened.
     */
    fun fileForOpen(documentId: String, mode: String): File {
        if (mode !in OPEN_MODES) throw IllegalArgumentException("Unsupported mode: $mode")
        val segments = parse(documentId)
        val file = resolve(documentId)
        if (segments.size < 2 || !file.isFile) throw DocumentNotFoundException("Not a file: $documentId")
        return file
    }

    // --- Changes -----------------------------------------------------------------------------

    /**
     * Creates a file or, for [MIME_TYPE_DIR], a folder named [displayName] in [parentDocumentId]
     * and returns its ID. The name is cleaned of unsafe characters, a file gets the extension
     * of its MIME type when it has none, and a taken name becomes "name (1).ext". Only server
     * folders and folders inside them accept new items.
     */
    fun createDocument(parentDocumentId: String, mimeType: String, displayName: String): String {
        val parentSegments = parse(parentDocumentId)
        if (parentSegments.isEmpty()) {
            throw DocumentOperationNotAllowedException("New items can only be created inside a server's folder")
        }
        val parent = resolve(parentDocumentId)
        if (!parent.isDirectory) throw DocumentNotFoundException("Not a folder: $parentDocumentId")
        val isDirectory = mimeType == MIME_TYPE_DIR
        var name = cleanName(displayName)
        if (!isDirectory && !hasExtension(name)) {
            val extension = extensionForMime(mimeType) ?: KNOWN_EXTENSIONS[mimeType]
            if (!extension.isNullOrBlank()) name = "$name.$extension"
        }
        val created = createUnique(parent, name) { target ->
            if (isDirectory) target.mkdir() else target.createNewFile()
        }
        return documentIdOf(parentSegments + created.name)
    }

    /** Renames [documentId] within its folder and returns its new ID. Never overwrites. */
    fun renameDocument(documentId: String, displayName: String): String {
        val segments = parse(documentId)
        requireInsideServer(segments, "renamed")
        val source = resolve(documentId)
        val name = cleanName(displayName)
        if (name == source.name) return documentId
        val parent = source.parentFile ?: throw IOException("Unable to rename")
        val target = claimFreeName(parent, name) { candidate ->
            if (candidate.exists()) return@claimFreeName false
            Files.move(source.toPath(), candidate.toPath())
            true
        }
        return documentIdOf(segments.dropLast(1) + target.name)
    }

    /** Deletes [documentId] (a whole folder with its contents). Server folders are kept. */
    fun deleteDocument(documentId: String) {
        val segments = parse(documentId)
        requireInsideServer(segments, "deleted")
        val file = resolve(documentId)
        if (!FileTrees.deleteSafely(file)) throw IOException("Unable to delete ${file.name}")
    }

    /**
     * Copies [sourceDocumentId] into the folder [targetParentDocumentId] inside the same server
     * and returns the copy's ID. Folders are copied with their contents. A failed copy is
     * removed again and the original is never changed.
     */
    fun copyDocument(sourceDocumentId: String, targetParentDocumentId: String): String {
        val sourceSegments = parse(sourceDocumentId)
        requireInsideServer(sourceSegments, "copied")
        val targetSegments = checkDestination(sourceSegments, targetParentDocumentId)
        val source = resolve(sourceDocumentId)
        val targetParent = resolve(targetParentDocumentId)
        if (!targetParent.isDirectory) throw DocumentNotFoundException("Not a folder: $targetParentDocumentId")
        val created = createUnique(targetParent, source.name) { target ->
            if (source.isDirectory) target.mkdir() else target.createNewFile()
        }
        try {
            copyContents(source, created)
        } catch (error: Exception) {
            FileTrees.deleteSafely(created)
            throw error
        }
        return documentIdOf(targetSegments + created.name)
    }

    /**
     * Moves [sourceDocumentId] out of [sourceParentDocumentId] into [targetParentDocumentId]
     * inside the same server and returns its new ID. Never overwrites.
     */
    fun moveDocument(sourceDocumentId: String, sourceParentDocumentId: String, targetParentDocumentId: String): String {
        val sourceSegments = parse(sourceDocumentId)
        requireInsideServer(sourceSegments, "moved")
        if (parse(sourceParentDocumentId) != sourceSegments.dropLast(1)) {
            throw IllegalArgumentException("$sourceParentDocumentId is not the folder of $sourceDocumentId")
        }
        val targetSegments = checkDestination(sourceSegments, targetParentDocumentId)
        if (targetSegments == sourceSegments.dropLast(1)) return sourceDocumentId
        val source = resolve(sourceDocumentId)
        val targetParent = resolve(targetParentDocumentId)
        if (!targetParent.isDirectory) throw DocumentNotFoundException("Not a folder: $targetParentDocumentId")
        val moved = claimFreeName(targetParent, source.name) { candidate ->
            if (candidate.exists()) return@claimFreeName false
            Files.move(source.toPath(), candidate.toPath())
            true
        }
        return documentIdOf(targetSegments + moved.name)
    }

    private fun checkDestination(sourceSegments: List<String>, targetParentDocumentId: String): List<String> {
        val targetSegments = parse(targetParentDocumentId)
        if (targetSegments.isEmpty() || targetSegments[0] != sourceSegments[0]) {
            throw DocumentOperationNotAllowedException("Items can only be copied or moved within the same server")
        }
        if (targetSegments.size >= sourceSegments.size &&
            targetSegments.subList(0, sourceSegments.size) == sourceSegments
        ) {
            throw DocumentOperationNotAllowedException("Cannot put a folder inside itself")
        }
        return targetSegments
    }

    private fun requireInsideServer(segments: List<String>, verb: String) {
        if (segments.size < 2) {
            throw DocumentOperationNotAllowedException(
                if (segments.isEmpty()) "The servers folder cannot be $verb" else "A server's folder cannot be $verb here",
            )
        }
    }

    private fun copyContents(source: File, target: File) {
        if (FileTrees.isSymlink(source)) return
        if (source.isDirectory) {
            val children = source.listFiles() ?: throw IOException("Unable to read ${source.name}")
            for (child in children) {
                if (FileTrees.isSymlink(child) || !SharedStorageRepository.isSafeSegment(child.name)) continue
                val destination = File(target, child.name)
                if (child.isDirectory) {
                    if (!destination.mkdir()) throw IOException("Unable to create ${child.name}")
                } else if (!destination.createNewFile()) {
                    throw IOException("Unable to create ${child.name}")
                }
                copyContents(child, destination)
            }
        } else {
            FileInputStream(source).use { input -> FileOutputStream(target).use { input.copyTo(it) } }
        }
    }

    /** Creates the first free variant of [name] in [parent] with [create] (atomic per name). */
    private fun createUnique(parent: File, name: String, create: (File) -> Boolean): File =
        claimFreeName(parent, name) { candidate -> create(candidate) }

    /**
     * Tries [name], then "name (1).ext", "name (2).ext", … until [claim] succeeds for one. [claim]
     * must fail (return false) rather than overwrite when the name is taken, which makes this
     * safe when another app or the in-app Files screen creates items at the same moment.
     */
    private fun claimFreeName(parent: File, name: String, claim: (File) -> Boolean): File {
        val dot = name.lastIndexOf('.')
        val hasExtension = dot > 0 && dot < name.length - 1
        val base = if (hasExtension) name.substring(0, dot) else name
        val extension = if (hasExtension) name.substring(dot) else ""
        for (attempt in 0 until MAX_NAME_ATTEMPTS) {
            val candidateName = if (attempt == 0) name else "$base ($attempt)$extension"
            val candidate = File(parent, candidateName)
            val claimed = try {
                claim(candidate)
            } catch (_: java.nio.file.FileAlreadyExistsException) {
                false
            }
            if (claimed) return candidate
        }
        throw IOException("No free name for $name")
    }

    private fun hasExtension(name: String): Boolean {
        val dot = name.lastIndexOf('.')
        return dot > 0 && dot < name.length - 1
    }

    companion object {
        const val ROOT_DOCUMENT_ID = "servers"
        const val ROOT_ID = "tml-pocket-hoster-servers"
        const val ROOT_TITLE = "tML Pocket Hoster — Servers"
        const val ROOT_DISPLAY_NAME = "Servers"
        const val MIME_TYPE_DIR = "vnd.android.document/directory"
        const val GENERIC_MIME_TYPE = "application/octet-stream"
        private const val MAX_NAME_ATTEMPTS = 10_000
        private const val MAX_SEARCH_DEPTH = 14

        private val OPEN_MODES = setOf("r", "w", "wt", "wa", "rw", "rwt")

        /** Fallbacks used when the platform does not know an extension (common server files). */
        private val KNOWN_MIME_TYPES = mapOf(
            "txt" to "text/plain",
            "log" to "text/plain",
            "cfg" to "text/plain",
            "ini" to "text/plain",
            "properties" to "text/plain",
            "json" to "application/json",
            "xml" to "text/xml",
            "zip" to "application/zip",
            "png" to "image/png",
            "jpg" to "image/jpeg",
            "jpeg" to "image/jpeg",
        )
        private val KNOWN_EXTENSIONS = mapOf(
            "text/plain" to "txt",
            "application/json" to "json",
            "application/zip" to "zip",
            "image/png" to "png",
            "image/jpeg" to "jpg",
        )

        /**
         * Makes [displayName] a safe single file name: path separators, control characters and
         * `: * ? " < > |` become `_`, surrounding spaces and trailing dots go, and an empty or
         * reserved result becomes "untitled".
         */
        fun cleanName(displayName: String): String {
            val replaced = displayName.map { char ->
                if (char == '/' || char == '\\' || char.isISOControl() || char in ":*?\"<>|") '_' else char
            }.joinToString("").trim().trimEnd('.').trim()
            val name = when (replaced) {
                "", ".", ".." -> "untitled"
                else -> replaced
            }
            return truncateUtf8(name, 255)
        }

        private fun truncateUtf8(name: String, maxBytes: Int): String {
            if (name.toByteArray(Charsets.UTF_8).size <= maxBytes) return name
            val builder = StringBuilder()
            var bytes = 0
            var index = 0
            while (index < name.length) {
                val codePoint = name.codePointAt(index)
                val chunk = String(Character.toChars(codePoint))
                val size = chunk.toByteArray(Charsets.UTF_8).size
                if (bytes + size > maxBytes) break
                builder.append(chunk)
                bytes += size
                index += Character.charCount(codePoint)
            }
            return builder.toString()
        }

        private fun invalid(documentId: String) =
            DocumentNotFoundException("Invalid document ID: ${documentId.take(200)}")
    }
}
