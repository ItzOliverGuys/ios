@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.tml.pockethoster.ui.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.NoteAdd
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.storage.ServerStorageLayout
import com.tml.pockethoster.ui.components.EmptyState
import com.tml.pockethoster.ui.components.ScreenHeader
import com.tml.pockethoster.ui.components.ServerInitialsTile
import com.tml.pockethoster.ui.res.*
import org.jetbrains.compose.resources.stringResource

private val FilesDangerRed = Color(0xFFE5484D)

/** A file inside one server's folder: [path] is relative to that folder. */
internal data class ServerFileRef(val serverId: String, val path: List<String>)

private sealed class NamePrompt {
    data object NewFolder : NamePrompt()
    data object NewTextFile : NamePrompt()
    data class Rename(val name: String) : NamePrompt()
}

/**
 * Files, scoped to servers like on Android: the root lists servers by name, and a server shows
 * only its own folder. The app's internal layout (the servers folder, server ids) is never shown.
 */
@Composable
internal fun FilesTab(state: AppState) {
    val server = state.filesServerId?.let { id -> state.servers.firstOrNull { it.id == id } }
    val wide = LocalIsWideLayout.current
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
    Column(modifier = Modifier.widthIn(max = if (wide) 1200.dp else 680.dp).fillMaxSize().padding(horizontal = 20.dp, vertical = 12.dp)) {
        if (server == null) {
            ScreenHeader(title = stringResource(Res.string.nav_files), subtitle = stringResource(Res.string.platform_files_root))
            Spacer(Modifier.height(12.dp))
            if (state.servers.isEmpty()) {
                EmptyState(
                    icon = Icons.Outlined.Folder,
                    title = stringResource(Res.string.servers_empty_title),
                    description = stringResource(Res.string.servers_empty_description),
                )
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
                    items(state.servers, key = { it.id }) { s ->
                        ListRow(
                            leading = { ServerInitialsTile(s.name, size = 40) },
                            title = s.name,
                            subtitle = cardSubtitle(s),
                            onClick = {
                                state.filesPath = emptyList()
                                state.filesServerId = s.id
                            },
                        )
                    }
                }
            }
        } else {
            ServerFolder(state, server)
        }
    }
    }
}

