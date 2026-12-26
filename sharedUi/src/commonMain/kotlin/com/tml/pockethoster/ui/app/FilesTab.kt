@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalTime::class)

package com.tml.pockethoster.ui.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.CheckBoxOutlineBlank
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FindReplace
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.NoteAdd
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material.icons.outlined.ViewAgenda
import androidx.compose.material.icons.outlined.ViewList
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.ui.components.EmptyState
import com.tml.pockethoster.ui.components.ServerInitialsTile
import com.tml.pockethoster.ui.res.*
import com.tml.pockethoster.ui.theme.AppThemeMode
import com.tml.pockethoster.ui.theme.LocalAppAppearance
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import org.jetbrains.compose.resources.stringResource

private val DangerRed = Color(0xFFE5484D)

internal data class ServerFileRef(val serverId: String, val path: List<String>) {
    val fileName: String get() = path.lastOrNull().orEmpty()
}

@Composable
internal fun FilesTab(state: AppState) {
    val wide = LocalIsWideLayout.current
    val selected = state.filesServerId?.let { id -> state.servers.firstOrNull { it.id == id } }
    if (selected != null) {
        ServerFolder(state = state, server = selected)
        return
    }
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier.widthIn(max = if (wide) 980.dp else 680.dp).fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                PixelToolHeading(
                    title = stringResource(Res.string.files_title),
                    icon = Res.drawable.pixel_files,
                    detail = stringResource(Res.string.files_subtitle),
                )
            }
            if (state.servers.isEmpty()) {
                item {
                    EmptyState(
                        icon = Icons.Outlined.Folder,
                        title = stringResource(Res.string.files_empty_title),
                        description = stringResource(Res.string.files_empty_description),
                    )
                }
            } else {
                items(state.servers, key = { it.id }) { server ->
                    Surface(
                        onClick = {
                            state.filesServerId = server.id
                            state.filesPath = emptyList()
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            ServerInitialsTile(server.name, size = 42)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(server.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Text(cardSubtitle(server), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (state.platform.openInSystemExplorerSupported) {
                                IconButton(
                                    onClick = {
                                        state.platform.openInSystemExplorer(server.id, emptyList())?.let { state.filesMessage = it }
                                    },
                                ) {
                                    Icon(Icons.Outlined.FolderOpen, contentDescription = "Open Folder", tint = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ServerFolder(state: AppState, server: ServerConfig) {
    val wide = LocalIsWideLayout.current
    val ops = state.platform.fileOperationsSupported
    val path = state.filesPath

    var searchQuery by remember(server.id, path) { mutableStateOf("") }
    var compactView by remember { mutableStateOf(false) }
    var multiSelect by remember(server.id, path) { mutableStateOf(false) }
    var selectedNames by remember(server.id, path) { mutableStateOf<Set<String>>(emptySet()) }

    var showNewFolder by remember { mutableStateOf(false) }
    var showNewFile by remember { mutableStateOf(false) }
    var showZipDialog by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<ServerFileEntry?>(null) }
    var deleteTarget by remember { mutableStateOf<ServerFileEntry?>(null) }
    var confirmBatchDelete by remember { mutableStateOf(false) }

    val allEntries = remember(server.id, path, state.filesRevision) {
        state.platform.listServerFolder(server.id, path)
    }
    val entries = remember(allEntries, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) allEntries else allEntries.filter { it.name.lowercase().contains(q) }
    }

    if (showNewFolder) {
        NameDialog(
            title = "New folder",
            initial = "",
            confirm = "Create",
            onDismiss = { showNewFolder = false },
            onConfirm = { name ->
                showNewFolder = false
                val err = state.platform.createFolder(server.id, path, name)
                state.filesMessage = err
                if (err == null) state.filesRevision++
            },
        )
    }
    if (showNewFile) {
        NameDialog(
            title = "New text file",
            initial = "notes.txt",
            confirm = "Create",
            onDismiss = { showNewFile = false },
            onConfirm = { name ->
                showNewFile = false
                val err = state.platform.createTextFile(server.id, path, name)
                state.filesMessage = err
                if (err == null) state.filesRevision++
            },
        )
    }
    if (showZipDialog) {
        NameDialog(
            title = "Zip ${selectedNames.size} selected item(s)",
            initial = "archive.zip",
            confirm = "Create ZIP",
            onDismiss = { showZipDialog = false },
            onConfirm = { archiveName ->
                showZipDialog = false
                val err = state.platform.createZipArchive(server.id, path, selectedNames.toList(), archiveName)
                state.filesMessage = err ?: "Created $archiveName"
                if (err == null) {
                    selectedNames = emptySet()
                    multiSelect = false
                    state.filesRevision++
                }
            },
        )
    }
    renameTarget?.let { entry ->
        NameDialog(
            title = "Rename ${entry.name}",
            initial = entry.name,
            confirm = "Rename",
            onDismiss = { renameTarget = null },
            onConfirm = { newName ->
                renameTarget = null
                val err = state.platform.renameItem(server.id, path + entry.name, newName)
                state.filesMessage = err
                if (err == null) state.filesRevision++
            },
        )
    }
    deleteTarget?.let { entry ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            containerColor = readableDialogContainerColor(),
            title = { Text("Delete ${entry.name}?") },
            text = { Text(if (entry.isDirectory) "This deletes the folder and everything inside it." else "This permanently deletes ${entry.name}.") },
            confirmButton = {
                Button(
                    onClick = {
                        deleteTarget = null
                        val err = state.platform.deleteItem(server.id, path + entry.name)
                        state.filesMessage = err
                        if (err == null) state.filesRevision++
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DangerRed, contentColor = Color.White),
                ) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("Cancel") } },
        )
    }
    if (confirmBatchDelete) {
        AlertDialog(
            onDismissRequest = { confirmBatchDelete = false },
            containerColor = readableDialogContainerColor(),
            title = { Text("Delete ${selectedNames.size} selected item(s)?") },
            text = { Text("Selected files and folders will be permanently deleted.") },
            confirmButton = {
                Button(
                    onClick = {
                        confirmBatchDelete = false
                        var firstErr: String? = null
                        selectedNames.forEach { n ->
                            val err = state.platform.deleteItem(server.id, path + n)
                            if (err != null && firstErr == null) firstErr = err
                        }
                        state.filesMessage = firstErr ?: "Deleted ${selectedNames.size} item(s)."
                        selectedNames = emptySet()
                        multiSelect = false
                        state.filesRevision++
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DangerRed, contentColor = Color.White),
                ) { Text("Delete all") }
            },
            dismissButton = { TextButton(onClick = { confirmBatchDelete = false }) { Text("Cancel") } },
        )
    }

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier.widthIn(max = if (wide) 1080.dp else 680.dp).fillMaxSize().padding(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Header
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                IconButton(
                    onClick = {
                        if (path.isNotEmpty()) state.filesPath = path.dropLast(1)
                        else state.filesServerId = null
                    },
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(Res.string.back))
                }
                Column(Modifier.weight(1f)) {
                    Text(server.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        text = if (path.isEmpty()) "/" else "/" + path.joinToString("/"),
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = { compactView = !compactView }) {
                    Icon(if (compactView) Icons.Outlined.ViewAgenda else Icons.Outlined.ViewList, contentDescription = "Toggle compact view")
                }
                if (ops) {
                    IconButton(
                        onClick = {
                            multiSelect = !multiSelect
                            if (!multiSelect) selectedNames = emptySet()
                        },
                    ) {
                        Icon(
                            if (multiSelect) Icons.Outlined.Close else Icons.Outlined.CheckBox,
                            contentDescription = "Toggle multi-select",
                            tint = if (multiSelect) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }

            // Search box
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Search files in this folder…") },
                leadingIcon = { Icon(Icons.Outlined.Search, null, Modifier.size(18.dp)) },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(Icons.Outlined.Close, contentDescription = "Clear search", modifier = Modifier.size(18.dp))
                        }
                    }
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            // Action strip
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (multiSelect) {
                    FileActionChip(Icons.Outlined.SelectAll, if (selectedNames.size == entries.size && entries.isNotEmpty()) "Deselect all" else "Select all") {
                        selectedNames = if (selectedNames.size == entries.size) emptySet() else entries.map { it.name }.toSet()
                    }
                    if (state.platform.zipSupported && selectedNames.isNotEmpty()) {
                        FileActionChip(Icons.Outlined.FolderZip, "Zip (${selectedNames.size})") { showZipDialog = true }
                    }
                    if (selectedNames.isNotEmpty()) {
                        FileActionChip(Icons.Outlined.Delete, "Delete (${selectedNames.size})") { confirmBatchDelete = true }
                    }
                } else {
                    if (ops) {
                        FileActionChip(Icons.Outlined.CreateNewFolder, "New folder") { showNewFolder = true }
                        FileActionChip(Icons.Outlined.NoteAdd, "New file") { showNewFile = true }
                    }
                    if (state.platform.importExportSupported) {
                        FileActionChip(Icons.Outlined.UploadFile, "Import") {
                            state.platform.importInto(server.id, path) { err ->
                                state.onMain {
                                    state.filesMessage = err
                                    if (err == null) state.filesRevision++
                                }
                            }
                        }
                    }
                    if (state.platform.openInSystemExplorerSupported) {
                        FileActionChip(Icons.Outlined.FolderOpen, "Open Folder") {
                            state.platform.openInSystemExplorer(server.id, path)?.let { state.filesMessage = it }
                        }
                    }
                }
            }

            state.filesMessage?.let { msg ->
                NoteCard(Icons.Outlined.Description, msg)
            }

            if (entries.isEmpty()) {
                EmptyState(
                    icon = Icons.Outlined.Folder,
                    title = if (searchQuery.isNotBlank()) "No matching files" else "Empty folder",
                    description = if (searchQuery.isNotBlank()) "Try a different search query." else "Create a file or import one from your PC.",
                )
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(if (compactView) 4.dp else 8.dp),
                    contentPadding = PaddingValues(bottom = 24.dp),
                ) {
                    items(entries, key = { it.name }) { entry ->
                        val isZip = !entry.isDirectory && entry.name.endsWith(".zip", ignoreCase = true)
                        val isChecked = entry.name in selectedNames
                        FileRow(
                            entry = entry,
                            compact = compactView,
                            multiSelect = multiSelect,
                            selected = isChecked,
                            ops = ops,
                            canExport = state.platform.importExportSupported,
                            canExtract = state.platform.zipSupported && isZip,
                            onClick = {
                                if (multiSelect) {
                                    selectedNames = if (isChecked) selectedNames - entry.name else selectedNames + entry.name
                                } else if (entry.isDirectory) {
                                    state.filesPath = path + entry.name
                                } else {
                                    state.editorFile = ServerFileRef(server.id, path + entry.name)
                                }
                            },
                            onExtract = {
                                val err = state.platform.extractZipArchive(server.id, path + entry.name)
                                state.filesMessage = err ?: "Extracted ${entry.name}"
                                if (err == null) state.filesRevision++
                            },
                            onExport = {
                                state.platform.exportItem(server.id, path + entry.name) { err ->
                                    state.onMain { state.filesMessage = err }
                                }
                            },
                            onRename = { renameTarget = entry },
                            onDelete = { deleteTarget = entry },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FileActionChip(icon: ImageVector, label: String, onClick: () -> Unit) {
    FilterChip(
        selected = false,
        onClick = onClick,
        leadingIcon = { Icon(icon, null, Modifier.size(16.dp)) },
        label = { Text(label) },
    )
}

@Composable
private fun FileRow(
    entry: ServerFileEntry,
    compact: Boolean,
    multiSelect: Boolean,
    selected: Boolean,
    ops: Boolean,
    canExport: Boolean,
    canExtract: Boolean,
    onClick: () -> Unit,
    onExtract: () -> Unit,
    onExport: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(if (compact) 10.dp else 14.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f) else MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = if (compact) 6.dp else 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (multiSelect) {
                Checkbox(checked = selected, onCheckedChange = { onClick() })
            }
            Icon(
                imageVector = when {
                    entry.isDirectory -> Icons.Outlined.Folder
                    entry.name.endsWith(".zip", ignoreCase = true) -> Icons.Outlined.FolderZip
                    else -> Icons.Outlined.Description
                },
                contentDescription = null,
                modifier = Modifier.size(if (compact) 18.dp else 22.dp),
                tint = if (entry.isDirectory) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = entry.name,
                    style = if (compact) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!compact) {
                    val sub = when {
                        entry.isDirectory -> "${entry.childCount ?: 0} items"
                        entry.sizeBytes != null -> formatFileSize(entry.sizeBytes)
                        else -> ""
                    }
                    if (sub.isNotEmpty()) {
                        Text(sub, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (!multiSelect) {
                if (canExtract) {
                    IconButton(onClick = onExtract) {
                        Icon(Icons.Outlined.Unarchive, contentDescription = "Extract ZIP", modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                    }
                }
                if (canExport && !entry.isDirectory) {
                    IconButton(onClick = onExport) {
                        Icon(Icons.Outlined.Download, contentDescription = "Export", modifier = Modifier.size(18.dp))
                    }
                }
                if (ops) {
                    IconButton(onClick = onRename) {
                        Icon(Icons.Outlined.Edit, contentDescription = "Rename", modifier = Modifier.size(18.dp))
                    }
                    IconButton(onClick = onDelete) {
                        Icon(Icons.Outlined.Delete, contentDescription = "Delete", modifier = Modifier.size(18.dp), tint = DangerRed)
                    }
                }
            }
        }
    }
}

private fun formatFileSize(bytes: Long): String = when {
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> "${bytes / 1024L} KB"
    else -> mb(bytes)
}

@Composable
private fun NameDialog(
    title: String,
    initial: String,
    confirm: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var value by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = readableDialogContainerColor(),
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            Button(onClick = { onConfirm(value.trim()) }, enabled = value.isNotBlank()) { Text(confirm) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Rich config/text editor with Syntax Highlighting, Undo/Redo history, and Find & Replace. */
@Composable
internal fun FileEditorScreen(state: AppState, file: ServerFileRef, onClose: () -> Unit) {
    val appearance = LocalAppAppearance.current
    val dark = when (appearance.mode) {
        AppThemeMode.SYSTEM -> isSystemInDarkTheme()
        AppThemeMode.DARK -> true
        AppThemeMode.LIGHT -> false
    }
    val language = remember(file.fileName) { SharedSyntaxHighlighter.languageFor(file.fileName) }
    val loaded = remember(file) { state.platform.readTextFile(file.serverId, file.path) }

    var text by remember(file) { mutableStateOf((loaded as? TextFileResult.Text)?.text.orEmpty()) }
    var savedText by remember(file) { mutableStateOf(text) }
    val history = remember(file) { SharedTextEditHistory(text) }
    var saveMessage by remember(file) { mutableStateOf<String?>(null) }

    var showFindReplace by remember(file) { mutableStateOf(false) }
    var findQuery by remember(file) { mutableStateOf("") }
    var replaceText by remember(file) { mutableStateOf("") }

    val dirty = text != savedText
    val visualTransform = remember(language, dark, findQuery, showFindReplace) {
        SyntaxHighlightTransformation(
            language = language,
            dark = dark,
            highlightQuery = if (showFindReplace) findQuery else "",
        )
    }

    val matchCount = remember(text, findQuery, showFindReplace) {
        if (!showFindReplace || findQuery.isBlank()) 0
        else {
            val lower = text.lowercase()
            val q = findQuery.lowercase()
            var count = 0
            var idx = lower.indexOf(q)
            while (idx >= 0) {
                count++
                idx = lower.indexOf(q, idx + q.length)
            }
            count
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .imePadding()
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            IconButton(onClick = onClose) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(Res.string.back))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = file.fileName + if (dirty) " *" else "",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = file.path.joinToString("/") + if (language != SyntaxLanguage.Plain) " · ${language.name}" else "",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (loaded is TextFileResult.Text) {
                IconButton(
                    onClick = { history.undo()?.let { text = it } },
                    enabled = history.canUndo,
                ) {
                    Icon(Icons.AutoMirrored.Outlined.Undo, contentDescription = "Undo")
                }
                IconButton(
                    onClick = { history.redo()?.let { text = it } },
                    enabled = history.canRedo,
                ) {
                    Icon(Icons.AutoMirrored.Outlined.Redo, contentDescription = "Redo")
                }
                IconButton(onClick = { showFindReplace = !showFindReplace }) {
                    Icon(
                        Icons.Outlined.FindReplace,
                        contentDescription = "Find and Replace",
                        tint = if (showFindReplace) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    )
                }
                Button(
                    onClick = {
                        val err = state.platform.writeTextFile(file.serverId, file.path, text)
                        if (err == null) {
                            savedText = text
                            saveMessage = "Saved ${file.fileName}"
                            state.filesRevision++
                        } else {
                            saveMessage = err
                        }
                    },
                    enabled = dirty,
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Icon(Icons.Outlined.Save, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Save")
                }
            }
        }

        if (showFindReplace && loaded is TextFileResult.Text) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = findQuery,
                            onValueChange = { findQuery = it },
                            placeholder = { Text("Find…") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = replaceText,
                            onValueChange = { replaceText = it },
                            placeholder = { Text("Replace with…") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(
                            onClick = {
                                if (findQuery.isNotEmpty() && matchCount > 0) {
                                    val updated = text.replace(findQuery, replaceText, ignoreCase = true)
                                    history.record(updated, Clock.System.now().toEpochMilliseconds())
                                    text = updated
                                    saveMessage = "Replaced $matchCount occurrence(s)."
                                }
                            },
                            enabled = findQuery.isNotEmpty() && matchCount > 0,
                        ) { Text("Replace all ($matchCount)") }
                    }
                }
            }
        }

        saveMessage?.let { NoteCard(Icons.Outlined.Description, it) }

        when (loaded) {
            is TextFileResult.Text -> {
                Surface(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    BasicTextField(
                        value = text,
                        onValueChange = { next ->
                            text = next
                            history.record(next, Clock.System.now().toEpochMilliseconds())
                        },
                        textStyle = TextStyle(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.sp,
                            lineHeight = 20.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        visualTransformation = visualTransform,
                        modifier = Modifier.fillMaxSize().padding(14.dp),
                    )
                }
            }
            is TextFileResult.TooLarge -> NoteCard(Icons.Outlined.Description, "File is too large for the built-in editor (${mb(loaded.sizeBytes)}). Use Open Folder to edit it externally.")
            TextFileResult.NotText -> NoteCard(Icons.Outlined.Description, "Binary file cannot be edited as text.")
            is TextFileResult.Failed -> NoteCard(Icons.Outlined.Description, loaded.reason)
        }
    }
}
