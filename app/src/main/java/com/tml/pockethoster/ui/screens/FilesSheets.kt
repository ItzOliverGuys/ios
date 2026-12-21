package com.tml.pockethoster.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.NoteAdd
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tml.pockethoster.R
import com.tml.pockethoster.ui.theme.UiTokens
import com.tml.pockethoster.data.TmlServerCopier
import com.tml.pockethoster.data.ServerFiles
import com.tml.pockethoster.data.SharedDocument
import com.tml.pockethoster.data.SharedStorageRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Sheets and dialogs used by [FilesScreen]. Only one is ever shown at a time. */

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FilesBottomSheet(
    onDismiss: () -> Unit,
    sheetState: SheetState,
    content: @Composable () -> Unit,
) {
    // ModalBottomSheet handles Android back, scrim taps and the navigation-bar insets.
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = UiTokens.sheetContainerColor(),
        scrimColor = UiTokens.sheetScrimColor(),
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, bottom = 16.dp),
        ) {
            content()
        }
    }
}

/** "Add to {server name}" sheet with exactly four ways to add content to the current folder. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddToServerSheet(
    serverName: String,
    onImportFiles: () -> Unit,
    onImportFolder: () -> Unit,
    onNewFolder: () -> Unit,
    onNewTextFile: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    fun closeThen(action: () -> Unit) {
        scope.launch { sheetState.hide() }.invokeOnCompletion { action() }
    }
    FilesBottomSheet(onDismiss = onDismiss, sheetState = sheetState) {
        Text(
            text = stringResource(R.string.files_add_title, serverName),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(modifier = Modifier.height(14.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AddAction(
                icon = Icons.Outlined.Upload,
                title = stringResource(R.string.files_add_import_files),
                subtitle = stringResource(R.string.files_add_import_files_hint),
                onClick = { closeThen(onImportFiles) },
            )
            AddAction(
                icon = Icons.Outlined.Folder,
                title = stringResource(R.string.files_add_import_folder),
                subtitle = stringResource(R.string.files_add_import_folder_hint),
                onClick = { closeThen(onImportFolder) },
            )
            AddAction(
                icon = Icons.Outlined.CreateNewFolder,
                title = stringResource(R.string.files_add_new_folder),
                subtitle = stringResource(R.string.files_add_new_folder_hint),
                onClick = { closeThen(onNewFolder) },
            )
            AddAction(
                icon = Icons.AutoMirrored.Outlined.NoteAdd,
                title = stringResource(R.string.files_add_new_text),
                subtitle = stringResource(R.string.files_add_new_text_hint),
                onClick = { closeThen(onNewTextFile) },
            )
        }
    }
}

/** One full-width row: icon on the left, title with subtitle below, chevron on the right. */
@Composable
private fun AddAction(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 64.dp)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SheetIcon(icon = icon)
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SheetIcon(icon: ImageVector, size: Int = 42, tint: Color? = null) {
    val color = tint ?: MaterialTheme.colorScheme.primary
    Surface(
        modifier = Modifier.size(size.dp),
        shape = RoundedCornerShape((size * 0.3f).dp),
        color = color.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.35f)),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size((size / 2 + 1).dp),
                tint = color,
            )
        }
    }
}

enum class NameSheetMode { NewFolder, NewTextFile, Rename }

