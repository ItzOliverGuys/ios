package com.tml.pockethoster.ui.screens

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.provider.DocumentsContract
import android.text.format.DateUtils
import android.webkit.MimeTypeMap
import androidx.activity.compose.BackHandler
import com.tml.pockethoster.ui.components.LocalTabVisible
import com.tml.pockethoster.ui.components.ToolBadge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.automirrored.outlined.WrapText
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.Immutable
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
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
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.rememberTextMeasurer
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
import com.tml.pockethoster.ui.model.SyntaxHighlighter
import com.tml.pockethoster.ui.model.SyntaxToken
import com.tml.pockethoster.ui.model.TextEditHistory
import com.tml.pockethoster.ui.model.TextScreenBack
import com.tml.pockethoster.ui.model.TextScreenMode
import com.tml.pockethoster.ui.model.TextScreenModes
import com.tml.pockethoster.ui.model.TokenKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private sealed interface EditorLoad {
    data object Loading : EditorLoad
    data class Ready(val format: TextFormat, val sizeBytes: Long, val lastModified: Long?) : EditorLoad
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

/** The editor recolours on every keystroke, so it colours smaller files than the viewer does. */
private const val MAX_EDIT_HIGHLIGHT_CHARS = 128 * 1024

/** Lines longer than this always wrap in the viewer; a no-wrap row that wide cannot be laid out. */
private const val MAX_NO_WRAP_LINE_CHARS = 4_000

/**
 * Full-screen screen for one text file inside a server's folder. A file opens in a read-only
 * viewer (syntax colouring, search, share); Edit switches the same screen into the editor (line
 * numbers, undo/redo, Save). Save, or back with nothing changed, returns to the viewer.
 *
 * [path] is server-relative, so nothing outside the server can be opened. Saves go through
 * [ServerFiles.writeText], which replaces the file atomically. A log of a running server can
 * only be viewed.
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
    val language = remember(fileName) { SyntaxHighlighter.languageFor(fileName) }

    var load by remember { mutableStateOf<EditorLoad>(EditorLoad.Loading) }
    var reloadKey by remember { mutableIntStateOf(0) }
    var original by remember { mutableStateOf("") }
    var value by remember { mutableStateOf(TextFieldValue("")) }
    var draft by rememberSaveable(stateSaver = draftSaver) { mutableStateOf<String?>(null) }
    var mode by rememberSaveable { mutableStateOf(TextScreenMode.View) }
    var wrap by rememberSaveable { mutableStateOf(true) }
    val history = remember { TextEditHistory("") }
    var canUndo by remember { mutableStateOf(false) }
    var canRedo by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var confirmUnsaved by remember { mutableStateOf(false) }

    var query by rememberSaveable { mutableStateOf("") }
    var matchIndex by remember { mutableIntStateOf(-1) }
    // Bumped on every jump so the viewer scrolls even when the same match is chosen again.
    var focusSeq by remember { mutableIntStateOf(0) }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val verticalScroll = rememberScrollState()
    val horizontalScroll = rememberScrollState()
    val viewerList = rememberLazyListState()
    val viewerHorizontal = rememberScrollState()

    val ready = load as? EditorLoad.Ready
    val editing = mode == TextScreenMode.Edit && ready != null && !readOnly
    val dirty = editing && value.text != original
    val canEdit = TextScreenModes.canEdit(loaded = ready != null, readOnly = readOnly)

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
                        // A draft restored after rotation wins over the file on disk and reopens the editor.
                        val restored = draft?.takeIf { !readOnly }
                        val start = restored ?: read.text
                        value = TextFieldValue(start)
                        history.reset(start)
                        syncHistoryFlags()
                        if (restored != null) {
                            mode = TextScreenModes.initialMode(hasDraft = true, readOnly = readOnly)
                        } else if (readOnly) {
                            mode = TextScreenMode.View
                        }
                        EditorLoad.Ready(read.format, read.sizeBytes, read.lastModified)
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
        if (!editing || saving) return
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

    fun discardChanges() {
        value = TextFieldValue(original)
        history.reset(original)
        syncHistoryFlags()
        draft = null
        mode = TextScreenModes.afterDiscard()
    }

    fun save() {
        val current = load as? EditorLoad.Ready ?: return
        if (saving || readOnly) return
        val text = value.text
        val expected = original
        saving = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    // Another editor or a server can change the same config through the document provider.
                    val disk = files.readText(path) as? TextFileRead.Loaded
                    check(disk != null && disk.text == expected && disk.format == current.format) {
                        "File changed on disk. Copy your edits before reopening the file."
                    }
                    files.writeText(path, text, current.format)
                }
            }
            saving = false
            result.onSuccess { saved ->
                original = text
                draft = null
                confirmUnsaved = false
                load = EditorLoad.Ready(
                    format = current.format,
                    sizeBytes = saved.sizeBytes ?: TextFiles.encode(text, current.format).size.toLong(),
                    lastModified = saved.lastModified ?: System.currentTimeMillis(),
                )
                mode = TextScreenModes.afterSave()
                onSaved()
                snackbarHostState.showSnackbar(context.getString(R.string.editor_saved))
            }.onFailure {
                confirmUnsaved = false
                val reason = it.message?.takeIf { m -> m.isNotBlank() } ?: context.getString(R.string.files_operation_error)
                snackbarHostState.showSnackbar(context.getString(R.string.editor_save_failed, reason))
            }
        }
    }

    val matches = remember(value.text, query) { TextFiles.findMatches(value.text, query) }
    LaunchedEffect(matches) {
        if (matchIndex >= matches.size) matchIndex = if (matches.isEmpty()) -1 else 0
    }

    fun goToMatch(index: Int) {
        if (matches.isEmpty()) return
        val wrapped = ((index % matches.size) + matches.size) % matches.size
        matchIndex = wrapped
        focusSeq += 1
        if (editing) {
            val start = matches[wrapped]
            value = value.copy(selection = TextRange(start, start + query.length))
            layout?.let { scrollToOffset(scope, it, start, verticalScroll, horizontalScroll) }
        }
    }

    // Typing a query jumps to its first match.
    LaunchedEffect(query) {
        matchIndex = -1
        if (query.isNotEmpty() && matches.isNotEmpty()) goToMatch(0)
    }

    fun handleBack(fromSystem: Boolean) {
        if (saving) return
        val action = TextScreenModes.onBack(
            mode = if (editing) TextScreenMode.Edit else TextScreenMode.View,
            dirty = dirty,
            searchActive = fromSystem && query.isNotEmpty(),
        )
        when (action) {
            TextScreenBack.ClearSearch -> query = ""
            TextScreenBack.ConfirmUnsaved -> confirmUnsaved = true
            TextScreenBack.ExitEdit -> mode = TextScreenMode.View
            TextScreenBack.Close -> onClose()
        }
    }

    BackHandler(enabled = LocalTabVisible.current) { handleBack(fromSystem = true) }

    val subtitle = run {
        val parts = ArrayList<String>(3)
        parts += TextScreenModes.typeLabel(fileName)
        when (val state = load) {
            is EditorLoad.Ready -> {
                parts += formatFileSize(state.sizeBytes)
                state.lastModified?.let { parts += relativeDay(it) }
            }
            is EditorLoad.TooLarge -> parts += formatFileSize(state.sizeBytes)
            else -> Unit
        }
        parts.joinToString(" · ")
    }

    val syntaxColors = rememberSyntaxColors()
    val viewerTokens = remember(value.text, language, editing) {
        if (editing) emptyList() else SyntaxHighlighter.tokenize(value.text, language)
    }
    val editorTokens = remember(value.text, language, editing) {
        if (editing && value.text.length <= MAX_EDIT_HIGHLIGHT_CHARS) {
            SyntaxHighlighter.tokenize(value.text, language)
        } else {
            emptyList()
        }
    }

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier
                .widthIn(max = 900.dp)
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 12.dp),
        ) {
            FileTopBar(
                fileName = if (dirty) "• $fileName" else fileName,
                subtitle = if (editing) stringResource(R.string.editor_editing_subtitle, subtitle) else subtitle,
                editing = editing,
                canEdit = canEdit,
                canSave = dirty && !saving,
                saving = saving,
                onBack = { handleBack(fromSystem = false) },
                onShare = {
                    if (!shareFile(context, files, path, fileName)) {
                        scope.launch { snackbarHostState.showSnackbar(context.getString(R.string.editor_share_failed)) }
                    }
                },
                onEdit = { if (canEdit) mode = TextScreenMode.Edit },
                onSave = { save() },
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
                    SearchBar(
                        query = query,
                        matchIndex = matchIndex,
                        matchCount = matches.size,
                        onQueryChange = { query = it },
                        onNext = { goToMatch(matchIndex + 1) },
                        onPrevious = { goToMatch(if (matchIndex < 0) -1 else matchIndex - 1) },
                        onClear = { query = "" },
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    if (readOnly) {
                        RunningLogBanner(onReload = { reloadKey += 1 })
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                    val lineStarts = remember(value.text) { TextScreenModes.lineStarts(value.text) }
                    val longestLine = remember(lineStarts, value.text) { longestLineLength(lineStarts, value.text.length) }
                    val wrapForced = longestLine > MAX_NO_WRAP_LINE_CHARS
                    EditorInfoRow(
                        lineCount = lineStarts.size,
                        format = state.format,
                        readOnly = readOnly,
                        editing = editing,
                        wrap = wrap || wrapForced,
                        wrapToggleEnabled = !wrapForced,
                        canUndo = canUndo && !saving,
                        canRedo = canRedo && !saving,
                        onToggleWrap = { wrap = !wrap },
                        onUndo = { if (!saving) applyHistory(history.undo()) },
                        onRedo = { if (!saving) applyHistory(history.redo()) },
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    if (editing) {
                        CodeArea(
                            value = value,
                            onValueChange = ::updateText,
                            tokens = editorTokens,
                            syntaxColors = syntaxColors,
                            matches = matches,
                            matchLength = query.length,
                            currentMatch = matchIndex,
                            verticalScroll = verticalScroll,
                            horizontalScroll = horizontalScroll,
                            onLayout = { layout = it },
                            modifier = Modifier.weight(1f),
                        )
                    } else {
                        ViewerArea(
                            text = value.text,
                            lineStarts = lineStarts,
                            longestLine = longestLine,
                            tokens = viewerTokens,
                            syntaxColors = syntaxColors,
                            matches = matches,
                            matchLength = query.length,
                            currentMatch = matchIndex,
                            focusSeq = focusSeq,
                            wrap = wrap || wrapForced,
                            listState = viewerList,
                            horizontalScroll = viewerHorizontal,
                            modifier = Modifier.weight(1f),
                        )
                    }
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

    if (confirmUnsaved) {
        AlertDialog(
            onDismissRequest = { if (!saving) confirmUnsaved = false },
            title = { Text(stringResource(R.string.editor_unsaved_title)) },
            text = { Text(stringResource(R.string.editor_unsaved_message, fileName)) },
            confirmButton = {
                TextButton(onClick = { save() }, enabled = !saving) {
                    Text(stringResource(if (saving) R.string.editor_saving else R.string.editor_save))
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { confirmUnsaved = false }, enabled = !saving) {
                        Text(stringResource(R.string.editor_keep_editing))
                    }
                    TextButton(
                        onClick = {
                            confirmUnsaved = false
                            discardChanges()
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

/**
 * Shares the file through the Android share sheet. The file is offered as the document
 * provider's own content URI (`servers/<id>/<path>`), with a one-off read grant for the app the
 * user picks; nothing is copied. Returns false when no app could take it.
 */
private fun shareFile(context: Context, files: ServerFiles, path: List<String>, fileName: String): Boolean {
    return runCatching {
        val documentId = files.resolve(path).joinToString("/")
        val uri = DocumentsContract.buildDocumentUri("${context.packageName}.documents", documentId)
        val extension = TextFiles.extensionOf(fileName)
        val mime = extension.takeIf { it.isNotEmpty() }
            ?.let { MimeTypeMap.getSingleton().getMimeTypeFromExtension(it) }
            ?: "text/plain"
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TITLE, fileName)
            clipData = ClipData(fileName, arrayOf(mime), ClipData.Item(uri))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(send, context.getString(R.string.editor_share_title, fileName))
        if (context !is android.app.Activity) chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(chooser)
    }.isSuccess
}

