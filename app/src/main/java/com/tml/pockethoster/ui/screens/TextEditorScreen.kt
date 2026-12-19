package com.tml.pockethoster.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tml.pockethoster.R
import com.tml.pockethoster.data.LineEnding
import com.tml.pockethoster.data.ServerFiles
import com.tml.pockethoster.data.TextFileRead
import com.tml.pockethoster.data.TextFiles
import com.tml.pockethoster.data.TextFormat
import com.tml.pockethoster.ui.model.TextEditHistory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private sealed interface EditorLoad {
    data object Loading : EditorLoad
    data class Ready(val format: TextFormat, val sizeBytes: Long) : EditorLoad
    data class TooLarge(val sizeBytes: Long, val limitBytes: Long) : EditorLoad
    data object NotText : EditorLoad
    data class Failed(val message: String) : EditorLoad
}

/** Unsaved text survives rotation only while it is small enough for the saved-state bundle. */
private val draftSaver = Saver<String?, String>(
    save = { draft -> draft?.takeIf { it.length <= MAX_SAVED_DRAFT_CHARS } },
    restore = { it },
)

private const val MAX_SAVED_DRAFT_CHARS = 64 * 1024
private const val MAX_HIGHLIGHTED_MATCHES = 2_000

/**
 * Full-screen text editor for one file inside a server's folder. [path] is server-relative, so
 * nothing outside the server can be opened. Saves go through [ServerFiles.writeText], which
 * replaces the file atomically. A log of a running server opens read-only.
 */
