package com.tml.pockethoster.data

import android.Manifest
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

class SharedStorageManager(context: Context) {
    private val appContext = context.applicationContext
    private val resolver = appContext.contentResolver
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private var cachedTreeUri: Uri? = null
    private var cachedRepository: SharedStorageRepository? = null

    init {
        loadPersistedAccess()
    }

    fun hasDirectAccess(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            appContext.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
                PackageManager.PERMISSION_GRANTED
        }
    }

    fun repositoryOrNull(): SharedStorageRepository? {
        if (hasDirectAccess()) {
            openDirectRepository()?.let { return it }
        }
        val treeUri = cachedTreeUri ?: return null
        if (!hasPersistedPermission(treeUri)) return null
        return cachedRepository
    }

    private fun openDirectRepository(): SharedStorageRepository? {
        return runCatching {
            val root = File(
                Environment.getExternalStorageDirectory(),
                SharedStorageRepository.APP_DIR_NAME,
            )
            if (!root.isDirectory && !root.mkdirs()) {
                throw IOException("Unable to create shared storage folder")
            }
            val repository = SharedStorageRepository(DirectFileDocumentStore(root), root.absolutePath)
            repository.ensureBaseDirectories()
            repository
        }.getOrNull()
    }

    fun attachTree(treeUri: Uri): Boolean {
        return runCatching {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            resolver.takePersistableUriPermission(treeUri, flags)
            val store = SafDocumentStore(resolver, treeUri)
            val treeRootId = DocumentsContract.getTreeDocumentId(treeUri)
            val rootId = if (store.displayName(treeRootId) == SharedStorageRepository.APP_DIR_NAME) {
                treeRootId
            } else {
                val existing = store.findChild(treeRootId, SharedStorageRepository.APP_DIR_NAME)
                when {
                    existing == null -> store.createDirectory(
                        treeRootId,
                        SharedStorageRepository.APP_DIR_NAME,
                    ).id
                    existing.isDirectory -> existing.id
                    else -> throw IOException("Storage entry is not a directory")
                }
            }
            val repository = SharedStorageRepository(store, rootId)
            repository.ensureBaseDirectories()
            prefs.edit()
                .putString(KEY_TREE_URI, treeUri.toString())
                .putString(KEY_ROOT_DOCUMENT_ID, rootId)
                .apply()
            cachedTreeUri = treeUri
            cachedRepository = repository
        }.isSuccess
    }

    private fun loadPersistedAccess() {
        val uriString = prefs.getString(KEY_TREE_URI, null) ?: return
        val rootId = prefs.getString(KEY_ROOT_DOCUMENT_ID, null) ?: return
        val treeUri = runCatching { Uri.parse(uriString) }.getOrNull() ?: return
        if (!hasPersistedPermission(treeUri)) return
        val store = SafDocumentStore(resolver, treeUri)
        cachedTreeUri = treeUri
        cachedRepository = SharedStorageRepository(store, rootId)
    }

    private fun hasPersistedPermission(uri: Uri): Boolean {
        return resolver.persistedUriPermissions.any { permission ->
            permission.uri == uri && permission.isReadPermission && permission.isWritePermission
        }
    }

    private companion object {
        const val PREFS_NAME = "shared_storage"
        const val KEY_TREE_URI = "tree_uri"
        const val KEY_ROOT_DOCUMENT_ID = "root_document_id"
    }
}

