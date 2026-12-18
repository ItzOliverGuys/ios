package com.tml.pockethoster.ui.screens

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.VideoFile
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tml.pockethoster.R
import com.tml.pockethoster.data.ExportFolder
import com.tml.pockethoster.data.SearchResult
import com.tml.pockethoster.data.SharedDocument
import com.tml.pockethoster.data.SharedStorageManager
import com.tml.pockethoster.data.SharedStorageRepository
import com.tml.pockethoster.data.TreeExportFolder
import com.tml.pockethoster.data.TreeImportSource
import com.tml.pockethoster.data.UriImportSource
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.ui.components.EmptyState
import com.tml.pockethoster.ui.components.GridBackground
import com.tml.pockethoster.ui.components.ScreenHeader
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The single sheet or dialog shown by the Files screen; only one can be open at a time. */
private sealed interface FilesOverlay {
    data object Add : FilesOverlay
    data class NameInput(val mode: NameSheetMode, val initialName: String) : FilesOverlay
    data class MoveTo(val sources: List<List<String>>) : FilesOverlay
    data class ConfirmDelete(val paths: List<List<String>>) : FilesOverlay
}

private enum class ClipboardMode { Copy, Cut }

private data class FilesClipboard(
    val mode: ClipboardMode,
    val paths: List<List<String>>,
)

private val pathSaver = listSaver<List<String>, String>(save = { it }, restore = { it })

