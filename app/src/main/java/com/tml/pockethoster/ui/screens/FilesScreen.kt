package com.tml.pockethoster.ui.screens

import android.content.ActivityNotFoundException
import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import com.tml.pockethoster.ui.components.LocalTabVisible
import com.tml.pockethoster.ui.components.ToolHeading
import com.tml.pockethoster.ui.components.CoverArt
import com.tml.pockethoster.ui.components.rememberCover
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.DataUsage
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SortByAlpha
import androidx.compose.material.icons.outlined.VideoFile
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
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
import com.tml.pockethoster.data.BatchResult
import com.tml.pockethoster.data.DirectoryEntry
import com.tml.pockethoster.data.ExportFolder
import com.tml.pockethoster.data.FileSortMode
import com.tml.pockethoster.data.SearchResult
import com.tml.pockethoster.data.ServerFiles
import com.tml.pockethoster.data.SharedDocument
import com.tml.pockethoster.data.LegacyMigrationStatus
import com.tml.pockethoster.data.LegacyStorageMigration
import com.tml.pockethoster.data.MigrationReport
import com.tml.pockethoster.data.SharedStorageRepository
import com.tml.pockethoster.data.TextFileKind
import com.tml.pockethoster.data.TextFileRead
import com.tml.pockethoster.data.TextFiles
import com.tml.pockethoster.data.TreeExportFolder
import com.tml.pockethoster.data.TreeImportSource
import com.tml.pockethoster.data.UriImportSource
import com.tml.pockethoster.data.ZipResult
import com.tml.pockethoster.data.describeFailures
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.provider.ServerDocumentsProvider
import com.tml.pockethoster.ui.components.EmptyState
import com.tml.pockethoster.ui.theme.UiTokens
import com.tml.pockethoster.ui.model.icon
import com.tml.pockethoster.ui.model.labelRes
import java.io.IOException
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The single sheet or dialog shown by a server's Files view; only one can be open at a time. */
private sealed interface FilesOverlay {
    data object Add : FilesOverlay
    data class NameInput(val mode: NameSheetMode, val initialName: String) : FilesOverlay
    data class MoveTo(val sources: List<List<String>>) : FilesOverlay
    data class ConfirmDelete(val paths: List<List<String>>) : FilesOverlay
    data class ItemActions(val path: List<String>, val entry: DirectoryEntry) : FilesOverlay
    data class Details(val path: List<String>, val entry: DirectoryEntry) : FilesOverlay
}

private enum class ClipboardMode { Copy, Cut }

/** Copied or cut items. Paths are relative to the server the clipboard belongs to. */
private data class FilesClipboard(
    val mode: ClipboardMode,
    val paths: List<List<String>>,
)

private val pathSaver = listSaver<List<String>, String>(save = { it }, restore = { it })

/**
 * Files tab. Its root lists the user's servers by name; opening one shows that server's own
 * folder as the root of everything (browsing, search, copy, move, import), so the
 * `servers/<id>` layout behind it is never shown or reachable.
 *
 * The files live in private app storage ([storage]); the same files are offered to other apps
 * through the system file picker by the app's document provider, so no folder has to be
 * chosen first.
 */
@Composable
fun FilesScreen(
    storage: SharedStorageRepository,
    migration: LegacyStorageMigration,
    servers: List<ServerConfig>?,
    openServerId: String?,
    onOpenServer: (String?) -> Unit,
    migrationRevision: Int,
    modifier: Modifier = Modifier,
    /** Opens the Steam Workshop browser for a server; offered only for servers that support mods. */
    onOpenWorkshop: (ServerConfig) -> Unit = {},
    /** Changes when files were added elsewhere (e.g. a Workshop install), so the open folder reloads. */
    externalRefresh: Int = 0,
    /** The server that is currently starting, running or stopping, if any; its logs open read-only. */
    runningServerId: String? = null,
) {
    // Preserve an open editor when a Home/Mods shortcut jumps to another server. Explicitly
    // leaving a server drops its navigation state rather than reopening it in an old folder.
    val browsers = rememberSaveableStateHolder()
    // A server that no longer exists (deleted elsewhere) cannot stay open.
    LaunchedEffect(openServerId, servers) {
        val loaded = servers ?: return@LaunchedEffect
        if (openServerId != null && loaded.none { it.id == openServerId }) {
            browsers.removeState(openServerId)
            onOpenServer(null)
        }
    }

    val openServer = openServerId?.let { id -> servers?.firstOrNull { it.id == id } }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        when {
            openServer != null -> browsers.SaveableStateProvider(openServer.id) {
                ServerFilesBrowser(
                    storage = storage,
                    server = openServer,
                    onExit = { browsers.removeState(openServer.id); onOpenServer(null) },
                    onOpenWorkshop = if (openServer.software.supportsMods) {
                        { onOpenWorkshop(openServer) }
                    } else {
                        null
                    },
                    externalRefresh = externalRefresh,
                    serverRunning = runningServerId == openServer.id,
                )
            }
            else -> FilesRoot(
                storage = storage,
                migration = migration,
                servers = servers,
                migrationRevision = migrationRevision,
                onOpenServer = { onOpenServer(it.id) },
            )
        }
    }
}

/**
 * Bumps [onChange] whenever another app changes server files through the system file picker
 * (the document provider notifies its authority). Changes made by this screen itself are
 * announced with [ServerDocumentsProvider.notifyAll] passing this observer, so they do not
 * come back here as a second refresh.
 */
@Composable
private fun rememberProviderObserver(onChange: () -> Unit): ContentObserver {
    val context = LocalContext.current
    val currentOnChange by rememberUpdatedState(onChange)
    val observer = remember {
        object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                currentOnChange()
            }
        }
    }
    DisposableEffect(context) {
        val resolver = context.contentResolver
        runCatching {
            resolver.registerContentObserver(ServerDocumentsProvider.changesUri(context), true, observer)
        }
        onDispose { runCatching { resolver.unregisterContentObserver(observer) } }
    }
    return observer
}

