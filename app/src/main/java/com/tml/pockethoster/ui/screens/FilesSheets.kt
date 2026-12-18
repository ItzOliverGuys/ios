package com.tml.pockethoster.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.NoteAdd
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tml.pockethoster.R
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
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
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

/** "Add to {server name}" sheet with the four ways to add content to the current folder. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddToServerSheet(
    targetName: String,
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
            text = stringResource(R.string.files_add_title, targetName),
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
private fun SheetIcon(icon: ImageVector) {
    Surface(
        modifier = Modifier.size(42.dp),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

enum class NameSheetMode { NewFolder, NewTextFile, Rename }

/**
 * Name input sheet used for "New file or folder" (folder or text file) and for rename.
 * [onConfirm] receives a name that already passed client-side validation; the caller reports
 * failures through [error] and closes the sheet on success.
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

    val title = if (mode == NameSheetMode.Rename) {
        stringResource(R.string.files_rename_title)
    } else {
        stringResource(R.string.files_new_item_title)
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
        Row(verticalAlignment = Alignment.CenterVertically) {
            SheetIcon(icon = icon)
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = hint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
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
        Spacer(modifier = Modifier.height(16.dp))
        Button(
            onClick = { submit() },
            enabled = !busy && value.text.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (busy) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            } else {
                Text(
                    stringResource(
                        if (mode == NameSheetMode.Rename) R.string.files_action_rename else R.string.files_create,
                    ),
                )
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedButton(
            onClick = {
                scope.launch { sheetState.hide() }.invokeOnCompletion { onDismiss() }
            },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.files_cancel))
        }
    }
}

/**
 * Destination picker for "Move to…". Browses folders inside the managed directory only and
 * disables destinations that are invalid for the selected items.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MoveDestinationSheet(
    repositoryProvider: () -> SharedStorageRepository?,
    startPath: List<String>,
    sourcePaths: List<List<String>>,
    segmentLabel: (index: Int, segment: String) -> String,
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
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val repository = repositoryProvider() ?: throw SecurityException("Storage access revoked")
                repository.listDirectory(path).filter { it.isDirectory }
            }
        }
        loading = false
        result.onSuccess { folders = it }.onFailure {
            folders = emptyList()
            failed = true
        }
    }

    val sourceParent = sourcePaths.firstOrNull()?.dropLast(1)
    val validDestination = SharedStorageRepository.canCreateIn(path) &&
        path != sourceParent &&
        sourcePaths.none { SharedStorageRepository.isPathInside(path, it) }

    FilesBottomSheet(onDismiss = onDismiss, sheetState = sheetState) {
        Text(
            text = stringResource(R.string.files_move_title),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { path = path.dropLast(1) }, enabled = path.isNotEmpty()) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.files_up),
                )
            }
            Text(
                text = (listOf(SharedStorageRepository.APP_DIR_NAME) +
                    path.mapIndexed { index, segment -> segmentLabel(index, segment) })
                    .joinToString(" / "),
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
                                    text = segmentLabel(path.size, folder.name),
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
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.files_move_here))
        }
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedButton(
            onClick = { scope.launch { sheetState.hide() }.invokeOnCompletion { onDismiss() } },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.files_cancel))
        }
    }
}

@Composable
fun DeleteConfirmDialog(
    count: Int,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.files_delete_title, count)) },
        text = { Text(stringResource(R.string.files_delete_message)) },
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