@Composable
fun FilesScreen(
    storageManager: SharedStorageManager,
    servers: List<ServerConfig>?,
    onStorageChanged: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val resolver = context.contentResolver
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var path by rememberSaveable(stateSaver = pathSaver) { mutableStateOf(emptyList<String>()) }
    var hasAccess by remember { mutableStateOf(storageManager.repositoryOrNull() != null) }
    var entries by remember { mutableStateOf<List<SharedDocument>>(emptyList()) }
    var loading by remember { mutableStateOf(hasAccess) }
    var loadFailed by remember { mutableStateOf(false) }
    var attachFailed by remember { mutableStateOf(false) }
    var refreshKey by remember { mutableStateOf(0) }

    var query by rememberSaveable { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<SearchResult>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }

    var selection by rememberSaveable(stateSaver = pathSaver) { mutableStateOf(emptyList<String>()) }
    var clipboard by remember { mutableStateOf<FilesClipboard?>(null) }
    var overlay by remember { mutableStateOf<FilesOverlay?>(null) }
    var sheetBusy by remember { mutableStateOf(false) }
    var sheetError by remember { mutableStateOf<String?>(null) }
    var busyMessage by remember { mutableStateOf<String?>(null) }
    var busyProgress by remember { mutableStateOf<Float?>(null) }
    var pendingExport by remember { mutableStateOf<List<List<String>>>(emptyList()) }

    val serverNames = remember(servers) { servers.orEmpty().associate { it.id to it.name } }
    fun segmentLabel(index: Int, segment: String): String =
        if (index == 1 && path.firstOrNull() == SharedStorageRepository.SERVERS_DIR_NAME) {
            serverNames[segment] ?: segment
        } else {
            segment
        }

    fun navigateTo(newPath: List<String>) {
        path = newPath
        selection = emptyList()
    }

    fun openOverlay(next: FilesOverlay) {
        if (overlay != null || busyMessage != null) return
        sheetError = null
        sheetBusy = false
        overlay = next
    }

    fun errorText(error: Throwable): String = when (error) {
        is SecurityException -> context.getString(R.string.files_permission_denied)
        else -> error.message?.takeIf { it.isNotBlank() }
            ?: context.getString(R.string.files_operation_error)
    }

    fun refreshAccess() {
        if (storageManager.repositoryOrNull() != null) {
            hasAccess = true
            attachFailed = false
            navigateTo(emptyList())
            refreshKey += 1
            onStorageChanged()
        } else {
            attachFailed = true
        }
    }

    /** Runs [block] off the main thread with progress, feedback and a refresh afterwards. */
    fun runOperation(
        progressText: String,
        successText: (Any?) -> String,
        block: (SharedStorageRepository) -> Any?,
    ) {
        if (busyMessage != null) return
        val repository = storageManager.repositoryOrNull()
        if (repository == null) {
            hasAccess = false
            scope.launch { snackbarHostState.showSnackbar(context.getString(R.string.files_permission_denied)) }
            return
        }
        busyMessage = progressText
        busyProgress = null
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { block(repository) } }
            busyMessage = null
            busyProgress = null
            refreshKey += 1
            result
                .onSuccess { snackbarHostState.showSnackbar(successText(it)) }
                .onFailure {
                    if (it is SecurityException && storageManager.repositoryOrNull() == null) hasAccess = false
                    snackbarHostState.showSnackbar(errorText(it))
                }
        }
    }

    val allFilesAccessLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { refreshAccess() }

    val legacyPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { refreshAccess() }

    val storageTreeLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri != null) {
            if (storageManager.attachTree(uri)) refreshAccess() else attachFailed = true
        }
    }

    val importFilesLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        val target = path
        val sources = uris.map { UriImportSource(resolver, it) }
        runOperation(
            progressText = context.getString(R.string.files_progress),
            successText = { context.getString(R.string.files_imported, (it as? Int) ?: 0) },
        ) { repository ->
            repository.importItems(sources, target) { done, total ->
                busyMessage = context.getString(R.string.files_importing, done, total)
                busyProgress = if (total > 0) done.toFloat() / total else null
            }.size
        }
    }

    val importFolderLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val target = path
        runOperation(
            progressText = context.getString(R.string.files_progress),
            successText = { context.getString(R.string.files_imported, (it as? Int) ?: 0) },
        ) { repository ->
            val source = TreeImportSource.fromTree(resolver, uri)
            var count = 0
            repository.importItems(listOf(source), target) { done, total ->
                count = total
                busyMessage = context.getString(R.string.files_importing, done, total)
                busyProgress = if (total > 0) done.toFloat() / total else null
            }
            count
        }
    }

    val exportFileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        val paths = pendingExport
        pendingExport = emptyList()
        if (uri == null || paths.size != 1) return@rememberLauncherForActivityResult
        runOperation(
            progressText = context.getString(R.string.files_progress),
            successText = { context.getString(R.string.files_export_done) },
        ) { repository ->
            val output = resolver.openOutputStream(uri, "wt")
                ?: throw IOException(context.getString(R.string.files_export_error))
            output.use { repository.exportFile(paths.single(), it) }
        }
    }

    val exportTreeLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        val paths = pendingExport
        pendingExport = emptyList()
        if (uri == null || paths.isEmpty()) return@rememberLauncherForActivityResult
        runOperation(
            progressText = context.getString(R.string.files_progress),
            successText = { context.getString(R.string.files_export_done) },
        ) { repository ->
            val destination: ExportFolder = TreeExportFolder.fromTree(resolver, uri)
            repository.exportItems(paths, destination)
        }
    }

    fun requestStorageAccess() {
        attachFailed = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val intent = Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:${context.packageName}"),
            )
            try {
                allFilesAccessLauncher.launch(intent)
            } catch (_: ActivityNotFoundException) {
                allFilesAccessLauncher.launch(
                    Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
                )
            }
        } else {
            legacyPermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    }

    fun chooseStorage() {
        attachFailed = false
        val initial = runCatching {
            DocumentsContract.buildDocumentUri(
                "com.android.externalstorage.documents",
                "primary:",
            )
        }.getOrNull()
        storageTreeLauncher.launch(initial)
    }

    fun launchSafely(launch: () -> Unit) {
        try {
            launch()
        } catch (_: ActivityNotFoundException) {
            scope.launch { snackbarHostState.showSnackbar(context.getString(R.string.files_picker_unavailable)) }
        }
    }

    LaunchedEffect(path, hasAccess, refreshKey) {
        if (!hasAccess) {
            loading = false
            entries = emptyList()
            loadFailed = false
            return@LaunchedEffect
        }
        val repository = storageManager.repositoryOrNull()
        if (repository == null) {
            hasAccess = false
            loading = false
            entries = emptyList()
            loadFailed = false
            return@LaunchedEffect
        }
        if (entries.isEmpty()) loading = true
        loadFailed = false
        val result = withContext(Dispatchers.IO) {
            runCatching {
                repository.ensureBaseDirectories()
                repository.listDirectory(path)
            }
        }
        loading = false
        result.onSuccess { loaded ->
            entries = loaded
            val names = loaded.map { it.name }.toSet()
            selection = selection.filter { it in names }
        }.onFailure {
            entries = emptyList()
            selection = emptyList()
            loadFailed = true
            if (storageManager.repositoryOrNull() == null) hasAccess = false
        }
    }

    LaunchedEffect(query, path, hasAccess, refreshKey) {
        val trimmed = query.trim()
        if (!hasAccess || trimmed.isEmpty()) {
            searchResults = emptyList()
            searching = false
            return@LaunchedEffect
        }
        searching = true
        delay(250)
        val repository = storageManager.repositoryOrNull()
        val result = withContext(Dispatchers.IO) {
            runCatching { repository?.search(path, trimmed).orEmpty() }
        }
        searching = false
        searchResults = result.getOrDefault(emptyList())
    }

    // Back: close selection first, then search, then go up one folder. Sheets handle their own back.
    BackHandler(enabled = path.isNotEmpty() && selection.isEmpty() && query.isEmpty()) {
        navigateTo(path.dropLast(1))
    }
    BackHandler(enabled = query.isNotEmpty() && selection.isEmpty()) { query = "" }
    BackHandler(enabled = selection.isNotEmpty()) { selection = emptyList() }

    val selectedPaths = selection.map { path + it }
    val selectedDocuments = entries.filter { it.name in selection }
    val anyProtected = selectedPaths.any { SharedStorageRepository.isProtectedPath(it) }
    val canRemove = selectedDocuments.isNotEmpty() && !anyProtected && selectedDocuments.all { it.canDelete }
    val canCreateHere = SharedStorageRepository.canCreateIn(path)
    val busy = busyMessage != null
    val addTargetName = when {
        path.size >= 2 && path.first() == SharedStorageRepository.SERVERS_DIR_NAME -> segmentLabel(1, path[1])
        path.isEmpty() -> SharedStorageRepository.APP_DIR_NAME
        else -> path.last()
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        GridBackground(modifier = Modifier.matchParentSize())
        Column(
            modifier = Modifier
                .widthIn(max = 680.dp)
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            if (selection.isNotEmpty()) {
                SelectionHeader(
                    count = selection.size,
                    allSelected = selection.size == entries.size,
                    onClear = { selection = emptyList() },
                    onSelectAll = { selection = entries.map { it.name } },
                )
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (path.isNotEmpty()) {
                        IconButton(onClick = { navigateTo(path.dropLast(1)) }) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.files_up),
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        ScreenHeader(
                            title = stringResource(R.string.files_title),
                            subtitle = stringResource(R.string.files_subtitle),
                        )
                    }
                    if (hasAccess) {
                        IconButton(onClick = { refreshKey += 1 }, enabled = !busy) {
                            Icon(
                                imageVector = Icons.Outlined.Refresh,
                                contentDescription = stringResource(R.string.files_refresh),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            if (!hasAccess) {
                StorageAccessPrompt(
                    attachFailed = attachFailed,
                    onGrantAccess = { requestStorageAccess() },
                    onChooseStorage = { chooseStorage() },
                    modifier = Modifier.weight(1f),
                )
            } else {
                FilesSearchBar(
                    query = query,
                    onQueryChange = {
                        query = it
                        if (it.isNotEmpty()) selection = emptyList()
                    },
                )
                Spacer(modifier = Modifier.height(8.dp))
                Breadcrumbs(
                    segments = path.mapIndexed { index, segment -> segmentLabel(index, segment) },
                    onNavigate = { depth -> navigateTo(path.take(depth)) },
                )
                busyMessage?.let { message ->
                    Spacer(modifier = Modifier.height(8.dp))
                    OperationProgress(message = message, progress = busyProgress)
                }
                Spacer(modifier = Modifier.height(10.dp))
                Box(modifier = Modifier.weight(1f)) {
                    when {
                        query.isNotBlank() -> SearchResultsList(
                            results = searchResults,
                            searching = searching,
                            nameLabel = { result ->
                                val p = result.path
                                if (p.size == 2 && p.first() == SharedStorageRepository.SERVERS_DIR_NAME) {
                                    serverNames[p[1]] ?: p[1]
                                } else {
                                    p.last()
                                }
                            },
                            fullPathLabel = { result ->
                                result.path.dropLast(1).mapIndexed { index, segment ->
                                    if (index == 1 && result.path.first() == SharedStorageRepository.SERVERS_DIR_NAME) {
                                        serverNames[segment] ?: segment
                                    } else {
                                        segment
                                    }
                                }.joinToString(" / ").ifEmpty { SharedStorageRepository.APP_DIR_NAME }
                            },
                            onOpen = { result ->
                                query = ""
                                if (result.document.isDirectory) {
                                    navigateTo(result.path)
                                } else {
                                    navigateTo(result.path.dropLast(1))
                                    selection = listOf(result.path.last())
                                }
                            },
                        )
                        loading -> FilesLoading(modifier = Modifier.fillMaxSize())
                        loadFailed -> FilesLoadFailed(
                            onRetry = { refreshKey += 1 },
                            onChooseStorage = { chooseStorage() },
                            modifier = Modifier.fillMaxSize(),
                        )
                        entries.isEmpty() -> EmptyState(
                            icon = Icons.Outlined.Folder,
                            title = stringResource(R.string.files_empty_title),
                            description = stringResource(R.string.files_empty_description),
                            modifier = Modifier.fillMaxSize(),
                        )
                        else -> LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(bottom = 88.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(entries, key = { it.id }) { entry ->
                                val selected = entry.name in selection
                                FileRow(
                                    entry = entry,
                                    label = segmentLabel(path.size, entry.name),
                                    selected = selected,
                                    selectionMode = selection.isNotEmpty(),
                                    onClick = {
                                        when {
                                            busy -> Unit
                                            selection.isNotEmpty() -> selection = if (selected) {
                                                selection - entry.name
                                            } else {
                                                selection + entry.name
                                            }
                                            entry.isDirectory -> navigateTo(path + entry.name)
                                            else -> selection = listOf(entry.name)
                                        }
                                    },
                                    onLongClick = {
                                        if (!busy) {
                                            selection = if (selected) selection - entry.name else selection + entry.name
                                        }
                                    },
                                )
                            }
                        }
                    }
                    if (selection.isEmpty() && clipboard == null && query.isBlank() && canCreateHere && !loadFailed) {
                        FloatingActionButton(
                            onClick = { openOverlay(FilesOverlay.Add) },
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(bottom = 8.dp),
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                            shape = RoundedCornerShape(18.dp),
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.files_add))
                        }
                    }
                }
                val currentClipboard = clipboard
                if (selection.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    SelectionToolbar(
                        enabled = !busy,
                        actions = buildList {
                            add(ToolbarAction(Icons.Outlined.ContentCopy, R.string.files_action_copy) {
                                clipboard = FilesClipboard(ClipboardMode.Copy, selectedPaths)
                                selection = emptyList()
                            })
                            if (canRemove) {
                                add(ToolbarAction(Icons.Outlined.ContentCut, R.string.files_action_cut) {
                                    clipboard = FilesClipboard(ClipboardMode.Cut, selectedPaths)
                                    selection = emptyList()
                                })
                                add(ToolbarAction(Icons.AutoMirrored.Outlined.DriveFileMove, R.string.files_action_move) {
                                    openOverlay(FilesOverlay.MoveTo(selectedPaths))
                                })
                            }
                            if (canCreateHere) {
                                add(ToolbarAction(Icons.Outlined.FolderZip, R.string.files_action_zip) {
                                    val sources = selectedPaths
                                    runOperation(
                                        progressText = context.getString(R.string.files_progress),
                                        successText = { context.getString(R.string.files_zip_done) },
                                    ) { repository -> repository.zipItems(sources, path) }
                                    selection = emptyList()
                                })
                            }
                            add(ToolbarAction(Icons.Outlined.FileUpload, R.string.files_action_export) {
                                val single = selectedDocuments.singleOrNull()
                                pendingExport = selectedPaths
                                if (single != null && !single.isDirectory) {
                                    launchSafely { exportFileLauncher.launch(single.name) }
                                } else {
                                    launchSafely { exportTreeLauncher.launch(null) }
                                }
                            })
                            val single = selectedDocuments.singleOrNull()
                            if (single != null && single.canRename && !anyProtected) {
                                add(ToolbarAction(Icons.Outlined.DriveFileRenameOutline, R.string.files_action_rename) {
                                    openOverlay(FilesOverlay.NameInput(NameSheetMode.Rename, single.name))
                                })
                            }
                            if (canRemove) {
                                add(ToolbarAction(Icons.Outlined.Delete, R.string.files_action_delete, destructive = true) {
                                    openOverlay(FilesOverlay.ConfirmDelete(selectedPaths))
                                })
                            }
                        },
                    )
                } else if (currentClipboard != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    ClipboardBar(
                        clipboard = currentClipboard,
                        canPaste = canCreateHere && !busy && !loadFailed,
                        onPaste = {
                            val target = path
                            val pending = currentClipboard
                            runOperation(
                                progressText = context.getString(R.string.files_progress),
                                successText = {
                                    context.getString(
                                        if (pending.mode == ClipboardMode.Copy) R.string.files_copied else R.string.files_moved,
                                    )
                                },
                            ) { repository ->
                                if (pending.mode == ClipboardMode.Copy) {
                                    repository.copyItems(pending.paths, target)
                                } else {
                                    repository.moveItems(pending.paths, target)
                                }
                            }
                            clipboard = null
                        },
                        onCancel = { clipboard = null },
                    )
                }
            }
        }
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 72.dp),
        )
    }

    when (val current = overlay) {
        null -> Unit
        FilesOverlay.Add -> AddToServerSheet(
            targetName = addTargetName,
            onImportFiles = {
                overlay = null
                launchSafely { importFilesLauncher.launch(arrayOf("*/*")) }
            },
            onImportFolder = {
                overlay = null
                launchSafely { importFolderLauncher.launch(null) }
            },
            onNewFolder = {
                overlay = null
                openOverlay(FilesOverlay.NameInput(NameSheetMode.NewFolder, ""))
            },
            onNewTextFile = {
                overlay = null
                openOverlay(FilesOverlay.NameInput(NameSheetMode.NewTextFile, ""))
            },
            onDismiss = { overlay = null },
        )
        is FilesOverlay.NameInput -> NameInputSheet(
            mode = current.mode,
            initialName = current.initialName,
            busy = sheetBusy,
            error = sheetError,
            onConfirm = { name ->
                val repository = storageManager.repositoryOrNull()
                if (repository == null) {
                    sheetError = context.getString(R.string.files_permission_denied)
                    return@NameInputSheet
                }
                val target = path
                sheetBusy = true
                sheetError = null
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        runCatching {
                            when (current.mode) {
                                NameSheetMode.NewFolder -> repository.createDirectory(target, name)
                                NameSheetMode.NewTextFile -> repository.createTextFile(target, name)
                                NameSheetMode.Rename -> repository.renameItem(target + current.initialName, name)
                            }
                        }
                    }
                    sheetBusy = false
                    result.onSuccess {
                        overlay = null
                        selection = emptyList()
                        refreshKey += 1
                        snackbarHostState.showSnackbar(
                            context.getString(
                                when (current.mode) {
                                    NameSheetMode.NewFolder -> R.string.files_folder_created
                                    NameSheetMode.NewTextFile -> R.string.files_file_created
                                    NameSheetMode.Rename -> R.string.files_renamed
                                },
                            ),
                        )
                    }.onFailure { sheetError = errorText(it) }
                }
            },
            onDismiss = { overlay = null },
        )
        is FilesOverlay.MoveTo -> MoveDestinationSheet(
            repositoryProvider = { storageManager.repositoryOrNull() },
            startPath = path,
            sourcePaths = current.sources,
            segmentLabel = { index, segment ->
                if (index == 1) serverNames[segment] ?: segment else segment
            },
            onMove = { destination ->
                overlay = null
                selection = emptyList()
                runOperation(
                    progressText = context.getString(R.string.files_progress),
                    successText = { context.getString(R.string.files_moved) },
                ) { repository -> repository.moveItems(current.sources, destination) }
            },
            onDismiss = { overlay = null },
        )
        is FilesOverlay.ConfirmDelete -> DeleteConfirmDialog(
            count = current.paths.size,
            onConfirm = {
                overlay = null
                selection = emptyList()
                runOperation(
                    progressText = context.getString(R.string.files_progress),
                    successText = { context.getString(R.string.files_deleted) },
                ) { repository -> repository.deleteItems(current.paths) }
            },
            onDismiss = { overlay = null },
        )
    }
}

