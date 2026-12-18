package com.tml.pockethoster.data

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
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

/**
 * Gives the app access to its shared-storage folder through the Storage Access Framework.
 *
 * The user chooses a folder once with the system folder picker; the app keeps a persisted
 * read/write grant for it, so access survives restarts without any broad storage permission.
 * Inside the chosen folder the app uses "tML Pocket Hoster" (adopting an existing one) with
 * `servers/<uuid>/` below it. Server profiles and settings stay in private app storage.
 */
class SharedStorageManager(context: Context) {
    private val appContext = context.applicationContext
    private val resolver = appContext.contentResolver
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private var cachedTreeUri: Uri? = null
    private var cachedRepository: SharedStorageRepository? = null

    init {
        loadPersistedAccess()
    }

    /** The repository for the chosen folder, or null when no folder is chosen or access was revoked. */
    fun repositoryOrNull(): SharedStorageRepository? {
        val treeUri = cachedTreeUri ?: return null
        if (!hasPersistedPermission(treeUri)) return null
        return cachedRepository
    }

    /** True when a folder was chosen before but its permission is no longer granted. */
    fun accessWasLost(): Boolean =
        prefs.getString(KEY_TREE_URI, null) != null && repositoryOrNull() == null

    /**
     * Where the folder picker should open: the existing "tML Pocket Hoster" folder at the top of
     * shared storage when there is one (created by earlier versions of the app), otherwise the
     * top of shared storage. The picker ignores a location it cannot show.
     */
    fun initialPickerUri(): Uri? = runCatching {
        @Suppress("DEPRECATION")
        val legacy = File(Environment.getExternalStorageDirectory(), SharedStorageRepository.APP_DIR_NAME)
        val documentId = if (legacy.isDirectory) {
            "primary:${SharedStorageRepository.APP_DIR_NAME}"
        } else {
            "primary:"
        }
        DocumentsContract.buildDocumentUri(EXTERNAL_STORAGE_AUTHORITY, documentId)
    }.getOrNull()

    /**
     * Takes a persisted grant for the folder the user chose and sets up the managed folder in
     * it. An existing "tML Pocket Hoster" folder (the chosen folder itself or a child of it) is
     * adopted, never duplicated, and nothing in it is changed or deleted.
     */
    fun attachTree(treeUri: Uri): Result<Unit> = runCatching {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        resolver.takePersistableUriPermission(treeUri, flags)
        try {
            val store = SafDocumentStore(resolver, treeUri)
            val treeRootId = DocumentsContract.getTreeDocumentId(treeUri)
            val rootId = StorageAccess.adoptManagedRoot(store, treeRootId, store.displayName(treeRootId))
            val repository = SharedStorageRepository(store, rootId)
            repository.ensureBaseDirectories()
            prefs.edit()
                .putString(KEY_TREE_URI, treeUri.toString())
                .putString(KEY_ROOT_DOCUMENT_ID, rootId)
                .apply()
            cachedTreeUri = treeUri
            cachedRepository = repository
        } catch (error: Exception) {
            if (treeUri != cachedTreeUri) {
                runCatching { resolver.releasePersistableUriPermission(treeUri, flags) }
            }
            throw error
        }
        // Folders chosen earlier are no longer used; release their grants.
        StorageAccess.staleGrants(persistedGrants(), treeUri.toString()).forEach { stale ->
            runCatching { resolver.releasePersistableUriPermission(Uri.parse(stale), flags) }
        }
    }

    private fun loadPersistedAccess() {
        val uriString = prefs.getString(KEY_TREE_URI, null) ?: return
        val rootId = prefs.getString(KEY_ROOT_DOCUMENT_ID, null) ?: return
        val treeUri = runCatching { Uri.parse(uriString) }.getOrNull() ?: return
        cachedTreeUri = treeUri
        cachedRepository = SharedStorageRepository(SafDocumentStore(resolver, treeUri), rootId)
    }

    private fun persistedGrants(): List<UriGrant> =
        runCatching {
            resolver.persistedUriPermissions.map {
                UriGrant(it.uri.toString(), it.isReadPermission, it.isWritePermission)
            }
        }.getOrDefault(emptyList())

    private fun hasPersistedPermission(uri: Uri): Boolean =
        StorageAccess.hasReadWriteAccess(persistedGrants(), uri.toString())

    private companion object {
        const val PREFS_NAME = "shared_storage"
        const val KEY_TREE_URI = "tree_uri"
        const val KEY_ROOT_DOCUMENT_ID = "root_document_id"
        const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"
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
        val oldName = displayName(documentId)
        return StorageAccess.verifiedRename(
            documentId = documentId,
            oldName = oldName,
            newName = newName,
            performRename = {
                DocumentsContract.renameDocument(resolver, documentUri(documentId), newName)
                    ?.let { DocumentsContract.getDocumentId(it) }
            },
            readDocument = { id -> readDocumentOrNull(documentUri(id)) },
            findInParent = { name -> findChild(parentId, name) },
        )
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
        return try {
            DocumentsContract.deleteDocument(resolver, documentUri(documentId))
        } catch (error: SecurityException) {
            // A revoked permission must surface as such, not as a quiet "could not delete".
            throw error
        } catch (_: Exception) {
            false
        }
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

    private fun readDocumentOrNull(uri: Uri): SharedDocument? =
        runCatching {
            resolver.query(uri, DOCUMENT_PROJECTION, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.toSharedDocument() else null
            }
        }.getOrNull()

    private fun readDocument(uri: Uri, fallbackName: String, isDirectoryFallback: Boolean): SharedDocument {
        readDocumentOrNull(uri)?.let { return it }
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