private class SafDocumentStore(
    private val resolver: ContentResolver,
    private val treeUri: Uri,
) : SharedDocumentStore {
    override fun findChild(parentId: String, name: String): SharedDocument? =
        listChildren(parentId).firstOrNull { it.name == name }

    override fun createDirectory(parentId: String, name: String): SharedDocument {
        if (findChild(parentId, name) != null) throw NameConflictException(name)
        val created = safCall("Unable to create folder: $name") {
            DocumentsContract.createDocument(
                resolver,
                documentUri(parentId),
                DocumentsContract.Document.MIME_TYPE_DIR,
                name,
            )
        } ?: throw IOException("Unable to create folder: $name")
        return readDocument(created, name, isDirectoryFallback = true)
    }

    override fun createFile(parentId: String, name: String): SharedDocument {
        if (findChild(parentId, name) != null) throw NameConflictException(name)
        val created = safCall("Unable to create file: $name") {
            DocumentsContract.createDocument(
                resolver,
                documentUri(parentId),
                GENERIC_MIME_TYPE,
                name,
            )
        } ?: throw IOException("Unable to create file: $name")
        return readDocument(created, name, isDirectoryFallback = false)
    }

    override fun listChildren(parentId: String): List<SharedDocument> {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentId)
        val cursor = safCall("Unable to list folder") {
            resolver.query(childrenUri, DOCUMENT_PROJECTION, null, null, null)
        } ?: throw IOException("Unable to list folder")
        cursor.use {
            val result = ArrayList<SharedDocument>(it.count)
            while (it.moveToNext()) {
                result += it.toSharedDocument() ?: continue
            }
            return result
        }
    }

    override fun openInputStream(documentId: String): InputStream {
        return safCall("Unable to read file") { resolver.openInputStream(documentUri(documentId)) }
            ?: throw IOException("Unable to read file")
    }

    override fun openOutputStream(documentId: String): OutputStream {
        return safCall("Unable to write file") {
            resolver.openOutputStream(documentUri(documentId), "wt")
        } ?: throw IOException("Unable to write file")
    }

    override fun renameDocument(documentId: String, parentId: String, newName: String): SharedDocument {
        if (findChild(parentId, newName) != null) throw NameConflictException(newName)
        val renamedUri = safCall("This storage provider cannot rename items") {
            DocumentsContract.renameDocument(resolver, documentUri(documentId), newName)
        } ?: documentUri(documentId)
        return readDocument(renamedUri, newName, isDirectoryFallback = false)
    }

    override fun moveDocument(
        documentId: String,
        sourceParentId: String,
        targetParentId: String,
    ): SharedDocument? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return null
        val flags = queryFlags(documentId)
        if ((flags and DocumentsContract.Document.FLAG_SUPPORTS_MOVE) == 0) return null
        val moved = try {
            DocumentsContract.moveDocument(
                resolver,
                documentUri(documentId),
                documentUri(sourceParentId),
                documentUri(targetParentId),
            )
        } catch (_: UnsupportedOperationException) {
            return null
        } catch (error: SecurityException) {
            throw error
        } catch (error: Exception) {
            throw IOException("Unable to move item", error)
        } ?: return null
        return readDocument(moved, displayName(DocumentsContract.getDocumentId(moved)), false)
    }

    override fun deleteDocument(documentId: String): Boolean {
        return runCatching {
            DocumentsContract.deleteDocument(resolver, documentUri(documentId))
        }.getOrDefault(false)
    }

    private fun queryFlags(documentId: String): Int {
        return runCatching {
            resolver.query(
                documentUri(documentId),
                arrayOf(DocumentsContract.Document.COLUMN_FLAGS),
                null,
                null,
                null,
            )?.use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else 0 } ?: 0
        }.getOrDefault(0)
    }

    private fun readDocument(uri: Uri, fallbackName: String, isDirectoryFallback: Boolean): SharedDocument {
        runCatching {
            resolver.query(uri, DOCUMENT_PROJECTION, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.toSharedDocument() else null
            }
        }.getOrNull()?.let { return it }
        return SharedDocument(
            id = DocumentsContract.getDocumentId(uri),
            name = fallbackName,
            isDirectory = isDirectoryFallback,
            sizeBytes = null,
        )
    }

    fun displayName(documentId: String): String {
        val uri = documentUri(documentId)
        val cursor = safCall("Unable to read selected folder") {
            resolver.query(
                uri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null,
            )
        } ?: throw IOException("Unable to read selected folder")
        cursor.use {
            if (!it.moveToFirst()) throw IOException("Unable to read selected folder")
            return it.getString(0) ?: throw IOException("Unable to read selected folder")
        }
    }

    private fun documentUri(documentId: String): Uri =
        DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId)
}

private val DOCUMENT_PROJECTION = arrayOf(
    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
    DocumentsContract.Document.COLUMN_MIME_TYPE,
    DocumentsContract.Document.COLUMN_SIZE,
    DocumentsContract.Document.COLUMN_FLAGS,
    DocumentsContract.Document.COLUMN_LAST_MODIFIED,
)

private const val GENERIC_MIME_TYPE = "application/octet-stream"

private fun Cursor.toSharedDocument(): SharedDocument? {
    val id = getString(getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)) ?: return null
    val name = getString(getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)) ?: return null
    val mimeType = getString(getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE))
    val sizeIndex = getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_SIZE)
    val size = if (isNull(sizeIndex)) null else getLong(sizeIndex).takeIf { it >= 0 }
    val flagsIndex = getColumnIndex(DocumentsContract.Document.COLUMN_FLAGS)
    val flags = if (flagsIndex >= 0 && !isNull(flagsIndex)) getInt(flagsIndex) else null
    val modifiedIndex = getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
    val modified = if (modifiedIndex >= 0 && !isNull(modifiedIndex)) getLong(modifiedIndex).takeIf { it > 0L } else null
    return SharedDocument(
        id = id,
        name = name,
        isDirectory = mimeType == DocumentsContract.Document.MIME_TYPE_DIR,
        sizeBytes = size,
        canRename = flags == null || (flags and DocumentsContract.Document.FLAG_SUPPORTS_RENAME) != 0,
        canDelete = flags == null || (flags and DocumentsContract.Document.FLAG_SUPPORTS_DELETE) != 0,
        lastModified = modified,
    )
}

