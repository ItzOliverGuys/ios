package com.tml.pockethoster.provider

import android.content.Context
import android.database.ContentObserver
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import android.webkit.MimeTypeMap
import com.tml.pockethoster.R
import com.tml.pockethoster.data.PrivateServerStorage
import com.tml.pockethoster.data.ServerRepository
import java.io.FileNotFoundException
import java.io.IOException

/**
 * Exposes the app's private `servers/` folder (and nothing else) to the system file picker,
 * so other apps and the Files app can browse, open, create, rename, move, copy and delete
 * server files through the Storage Access Framework while the files stay in private storage.
 *
 * - One root, [ServerDocumentTree.ROOT_ID], titled "tML Pocket Hoster — Servers".
 * - Server folders show the server's name; their document IDs stay UUID-based.
 * - All ID and path checks happen in [ServerDocumentTree]; this class only adapts it to
 *   [DocumentsProvider] and tells observers what changed.
 */
class ServerDocumentsProvider : DocumentsProvider() {
    private lateinit var appContext: Context
    private lateinit var authority: String
    private val repository by lazy { ServerRepository(appContext.filesDir) { notifyAll(appContext) } }
    private val tree by lazy {
        ServerDocumentTree(
            serversDir = PrivateServerStorage.serversDir(appContext.filesDir).also { it.mkdirs() },
            serverName = { id -> runCatching { repository.loadServer(id)?.name }.getOrNull() },
            mimeForExtension = { extension -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) },
            extensionForMime = { mime -> MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) },
        )
    }

    override fun onCreate(): Boolean {
        appContext = requireNotNull(context).applicationContext
        authority = authorityFor(appContext)
        return true
    }

    /** Moves any old profile out of the exposed tree before anything is listed or opened. */
    private fun ready(): ServerDocumentTree {
        runCatching { repository.migrateProfilesOutOfServerFolders() }
        return tree
    }

    override fun queryRoots(projection: Array<out String>?): Cursor {
        val cursor = MatrixCursor(projection ?: DEFAULT_ROOT_PROJECTION)
        val documents = ready()
        val count = runCatching { documents.serverFolderCount() }.getOrDefault(0)
        val available = runCatching { PrivateServerStorage.serversDir(appContext.filesDir).usableSpace }
            .getOrDefault(0L)
        cursor.newRow().apply {
            add(Root.COLUMN_ROOT_ID, ServerDocumentTree.ROOT_ID)
            add(Root.COLUMN_DOCUMENT_ID, ServerDocumentTree.ROOT_DOCUMENT_ID)
            add(Root.COLUMN_TITLE, ServerDocumentTree.ROOT_TITLE)
            add(Root.COLUMN_SUMMARY, appContext.resources.getQuantityString(R.plurals.provider_root_summary, count, count))
            add(Root.COLUMN_FLAGS, ROOT_FLAGS)
            add(Root.COLUMN_ICON, R.drawable.ic_provider_root)
            add(Root.COLUMN_AVAILABLE_BYTES, available)
            add(Root.COLUMN_MIME_TYPES, "*/*")
        }
        cursor.setNotificationUri(appContext.contentResolver, DocumentsContract.buildRootsUri(authority))
        return cursor
    }

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor {
        val row = guard { ready().queryDocument(documentId) }
        return MatrixCursor(projection ?: DEFAULT_DOCUMENT_PROJECTION).also { addRow(it, row) }
    }

    override fun queryChildDocuments(
        parentDocumentId: String,
        projection: Array<out String>?,
        sortOrder: String?,
    ): Cursor {
        val rows = guard { ready().queryChildDocuments(parentDocumentId) }
        val cursor = MatrixCursor(projection ?: DEFAULT_DOCUMENT_PROJECTION)
        rows.forEach { addRow(cursor, it) }
        cursor.setNotificationUri(
            appContext.contentResolver,
            DocumentsContract.buildChildDocumentsUri(authority, parentDocumentId),
        )
        return cursor
    }

    override fun querySearchDocuments(rootId: String, query: String, projection: Array<out String>?): Cursor {
        if (rootId != ServerDocumentTree.ROOT_ID) throw FileNotFoundException("Unknown root: $rootId")
        val rows = guard { ready().search(ServerDocumentTree.ROOT_DOCUMENT_ID, query) }
        val cursor = MatrixCursor(projection ?: DEFAULT_DOCUMENT_PROJECTION)
        rows.forEach { addRow(cursor, it) }
        return cursor
    }

    override fun openDocument(
        documentId: String,
        mode: String,
        signal: CancellationSignal?,
    ): ParcelFileDescriptor {
        val documents = ready()
        val file = guard { documents.fileForOpen(documentId, mode) }
        val accessMode = ParcelFileDescriptor.parseMode(mode)
        if (mode == "r") return ParcelFileDescriptor.open(file, accessMode)
        val parentId = guard { documents.parentIdOf(documentId) }
        return ParcelFileDescriptor.open(file, accessMode, Handler(Looper.getMainLooper())) {
            // The file changed when a writer closes it: refresh listings showing its size/date.
            notifyChildren(parentId)
        }
    }

    override fun createDocument(parentDocumentId: String, mimeType: String, displayName: String): String {
        val created = guard { ready().createDocument(parentDocumentId, mimeType, displayName) }
        notifyChildren(parentDocumentId)
        return created
    }

    override fun renameDocument(documentId: String, displayName: String): String? {
        val documents = ready()
        val parentId = guard { documents.parentIdOf(documentId) }
        val renamed = guard { documents.renameDocument(documentId, displayName) }
        notifyChildren(parentId)
        return renamed.takeIf { it != documentId }
    }

    override fun deleteDocument(documentId: String) {
        val documents = ready()
        val parentId = guard { documents.parentIdOf(documentId) }
        guard { documents.deleteDocument(documentId) }
        notifyChildren(parentId)
    }

    override fun removeDocument(documentId: String, parentDocumentId: String) {
        val documents = ready()
        if (guard { documents.parentIdOf(documentId) } != parentDocumentId) {
            throw IllegalArgumentException("$parentDocumentId is not the folder of $documentId")
        }
        deleteDocument(documentId)
    }

    override fun copyDocument(sourceDocumentId: String, targetParentDocumentId: String): String {
        val copied = guard { ready().copyDocument(sourceDocumentId, targetParentDocumentId) }
        notifyChildren(targetParentDocumentId)
        return copied
    }

    override fun moveDocument(
        sourceDocumentId: String,
        sourceParentDocumentId: String,
        targetParentDocumentId: String,
    ): String {
        val moved = guard { ready().moveDocument(sourceDocumentId, sourceParentDocumentId, targetParentDocumentId) }
        notifyChildren(sourceParentDocumentId)
        notifyChildren(targetParentDocumentId)
        return moved
    }

    override fun isChildDocument(parentDocumentId: String, documentId: String): Boolean =
        ready().isChildDocument(parentDocumentId, documentId)

    override fun getDocumentType(documentId: String): String =
        guard { ready().queryDocument(documentId).mimeType }

    private fun addRow(cursor: MatrixCursor, row: DocumentRow) {
        cursor.newRow().apply {
            add(Document.COLUMN_DOCUMENT_ID, row.documentId)
            add(Document.COLUMN_DISPLAY_NAME, row.displayName)
            add(Document.COLUMN_MIME_TYPE, row.mimeType)
            add(Document.COLUMN_SIZE, row.size)
            add(Document.COLUMN_LAST_MODIFIED, row.lastModified)
            add(Document.COLUMN_FLAGS, flagsOf(row))
        }
    }

    private fun notifyChildren(parentDocumentId: String?) {
        val resolver = appContext.contentResolver
        if (parentDocumentId != null) {
            resolver.notifyChange(DocumentsContract.buildChildDocumentsUri(authority, parentDocumentId), null)
            resolver.notifyChange(DocumentsContract.buildDocumentUri(authority, parentDocumentId), null)
        }
        // The root's summary counts server folders; refresh it with every change at the top.
        if (parentDocumentId == null || parentDocumentId == ServerDocumentTree.ROOT_DOCUMENT_ID) {
            resolver.notifyChange(DocumentsContract.buildRootsUri(authority), null)
        }
    }

    /**
     * Runs a core operation and turns its failures into exceptions the framework carries back
     * to the calling app: [FileNotFoundException] for missing or invalid documents,
     * [UnsupportedOperationException] for operations the servers tree does not allow,
     * [IllegalArgumentException] for bad arguments, and [IllegalStateException] for I/O errors.
     */
    private inline fun <T> guard(block: () -> T): T = try {
        block()
    } catch (error: FileNotFoundException) {
        throw error
    } catch (error: DocumentOperationNotAllowedException) {
        throw UnsupportedOperationException(error.message, error)
    } catch (error: java.nio.file.NoSuchFileException) {
        throw FileNotFoundException(error.message)
    } catch (error: IOException) {
        throw IllegalStateException(error.message ?: "Storage error", error)
    } catch (error: SecurityException) {
        throw error
    }

    companion object {
        /** The provider authority: `<applicationId>.documents`, matching the manifest. */
        fun authorityFor(context: Context): String = "${context.packageName}.documents"

        /**
         * Tells every observer of this provider (the system picker, apps holding a tree grant
         * and the in-app Files screen) that server files changed. The in-app Files screen calls
         * this after its own changes, so both views stay in step without any copying.
         * [origin] is the observer that made the change; it is not notified of its own change.
         */
        fun notifyAll(context: Context, origin: ContentObserver? = null) {
            runCatching { context.contentResolver.notifyChange(changesUri(context), origin) }
        }

        /**
         * Opens the "tML Pocket Hoster — Servers" root in the system Files app (DocumentsUI),
         * browsing the real server folders rather than picking a folder. Tries the root first,
         * then the servers folder itself. Returns false when no app can show it.
         */
        fun openInSystemFiles(context: Context): Boolean {
            val authority = authorityFor(context)
            val attempts = listOf(
                android.provider.DocumentsContract.buildRootUri(authority, ServerDocumentTree.ROOT_ID) to
                    Root.MIME_TYPE_ITEM,
                android.provider.DocumentsContract.buildDocumentUri(authority, ServerDocumentTree.ROOT_DOCUMENT_ID) to
                    ServerDocumentTree.MIME_TYPE_DIR,
            )
            for ((uri, type) in attempts) {
                val intent = android.content.Intent(android.content.Intent.ACTION_VIEW)
                    .setDataAndType(uri, type)
                    .addFlags(
                        android.content.Intent.FLAG_ACTIVITY_NEW_TASK or
                            android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                            android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                    )
                try {
                    context.startActivity(intent)
                    return true
                } catch (_: android.content.ActivityNotFoundException) {
                    // try the next form
                } catch (_: SecurityException) {
                    // try the next form
                }
            }
            return false
        }

        /** The URI to observe (with descendants) for changes to any server file. */
        fun changesUri(context: Context): Uri =
            Uri.Builder().scheme("content").authority(authorityFor(context)).build()

        const val ROOT_FLAGS = Root.FLAG_SUPPORTS_CREATE or
            Root.FLAG_SUPPORTS_IS_CHILD or
            Root.FLAG_LOCAL_ONLY or
            Root.FLAG_SUPPORTS_SEARCH

        fun flagsOf(row: DocumentRow): Int {
            var flags = 0
            if (row.canWrite) flags = flags or Document.FLAG_SUPPORTS_WRITE
            if (row.canDelete) flags = flags or Document.FLAG_SUPPORTS_DELETE or Document.FLAG_SUPPORTS_REMOVE
            if (row.canRename) flags = flags or Document.FLAG_SUPPORTS_RENAME
            if (row.canCreateChildren) flags = flags or Document.FLAG_DIR_SUPPORTS_CREATE
            if (row.canMove) flags = flags or Document.FLAG_SUPPORTS_MOVE
            if (row.canCopy) flags = flags or Document.FLAG_SUPPORTS_COPY
            return flags
        }

        val DEFAULT_ROOT_PROJECTION = arrayOf(
            Root.COLUMN_ROOT_ID,
            Root.COLUMN_DOCUMENT_ID,
            Root.COLUMN_TITLE,
            Root.COLUMN_SUMMARY,
            Root.COLUMN_FLAGS,
            Root.COLUMN_ICON,
            Root.COLUMN_AVAILABLE_BYTES,
            Root.COLUMN_MIME_TYPES,
        )

        val DEFAULT_DOCUMENT_PROJECTION = arrayOf(
            Document.COLUMN_DOCUMENT_ID,
            Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE,
            Document.COLUMN_SIZE,
            Document.COLUMN_LAST_MODIFIED,
            Document.COLUMN_FLAGS,
        )
    }
}
