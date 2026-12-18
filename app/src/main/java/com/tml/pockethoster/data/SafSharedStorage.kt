package com.tml.pockethoster.data

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Moves server files out of the shared-storage folder that earlier versions used (Phase 3.4
 * kept them in a folder the user chose with the system picker, `…/tML Pocket Hoster/servers/<uuid>/`)
 * into private storage. See [LegacyServerMigrator] for the copy rules; the old files are never
 * changed or deleted.
 *
 * Two ways in:
 * - automatically, when the folder chosen in the earlier version still has its persisted grant;
 * - [migrateFromPickedFolder], when that grant is gone (or files were kept somewhere the app
 *   never had access to): the user picks the old folder once with the system folder picker.
 *   Without a grant the app cannot read shared files at all, and it asks for no broad storage
 *   permission to do so.
 */
class LegacyStorageMigration(context: Context) {
    private val appContext = context.applicationContext
    private val resolver = appContext.contentResolver
    private val oldPrefs = appContext.getSharedPreferences(OLD_PREFS_NAME, Context.MODE_PRIVATE)
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val filesDir = appContext.filesDir
    private val journal = MigrationJournal(File(PrivateServerStorage.migrationDir(filesDir), JOURNAL_FILE_NAME))
    private val migrator = LegacyServerMigrator(
        serversDir = PrivateServerStorage.serversDir(filesDir),
        stagingDir = File(PrivateServerStorage.migrationDir(filesDir), STAGING_DIR_NAME),
        journal = journal,
    )

    /** The folder chosen in the earlier version, when there was one. */
    private fun oldTreeUri(): Uri? =
        oldPrefs.getString(KEY_TREE_URI, null)?.let { runCatching { Uri.parse(it) }.getOrNull() }

    private fun canRead(uri: Uri): Boolean =
        StorageAccess.hasReadAccess(persistedGrants(), uri.toString())

    /** What the Files screen should say about the old location, if anything. */
    fun status(): LegacyMigrationStatus {
        val oldTree = oldTreeUri()
        val oldKey = oldTree?.toString()
        val lastSource = prefs.getString(KEY_LAST_SOURCE, null)
        val summary = lastSource?.let { journal.lastSummary(it) }
        val oldReadable = oldTree != null && canRead(oldTree)
        // An old folder was in use, its files were not moved yet and the app can no longer read
        // it, unless the user already moved them by picking the folder.
        val manualDone = lastSource != null && lastSource != oldKey && journal.isCompleted(lastSource)
        val needsPick = oldKey != null && !journal.isCompleted(oldKey) && !oldReadable && !manualDone
        val noticeKey = lastSource ?: oldKey
        val dismissed = noticeKey != null && prefs.getString(KEY_DISMISSED, null) == noticeKey
        return LegacyMigrationStatus(
            summary = summary?.takeIf { !dismissed },
            needsPick = needsPick && !dismissed,
            retryNeedsPick = lastSource == null || lastSource != oldKey || !oldReadable,
        )
    }

    /**
     * Runs the automatic migration from the folder chosen in the earlier version. Returns null
     * when there is nothing to do: no old folder, no grant left, or already completed.
     */
    fun migratePersisted(knownServerIds: Set<String>): MigrationReport? {
        val treeUri = oldTreeUri() ?: return null
        val key = treeUri.toString()
        if (journal.isCompleted(key) || !canRead(treeUri)) return null
        val store = SafDocumentStore(resolver, treeUri)
        val rootId = oldPrefs.getString(KEY_ROOT_DOCUMENT_ID, null)
            ?: DocumentsContract.getTreeDocumentId(treeUri)
        val serversId = try {
            StorageAccess.findLegacyServersFolder(store, rootId, store.displayName(rootId))
        } catch (_: SecurityException) {
            return null
        } catch (_: Exception) {
            return null
        }
        if (serversId == null) {
            // The old folder holds no servers folder: nothing to move.
            val report = MigrationReport()
            journal.markStarted(key)
            journal.markFinished(key, report)
            releaseOldGrant(treeUri)
            return report
        }
        val report = migrator.migrate(store, serversId, knownServerIds, key)
        remember(key)
        if (report.isComplete) releaseOldGrant(treeUri)
        return report
    }

    /**
     * Migrates from a folder the user picked with the system folder picker: the old
     * "tML Pocket Hoster" folder, its `servers` folder or the folder containing it. The grant
     * from the picker is used once and not kept.
     */
    fun migrateFromPickedFolder(treeUri: Uri, knownServerIds: Set<String>): MigrationReport {
        val store = SafDocumentStore(resolver, treeUri)
        val rootId = DocumentsContract.getTreeDocumentId(treeUri)
        val serversId = StorageAccess.findLegacyServersFolder(store, rootId, store.displayName(rootId))
            ?: throw IOException("No “servers” folder from tML Pocket Hoster was found in that folder")
        val key = treeUri.toString()
        val report = migrator.migrate(store, serversId, knownServerIds, key)
        remember(key)
        return report
    }

    /** Hides the current notice until another migration runs. */
    fun dismissNotice() {
        val key = prefs.getString(KEY_LAST_SOURCE, null) ?: oldTreeUri()?.toString() ?: return
        prefs.edit().putString(KEY_DISMISSED, key).apply()
    }

    /**
     * Where the folder picker should open for "Import from old location": the old
     * "tML Pocket Hoster" folder at the top of shared storage. The picker ignores a location
     * that does not exist.
     */
    fun initialPickerUri(): Uri? = runCatching {
        oldTreeUri()?.let { DocumentsContract.buildDocumentUriUsingTree(it, DocumentsContract.getTreeDocumentId(it)) }
            ?: DocumentsContract.buildDocumentUri(
                EXTERNAL_STORAGE_AUTHORITY,
                "primary:${SharedStorageRepository.APP_DIR_NAME}",
            )
    }.getOrNull()

    private fun remember(key: String) {
        prefs.edit().putString(KEY_LAST_SOURCE, key).remove(KEY_DISMISSED).apply()
    }

    private fun releaseOldGrant(treeUri: Uri) {
        runCatching {
            resolver.releasePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
    }

    private fun persistedGrants(): List<UriGrant> =
        runCatching {
            resolver.persistedUriPermissions.map {
                UriGrant(it.uri.toString(), it.isReadPermission, it.isWritePermission)
            }
        }.getOrDefault(emptyList())

    private companion object {
        /** Preferences written by the earlier shared-storage version; read only. */
        const val OLD_PREFS_NAME = "shared_storage"
        const val KEY_TREE_URI = "tree_uri"
        const val KEY_ROOT_DOCUMENT_ID = "root_document_id"
        const val PREFS_NAME = "legacy_migration"
        const val KEY_LAST_SOURCE = "last_source"
        const val KEY_DISMISSED = "dismissed_source"
        const val JOURNAL_FILE_NAME = "journal.properties"
        const val STAGING_DIR_NAME = "staging"
        const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"
    }
}

/**
 * What the Files screen shows about moving files from the old shared folder.
 *
 * @property summary the last migration's outcome, until the user dismisses it.
 * @property needsPick an old folder was in use but the app can no longer read it: the user
 *   must pick it once so its files can be moved.
 * @property retryNeedsPick retrying the last migration needs the folder picked again.
 */
data class LegacyMigrationStatus(
    val summary: MigrationSummary?,
    val needsPick: Boolean,
    val retryNeedsPick: Boolean,
)

internal class SafDocumentStore(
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