@Composable
private fun ServerFolder(state: AppState, server: ServerConfig) {
    val platform = state.platform
    val path = state.filesPath
    val entries = remember(server.id, path, state.filesRevision) { platform.listServerFolder(server.id, path) }
    var prompt by remember { mutableStateOf<NamePrompt?>(null) }
    var deleting by remember { mutableStateOf<String?>(null) }

    fun refresh(error: String?) {
        state.filesMessage = error
        state.filesRevision++
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = {
            state.filesMessage = null
            if (path.isEmpty()) state.filesServerId = null else state.filesPath = path.dropLast(1)
        }) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(Res.string.back), tint = MaterialTheme.colorScheme.onSurface)
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                path.lastOrNull() ?: server.name,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // Breadcrumb by server name only: never the servers folder or the server's id.
            Text(
                (listOf(stringResource(Res.string.platform_files_root), server.name) + path).joinToString(" / "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    Spacer(Modifier.height(8.dp))
    if (!platform.fileOperationsSupported) {
        NoteCard(Icons.Outlined.Info, stringResource(Res.string.platform_files_note, platform.displayName))
        Spacer(Modifier.height(10.dp))
    } else {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FileActionChip(Icons.Outlined.CreateNewFolder, stringResource(Res.string.files_add_new_folder)) { prompt = NamePrompt.NewFolder }
            FileActionChip(Icons.Outlined.NoteAdd, stringResource(Res.string.files_add_new_text)) { prompt = NamePrompt.NewTextFile }
            if (platform.importExportSupported) {
                FileActionChip(Icons.Outlined.FileUpload, stringResource(Res.string.files_add_import_files)) {
                    platform.importInto(server.id, path) { refresh(it) }
                }
            }
            if (platform.openInSystemExplorerSupported) {
                FileActionChip(Icons.Outlined.FolderOpen, "Open Folder") {
                    state.filesMessage = platform.openInSystemExplorer(server.id, path)
                }
            }
        }
        Spacer(Modifier.height(6.dp))
    }
    state.filesMessage?.let {
        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        Spacer(Modifier.height(6.dp))
    }
    if (entries.isEmpty()) {
        EmptyState(
            icon = Icons.Outlined.Folder,
            title = stringResource(Res.string.files_empty_title),
            description = stringResource(if (path.isEmpty()) Res.string.platform_files_empty else Res.string.files_empty_description),
        )
    } else {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
            items(entries, key = { it.name }) { entry ->
                FileRow(
                    entry = entry,
                    operations = platform.fileOperationsSupported,
                    canExport = platform.importExportSupported,
                    onOpen = {
                        state.filesMessage = null
                        if (entry.isDirectory) {
                            state.filesPath = path + entry.name
                        } else {
                            state.editorFile = ServerFileRef(server.id, path + entry.name)
                        }
                    },
                    onRename = { prompt = NamePrompt.Rename(entry.name) },
                    onExport = { platform.exportItem(server.id, path + entry.name) { state.filesMessage = it } },
                    onDelete = { deleting = entry.name },
                )
            }
        }
    }

    prompt?.let { current ->
        NameDialog(
            title = stringResource(
                when (current) {
                    NamePrompt.NewFolder -> Res.string.files_new_folder_title
                    NamePrompt.NewTextFile -> Res.string.files_new_text_title
                    is NamePrompt.Rename -> Res.string.files_rename_title
                },
            ),
            initial = (current as? NamePrompt.Rename)?.name.orEmpty(),
            confirm = stringResource(if (current is NamePrompt.Rename) Res.string.files_action_rename else Res.string.files_create),
            onDismiss = { prompt = null },
            onConfirm = { name ->
                val error = when (current) {
                    NamePrompt.NewFolder -> platform.createFolder(server.id, path, name)
                    NamePrompt.NewTextFile -> platform.createTextFile(server.id, path, name)
                    is NamePrompt.Rename -> platform.renameItem(server.id, path + current.name, name)
                }
                if (error == null) prompt = null
                refresh(error)
                error
            },
        )
    }
    deleting?.let { name ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(Res.string.files_delete_title, 1)) },
            text = { Text(name + "\n" + stringResource(Res.string.files_delete_message)) },
            confirmButton = {
                Button(
                    onClick = {
                        deleting = null
                        refresh(platform.deleteItem(server.id, path + name))
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = FilesDangerRed, contentColor = Color.White),
                ) { Text(stringResource(Res.string.files_action_delete)) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(Res.string.files_cancel)) } },
        )
    }
}

@Composable
private fun FileActionChip(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    AssistChip(
        onClick = onClick,
        label = { Text(label, color = MaterialTheme.colorScheme.onSurface) },
        leadingIcon = { Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(AssistChipDefaults.IconSize)) },
    )
}