private class ToolbarAction(
    val icon: ImageVector,
    val label: Int,
    val destructive: Boolean = false,
    val onClick: () -> Unit,
)

@Composable
private fun SelectionHeader(
    count: Int,
    allSelected: Boolean,
    onClear: () -> Unit,
    onSelectAll: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onClear) {
            Icon(
                imageVector = Icons.Outlined.Close,
                contentDescription = stringResource(R.string.files_clear_selection),
            )
        }
        Text(
            text = stringResource(R.string.files_selection_count, count),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        if (!allSelected) {
            TextButton(onClick = onSelectAll) {
                Icon(Icons.Outlined.SelectAll, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(stringResource(R.string.files_select_all))
            }
        } else {
            TextButton(onClick = onClear) {
                Text(stringResource(R.string.files_clear_selection))
            }
        }
    }
}

@Composable
private fun FilesSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        shape = RoundedCornerShape(16.dp),
        placeholder = { Text(stringResource(R.string.files_search_placeholder)) },
        leadingIcon = {
            Icon(
                imageVector = Icons.Outlined.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = stringResource(R.string.files_search_clear),
                    )
                }
            }
        },
        colors = OutlinedTextFieldDefaults.colors(
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
            focusedBorderColor = MaterialTheme.colorScheme.primary,
        ),
    )
}