/**
 * "Add new folder" / "Add new text file" sheet and the rename sheet.
 * Layout: the relevant icon, the title, the name input, a full-width Create button and Cancel
 * below it. [onConfirm] receives a name that already passed client-side validation; the caller
 * reports failures through [error] and closes the sheet on success.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NameInputSheet(
    mode: NameSheetMode,
    initialName: String,
    busy: Boolean,
    error: String?,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var value by remember {
        val dot = initialName.lastIndexOf('.')
        val end = if (mode == NameSheetMode.Rename && dot > 0) dot else initialName.length
        mutableStateOf(TextFieldValue(initialName, TextRange(0, end)))
    }
    var localError by remember { mutableStateOf<String?>(null) }
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }

    fun submit() {
        val name = value.text.trim()
        val problem = SharedStorageRepository.fileNameProblem(name)
        localError = problem
        if (problem == null) onConfirm(name)
    }

    val title = when (mode) {
        NameSheetMode.NewFolder -> stringResource(R.string.files_name_sheet_folder_title)
        NameSheetMode.NewTextFile -> stringResource(R.string.files_name_sheet_text_file_title)
        NameSheetMode.Rename -> stringResource(R.string.files_rename_title)
    }
    val icon = when (mode) {
        NameSheetMode.NewFolder -> Icons.Outlined.CreateNewFolder
        NameSheetMode.NewTextFile -> Icons.AutoMirrored.Outlined.NoteAdd
        NameSheetMode.Rename -> Icons.Outlined.DriveFileRenameOutline
    }
    val hint = when (mode) {
        NameSheetMode.NewFolder -> stringResource(R.string.files_new_folder_hint)
        NameSheetMode.NewTextFile -> stringResource(R.string.files_new_text_hint)
        NameSheetMode.Rename -> stringResource(R.string.files_rename_hint)
    }
    FilesBottomSheet(
        onDismiss = { if (!busy) onDismiss() },
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            SheetIcon(icon = icon, size = 56)
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = hint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        Spacer(modifier = Modifier.height(16.dp))
        val shownError = localError ?: error
        OutlinedTextField(
            value = value,
            onValueChange = {
                value = it
                localError = null
            },
            label = { Text(stringResource(R.string.files_new_name_label)) },
            singleLine = true,
            isError = shownError != null,
            supportingText = { if (shownError != null) Text(shownError) },
            enabled = !busy,
            shape = RoundedCornerShape(14.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { if (!busy) submit() }),
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focusRequester),
        )
        Spacer(modifier = Modifier.height(12.dp))
        Button(
            onClick = { submit() },
            enabled = !busy && value.text.isNotBlank(),
            shape = RoundedCornerShape(50),
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp),
        ) {
            if (busy) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            } else {
                Text(
                    text = stringResource(
                        if (mode == NameSheetMode.Rename) R.string.files_action_rename else R.string.files_create,
                    ),
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        TextButton(
            onClick = {
                scope.launch { sheetState.hide() }.invokeOnCompletion { onDismiss() }
            },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = stringResource(R.string.files_cancel),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * Per-item sheet opened from a row's ⋮ button (or by tapping a file): the item's header, quick
 * actions (Copy, Cut, Move, ZIP), then Rename, Export, Select, Details and Delete. Actions that
 * do not apply to the item (provider limits) are not shown.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ItemActionsSheet(
    icon: ImageVector,
    highlighted: Boolean,
    name: String,
    detail: String,
    canMove: Boolean,
    canRename: Boolean,
    canDelete: Boolean,
    onCopy: () -> Unit,
    onCut: () -> Unit,
    onMove: () -> Unit,
    onZip: () -> Unit,
    onRename: () -> Unit,
    onExport: () -> Unit,
    onSelect: () -> Unit,
    onDetails: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    FilesBottomSheet(onDismiss = onDismiss, sheetState = sheetState) {
        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SheetIcon(
                    icon = icon,
                    size = 48,
                    tint = if (highlighted) null else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QuickAction(Icons.Outlined.ContentCopy, stringResource(R.string.files_action_copy), onCopy, Modifier.weight(1f))
                if (canMove) {
                    QuickAction(Icons.Outlined.ContentCut, stringResource(R.string.files_action_cut), onCut, Modifier.weight(1f))
                    QuickAction(
                        Icons.AutoMirrored.Outlined.DriveFileMove,
                        stringResource(R.string.files_action_move_short),
                        onMove,
                        Modifier.weight(1f),
                    )
                }
                QuickAction(Icons.Outlined.FolderZip, stringResource(R.string.files_action_zip), onZip, Modifier.weight(1f))
            }
            Spacer(modifier = Modifier.height(12.dp))
            if (canRename) {
                SheetListAction(Icons.Outlined.DriveFileRenameOutline, stringResource(R.string.files_action_rename), null, onRename)
            }
            SheetListAction(
                Icons.Outlined.FileUpload,
                stringResource(R.string.files_action_export),
                stringResource(R.string.files_export_subtitle),
                onExport,
            )
            SheetListAction(Icons.Outlined.CheckBox, stringResource(R.string.files_action_select), null, onSelect)
            SheetListAction(Icons.Outlined.Info, stringResource(R.string.files_action_details), null, onDetails)
            if (canDelete) {
                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 6.dp),
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
                SheetListAction(
                    Icons.Outlined.Delete,
                    stringResource(R.string.files_action_delete),
                    null,
                    onDelete,
                    destructive = true,
                )
            }
        }
    }
}

@Composable
private fun QuickAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier.padding(vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp),
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SheetListAction(
    icon: ImageVector,
    title: String,
    subtitle: String?,
    onClick: () -> Unit,
    destructive: Boolean = false,
) {
    val color = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (destructive) color else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp),
        )
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge, color = color)
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * Destination picker for "Move to...". Its root is the current server's own folder: it cannot
 * go above it, so only folders inside this server are offered. Invalid destinations (the
 * items' own folder, a selected folder or one of its subfolders) are disabled.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MoveDestinationSheet(
    filesProvider: () -> ServerFiles?,
    serverName: String,
    startPath: List<String>,
    sourcePaths: List<List<String>>,
    onMove: (List<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var path by remember { mutableStateOf(startPath) }
    var folders by remember { mutableStateOf<List<SharedDocument>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }

    LaunchedEffect(path) {
        loading = true
        failed = false
        val target = path
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val files = filesProvider() ?: throw SecurityException("Storage access revoked")
                files.listFolders(target)
            }
        }
        loading = false
        result.onSuccess { folders = it }.onFailure {
            folders = emptyList()
            failed = true
        }
    }

    val sourceParent = sourcePaths.firstOrNull()?.dropLast(1)
    val validDestination = path != sourceParent &&
        sourcePaths.none { SharedStorageRepository.isPathInside(path, it) }
    val parent = ServerFiles.parentOf(path)

    FilesBottomSheet(onDismiss = onDismiss, sheetState = sheetState) {
        Text(
            text = stringResource(R.string.files_move_title),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { parent?.let { path = it } }, enabled = parent != null) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.files_up),
                )
            }
            Text(
                text = (listOf(serverName) + path).joinToString(" › "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 120.dp, max = 320.dp),
            contentAlignment = Alignment.Center,
        ) {
            when {
                loading -> CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                failed -> Text(
                    text = stringResource(R.string.files_load_failed_title),
                    color = MaterialTheme.colorScheme.error,
                )
                folders.isEmpty() -> Text(
                    text = stringResource(R.string.files_move_no_subfolders),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(folders, key = { it.id }) { folder ->
                        val folderPath = path + folder.name
                        val blocked = sourcePaths.any { SharedStorageRepository.isPathInside(folderPath, it) }
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !blocked, role = Role.Button) { path = folderPath },
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Folder,
                                    contentDescription = null,
                                    tint = if (blocked) {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    } else {
                                        MaterialTheme.colorScheme.primary
                                    },
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Text(
                                    text = folder.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (blocked) {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (!blocked) {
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
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
        Button(
            onClick = { onMove(path) },
            enabled = validDestination && !loading && !failed,
            shape = RoundedCornerShape(50),
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp),
        ) {
            Text(stringResource(R.string.files_move_here), fontWeight = FontWeight.SemiBold)
        }
        Spacer(modifier = Modifier.height(4.dp))
        TextButton(
            onClick = { scope.launch { sheetState.hide() }.invokeOnCompletion { onDismiss() } },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.files_cancel), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun DetailsDialog(
    rows: List<Pair<String, String>>,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Outlined.Info, contentDescription = null) },
        title = { Text(stringResource(R.string.files_action_details)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                rows.forEach { (label, value) ->
                    Column {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(text = value, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.files_close)) }
        },
    )
}

@Composable
fun DeleteConfirmDialog(
    count: Int,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    /** Server-relative paths being deleted; tModLoader core items get an extra warning. */
    paths: List<List<String>> = emptyList(),
) {
    val coreItems = paths.filter { TmlServerCopier.isCoreItem(it) }.map { it.last() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.files_delete_title, count)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.files_delete_message))
                if (coreItems.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.files_delete_core_warning, coreItems.joinToString(", ")),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(
                    text = stringResource(R.string.files_action_delete),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.files_cancel))
            }
        },
    )
}