/** Files root: the user's servers, listed by name. */
@Composable
private fun FilesRoot(
    storage: SharedStorageRepository,
    migration: LegacyStorageMigration,
    servers: List<ServerConfig>?,
    migrationRevision: Int,
    onOpenServer: (ServerConfig) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }
    var summaries by remember { mutableStateOf<Map<String, DirectoryEntry>>(emptyMap()) }
    var refreshKey by remember { mutableStateOf(0) }
    var migrationStatus by remember { mutableStateOf<LegacyMigrationStatus?>(null) }
    var migrating by remember { mutableStateOf(false) }
    var migrationError by remember { mutableStateOf<String?>(null) }
    val observer = rememberProviderObserver { refreshKey += 1 }

    LaunchedEffect(servers, refreshKey, migrationRevision) {
        val loaded = servers ?: return@LaunchedEffect
        summaries = withContext(Dispatchers.IO) {
            loaded.mapNotNull { server ->
                runCatching { storage.serverDirectorySummary(server.id) }.getOrNull()
                    ?.let { server.id to it }
            }.toMap()
        }
        migrationStatus = withContext(Dispatchers.IO) { runCatching { migration.status() }.getOrNull() }
    }

    fun runMigration(block: (Set<String>) -> MigrationReport?) {
        if (migrating) return
        val ids = servers.orEmpty().map { it.id }.toSet()
        migrating = true
        migrationError = null
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { block(ids) } }
            migrating = false
            result.onFailure { error ->
                migrationError = when (error) {
                    is SecurityException -> context.getString(R.string.files_permission_denied)
                    else -> error.message?.takeIf { it.isNotBlank() } ?: context.getString(R.string.files_operation_error)
                }
            }
            if (result.getOrNull()?.movedAnything == true) {
                ServerDocumentsProvider.notifyAll(context, observer)
            }
            refreshKey += 1
        }
    }

    // One-time "Import from old location": the user picks the old shared folder; the grant
    // from this pick is used once and not kept.
    val oldFolderLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runMigration { ids -> migration.migrateFromPickedFolder(uri, ids) }
    }

    fun pickOldFolder() {
        migrationError = null
        try {
            oldFolderLauncher.launch(migration.initialPickerUri())
        } catch (_: ActivityNotFoundException) {
            migrationError = context.getString(R.string.files_picker_unavailable)
        }
    }

    BackHandler(enabled = LocalTabVisible.current && query.isNotEmpty()) { query = "" }

    val visible = servers.orEmpty().filter {
        query.isBlank() || it.name.contains(query.trim(), ignoreCase = true)
    }

    Column(
        modifier = Modifier
            .widthIn(max = UiTokens.MaxContentWidth)
            .fillMaxSize()
            .padding(horizontal = UiTokens.ScreenPadding, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ToolHeading(stringResource(R.string.files_title), R.drawable.pixel_files, Modifier.weight(1f),
                when {
                    servers == null -> stringResource(R.string.files_subtitle)
                    query.isNotBlank() -> "${visible.size} of ${servers.size} folders"
                    servers.size == 1 -> "1 server folder"
                    else -> "${servers.size} server folders"
                })
            IconButton(
                onClick = {
                    migrationError = null
                    if (!ServerDocumentsProvider.openInSystemFiles(context)) {
                        migrationError = context.getString(R.string.files_open_in_system_unavailable)
                    }
                },
                modifier = Modifier.size(38.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.FolderOpen,
                    contentDescription = stringResource(R.string.files_open_in_system),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
            }
            IconButton(
                onClick = { refreshKey += 1 },
                modifier = Modifier.size(38.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Refresh,
                    contentDescription = stringResource(R.string.files_refresh),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        MigrationNotice(
            status = migrationStatus,
            migrating = migrating,
            error = migrationError,
            onPick = { pickOldFolder() },
            onRetry = {
                if (migrationStatus?.retryNeedsPick != false) {
                    pickOldFolder()
                } else {
                    runMigration { ids -> migration.migratePersisted(ids) }
                }
            },
            onDismiss = {
                migrationError = null
                scope.launch {
                    withContext(Dispatchers.IO) { runCatching { migration.dismissNotice() } }
                    refreshKey += 1
                }
            },
        )
        Spacer(modifier = Modifier.height(12.dp))
        FilesSearchBar(
            query = query,
            placeholder = stringResource(R.string.files_search_servers_placeholder),
            onQueryChange = { query = it },
        )
        Spacer(modifier = Modifier.height(10.dp))
        when {
            servers == null -> FilesLoading(modifier = Modifier.weight(1f))
            servers.isEmpty() -> EmptyState(
                icon = Icons.Outlined.Folder,
                title = stringResource(R.string.files_no_servers_title),
                description = stringResource(R.string.files_no_servers_description),
                modifier = Modifier.weight(1f),
            )
            visible.isEmpty() -> EmptyState(
                icon = Icons.Outlined.Search,
                title = stringResource(R.string.files_no_results),
                description = stringResource(R.string.files_no_servers_match),
                modifier = Modifier.weight(1f),
            )
            else -> LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(visible, key = { it.id }) { server ->
                    ServerFolderCard(
                        server = server,
                        summary = summaries[server.id],
                        onClick = { onOpenServer(server) },
                    )
                }
            }
        }
    }
}

/**
 * A compact card about moving files from the old shared folder: a request to pick it when the
 * app can no longer read it, or the outcome of the last move. Shows nothing otherwise.
 */
@Composable
private fun MigrationNotice(
    status: LegacyMigrationStatus?,
    migrating: Boolean,
    error: String?,
    onPick: () -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val summary = status?.summary
    val meaningful = summary != null && (
        summary.copiedFiles > 0 || summary.alreadyPresent > 0 || summary.conflicts > 0 ||
            summary.failures > 0 || summary.skippedFolders > 0 || summary.interrupted
        )
    val text: String
    var isProblem = false
    var showPick = false
    var showRetry = false
    when {
        migrating -> text = stringResource(R.string.files_migration_running)
        error != null -> {
            text = stringResource(R.string.files_migration_error, error)
            isProblem = true
            showPick = true
        }
        status?.needsPick == true && !meaningful -> {
            text = stringResource(R.string.files_migration_needs_pick)
            showPick = true
        }
        meaningful && summary != null -> {
            val parts = ArrayList<String>()
            if (summary.failures > 0 || summary.interrupted) {
                isProblem = true
                showRetry = true
                parts += context.resources.getQuantityString(
                    R.plurals.files_migration_partial,
                    summary.failures,
                    summary.copiedFiles,
                    summary.failures,
                    summary.firstFailure ?: context.getString(R.string.files_operation_error),
                )
            } else {
                parts += context.resources.getQuantityString(
                    R.plurals.files_migration_done,
                    summary.copiedFiles + summary.alreadyPresent,
                    summary.copiedFiles + summary.alreadyPresent,
                )
            }
            if (summary.conflicts > 0) {
                parts += context.resources.getQuantityString(
                    R.plurals.files_migration_conflicts,
                    summary.conflicts,
                    summary.conflicts,
                )
            }
            if (summary.skippedFolders > 0) {
                parts += context.resources.getQuantityString(
                    R.plurals.files_migration_skipped,
                    summary.skippedFolders,
                    summary.skippedFolders,
                )
            }
            parts += context.getString(R.string.files_migration_originals_kept)
            text = parts.joinToString(" ")
        }
        else -> return
    }
    Spacer(modifier = Modifier.height(10.dp))
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(
            1.dp,
            if (isProblem) MaterialTheme.colorScheme.error.copy(alpha = 0.6f) else MaterialTheme.colorScheme.outlineVariant,
        ),
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (migrating) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Icon(
                        imageVector = if (isProblem) Icons.Outlined.ErrorOutline else Icons.AutoMirrored.Outlined.DriveFileMove,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                        tint = if (isProblem) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = text,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            if (!migrating) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.files_migration_dismiss)) }
                    if (showRetry) {
                        TextButton(onClick = onRetry) { Text(stringResource(R.string.files_retry)) }
                    }
                    if (showPick) {
                        TextButton(onClick = onPick) { Text(stringResource(R.string.files_import_old_location)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ServerFolderCard(
    server: ServerConfig,
    summary: DirectoryEntry?,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    val primary = MaterialTheme.colorScheme.primary
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(shape = RoundedCornerShape(10.dp)) {
                CoverArt(rememberCover(server.id), Modifier.size(width = 68.dp, height = 46.dp), play = false)
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = server.name,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val detail = summary?.let { folderDetail(context, it.childCount, it.document.lastModified) }
                    ?: stringResource(server.software.labelRes())
                Text(
                    text = detail,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                contentDescription = null,
                tint = primary.copy(alpha = 0.8f),
            )
        }
    }
}

/** One server's files. The server's folder is the root; nothing above it is reachable. */
@Composable
private fun ServerFilesBrowser(
    storage: SharedStorageRepository,
    server: ServerConfig,
    onExit: () -> Unit,
    onOpenWorkshop: (() -> Unit)?,
    externalRefresh: Int,
    serverRunning: Boolean = false,
) {
    val context = LocalContext.current
    val resolver = context.contentResolver
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    // Server-relative path: empty is the server's own folder.
    var path by rememberSaveable(stateSaver = pathSaver) { mutableStateOf(emptyList<String>()) }
    var entries by remember { mutableStateOf<List<DirectoryEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var loadFailed by remember { mutableStateOf(false) }
    var refreshKey by remember { mutableStateOf(0) }
    var sortMode by rememberSaveable { mutableStateOf(FileSortMode.Name) }
    // Compact list view (FilesCompactView.kt), kept across launches.
    var compactView by remember { mutableStateOf(FilesViewPreference.isCompact(context)) }

    var query by rememberSaveable { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<SearchResult>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }

    var selectionMode by rememberSaveable { mutableStateOf(false) }
    var selection by rememberSaveable(stateSaver = pathSaver) { mutableStateOf(emptyList<String>()) }
    var clipboard by remember { mutableStateOf<FilesClipboard?>(null) }
    var overlay by remember { mutableStateOf<FilesOverlay?>(null) }
    var sheetBusy by remember { mutableStateOf(false) }
    var sheetError by remember { mutableStateOf<String?>(null) }
    var busyMessage by remember { mutableStateOf<String?>(null) }
    var busyProgress by remember { mutableStateOf<Float?>(null) }
    var pendingExport by remember { mutableStateOf<List<List<String>>>(emptyList()) }
    // The file open in the text editor, as its server-relative path joined with '/' ("" = none).
    // Segments never contain '/', so the join is reversible.
    var editorPathKey by rememberSaveable { mutableStateOf("") }
    val editorPath = editorPathKey.takeIf { it.isNotEmpty() }?.split('/')

    val serverFiles = remember(storage, server.id) { ServerFiles(storage, server.id) }

    fun filesOrNull(): ServerFiles? = serverFiles

    // Another app changed files through the system picker: show the change.
    val observer = rememberProviderObserver { refreshKey += 1 }

    /** Reloads this view and tells the system picker (and apps watching it) about our change. */
    fun changed() {
        refreshKey += 1
        ServerDocumentsProvider.notifyAll(context, observer)
    }

    fun clearSelection() {
        selection = emptyList()
        selectionMode = false
    }

    fun navigateTo(newPath: List<String>) {
        path = newPath
        clearSelection()
    }

    fun goUp() {
        if (busyMessage != null || sheetBusy) return
        val parent = ServerFiles.parentOf(path)
        if (parent == null) onExit() else navigateTo(parent)
    }

    fun openOverlay(next: FilesOverlay) {
        if (overlay != null || busyMessage != null) return
        sheetError = null
        sheetBusy = false
        overlay = next
    }

    /** Closes the current sheet and opens [next] in its place, so two never show together. */
    fun replaceOverlay(next: FilesOverlay) {
        overlay = null
        openOverlay(next)
    }

    fun errorText(error: Throwable): String = when (error) {
        is SecurityException -> context.getString(R.string.files_permission_denied)
        else -> error.message?.takeIf { it.isNotBlank() }
            ?: context.getString(R.string.files_operation_error)
    }

    /**
     * Snackbar text for a multi-item result: the plain success text when every item worked,
     * "Copied 3 of 5 items. 2 failed: …" when some did, and the failures when none did.
     */
    fun batchText(outcome: BatchResult<*>, success: String, partialRes: Int, failedRes: Int): String {
        val details = describeFailures(outcome.failed)
        return when {
            outcome.isComplete -> success
            outcome.allFailed -> context.getString(failedRes, details)
            else -> context.getString(partialRes, outcome.succeeded.size, outcome.total, outcome.failed.size, details)
        }
    }

    /** Runs [block] off the main thread with progress, feedback and a refresh afterwards. */
    fun runOperation(
        successText: (Any?) -> String,
        block: (ServerFiles) -> Any?,
    ) {
        if (busyMessage != null) return
        val files = filesOrNull() ?: return
        busyMessage = context.getString(R.string.files_progress)
        busyProgress = null
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { block(files) } }
            busyMessage = null
            busyProgress = null
            changed()
            result
                .onSuccess {
                    val outcome = when (it) {
                        is BatchResult<*> -> it
                        is ZipResult -> it.items
                        else -> null
                    }
                    snackbarHostState.showSnackbar(
                        message = successText(it),
                        duration = if (outcome?.isComplete == false) SnackbarDuration.Long else SnackbarDuration.Short,
                    )
                }
                .onFailure {
                    snackbarHostState.showSnackbar(errorText(it))
                }
        }
    }

    fun launchSafely(launch: () -> Unit) {
        try {
            launch()
        } catch (_: ActivityNotFoundException) {
            scope.launch { snackbarHostState.showSnackbar(context.getString(R.string.files_picker_unavailable)) }
        }
    }

    /**
     * Opens a tapped file: known text formats (and small extensionless UTF-8 files) open in the
     * text editor; anything else gets a short message. The actions sheet only opens from ⋮.
     */
    fun openFile(filePath: List<String>, document: SharedDocument) {
        if (document.isDirectory || filePath.isEmpty()) return
        val files = filesOrNull() ?: return
        fun cantOpen() {
            scope.launch { snackbarHostState.showSnackbar(context.getString(R.string.files_cant_open_type)) }
        }
        fun open() {
            overlay = null
            clearSelection()
            editorPathKey = filePath.joinToString("/")
        }
        when (TextFiles.kindOf(document.name)) {
            TextFileKind.Binary -> cantOpen()
            TextFileKind.Text -> if (TextFiles.fitsEditor(document.sizeBytes)) {
                open()
            } else {
                scope.launch {
                    snackbarHostState.showSnackbar(
                        context.getString(
                            R.string.files_too_large_to_edit,
                            document.name,
                            formatFileSize(TextFiles.MAX_EDITABLE_BYTES),
                        ),
                    )
                }
            }
            TextFileKind.Sniff -> if (!TextFiles.canSniff(document.sizeBytes)) {
                cantOpen()
            } else {
                scope.launch {
                    val read = withContext(Dispatchers.IO) {
                        runCatching { files.readText(filePath, TextFiles.MAX_SNIFF_BYTES) }.getOrNull()
                    }
                    if (read is TextFileRead.Loaded) open() else cantOpen()
                }
            }
        }
    }

    val importFilesLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        val target = path
        val sources = uris.map { UriImportSource(resolver, it) }
        runOperation(
            successText = { context.getString(R.string.files_imported, (it as? Int) ?: 0) },
        ) { files ->
            files.importItems(sources, target) { done, total ->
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
            successText = { context.getString(R.string.files_imported, (it as? Int) ?: 0) },
        ) { files ->
            val source = TreeImportSource.fromTree(resolver, uri)
            var count = 0
            files.importItems(listOf(source), target) { done, total ->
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
        runOperation(successText = { context.getString(R.string.files_export_done) }) { files ->
            val output = resolver.openOutputStream(uri, "wt")
                ?: throw IOException(context.getString(R.string.files_export_error))
            output.use { files.exportFile(paths.single(), it) }
        }
    }

    val exportTreeLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        val paths = pendingExport
        pendingExport = emptyList()
        if (uri == null || paths.isEmpty()) return@rememberLauncherForActivityResult
        runOperation(successText = { context.getString(R.string.files_export_done) }) { files ->
            val destination: ExportFolder = TreeExportFolder.fromTree(resolver, uri)
            files.exportItems(paths, destination)
        }
    }

    fun export(paths: List<List<String>>, documents: List<SharedDocument>) {
        val single = documents.singleOrNull()
        pendingExport = paths
        if (single != null && !single.isDirectory) {
            launchSafely { exportFileLauncher.launch(single.name) }
        } else {
            launchSafely { exportTreeLauncher.launch(null) }
        }
    }

    fun zip(paths: List<List<String>>) {
        val target = path
        runOperation(
            successText = { result ->
                val outcome = (result as ZipResult).items
                batchText(
                    outcome,
                    context.getString(R.string.files_zip_done),
                    R.string.files_zip_partial,
                    R.string.files_zip_failed,
                )
            },
        ) { files ->
            files.zip(paths, target)
        }
    }

    LaunchedEffect(path, refreshKey, externalRefresh) {
        val files = filesOrNull() ?: return@LaunchedEffect
        if (entries.isEmpty()) loading = true
        loadFailed = false
        val target = path
        val result = withContext(Dispatchers.IO) {
            runCatching {
                if (target.isEmpty()) files.ensureExists()
                files.listEntries(target)
            }
        }
        loading = false
        result.onSuccess { loaded ->
            entries = loaded
            val names = loaded.map { it.document.name }.toSet()
            selection = selection.filter { it in names }
        }.onFailure {
            entries = emptyList()
            clearSelection()
            loadFailed = true
        }
    }

    LaunchedEffect(query, path, refreshKey) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            searchResults = emptyList()
            searching = false
            return@LaunchedEffect
        }
        searching = true
        delay(250)
        val files = filesOrNull()
        val target = path
        val result = withContext(Dispatchers.IO) {
            runCatching { files?.search(target, trimmed).orEmpty() }
        }
        searching = false
        searchResults = result.getOrDefault(emptyList())
    }

    val inSelection = selectionMode || selection.isNotEmpty()

    // Back: leave selection first, then search, then go up; at the server root, back to the server list.
    val editing = editorPath != null
    BackHandler(enabled = LocalTabVisible.current && !editing) {
        if (busyMessage == null && !sheetBusy) when {
            inSelection -> clearSelection()
            query.isNotEmpty() -> query = ""
            else -> goUp()
        }
    }

    val sortedEntries = remember(entries, sortMode) { ServerFiles.sort(entries, sortMode) }
    val selectedPaths = selection.map { path + it }
    val selectedDocuments = entries.map { it.document }.filter { it.name in selection }
    val anyProtected = selectedPaths.any { ServerFiles.isProtected(it) }
    val canRemove = selectedDocuments.isNotEmpty() && !anyProtected && selectedDocuments.all { it.canDelete }
    val busy = busyMessage != null
    val singleRenamable = selectedDocuments.singleOrNull()?.let { it.canRename && !anyProtected } == true
    fun chipEnabled(chip: SelectionChip) = FilesSelectionChips.enabled(
        chip = chip,
        count = selection.size,
        canRemove = canRemove,
        singleRenamable = singleRenamable,
        busy = busy,
    )

    if (editorPath != null) {
        key(editorPathKey) {
            TextEditorScreen(
                files = serverFiles,
                path = editorPath,
                serverName = server.name,
                serverRunning = serverRunning,
                onClose = { editorPathKey = "" },
                onSaved = { changed() },
            )
        }
        return
    }

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier
                .widthIn(max = 680.dp)
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            if (inSelection) {
                SelectionHeader(
                    count = selection.size,
                    allSelected = entries.isNotEmpty() && selection.size == entries.size,
                    onClose = { clearSelection() },
                    onSelectAll = { selection = entries.map { it.document.name } },
                    onClearAll = { selection = emptyList() },
                )
                Spacer(modifier = Modifier.height(4.dp))
                SelectionChipsRow(
                    chips = FilesSelectionChips.shown.map { chip ->
                        ToolbarAction(
                            icon = chip.icon(),
                            label = chip.labelRes(),
                            destructive = chip == SelectionChip.DELETE,
                            enabled = chipEnabled(chip),
                        ) {
                            when (chip) {
                                SelectionChip.COPY -> {
                                    clipboard = FilesClipboard(ClipboardMode.Copy, selectedPaths)
                                    clearSelection()
                                }
                                SelectionChip.CUT -> {
                                    clipboard = FilesClipboard(ClipboardMode.Cut, selectedPaths)
                                    clearSelection()
                                }
                                SelectionChip.MOVE -> openOverlay(FilesOverlay.MoveTo(selectedPaths))
                                SelectionChip.ZIP -> {
                                    zip(selectedPaths)
                                    clearSelection()
                                }
                                SelectionChip.EXPORT -> export(selectedPaths, selectedDocuments)
                                SelectionChip.RENAME -> selectedDocuments.singleOrNull()?.let { single ->
                                    openOverlay(FilesOverlay.NameInput(NameSheetMode.Rename, single.name))
                                }
                                SelectionChip.DELETE -> openOverlay(FilesOverlay.ConfirmDelete(selectedPaths))
                            }
                        }
                    },
                )
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { goUp() }, enabled = !busy) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.files_up),
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    ToolHeading(stringResource(R.string.files_title), R.drawable.pixel_files, Modifier.weight(1f), server.name)
                    if (onOpenWorkshop != null) {
                        IconButton(onClick = onOpenWorkshop, enabled = !busy) {
                            Icon(
                                imageVector = Icons.Outlined.CloudDownload,
                                contentDescription = stringResource(R.string.files_install_from_workshop),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    CompactViewToggle(compact = compactView, enabled = true) {
                        compactView = !compactView
                        FilesViewPreference.setCompact(context, compactView)
                    }
                    IconButton(onClick = { refreshKey += 1 }, enabled = !busy) {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = stringResource(R.string.files_refresh),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            if (!inSelection) Spacer(modifier = Modifier.height(8.dp))
            if (!inSelection) Row(verticalAlignment = Alignment.CenterVertically) {
                Box(modifier = Modifier.weight(1f)) {
                    FilesSearchBar(
                        query = query,
                        placeholder = stringResource(R.string.files_search_placeholder),
                        onQueryChange = {
                            query = it
                            if (it.isNotEmpty()) clearSelection()
                        },
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                ToolbarIconButton(
                    icon = Icons.Outlined.CheckBox,
                    description = stringResource(R.string.files_select_mode),
                    active = inSelection,
                    enabled = !busy && query.isEmpty() && !loadFailed,
                    onClick = { if (inSelection) clearSelection() else selectionMode = true },
                )
                Spacer(modifier = Modifier.width(6.dp))
                ToolbarIconButton(
                    icon = Icons.Filled.Add,
                    description = stringResource(R.string.files_add),
                    active = false,
                    enabled = !busy && !loadFailed,
                    onClick = { openOverlay(FilesOverlay.Add) },
                )
            }
            if (query.isBlank() && !inSelection) {
                Spacer(modifier = Modifier.height(10.dp))
                SortChips(selected = sortMode, onSelect = { sortMode = it })
            }
            Spacer(modifier = Modifier.height(10.dp))
            Breadcrumbs(
                labels = listOf(server.name) + path,
                onHome = { onExit() },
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
                        locationLabel = { result ->
                            (listOf(server.name) + result.path.dropLast(1)).joinToString(" › ")
                        },
                        onOpen = { result ->
                            query = ""
                            if (result.document.isDirectory) {
                                navigateTo(result.path)
                            } else {
                                navigateTo(result.path.dropLast(1))
                                openFile(result.path, result.document)
                            }
                        },
                    )
                    loading -> FilesLoading(modifier = Modifier.fillMaxSize())
                    loadFailed -> FilesLoadFailed(
                        onRetry = { refreshKey += 1 },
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
                        contentPadding = PaddingValues(bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(if (compactView) 4.dp else 8.dp),
                    ) {
                        items(sortedEntries, key = { it.document.id }) { entry ->
                            val name = entry.document.name
                            val selected = name in selection
                            FileRow(
                                compact = compactView,
                                entry = entry,
                                selected = selected,
                                selectionMode = inSelection,
                                onClick = {
                                    when {
                                        busy -> Unit
                                        inSelection -> selection = if (selected) selection - name else selection + name
                                        entry.document.isDirectory -> navigateTo(path + name)
                                        else -> openFile(path + name, entry.document)
                                    }
                                },
                                onLongClick = {
                                    if (!busy) {
                                        selectionMode = true
                                        selection = if (selected) selection - name else selection + name
                                    }
                                },
                                onMore = { openOverlay(FilesOverlay.ItemActions(path + name, entry)) },
                            )
                        }
                    }
                }
            }
            val currentClipboard = clipboard
            if (currentClipboard != null && !inSelection) {
                Spacer(modifier = Modifier.height(8.dp))
                ClipboardBar(
                    clipboard = currentClipboard,
                    canPaste = !busy && !loadFailed,
                    onPaste = {
                        val target = path
                        val pending = currentClipboard
                        runOperation(
                            successText = { result ->
                                val copying = pending.mode == ClipboardMode.Copy
                                batchText(
                                    result as BatchResult<*>,
                                    context.getString(if (copying) R.string.files_copied else R.string.files_moved),
                                    if (copying) R.string.files_copied_partial else R.string.files_moved_partial,
                                    if (copying) R.string.files_copy_failed else R.string.files_move_failed,
                                )
                            },
                        ) { files ->
                            if (pending.mode == ClipboardMode.Copy) {
                                files.copy(pending.paths, target)
                            } else {
                                files.move(pending.paths, target)
                            }
                        }
                        clipboard = null
                    },
                    onCancel = { clipboard = null },
                )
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
            serverName = server.name,
            onImportFiles = {
                overlay = null
                launchSafely { importFilesLauncher.launch(arrayOf("*/*")) }
            },
            onImportFolder = {
                overlay = null
                launchSafely { importFolderLauncher.launch(null) }
            },
            onNewFolder = { replaceOverlay(FilesOverlay.NameInput(NameSheetMode.NewFolder, "")) },
            onNewTextFile = { replaceOverlay(FilesOverlay.NameInput(NameSheetMode.NewTextFile, "")) },
            onDismiss = { overlay = null },
        )
        is FilesOverlay.NameInput -> NameInputSheet(
            mode = current.mode,
            initialName = current.initialName,
            busy = sheetBusy,
            error = sheetError,
            onConfirm = { name ->
                val files = filesOrNull()
                if (files == null) {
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
                                NameSheetMode.NewFolder -> files.createDirectory(target, name)
                                NameSheetMode.NewTextFile -> files.createTextFile(target, name)
                                NameSheetMode.Rename -> files.rename(target + current.initialName, name)
                            }
                        }
                    }
                    sheetBusy = false
                    result.onSuccess {
                        overlay = null
                        clearSelection()
                        changed()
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
            filesProvider = { filesOrNull() },
            serverName = server.name,
            startPath = path,
            sourcePaths = current.sources,
            onMove = { destination ->
                overlay = null
                clearSelection()
                runOperation(
                    successText = { result ->
                        batchText(
                            result as BatchResult<*>,
                            context.getString(R.string.files_moved),
                            R.string.files_moved_partial,
                            R.string.files_move_failed,
                        )
                    },
                ) { files ->
                    files.move(current.sources, destination)
                }
            },
            onDismiss = { overlay = null },
        )
        is FilesOverlay.ConfirmDelete -> DeleteConfirmDialog(
            count = current.paths.size,
            paths = current.paths,
            onConfirm = {
                overlay = null
                clearSelection()
                runOperation(
                    successText = { result ->
                        batchText(
                            result as BatchResult<*>,
                            context.getString(R.string.files_deleted),
                            R.string.files_deleted_partial,
                            R.string.files_delete_failed,
                        )
                    },
                ) { files ->
                    files.delete(current.paths)
                }
            },
            onDismiss = { overlay = null },
        )
        is FilesOverlay.ItemActions -> {
            val document = current.entry.document
            val protectedItem = ServerFiles.isProtected(current.path)
            val removable = !protectedItem && document.canDelete
            ItemActionsSheet(
                icon = fileIcon(document),
                highlighted = document.isDirectory,
                name = document.name,
                detail = itemDetail(context, current.entry, withDate = true),
                canMove = removable,
                canRename = !protectedItem && document.canRename,
                canDelete = removable,
                onCopy = {
                    overlay = null
                    clipboard = FilesClipboard(ClipboardMode.Copy, listOf(current.path))
                },
                onCut = {
                    overlay = null
                    clipboard = FilesClipboard(ClipboardMode.Cut, listOf(current.path))
                },
                onMove = { replaceOverlay(FilesOverlay.MoveTo(listOf(current.path))) },
                onZip = {
                    overlay = null
                    zip(listOf(current.path))
                },
                onRename = { replaceOverlay(FilesOverlay.NameInput(NameSheetMode.Rename, document.name)) },
                onExport = {
                    overlay = null
                    export(listOf(current.path), listOf(document))
                },
                onSelect = {
                    overlay = null
                    selectionMode = true
                    selection = listOf(document.name)
                },
                onDetails = { replaceOverlay(FilesOverlay.Details(current.path, current.entry)) },
                onDelete = { replaceOverlay(FilesOverlay.ConfirmDelete(listOf(current.path))) },
                onDismiss = { overlay = null },
            )
        }
        is FilesOverlay.Details -> DetailsDialog(
            rows = detailRows(context, server.name, current.path, current.entry),
            onDismiss = { overlay = null },
        )
    }
}

private class ToolbarAction(
    val icon: ImageVector,
    val label: Int,
    val destructive: Boolean = false,
    val enabled: Boolean = true,
    val onClick: () -> Unit,
)

private fun SelectionChip.icon(): ImageVector = when (this) {
    SelectionChip.COPY -> Icons.Outlined.ContentCopy
    SelectionChip.CUT -> Icons.Outlined.ContentCut
    SelectionChip.MOVE -> Icons.AutoMirrored.Outlined.DriveFileMove
    SelectionChip.ZIP -> Icons.Outlined.FolderZip
    SelectionChip.EXPORT -> Icons.Outlined.FileUpload
    SelectionChip.RENAME -> Icons.Outlined.DriveFileRenameOutline
    SelectionChip.DELETE -> Icons.Outlined.Delete
}

private fun SelectionChip.labelRes(): Int = when (this) {
    SelectionChip.COPY -> R.string.files_action_copy
    SelectionChip.CUT -> R.string.files_action_cut
    SelectionChip.MOVE -> R.string.files_action_move
    SelectionChip.ZIP -> R.string.files_action_zip
    SelectionChip.EXPORT -> R.string.files_action_export
    SelectionChip.RENAME -> R.string.files_action_rename
    SelectionChip.DELETE -> R.string.files_action_delete
}

@Composable
private fun ToolbarIconButton(
    icon: ImageVector,
    description: String,
    active: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val primary = MaterialTheme.colorScheme.primary
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(52.dp),
        shape = RoundedCornerShape(16.dp),
        color = if (active) primary.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            1.dp,
            if (active) primary.copy(alpha = 0.6f) else MaterialTheme.colorScheme.outlineVariant,
        ),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = description,
                tint = when {
                    !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                    active -> primary
                    else -> MaterialTheme.colorScheme.onSurface
                },
            )
        }
    }
}