/** "5 min. ago" within the last hour, then "Today", "Yesterday", "3 days ago", then a date. */
private fun relativeDay(time: Long): String {
    val now = System.currentTimeMillis()
    val resolution = if (now - time in 0 until DateUtils.HOUR_IN_MILLIS) {
        DateUtils.MINUTE_IN_MILLIS
    } else {
        DateUtils.DAY_IN_MILLIS
    }
    return DateUtils.getRelativeTimeSpanString(time, now, resolution, DateUtils.FORMAT_ABBREV_RELATIVE).toString()
}

private fun longestLineLength(lineStarts: IntArray, textLength: Int): Int {
    var longest = 0
    for (i in lineStarts.indices) {
        val end = if (i + 1 < lineStarts.size) lineStarts[i + 1] - 1 else textLength
        longest = maxOf(longest, end - lineStarts[i])
    }
    return longest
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

/** Colours for syntax tokens, taken from the app's palette (the accent marks keys). */
@Immutable
private data class SyntaxColors(
    val key: Color,
    val value: Color,
    val string: Color,
    val number: Color,
    val literal: Color,
    val comment: Color,
    val punctuation: Color,
) {
    fun style(kind: TokenKind): SpanStyle = when (kind) {
        TokenKind.Key -> SpanStyle(color = key)
        TokenKind.Section -> SpanStyle(color = key, fontWeight = FontWeight.Bold)
        TokenKind.Value -> SpanStyle(color = value)
        TokenKind.String -> SpanStyle(color = string)
        TokenKind.Number -> SpanStyle(color = number)
        TokenKind.Literal -> SpanStyle(color = literal)
        TokenKind.Comment -> SpanStyle(color = comment, fontStyle = FontStyle.Italic)
        TokenKind.Punctuation -> SpanStyle(color = punctuation)
    }
}

@Composable
private fun rememberSyntaxColors(): SyntaxColors {
    val colors = MaterialTheme.colorScheme
    // Light text means a dark theme; the surfaces may be translucent, the text never is.
    val dark = colors.onSurface.luminance() > 0.5f
    return remember(colors.primary, colors.onSurface, colors.onSurfaceVariant, dark) {
        SyntaxColors(
            key = colors.primary,
            value = colors.onSurface,
            string = if (dark) Color(0xFFE3C47D) else Color(0xFF8A5B00),
            number = if (dark) Color(0xFF7FD6C2) else Color(0xFF00796B),
            literal = if (dark) Color(0xFFEFA170) else Color(0xFFB0501C),
            comment = colors.onSurfaceVariant.copy(alpha = 0.75f),
            punctuation = colors.onSurfaceVariant,
        )
    }
}

/** Builds one viewer line: syntax colours plus find-match backgrounds. */
private fun buildLine(
    text: String,
    lineStart: Int,
    lineEnd: Int,
    tokens: List<SyntaxToken>,
    syntaxColors: SyntaxColors,
    matches: List<Int>,
    matchLength: Int,
    currentMatch: Int,
    matchColor: Color,
    currentColor: Color,
): AnnotatedString = buildAnnotatedString {
    append(text, lineStart, lineEnd)
    for (token in SyntaxHighlighter.tokensInRange(tokens, lineStart, lineEnd)) {
        addStyle(syntaxColors.style(token.kind), token.start, token.end)
    }
    if (matchLength > 0 && matches.isNotEmpty()) {
        val found = matches.binarySearch(lineStart)
        var i = if (found >= 0) found else -(found + 1)
        while (i < matches.size && matches[i] < lineEnd) {
            val start = matches[i] - lineStart
            val end = (start + matchLength).coerceAtMost(lineEnd - lineStart)
            if (end > start) {
                addStyle(SpanStyle(background = if (i == currentMatch) currentColor else matchColor), start, end)
            }
            i++
        }
    }
}

@Composable
private fun FileTopBar(
    fileName: String,
    subtitle: String,
    editing: Boolean,
    canEdit: Boolean,
    canSave: Boolean,
    saving: Boolean,
    onBack: () -> Unit,
    onShare: () -> Unit,
    onEdit: () -> Unit,
    onSave: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack, enabled = !saving) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = stringResource(R.string.editor_close),
                tint = MaterialTheme.colorScheme.onSurface,
            )
        }
        ToolBadge(R.drawable.pixel_scribe, small = true)
        Spacer(Modifier.width(8.dp))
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
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (editing) {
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
        } else {
            IconButton(onClick = onShare) {
                Icon(
                    imageVector = Icons.Outlined.Share,
                    contentDescription = stringResource(R.string.editor_share),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OutlinedButton(
                onClick = onEdit,
                enabled = canEdit,
                shape = RoundedCornerShape(50),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                border = BorderStroke(
                    1.dp,
                    if (canEdit) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.outlineVariant
                    },
                ),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.primary),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Edit,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(stringResource(R.string.editor_edit))
            }
        }
    }
}