@Composable
internal fun TextEditorScreen(
    files: ServerFiles,
    path: List<String>,
    serverName: String,
    serverRunning: Boolean,
    onClose: () -> Unit,
    onSaved: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val fileName = path.last()
    val readOnly = serverRunning && TextFiles.extensionOf(fileName) == "log"

    var load by remember { mutableStateOf<EditorLoad>(EditorLoad.Loading) }
    var reloadKey by remember { mutableIntStateOf(0) }
    var original by remember { mutableStateOf("") }
    var value by remember { mutableStateOf(TextFieldValue("")) }
    var draft by rememberSaveable(stateSaver = draftSaver) { mutableStateOf<String?>(null) }
    val history = remember { TextEditHistory("") }
    var canUndo by remember { mutableStateOf(false) }
    var canRedo by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var confirmClose by remember { mutableStateOf(false) }

    var findOpen by rememberSaveable { mutableStateOf(false) }
    var findQuery by rememberSaveable { mutableStateOf("") }
    var matchIndex by remember { mutableIntStateOf(-1) }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val verticalScroll = rememberScrollState()
    val horizontalScroll = rememberScrollState()

    val ready = load as? EditorLoad.Ready
    val dirty = ready != null && !readOnly && value.text != original

    fun syncHistoryFlags() {
        canUndo = history.canUndo
        canRedo = history.canRedo
    }

    LaunchedEffect(path, reloadKey) {
        load = EditorLoad.Loading
        val result = withContext(Dispatchers.IO) { runCatching { files.readText(path) } }
        load = result.fold(
            onSuccess = { read ->
                when (read) {
                    is TextFileRead.Loaded -> {
                        original = read.text
                        // A draft restored after rotation wins over the file on disk.
                        val start = draft?.takeIf { !readOnly } ?: read.text
                        value = TextFieldValue(start)
                        history.reset(start)
                        syncHistoryFlags()
                        EditorLoad.Ready(read.format, read.sizeBytes)
                    }
                    is TextFileRead.TooLarge -> EditorLoad.TooLarge(read.sizeBytes, read.limitBytes)
                    TextFileRead.NotText -> EditorLoad.NotText
                }
            },
            onFailure = {
                EditorLoad.Failed(it.message?.takeIf { m -> m.isNotBlank() } ?: context.getString(R.string.files_operation_error))
            },
        )
    }

    fun updateText(next: TextFieldValue) {
        if (readOnly) return
        if (next.text != value.text) {
            history.record(next.text, System.currentTimeMillis())
            syncHistoryFlags()
            draft = if (next.text != original) next.text else null
        }
        value = next
    }

    fun applyHistory(text: String?) {
        text ?: return
        value = TextFieldValue(text, TextRange(text.length.coerceAtMost(value.selection.end)))
        draft = if (text != original) text else null
        syncHistoryFlags()
    }

    fun save(closeAfter: Boolean) {
        val format = (load as? EditorLoad.Ready)?.format ?: return
        if (saving || readOnly) return
        val text = value.text
        saving = true
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { files.writeText(path, text, format) } }
            saving = false
            result.onSuccess { saved ->
                original = text
                draft = null
                load = EditorLoad.Ready(format, saved.sizeBytes ?: TextFiles.encode(text, format).size.toLong())
                onSaved()
                if (closeAfter) {
                    onClose()
                } else {
                    snackbarHostState.showSnackbar(context.getString(R.string.editor_saved))
                }
            }.onFailure {
                confirmClose = false
                val reason = it.message?.takeIf { m -> m.isNotBlank() } ?: context.getString(R.string.files_operation_error)
                snackbarHostState.showSnackbar(context.getString(R.string.editor_save_failed, reason))
            }
        }
    }

    fun requestClose() {
        if (dirty) confirmClose = true else onClose()
    }

    val matches = remember(value.text, findQuery, findOpen) {
        if (findOpen) TextFiles.findMatches(value.text, findQuery) else emptyList()
    }
    LaunchedEffect(matches) {
        if (matchIndex >= matches.size) matchIndex = if (matches.isEmpty()) -1 else 0
    }

    fun goToMatch(index: Int) {
        if (matches.isEmpty()) return
        val wrapped = ((index % matches.size) + matches.size) % matches.size
        matchIndex = wrapped
        val start = matches[wrapped]
        value = value.copy(selection = TextRange(start, start + findQuery.length))
        layout?.let { scrollToOffset(scope, it, start, verticalScroll, horizontalScroll) }
    }

    BackHandler {
        when {
            findOpen -> {
                findOpen = false
                matchIndex = -1
            }
            else -> requestClose()
        }
    }

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier
                .widthIn(max = 900.dp)
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 12.dp),
        ) {
            EditorTopBar(
                fileName = fileName,
                serverName = serverName,
                canSave = dirty && !saving,
                saving = saving,
                showFind = ready != null,
                onBack = { requestClose() },
                onFind = {
                    findOpen = !findOpen
                    if (!findOpen) matchIndex = -1
                },
                onSave = { save(closeAfter = false) },
            )
            Spacer(modifier = Modifier.height(8.dp))
            when (val state = load) {
                EditorLoad.Loading -> EditorMessage(
                    title = stringResource(R.string.editor_loading),
                    message = null,
                    loading = true,
                )
                is EditorLoad.TooLarge -> EditorMessage(
                    title = stringResource(R.string.editor_too_large_title),
                    message = stringResource(
                        R.string.editor_too_large_message,
                        formatFileSize(state.sizeBytes),
                        formatFileSize(state.limitBytes),
                    ),
                )
                EditorLoad.NotText -> EditorMessage(
                    title = stringResource(R.string.editor_not_text_title),
                    message = stringResource(R.string.editor_not_text_message),
                )
                is EditorLoad.Failed -> EditorMessage(
                    title = stringResource(R.string.editor_load_failed_title),
                    message = state.message,
                    onRetry = { reloadKey += 1 },
                )
                is EditorLoad.Ready -> {
                    if (readOnly) {
                        RunningLogBanner(onReload = { reloadKey += 1 })
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                    if (findOpen) {
                        FindBar(
                            query = findQuery,
                            matchIndex = matchIndex,
                            matchCount = matches.size,
                            onQueryChange = {
                                findQuery = it
                                matchIndex = -1
                            },
                            onNext = { goToMatch(matchIndex + 1) },
                            onPrevious = { goToMatch(if (matchIndex < 0) -1 else matchIndex - 1) },
                            onClose = {
                                findOpen = false
                                matchIndex = -1
                            },
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                    EditorInfoRow(
                        sizeBytes = state.sizeBytes,
                        lineCount = remember(value.text) { value.text.count { it == '\n' } + 1 },
                        format = state.format,
                        readOnly = readOnly,
                        canUndo = canUndo && !readOnly,
                        canRedo = canRedo && !readOnly,
                        onUndo = { applyHistory(history.undo()) },
                        onRedo = { applyHistory(history.redo()) },
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    CodeArea(
                        value = value,
                        onValueChange = ::updateText,
                        readOnly = readOnly,
                        matches = matches,
                        matchLength = findQuery.length,
                        currentMatch = matchIndex,
                        verticalScroll = verticalScroll,
                        horizontalScroll = horizontalScroll,
                        onLayout = { layout = it },
                        modifier = Modifier.weight(1f),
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

    if (confirmClose) {
        AlertDialog(
            onDismissRequest = { if (!saving) confirmClose = false },
            title = { Text(stringResource(R.string.editor_unsaved_title)) },
            text = { Text(stringResource(R.string.editor_unsaved_message, fileName)) },
            confirmButton = {
                TextButton(onClick = { save(closeAfter = true) }, enabled = !saving) {
                    Text(stringResource(if (saving) R.string.editor_saving else R.string.editor_save))
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { confirmClose = false }, enabled = !saving) {
                        Text(stringResource(R.string.editor_cancel))
                    }
                    TextButton(
                        onClick = {
                            confirmClose = false
                            draft = null
                            onClose()
                        },
                        enabled = !saving,
                    ) {
                        Text(
                            text = stringResource(R.string.editor_discard),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            },
        )
    }
}

private fun scrollToOffset(
    scope: CoroutineScope,
    layout: TextLayoutResult,
    offset: Int,
    vertical: ScrollState,
    horizontal: ScrollState,
) {
    val safe = offset.coerceIn(0, layout.layoutInput.text.length)
    val line = layout.getLineForOffset(safe)
    val top = layout.getLineTop(line)
    val x = layout.getHorizontalPosition(safe, usePrimaryDirection = true)
    scope.launch {
        vertical.animateScrollTo((top - vertical.viewportSize / 3f).toInt().coerceAtLeast(0))
    }
    scope.launch {
        horizontal.animateScrollTo((x - horizontal.viewportSize / 4f).toInt().coerceAtLeast(0))
    }
}

@Composable
private fun EditorTopBar(
    fileName: String,
    serverName: String,
    canSave: Boolean,
    saving: Boolean,
    showFind: Boolean,
    onBack: () -> Unit,
    onFind: () -> Unit,
    onSave: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = stringResource(R.string.editor_close),
                tint = MaterialTheme.colorScheme.onSurface,
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = fileName,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = serverName,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (showFind) {
            IconButton(onClick = onFind) {
                Icon(
                    imageVector = Icons.Outlined.Search,
                    contentDescription = stringResource(R.string.editor_find),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(modifier = Modifier.width(4.dp))
        Button(onClick = onSave, enabled = canSave) {
            if (saving) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
            } else {
                Text(stringResource(R.string.editor_save))
            }
        }
    }
}

@Composable
private fun EditorInfoRow(
    sizeBytes: Long,
    lineCount: Int,
    format: TextFormat,
    readOnly: Boolean,
    canUndo: Boolean,
    canRedo: Boolean,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (readOnly) {
            Icon(
                imageVector = Icons.Outlined.Lock,
                contentDescription = stringResource(R.string.editor_read_only),
                modifier = Modifier.size(14.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.width(6.dp))
        }
        val linesLabel = stringResource(R.string.editor_lines, lineCount)
        val parts = listOf(
            formatFileSize(sizeBytes),
            linesLabel,
            if (format.hasBom) "UTF-8 BOM" else "UTF-8",
            if (format.lineEnding == LineEnding.CrLf) "CRLF" else "LF",
        )
        Text(
            text = parts.joinToString(" · "),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        IconButton(onClick = onUndo, enabled = canUndo) {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.Undo,
                contentDescription = stringResource(R.string.editor_undo),
            )
        }
        IconButton(onClick = onRedo, enabled = canRedo) {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.Redo,
                contentDescription = stringResource(R.string.editor_redo),
            )
        }
    }
}

@Composable
private fun FindBar(
    query: String,
    matchIndex: Int,
    matchCount: Int,
    onQueryChange: (String) -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onClose: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier.weight(1f),
            singleLine = true,
            placeholder = { Text(stringResource(R.string.editor_find_placeholder)) },
            leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
            supportingText = null,
            trailingIcon = {
                if (query.isNotEmpty()) {
                    Text(
                        text = if (matchCount == 0) {
                            stringResource(R.string.editor_find_none)
                        } else {
                            stringResource(R.string.editor_find_count, (matchIndex + 1).coerceAtLeast(0), matchCount)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(end = 12.dp),
                    )
                }
            },
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                imeAction = ImeAction.Search,
            ),
            keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { onNext() }),
            shape = RoundedCornerShape(16.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            ),
        )
        IconButton(onClick = onPrevious, enabled = matchCount > 0) {
            Icon(Icons.Outlined.KeyboardArrowUp, contentDescription = stringResource(R.string.editor_find_previous))
        }
        IconButton(onClick = onNext, enabled = matchCount > 0) {
            Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = stringResource(R.string.editor_find_next))
        }
        IconButton(onClick = onClose) {
            Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.editor_find_close))
        }
    }
}

@Composable
private fun RunningLogBanner(onReload: () -> Unit) {
    val tint = MaterialTheme.colorScheme.tertiary
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = tint.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, tint.copy(alpha = 0.4f)),
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = stringResource(R.string.editor_running_log_warning),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onReload) { Text(stringResource(R.string.editor_reload)) }
        }
    }
}