@Composable
private fun SortChips(
    selected: FileSortMode,
    onSelect: (FileSortMode) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FileSortMode.entries.forEach { mode ->
            val active = mode == selected
            val primary = MaterialTheme.colorScheme.primary
            Surface(
                onClick = { onSelect(mode) },
                shape = RoundedCornerShape(12.dp),
                color = if (active) primary.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(
                    1.dp,
                    if (active) primary.copy(alpha = 0.7f) else MaterialTheme.colorScheme.outlineVariant,
                ),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = when (mode) {
                            FileSortMode.Name -> Icons.Outlined.SortByAlpha
                            FileSortMode.Newest -> Icons.Outlined.Schedule
                            FileSortMode.Largest -> Icons.Outlined.DataUsage
                        },
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = if (active) primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(
                            when (mode) {
                                FileSortMode.Name -> R.string.files_sort_name
                                FileSortMode.Newest -> R.string.files_sort_newest
                                FileSortMode.Largest -> R.string.files_sort_largest
                            },
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (active) primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun SelectionHeader(
    count: Int,
    allSelected: Boolean,
    onClose: () -> Unit,
    onSelectAll: () -> Unit,
    onClearAll: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onClose) {
            Icon(
                imageVector = Icons.Outlined.Close,
                contentDescription = stringResource(R.string.files_exit_selection),
            )
        }
        Text(
            text = stringResource(R.string.files_selection_count, count),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        if (count > 0) {
            TextButton(onClick = onClearAll) {
                Text(stringResource(R.string.files_clear_selection))
            }
        }
        if (!allSelected) {
            TextButton(onClick = onSelectAll) {
                Icon(Icons.Outlined.SelectAll, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(stringResource(R.string.files_select_all))
            }
        }
    }
}

@Composable
private fun FilesSearchBar(
    query: String,
    placeholder: String,
    onQueryChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        placeholder = { Text(placeholder, maxLines = 1, overflow = TextOverflow.Ellipsis) },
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

/**
 * "Home › {server} › folder…" trail. [labels] start with the server name; [onNavigate] receives
 * the server-relative depth (0 is the server root). "Home" returns to the server list.
 */
@Composable
private fun Breadcrumbs(
    labels: List<String>,
    onHome: () -> Unit,
    onNavigate: (depth: Int) -> Unit,
) {
    val scrollState = rememberScrollState()
    LaunchedEffect(labels) { scrollState.animateScrollTo(scrollState.maxValue) }
    val all = listOf(stringResource(R.string.files_home)) + labels
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(scrollState),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        all.forEachIndexed { index, label ->
            val current = index == all.lastIndex
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
                color = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .widthIn(max = 180.dp)
                    .then(
                        if (current) {
                            Modifier.padding(vertical = 6.dp, horizontal = 2.dp)
                        } else {
                            Modifier
                                .clickable {
                                    when (val target = Breadcrumb.target(index, all.size)) {
                                        BreadcrumbTarget.ServerList -> onHome()
                                        is BreadcrumbTarget.Folder -> onNavigate(target.depth)
                                        BreadcrumbTarget.Current -> Unit
                                    }
                                }
                                .padding(vertical = 6.dp, horizontal = 2.dp)
                        },
                    ),
            )
            if (!current) {
                Text(
                    text = "›",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp),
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

/**
 * Horizontally scrolling row of outlined action chips under the selection header. Every chip is
 * always shown; a chip that cannot act on the selection (nothing selected, a protected item) is
 * greyed out and disabled. Delete is red once it can be pressed.
 */
@Composable
private fun SelectionChipsRow(chips: List<ToolbarAction>) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        chips.forEach { chip ->
            val danger = MaterialTheme.colorScheme.error
            val content = when {
                !chip.enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
                chip.destructive -> danger
                else -> MaterialTheme.colorScheme.onSurface
            }
            val border = when {
                !chip.enabled -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                chip.destructive -> danger.copy(alpha = 0.7f)
                else -> MaterialTheme.colorScheme.outlineVariant
            }
            Surface(
                onClick = chip.onClick,
                enabled = chip.enabled,
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = if (chip.enabled) 1f else 0.5f),
                border = BorderStroke(1.dp, border),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = chip.icon,
                        contentDescription = null,
                        tint = when {
                            !chip.enabled || chip.destructive -> content
                            else -> MaterialTheme.colorScheme.primary
                        },
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(chip.label),
                        style = MaterialTheme.typography.labelLarge,
                        color = content,
                        maxLines = 1,
                    )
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
    locationLabel: (SearchResult) -> String,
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
                    entry = DirectoryEntry(result.document, null),
                    detailOverride = stringResource(R.string.files_search_in, locationLabel(result)),
                    selected = false,
                    selectionMode = false,
                    onClick = { onOpen(result) },
                    onLongClick = null,
                    onMore = null,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileRow(
    entry: DirectoryEntry,
    selected: Boolean,
    selectionMode: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    onMore: (() -> Unit)?,
    detailOverride: String? = null,
    compact: Boolean = false,
) {
    if (compact) {
        CompactFileRow(entry, selected, selectionMode, onClick, onLongClick, onMore, detailOverride)
        return
    }
    val context = LocalContext.current
    val document = entry.document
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
            modifier = Modifier.padding(start = 14.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconTile(
                icon = if (selected) Icons.Filled.CheckCircle else fileIcon(document),
                highlighted = document.isDirectory || selected,
                size = 42,
                contentDescription = if (selected) stringResource(R.string.files_selected_item) else null,
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = document.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = detailOverride ?: itemDetail(context, entry, withDate = false),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            when {
                selectionMode -> Spacer(modifier = Modifier.size(12.dp))
                onMore != null -> IconButton(onClick = onMore) {
                    Icon(
                        imageVector = Icons.Outlined.MoreVert,
                        contentDescription = stringResource(R.string.files_more_actions, document.name),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                document.isDirectory -> Box(modifier = Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun IconTile(icon: ImageVector, highlighted: Boolean, size: Int, contentDescription: String? = null) {
    val primary = MaterialTheme.colorScheme.primary
    Surface(
        modifier = Modifier.size(size.dp),
        shape = RoundedCornerShape(12.dp),
        color = if (highlighted) primary.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceVariant,
        border = if (highlighted) BorderStroke(1.dp, primary.copy(alpha = 0.35f)) else null,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                modifier = Modifier.size((size / 2).dp),
                tint = if (highlighted) primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

internal fun fileIcon(document: SharedDocument): ImageVector {
    if (document.isDirectory) return Icons.Outlined.Folder
    return when (extensionOf(document.name)) {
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

private fun extensionOf(name: String): String = name.substringAfterLast('.', "").lowercase(Locale.US)

private fun fileTypeLabel(context: Context, document: SharedDocument): String {
    if (document.isDirectory) return context.getString(R.string.files_type_folder)
    val res = when (extensionOf(document.name)) {
        "txt", "md" -> R.string.files_type_text
        "log" -> R.string.files_type_log
        "json" -> R.string.files_type_json
        "properties", "cfg", "ini", "toml", "yml", "yaml", "xml", "conf" -> R.string.files_type_config
        "zip", "rar", "7z", "gz", "tar" -> R.string.files_type_archive
        "png", "jpg", "jpeg", "gif", "webp", "bmp" -> R.string.files_type_image
        "mp3", "ogg", "wav", "flac", "m4a" -> R.string.files_type_audio
        "mp4", "mkv", "webm", "mov" -> R.string.files_type_video
        "cs", "kt", "java", "lua", "js", "sh", "py" -> R.string.files_type_code
        "wld", "twld" -> R.string.files_type_world
        "tmod", "dll" -> R.string.files_type_mod
        else -> R.string.files_type_file
    }
    return context.getString(res)
}

private fun relativeTime(time: Long): String =
    DateUtils.getRelativeTimeSpanString(
        time,
        System.currentTimeMillis(),
        DateUtils.MINUTE_IN_MILLIS,
        DateUtils.FORMAT_ABBREV_RELATIVE,
    ).toString()

private fun folderDetail(context: Context, childCount: Int?, lastModified: Long?): String {
    val parts = ArrayList<String>(2)
    parts += if (childCount != null) {
        context.resources.getQuantityString(R.plurals.files_item_count, childCount, childCount)
    } else {
        context.getString(R.string.files_type_folder)
    }
    lastModified?.let { parts += relativeTime(it) }
    return parts.joinToString(" · ")
}

/** "1 item · 5 hr. ago" for folders, "9 B · Text" for files (optionally with the date). */
private fun itemDetail(context: Context, entry: DirectoryEntry, withDate: Boolean): String {
    val document = entry.document
    if (document.isDirectory) return folderDetail(context, entry.childCount, document.lastModified)
    val parts = ArrayList<String>(3)
    document.sizeBytes?.let { parts += formatFileSize(it) }
    parts += fileTypeLabel(context, document)
    if (withDate) document.lastModified?.let { parts += relativeTime(it) }
    return parts.joinToString(" · ")
}

private fun detailRows(
    context: Context,
    serverName: String,
    path: List<String>,
    entry: DirectoryEntry,
): List<Pair<String, String>> {
    val document = entry.document
    val unknown = context.getString(R.string.files_details_unknown)
    return buildList {
        add(context.getString(R.string.files_details_name) to document.name)
        add(context.getString(R.string.files_details_type) to fileTypeLabel(context, document))
        if (document.isDirectory) {
            add(
                context.getString(R.string.files_details_contents) to (
                    entry.childCount?.let {
                        context.resources.getQuantityString(R.plurals.files_item_count, it, it)
                    } ?: unknown
                ),
            )
        } else {
            add(
                context.getString(R.string.files_details_size) to (
                    document.sizeBytes?.let {
                        String.format(Locale.US, "%s (%,d B)", formatFileSize(it), it)
                    } ?: unknown
                ),
            )
        }
        add(
            context.getString(R.string.files_details_modified) to (
                document.lastModified?.let {
                    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it))
                } ?: unknown
            ),
        )
        add(
            context.getString(R.string.files_details_location) to
                (listOf(context.getString(R.string.files_home), serverName) + path.dropLast(1)).joinToString(" › "),
        )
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
    }
}

internal fun formatFileSize(bytes: Long): String {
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