@Composable
private fun EditorInfoRow(
    lineCount: Int,
    format: TextFormat,
    readOnly: Boolean,
    editing: Boolean,
    wrap: Boolean,
    wrapToggleEnabled: Boolean,
    canUndo: Boolean,
    canRedo: Boolean,
    onToggleWrap: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 40.dp)) {
        if (readOnly) {
            Icon(
                imageVector = Icons.Outlined.Lock,
                contentDescription = stringResource(R.string.editor_read_only),
                modifier = Modifier.size(14.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.width(6.dp))
        }
        val parts = listOf(
            stringResource(R.string.editor_lines, lineCount),
            if (format.hasBom) "UTF-8 BOM" else "UTF-8",
            if (format.lineEnding == LineEnding.CrLf) "CRLF" else "LF",
        )
        Text(
            text = parts.joinToString(" · "),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .weight(1f)
                .padding(start = 4.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (editing) {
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
        } else {
            IconButton(onClick = onToggleWrap, enabled = wrapToggleEnabled) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.WrapText,
                    contentDescription = stringResource(
                        if (wrap) R.string.editor_wrap_off else R.string.editor_wrap_on,
                    ),
                    tint = if (wrap && wrapToggleEnabled) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
        }
    }
}

@Composable
private fun SearchBar(
    query: String,
    matchIndex: Int,
    matchCount: Int,
    onQueryChange: (String) -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onClear: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier.weight(1f),
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium,
            placeholder = { Text(stringResource(R.string.editor_search_placeholder)) },
            leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = if (matchCount == 0) {
                                stringResource(R.string.editor_find_none)
                            } else {
                                stringResource(R.string.editor_find_count, (matchIndex + 1).coerceAtLeast(0), matchCount)
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        IconButton(onClick = onClear) {
                            Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.editor_search_clear))
                        }
                    }
                }
            },
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                imeAction = ImeAction.Search,
            ),
            keyboardActions = KeyboardActions(onSearch = { onNext() }),
            shape = RoundedCornerShape(28.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
            ),
        )
        if (query.isNotEmpty()) {
            IconButton(onClick = onPrevious, enabled = matchCount > 0) {
                Icon(Icons.Outlined.KeyboardArrowUp, contentDescription = stringResource(R.string.editor_find_previous))
            }
            IconButton(onClick = onNext, enabled = matchCount > 0) {
                Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = stringResource(R.string.editor_find_next))
            }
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
 * The read-only viewer: one row per line with its number, monospace text, syntax colours and
 * find highlights. Lines are laid out lazily, so large files open and scroll quickly. With
 * [wrap] off, long lines scroll sideways together.
 */