@Composable
private fun Breadcrumbs(
    segments: List<String>,
    onNavigate: (depth: Int) -> Unit,
) {
    val scrollState = rememberScrollState()
    LaunchedEffect(segments) { scrollState.animateScrollTo(scrollState.maxValue) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(scrollState),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val all = listOf(SharedStorageRepository.APP_DIR_NAME) + segments
        all.forEachIndexed { index, label ->
            val current = index == all.lastIndex
            Surface(
                onClick = { onNavigate(index) },
                enabled = !current,
                shape = RoundedCornerShape(10.dp),
                color = if (current) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                } else {
                    MaterialTheme.colorScheme.surfaceContainer
                },
                border = BorderStroke(
                    1.dp,
                    if (current) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f) else MaterialTheme.colorScheme.outlineVariant,
                ),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (index == 0) {
                        Icon(
                            imageVector = Icons.Outlined.Folder,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                    }
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 180.dp),
                    )
                }
            }
            if (!current) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun OperationProgress(message: String, progress: Float?) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = message,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(4.dp))
        if (progress != null) {
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
        } else {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun SelectionToolbar(
    enabled: Boolean,
    actions: List<ToolbarAction>,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 6.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            actions.forEach { action ->
                val tint = when {
                    !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                    action.destructive -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.onSurface
                }
                Surface(
                    onClick = action.onClick,
                    enabled = enabled,
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Column(
                        modifier = Modifier
                            .widthIn(min = 64.dp)
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(
                            imageVector = action.icon,
                            contentDescription = null,
                            tint = if (action.destructive || !enabled) tint else MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp),
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = stringResource(action.label),
                            style = MaterialTheme.typography.labelSmall,
                            color = tint,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ClipboardBar(
    clipboard: FilesClipboard,
    canPaste: Boolean,
    onPaste: () -> Unit,
    onCancel: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
    ) {
        Row(
            modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = if (clipboard.mode == ClipboardMode.Copy) Icons.Outlined.ContentCopy else Icons.Outlined.ContentCut,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(
                        if (clipboard.mode == ClipboardMode.Copy) R.string.files_clipboard_copy else R.string.files_clipboard_cut,
                        clipboard.paths.size,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(R.string.files_clipboard_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = onCancel) {
                Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.files_cancel))
            }
            Button(onClick = onPaste, enabled = canPaste) {
                Icon(Icons.Outlined.ContentPaste, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(stringResource(R.string.files_paste_here))
            }
        }
    }
}

@Composable
private fun SearchResultsList(
    results: List<SearchResult>,
    searching: Boolean,
    nameLabel: (SearchResult) -> String,
    fullPathLabel: (SearchResult) -> String,
    onOpen: (SearchResult) -> Unit,
) {
    when {
        searching && results.isEmpty() -> FilesLoading(modifier = Modifier.fillMaxSize())
        results.isEmpty() -> EmptyState(
            icon = Icons.Outlined.Search,
            title = stringResource(R.string.files_no_results),
            description = stringResource(R.string.files_no_results_description),
            modifier = Modifier.fillMaxSize(),
        )
        else -> LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Text(
                    text = stringResource(R.string.files_search_results, results.size),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            items(results, key = { it.path.joinToString("/") }) { result ->
                FileRow(
                    entry = result.document,
                    label = nameLabel(result),
                    detailOverride = stringResource(R.string.files_search_in, fullPathLabel(result)),
                    selected = false,
                    selectionMode = false,
                    onClick = { onOpen(result) },
                    onLongClick = null,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileRow(
    entry: SharedDocument,
    label: String,
    selected: Boolean,
    selectionMode: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    detailOverride: String? = null,
) {
    val primary = MaterialTheme.colorScheme.primary
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        shape = RoundedCornerShape(18.dp),
        color = if (selected) primary.copy(alpha = 0.10f) else MaterialTheme.colorScheme.surfaceContainerHigh,
        border = if (selected) {
            BorderStroke(2.dp, primary)
        } else {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                modifier = Modifier.size(40.dp),
                shape = RoundedCornerShape(12.dp),
                color = if (entry.isDirectory || selected) {
                    primary.copy(alpha = 0.14f)
                } else {
                    MaterialTheme.colorScheme.surfaceVariant
                },
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = fileIcon(entry),
                        contentDescription = null,
                        modifier = Modifier.size(22.dp),
                        tint = if (entry.isDirectory || selected) primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val detail = detailOverride ?: when {
                    entry.isDirectory -> stringResource(R.string.files_folder_label)
                    entry.sizeBytes != null -> formatFileSize(entry.sizeBytes)
                    else -> null
                }
                if (detail != null) {
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            when {
                selectionMode -> Icon(
                    imageVector = if (selected) Icons.Filled.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                    contentDescription = if (selected) stringResource(R.string.files_selected_item) else null,
                    tint = if (selected) primary else MaterialTheme.colorScheme.outline,
                )
                entry.isDirectory -> Icon(
                    imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private fun fileIcon(entry: SharedDocument): ImageVector {
    if (entry.isDirectory) return Icons.Outlined.Folder
    return when (entry.name.substringAfterLast('.', "").lowercase(Locale.US)) {
        "txt", "log", "md" -> Icons.Outlined.Description
        "json", "properties", "cfg", "ini", "toml", "yml", "yaml", "xml", "conf" -> Icons.Outlined.Settings
        "zip", "rar", "7z", "gz", "tar" -> Icons.Outlined.FolderZip
        "png", "jpg", "jpeg", "gif", "webp", "bmp" -> Icons.Outlined.Image
        "mp3", "ogg", "wav", "flac", "m4a" -> Icons.Outlined.AudioFile
        "mp4", "mkv", "webm", "mov" -> Icons.Outlined.VideoFile
        "cs", "kt", "java", "lua", "js", "sh", "py" -> Icons.Outlined.Code
        "wld", "twld" -> Icons.Outlined.Public
        "tmod", "dll" -> Icons.Outlined.Extension
        else -> Icons.AutoMirrored.Outlined.InsertDriveFile
    }
}

@Composable
private fun StorageAccessPrompt(
    attachFailed: Boolean,
    onGrantAccess: () -> Unit,
    onChooseStorage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = Icons.Outlined.Folder,
            contentDescription = null,
            modifier = Modifier.size(64.dp),
            tint = MaterialTheme.colorScheme.primary,
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.files_storage_access_title),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.files_storage_access_description),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (attachFailed) {
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = stringResource(R.string.files_storage_attach_failed),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
            )
        }
        Spacer(modifier = Modifier.height(20.dp))
        Button(onClick = onGrantAccess) {
            Text(stringResource(R.string.files_grant_storage_access))
        }
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedButton(onClick = onChooseStorage) {
            Text(stringResource(R.string.files_choose_storage))
        }
    }
}

@Composable
private fun FilesLoading(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(28.dp),
            strokeWidth = 3.dp,
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = stringResource(R.string.files_loading),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun FilesLoadFailed(
    onRetry: () -> Unit,
    onChooseStorage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = Icons.Outlined.ErrorOutline,
            contentDescription = null,
            modifier = Modifier.size(48.dp),
            tint = MaterialTheme.colorScheme.error,
        )
        Spacer(modifier = Modifier.height(14.dp))
        Text(
            text = stringResource(R.string.files_load_failed_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = stringResource(R.string.files_load_failed_description),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(18.dp))
        Button(onClick = onRetry) {
            Text(stringResource(R.string.files_retry))
        }
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedButton(onClick = onChooseStorage) {
            Text(stringResource(R.string.files_choose_storage))
        }
    }
}

private fun formatFileSize(bytes: Long): String {
    val kb = 1024.0
    val mb = kb * 1024.0
    val gb = mb * 1024.0
    return when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / kb)
        bytes < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / mb)
        else -> String.format(Locale.US, "%.1f GB", bytes / gb)
    }
}