/**
 * Runs a SAF call, keeping [SecurityException] (revoked permission) distinct and turning
 * provider failures into [IOException] with a readable message.
 */
private inline fun <T> safCall(message: String, block: () -> T): T {
    return try {
        block()
    } catch (error: SecurityException) {
        throw error
    } catch (error: IOException) {
        throw error
    } catch (error: Exception) {
        throw IOException(message, error)
    }
}

/** A file picked with the system document picker (ACTION_OPEN_DOCUMENT). */
class UriImportSource(
    private val resolver: ContentResolver,
    private val uri: Uri,
) : ImportSource {
    override val name: String by lazy {
        val queried = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        }.getOrNull()
        sanitizeImportedName(queried ?: uri.lastPathSegment?.substringAfterLast('/') ?: "file")
    }
    override val isDirectory: Boolean = false
    override fun children(): List<ImportSource> = emptyList()
    override fun openInputStream(): InputStream =
        safCall("Unable to read $name") { resolver.openInputStream(uri) }
            ?: throw IOException("Unable to read $name")
}

/** A folder (or a file inside it) picked with the system folder picker (ACTION_OPEN_DOCUMENT_TREE). */
class TreeImportSource private constructor(
    private val resolver: ContentResolver,
    private val treeUri: Uri,
    private val documentId: String,
    override val name: String,
    override val isDirectory: Boolean,
) : ImportSource {
    override fun children(): List<ImportSource> {
        if (!isDirectory) return emptyList()
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, documentId)
        val cursor = safCall("Unable to read folder $name") {
            resolver.query(childrenUri, DOCUMENT_PROJECTION, null, null, null)
        } ?: throw IOException("Unable to read folder $name")
        return cursor.use {
            val result = ArrayList<ImportSource>()
            while (it.moveToNext()) {
                val document = it.toSharedDocument() ?: continue
                result += TreeImportSource(
                    resolver,
                    treeUri,
                    document.id,
                    sanitizeImportedName(document.name),
                    document.isDirectory,
                )
            }
            result
        }
    }

    override fun openInputStream(): InputStream =
        safCall("Unable to read $name") {
            resolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId))
        } ?: throw IOException("Unable to read $name")

    companion object {
        fun fromTree(resolver: ContentResolver, treeUri: Uri): TreeImportSource {
            val rootId = DocumentsContract.getTreeDocumentId(treeUri)
            val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootId)
            val name = safCall("Unable to read the selected folder") {
                resolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
                    ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
            } ?: throw IOException("Unable to read the selected folder")
            return TreeImportSource(resolver, treeUri, rootId, sanitizeImportedName(name), true)
        }
    }
}

/** An export destination folder chosen with the system folder picker. */
class TreeExportFolder private constructor(
    private val resolver: ContentResolver,
    private val treeUri: Uri,
    private val documentId: String,
) : ExportFolder {
    private val names: MutableSet<String> by lazy { loadNames() }

    private fun loadNames(): MutableSet<String> {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, documentId)
        val cursor = safCall("Unable to read the export folder") {
            resolver.query(
                childrenUri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null,
            )
        } ?: throw IOException("Unable to read the export folder")
        return cursor.use {
            val result = HashSet<String>()
            while (it.moveToNext()) it.getString(0)?.let { name -> result += name }
            result
        }
    }

    override fun exists(name: String): Boolean = name in names

    override fun createFolder(name: String): ExportFolder {
        if (exists(name)) throw NameConflictException(name)
        val created = safCall("Unable to create folder $name") {
            DocumentsContract.createDocument(
                resolver,
                DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId),
                DocumentsContract.Document.MIME_TYPE_DIR,
                name,
            )
        } ?: throw IOException("Unable to create folder $name")
        names += name
        return TreeExportFolder(resolver, treeUri, DocumentsContract.getDocumentId(created))
    }

    override fun createFile(name: String): OutputStream {
        if (exists(name)) throw NameConflictException(name)
        val created = safCall("Unable to create file $name") {
            DocumentsContract.createDocument(
                resolver,
                DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId),
                GENERIC_MIME_TYPE,
                name,
            )
        } ?: throw IOException("Unable to create file $name")
        names += name
        return safCall("Unable to write $name") { resolver.openOutputStream(created, "w") }
            ?: throw IOException("Unable to write $name")
    }

    companion object {
        fun fromTree(resolver: ContentResolver, treeUri: Uri): TreeExportFolder =
            TreeExportFolder(resolver, treeUri, DocumentsContract.getTreeDocumentId(treeUri))
    }
}

/** Replaces characters that are unsafe in a single path segment. */
internal fun sanitizeImportedName(name: String): String {
    val cleaned = name
        .map { if (it == '/' || it == '\\' || it.isISOControl()) '_' else it }
        .joinToString("")
        .trim()
    return when (cleaned) {
        "", ".", ".." -> "imported"
        else -> cleaned
    }
}
