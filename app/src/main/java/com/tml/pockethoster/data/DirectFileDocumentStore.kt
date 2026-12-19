package com.tml.pockethoster.data

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Document store backed by plain files under one directory. It is the backend of the in-app
 * Files screen (rooted at the app's private `filesDir`, see [PrivateServerStorage]) and the
 * store the JVM unit tests run the repository against.
 *
 * Every document ID is validated to stay inside [root]. When [onlyChild] is set, nothing but
 * [root] itself and that one child directory (and its descendants) can be reached, so a store
 * rooted at `filesDir` with `onlyChild = "servers"` cannot read or change profiles or settings.
 * Symbolic links are never followed out of the allowed tree.
 */
internal class DirectFileDocumentStore(
    baseDirectory: File,
    onlyChild: String? = null,
) : SharedDocumentStore {
    private val root = baseDirectory.canonicalFile
    private val allowed: File? = onlyChild?.let {
        require(SharedStorageRepository.isSafeSegment(it)) { "Invalid storage name" }
        File(root, it)
    }

    override fun findChild(parentId: String, name: String): SharedDocument? {
        requireSafeName(name)
        val parent = resolveDirectory(parentId)
        val child = File(parent, name)
        val canonical = runCatching { child.canonicalFile }.getOrNull() ?: return null
        if (!canonical.isInsideRoot() || !canonical.exists()) return null
        return canonical.toDocument()
    }

    override fun createDirectory(parentId: String, name: String): SharedDocument {
        requireSafeName(name)
        val parent = resolveDirectory(parentId)
        val target = File(parent, name)
        requireAllowed(target)
        if (target.exists()) throw NameConflictException(name)
        if (!target.mkdir()) throw IOException("Unable to create directory: $name")
        return target.toDocument()
    }

    override fun createFile(parentId: String, name: String): SharedDocument {
        requireSafeName(name)
        val parent = resolveDirectory(parentId)
        val target = File(parent, name)
        requireAllowed(target)
        if (target.exists()) throw NameConflictException(name)
        if (!target.createNewFile()) throw IOException("Unable to create file: $name")
        return target.toDocument()
    }

    override fun listChildren(parentId: String): List<SharedDocument> {
        val parent = resolveDirectory(parentId)
        val children = parent.listFiles() ?: throw IOException("Unable to list directory")
        return children.mapNotNull { child ->
            val canonical = runCatching { child.canonicalFile }.getOrNull() ?: return@mapNotNull null
            if (!canonical.isInsideRoot() || !canonical.exists()) return@mapNotNull null
            canonical.toDocument()
        }
    }

    override fun openInputStream(documentId: String): InputStream {
        val file = resolveExisting(documentId)
        if (!file.isFile) throw IOException("Not a file")
        return FileInputStream(file)
    }

    override fun openOutputStream(documentId: String): OutputStream {
        val file = resolveExisting(documentId)
        if (!file.isFile) throw IOException("Not a file")
        return FileOutputStream(file)
    }

    override fun renameDocument(documentId: String, parentId: String, newName: String): SharedDocument {
        requireSafeName(newName)
        val parent = resolveDirectory(parentId)
        val source = resolveExisting(documentId)
        val target = File(parent, newName)
        val canonical = runCatching { target.canonicalFile }.getOrNull()
            ?: throw IOException("Unable to resolve destination")
        if (!canonical.isInsideRoot()) throw IOException("Storage path outside managed directory")
        if (canonical.exists()) throw NameConflictException(newName)
        if (source == root) throw IOException("Cannot rename the managed directory")
        if (!source.renameTo(target)) throw IOException("Unable to rename item: $newName")
        return canonical.toDocument()
    }

    override fun moveDocument(
        documentId: String,
        sourceParentId: String,
        targetParentId: String,
    ): SharedDocument? {
        val parent = resolveDirectory(targetParentId)
        val source = resolveExisting(documentId)
        if (source == root) throw IOException("Cannot move the managed directory")
        val target = File(parent, source.name)
        val canonical = runCatching { target.canonicalFile }.getOrNull()
            ?: throw IOException("Unable to resolve destination")
        if (!canonical.isInsideRoot()) throw IOException("Storage path outside managed directory")
        if (canonical.exists()) throw NameConflictException(source.name)
        if (source.isDirectory && canonical.toPath().startsWith(source.toPath())) {
            throw InvalidDestinationException("Cannot move a folder into itself")
        }
        // A failed rename (e.g. across mount points) lets the caller fall back to copy+delete.
        if (!source.renameTo(canonical)) return null
        return canonical.toDocument()
    }

    /** Renames the replacement over the target in one step, so readers see old or new, never half. */
    override fun replaceDocument(replacementId: String, targetId: String, parentId: String) {
        val parent = resolveDirectory(parentId)
        val replacement = resolveExisting(replacementId)
        val target = resolveExisting(targetId)
        if (!replacement.isFile || !target.isFile) throw IOException("Not a file")
        if (replacement.parentFile != parent || target.parentFile != parent) {
            throw IOException("Replacement must be in the same folder")
        }
        if (target == root) throw IOException("Cannot replace the managed directory")
        try {
            Files.move(
                replacement.toPath(),
                target.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(replacement.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    override fun deleteDocument(documentId: String): Boolean {
        val file = runCatching { resolveExisting(documentId) }.getOrNull() ?: return false
        if (file == root) return false
        return deleteSafely(file)
    }

    private fun requireAllowed(target: File) {
        val canonical = runCatching { target.canonicalFile }.getOrNull()
            ?: throw IOException("Unable to resolve destination")
        if (!canonical.isInsideRoot() || canonical == root) {
            throw IOException("Storage path outside managed directory")
        }
    }

    private fun resolveDirectory(id: String): File {
        val file = resolveExisting(id)
        if (!file.isDirectory) throw IOException("Directory not found")
        return file
    }

    private fun resolveExisting(id: String): File {
        val file = File(id)
        val canonical = runCatching { file.canonicalFile }.getOrNull()
            ?: throw IOException("Storage entry not found")
        if (!canonical.isInsideRoot()) {
            throw IOException("Storage path outside managed directory")
        }
        if (!canonical.exists()) throw IOException("Storage entry not found")
        return canonical
    }

    private fun deleteSafely(file: File): Boolean {
        if (Files.isSymbolicLink(file.toPath())) return file.delete()
        if (file.isDirectory) {
            val children = file.listFiles()
            if (children != null) {
                for (child in children) {
                    if (!deleteSafely(child)) return false
                }
            }
        }
        return file.delete()
    }

    private fun File.isInsideRoot(): Boolean {
        if (!toPath().startsWith(root.toPath())) return false
        val only = allowed ?: return true
        return this == root || toPath().startsWith(only.toPath())
    }

    private fun File.toDocument() = SharedDocument(
        id = absolutePath,
        name = name,
        isDirectory = isDirectory,
        sizeBytes = if (isFile) length() else null,
        lastModified = lastModified().takeIf { it > 0L },
    )

    private fun requireSafeName(name: String) {
        require(
            name.isNotBlank() &&
                name != "." &&
                name != ".." &&
                !name.contains('/') &&
                !name.contains('\\') &&
                name.none { it.isISOControl() },
        ) { "Invalid storage name" }
    }
}