@Composable
private fun FileRow(
    entry: ServerFileEntry,
    operations: Boolean,
    canExport: Boolean,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Surface(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(modifier = Modifier.padding(start = 14.dp, end = 4.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(
                if (entry.isDirectory) Icons.Outlined.Folder else Icons.Outlined.Description,
                null,
                tint = if (entry.isDirectory) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(entry.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val subtitle = if (entry.isDirectory) entry.childCount?.let { "$it item(s)" }.orEmpty() else entry.sizeBytes?.let(::sizeLabel).orEmpty()
                if (subtitle.isNotEmpty()) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (operations) {
                Box {
                    IconButton(onClick = { menu = true }) {
                        Icon(Icons.Outlined.MoreVert, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text(stringResource(Res.string.files_action_rename), color = MaterialTheme.colorScheme.onSurface) }, onClick = { menu = false; onRename() })
                        if (canExport) {
                            DropdownMenuItem(text = { Text(stringResource(Res.string.files_action_export), color = MaterialTheme.colorScheme.onSurface) }, onClick = { menu = false; onExport() })
                        }
                        DropdownMenuItem(text = { Text(stringResource(Res.string.files_action_delete), color = FilesDangerRed) }, onClick = { menu = false; onDelete() })
                    }
                }
            } else if (entry.isDirectory) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Name entry for New folder, New text file and Rename. [onConfirm] returns an error to show, or null. */
@Composable
private fun NameDialog(title: String, initial: String, confirm: String, onDismiss: () -> Unit, onConfirm: (String) -> String?) {
    var name by remember { mutableStateOf(initial) }
    var error by remember { mutableStateOf<String?>(null) }
    val shownError = error
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = {
                    name = it
                    error = null
                },
                label = { Text(stringResource(Res.string.files_new_name_label)) },
                singleLine = true,
                isError = shownError != null,
                supportingText = if (shownError != null) {
                    { Text(shownError) }
                } else {
                    null
                },
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            Button(onClick = {
                val problem = ServerStorageLayout.fileNameProblem(name.trim())
                error = problem ?: onConfirm(name.trim())
            }) { Text(confirm) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.files_cancel)) } },
    )
}

/**
 * The text viewer and editor for one file in a server's folder. The running server's
 * logs/latest.log opens read-only, as on Android.
 */
@Composable
internal fun FileEditorScreen(state: AppState, file: ServerFileRef, onClose: () -> Unit) {
    val platform = state.platform
    var revision by remember { mutableStateOf(0) }
    val result = remember(file, revision) { platform.readTextFile(file.serverId, file.path) }
    val loaded = (result as? TextFileResult.Text)?.text
    var text by remember(file, revision) { mutableStateOf(loaded.orEmpty()) }
    var message by remember { mutableStateOf<String?>(null) }
    var confirmClose by remember { mutableStateOf(false) }
    val engineState = state.engine.currentState
    val runningLog = file.path == listOf(ServerStorageLayout.LOGS_DIR_NAME, ServerStorageLayout.LATEST_LOG_FILE_NAME) &&
        engineState.serverId == file.serverId &&
        engineState.runState.toServerRunState() in ACTIVE_RUN_STATES
    val readOnly = runningLog || !platform.fileOperationsSupported
    val dirty = loaded != null && text != loaded
    val savedText = stringResource(Res.string.editor_saved)

    fun close() {
        if (dirty) confirmClose = true else onClose()
    }

    fun save(): Boolean {
        val error = platform.writeTextFile(file.serverId, file.path, text)
        message = error ?: savedText
        if (error == null) {
            revision++
            state.filesRevision++
        }
        return error == null
    }

    LaunchedEffect(file) { message = null }

    Column(modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).imePadding().padding(horizontal = 12.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { close() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(Res.string.editor_close), tint = MaterialTheme.colorScheme.onSurface)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(file.path.last(), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    if (readOnly) stringResource(Res.string.editor_read_only) else stringResource(Res.string.editor_lines, text.count { it == '\n' } + 1),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (runningLog) {
                TextButton(onClick = { revision++ }) { Text(stringResource(Res.string.editor_reload)) }
            } else if (!readOnly && loaded != null) {
                Button(onClick = { save() }, enabled = dirty) { Text(stringResource(Res.string.editor_save)) }
            }
        }
        if (runningLog) {
            Text(stringResource(Res.string.editor_running_log_warning), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
        Spacer(Modifier.height(8.dp))
        when (result) {
            is TextFileResult.Text -> OutlinedTextField(
                value = text,
                onValueChange = { if (!readOnly) text = it },
                readOnly = readOnly,
                textStyle = TextStyle(fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurface, fontSize = MaterialTheme.typography.bodySmall.fontSize),
                modifier = Modifier.fillMaxWidth().weight(1f),
            )
            is TextFileResult.TooLarge -> EmptyState(
                icon = Icons.Outlined.Description,
                title = stringResource(Res.string.editor_too_large_title),
                description = stringResource(Res.string.editor_too_large_message, sizeLabel(result.sizeBytes), sizeLabel(result.limitBytes)),
            )
            TextFileResult.NotText -> EmptyState(
                icon = Icons.Outlined.Description,
                title = stringResource(Res.string.editor_not_text_title),
                description = stringResource(Res.string.editor_not_text_message),
            )
            is TextFileResult.Failed -> EmptyState(
                icon = Icons.Outlined.Description,
                title = stringResource(Res.string.editor_load_failed_title),
                description = result.reason,
            )
        }
    }

    if (confirmClose) {
        AlertDialog(
            onDismissRequest = { confirmClose = false },
            title = { Text(stringResource(Res.string.editor_unsaved_title)) },
            text = { Text(stringResource(Res.string.editor_unsaved_message, file.path.last())) },
            confirmButton = {
                Button(onClick = {
                    confirmClose = false
                    if (save()) onClose()
                }) { Text(stringResource(Res.string.editor_save)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    confirmClose = false
                    onClose()
                }) { Text(stringResource(Res.string.editor_discard)) }
            },
        )
    }
}