@Composable
private fun ViewerArea(
    text: String,
    lineStarts: IntArray,
    longestLine: Int,
    tokens: List<SyntaxToken>,
    syntaxColors: SyntaxColors,
    matches: List<Int>,
    matchLength: Int,
    currentMatch: Int,
    focusSeq: Int,
    wrap: Boolean,
    listState: LazyListState,
    horizontalScroll: ScrollState,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val codeStyle = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontSize = 12.sp,
        lineHeight = 18.sp,
        color = colors.onSurface,
    )
    val gutterStyle = codeStyle.copy(color = colors.onSurfaceVariant.copy(alpha = 0.6f), textAlign = TextAlign.End)
    val measurer = rememberTextMeasurer()
    val charWidthPx = remember(measurer) {
        measurer.measure("0000000000", codeStyle).size.width / 10f
    }
    val density = LocalDensity.current
    val gutterDigits = lineStarts.size.toString().length.coerceAtLeast(2)
    val gutterWidth = with(density) { (charWidthPx * gutterDigits).toDp() } + 14.dp
    val matchColor = colors.primary.copy(alpha = 0.28f)
    val currentColor = colors.primary.copy(alpha = 0.62f)

    LaunchedEffect(focusSeq) {
        if (focusSeq == 0 || currentMatch !in matches.indices) return@LaunchedEffect
        val offset = matches[currentMatch]
        val line = TextScreenModes.lineOf(lineStarts, offset)
        listState.animateScrollToItem((line - 3).coerceAtLeast(0))
        if (!wrap) {
            val column = offset - lineStarts[line]
            val target = column * charWidthPx - horizontalScroll.viewportSize / 4f
            horizontalScroll.animateScrollTo(target.toInt().coerceAtLeast(0))
        }
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = colors.surfaceContainerHigh,
        border = BorderStroke(1.dp, colors.outlineVariant),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val contentWidth = gutterWidth + with(density) { (charWidthPx * (longestLine + 2)).toDp() } + 24.dp
            val fitsWidth = wrap || contentWidth <= maxWidth
            val listModifier = if (fitsWidth) {
                Modifier.fillMaxSize()
            } else {
                Modifier
                    .fillMaxHeight()
                    .horizontalScroll(horizontalScroll)
            }
            Box(modifier = listModifier) {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(vertical = 10.dp),
                    modifier = if (fitsWidth) {
                        Modifier.fillMaxSize()
                    } else {
                        Modifier
                            .fillMaxHeight()
                            .width(contentWidth)
                    },
                ) {
                    items(count = lineStarts.size) { index ->
                        val start = lineStarts[index]
                        val end = if (index + 1 < lineStarts.size) lineStarts[index + 1] - 1 else text.length
                        val line = remember(text, start, end, tokens, syntaxColors, matches, matchLength, currentMatch) {
                            buildLine(
                                text = text,
                                lineStart = start,
                                lineEnd = end,
                                tokens = tokens,
                                syntaxColors = syntaxColors,
                                matches = matches,
                                matchLength = matchLength,
                                currentMatch = currentMatch,
                                matchColor = matchColor,
                                currentColor = currentColor,
                            )
                        }
                        Row {
                            Text(
                                text = (index + 1).toString(),
                                style = gutterStyle,
                                softWrap = false,
                                modifier = Modifier
                                    .width(gutterWidth)
                                    .padding(end = 10.dp),
                            )
                            Text(
                                text = line,
                                style = codeStyle,
                                softWrap = wrap,
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 12.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * The editor: monospace text with a line-number gutter. Lines never wrap, so the gutter lines
 * up with the text; long lines scroll sideways. Both scroll vertically together.
 */
@Composable
private fun CodeArea(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    tokens: List<SyntaxToken>,
    syntaxColors: SyntaxColors,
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
    val transformation = remember(tokens, syntaxColors, matches, matchLength, currentMatch, matchColor, currentColor) {
        if (tokens.isEmpty() && (matches.isEmpty() || matchLength == 0)) {
            VisualTransformation.None
        } else {
            CodeHighlight(tokens, syntaxColors, matches, matchLength, currentMatch, matchColor, currentColor)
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

/** Syntax colours and find matches over the editor text, without changing it (offsets map 1:1). */
private class CodeHighlight(
    private val tokens: List<SyntaxToken>,
    private val syntaxColors: SyntaxColors,
    private val matches: List<Int>,
    private val length: Int,
    private val current: Int,
    private val matchColor: Color,
    private val currentColor: Color,
) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val styled = buildAnnotatedString {
            append(text)
            val end = text.length
            for (token in tokens) {
                if (token.end > end) break
                addStyle(syntaxColors.style(token.kind), token.start, token.end)
            }
            if (length > 0) {
                val first = (current - MAX_HIGHLIGHTED_MATCHES / 2).coerceAtLeast(0)
                val last = (first + MAX_HIGHLIGHTED_MATCHES).coerceAtMost(matches.size)
                for (i in first until last) {
                    val start = matches[i]
                    if (start + length > end) continue
                    addStyle(SpanStyle(background = if (i == current) currentColor else matchColor), start, start + length)
                }
            }
        }
        return TransformedText(styled, OffsetMapping.Identity)
    }

    override fun equals(other: Any?): Boolean =
        other is CodeHighlight && other.tokens === tokens && other.syntaxColors == syntaxColors &&
            other.matches == matches && other.length == length && other.current == current &&
            other.matchColor == matchColor && other.currentColor == currentColor

    override fun hashCode(): Int = ((System.identityHashCode(tokens) * 31 + matches.hashCode()) * 31 + length) * 31 + current
}