@Composable
private fun EditorMessage(
    title: String,
    message: String?,
    loading: Boolean = false,
    onRetry: (() -> Unit)? = null,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (loading) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
        } else {
            Icon(
                imageVector = Icons.Outlined.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(40.dp),
            )
        }
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
        )
        if (message != null) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        if (onRetry != null) {
            Spacer(modifier = Modifier.height(12.dp))
            Button(onClick = onRetry) { Text(stringResource(R.string.files_retry)) }
        }
    }
}

/**
 * The monospace text with a line-number gutter. Lines never wrap, so the gutter lines up with
 * the text; long lines scroll sideways. Both scroll vertically together.
 */
@Composable
private fun CodeArea(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    readOnly: Boolean,
    matches: List<Int>,
    matchLength: Int,
    currentMatch: Int,
    verticalScroll: ScrollState,
    horizontalScroll: ScrollState,
    onLayout: (TextLayoutResult) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val codeStyle = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontSize = 13.sp,
        lineHeight = 19.sp,
        color = colors.onSurface,
    )
    val lineCount = remember(value.text) { value.text.count { it == '\n' } + 1 }
    val gutterText = remember(lineCount) { (1..lineCount).joinToString("\n") }
    val gutterDigits = lineCount.toString().length.coerceAtLeast(2)
    val matchColor = colors.primary.copy(alpha = 0.28f)
    val currentColor = colors.primary.copy(alpha = 0.62f)
    val transformation = remember(matches, matchLength, currentMatch, matchColor, currentColor) {
        if (matches.isEmpty() || matchLength == 0) {
            VisualTransformation.None
        } else {
            MatchHighlight(matches, matchLength, currentMatch, matchColor, currentColor)
        }
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = colors.surfaceContainerHigh,
        border = BorderStroke(1.dp, colors.outlineVariant),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val viewportHeight = maxHeight
            val viewportWidth = maxWidth
            val density = LocalDensity.current
            val gutterWidth = with(density) { (codeStyle.fontSize.toPx() * 0.62f * gutterDigits).toDp() } + 20.dp
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(verticalScroll),
            ) {
                Text(
                    text = gutterText,
                    style = codeStyle.copy(color = colors.onSurfaceVariant.copy(alpha = 0.7f), textAlign = TextAlign.End),
                    softWrap = false,
                    modifier = Modifier
                        .width(gutterWidth)
                        .padding(top = 10.dp, bottom = 10.dp, end = 10.dp),
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(horizontalScroll),
                ) {
                    BasicTextField(
                        value = value,
                        onValueChange = onValueChange,
                        readOnly = readOnly,
                        textStyle = codeStyle,
                        cursorBrush = SolidColor(colors.primary),
                        visualTransformation = transformation,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.None,
                            autoCorrectEnabled = false,
                        ),
                        onTextLayout = onLayout,
                        modifier = Modifier
                            .widthIn(min = viewportWidth - gutterWidth)
                            .heightIn(min = viewportHeight)
                            .padding(top = 10.dp, bottom = 10.dp, end = 16.dp),
                    )
                }
            }
        }
    }
}

/** Highlights find matches without changing the text, so offsets map one to one. */
private class MatchHighlight(
    private val matches: List<Int>,
    private val length: Int,
    private val current: Int,
    private val matchColor: androidx.compose.ui.graphics.Color,
    private val currentColor: androidx.compose.ui.graphics.Color,
) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val styled = buildAnnotatedString {
            append(text)
            val end = text.length
            val first = (current - MAX_HIGHLIGHTED_MATCHES / 2).coerceAtLeast(0)
            val last = (first + MAX_HIGHLIGHTED_MATCHES).coerceAtMost(matches.size)
            for (i in first until last) {
                val start = matches[i]
                if (start + length > end) continue
                addStyle(SpanStyle(background = if (i == current) currentColor else matchColor), start, start + length)
            }
        }
        return TransformedText(styled, OffsetMapping.Identity)
    }

    override fun equals(other: Any?): Boolean =
        other is MatchHighlight && other.matches == matches && other.length == length &&
            other.current == current && other.matchColor == matchColor && other.currentColor == currentColor

    override fun hashCode(): Int = (matches.hashCode() * 31 + length) * 31 + current
}
