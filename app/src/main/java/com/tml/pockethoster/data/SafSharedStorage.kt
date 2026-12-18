package com.tml.pockethoster.data

import android.Manifest
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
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
        val created = DocumentsContract.createDocument(
            resolver,
            documentUri(parentId),
            DocumentsContract.Document.MIME_TYPE_DIR,
            name,
        ) ?: throw IOException("Unable to create directory: $name")
        return SharedDocument(
            id = DocumentsContract.getDocumentId(created),
            name = name,
            isDirectory = true,
            sizeBytes = null,
        )
    }

    override fun createFile(parentId: String, name: String): SharedDocument {
        val created = DocumentsContract.createDocument(
            resolver,
            documentUri(parentId),
            "application/octet-stream",
            name,
        ) ?: throw IOException("Unable to create file: $name")
        return SharedDocument(
            id = DocumentsContract.getDocumentId(created),
            name = name,
            isDirectory = false,
            sizeBytes = 0L,
        )
    }

    override fun listChildren(parentId: String): List<SharedDocument> {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
        )
        val cursor = resolver.query(childrenUri, projection, null, null, null)
            ?: throw IOException("Unable to list folder")
        cursor.use {
            val idIndex = it.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIndex = it.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeIndex = it.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
            val sizeIndex = it.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_SIZE)
            val result = ArrayList<SharedDocument>(it.count)
            while (it.moveToNext()) {
                val id = it.getString(idIndex) ?: continue
                val name = it.getString(nameIndex) ?: continue
                val mimeType = it.getString(mimeIndex)
                val size = if (it.isNull(sizeIndex)) {
                    null
                } else {
                    it.getLong(sizeIndex).takeIf { value -> value >= 0 }
                }
                result += SharedDocument(
                    id = id,
                    name = name,
                    isDirectory = mimeType == DocumentsContract.Document.MIME_TYPE_DIR,
                    sizeBytes = size,
                )
            }
            return result
        }
    }

    override fun openInputStream(documentId: String): InputStream {
        return resolver.openInputStream(documentUri(documentId))
            ?: throw IOException("Unable to read file")
    }

    override fun openOutputStream(documentId: String): OutputStream {
        return resolver.openOutputStream(documentUri(documentId), "w")
            ?: throw IOException("Unable to write file")
    }

    override fun renameDocument(documentId: String, parentId: String, newName: String): SharedDocument {
        if (parentId != DocumentsContract.getDocumentId(documentUri(documentId))) {
            throw IOException("Unable to rename item: $newName")
        }
        val renamedUri = DocumentsContract.renameDocument(
            resolver,
            documentUri(documentId),
            newName,
        ) ?: throw IOException("Unable to rename item: $newName")
        return readDocument(renamedUri, newName)
    }

    override fun moveDocument(documentId: String, newParentId: String, newName: String): SharedDocument {
        val sourceUri = documentUri(documentId)
        val destinationUri = documentUri(newParentId)
        val sourceId = DocumentsContract.getDocumentId(sourceUri)
        if (sourceId == newParentId) {
            throw IOException("Cannot move an item into itself")
        }
        val name = newName ?: DocumentsContract.getDisplayName(sourceUri)
        val existing = resolver.query(
            DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, newParentId),
            arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            DocumentsContract.Document.COLUMN_DISPLAY_NAME + " = ?",
            arrayOf(name),
            null,
        )?.use { cursor -> cursor.moveToFirst() } ?: false
        if (existing) {
            throw IOException("An item with that name already exists: $name")
        }
        val mime = resolver.query(
            sourceUri,
            arrayOf(DocumentsContract.Document.COLUMN_MIME_TYPE),
            null,
            null,
            null,
        )?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
            ?: return throw IOException("Unable to move item")
        val destination = DocumentsContract.createDocument(
            resolver,
            destinationUri,
            mime,
            name,
        ) ?: throw IOException("Unable to move item")
        val copiedId = DocumentsContract.getDocumentId(destination)
        resolver.openInputStream(sourceUri)?.use { input ->
            resolver.openOutputStream(destination)?.use { output ->
                input.copyTo(output)
            }
        } ?: run {
            deleteDocument(copiedId)
            throw IOException("Unable to move item")
        }
        if (!deleteDocument(documentId)) {
            deleteDocument(copiedId)
            throw IOException("Unable to move item")
        }
        return readDocument(destination, name)
    }

    override fun deleteDocument(documentId: String): Boolean {
        return runCatching {
            DocumentsContract.deleteDocument(resolver, documentUri(documentId))
        }.getOrDefault(false)
    }

    private fun readDocument(uri: Uri, fallbackName: String): SharedDocument {
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
        )
        resolver.query(uri, projection, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idIndex = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIndex = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeIndex = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val sizeIndex = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_SIZE)
                val id = cursor.getString(idIndex) ?: DocumentsContract.getDocumentId(uri)
                val name = cursor.getString(nameIndex) ?: fallbackName
                val mime = cursor.getString(mimeIndex)
                val size = if (cursor.isNull(sizeIndex)) null else cursor.getLong(sizeIndex).takeIf { it >= 0 }
                return SharedDocument(
                    id = id,
                    name = name,
                    isDirectory = mime == DocumentsContract.Document.MIME_TYPE_DIR,
                    sizeBytes = size,
                )
            }
        }
        return SharedDocument(
            id = DocumentsContract.getDocumentId(uri),
            name = fallbackName,
            isDirectory = false,
            sizeBytes = null,
        )
    }

    fun displayName(documentId: String): String {
        val uri = documentUri(documentId)
        val cursor = resolver.query(
            uri,
            arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null,
            null,
            null,
        ) ?: throw IOException("Unable to read selected folder")
        cursor.use {
            if (!it.moveToFirst()) throw IOException("Unable to read selected folder")
            return it.getString(0) ?: throw IOException("Unable to read selected folder")
        }
    }

    private fun documentUri(documentId: String): Uri =
        DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId)

    private fun documentIdFromUri(uri: Uri): String = DocumentsContract.getDocumentId(uri)
}
