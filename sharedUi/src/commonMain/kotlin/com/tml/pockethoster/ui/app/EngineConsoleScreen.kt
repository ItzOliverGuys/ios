@file:OptIn(ExperimentalMaterial3Api::class)

package com.tml.pockethoster.ui.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.engine.AppErrors
import com.tml.pockethoster.service.ConsoleLine
import com.tml.pockethoster.service.ServerRunState
import com.tml.pockethoster.service.ServerRunStatus
import com.tml.pockethoster.ui.components.ServerRunButtons
import com.tml.pockethoster.ui.res.*
import org.jetbrains.compose.resources.stringResource

private val QuickCommands = listOf("playing", "save", "dawn", "dusk", "version", "exit")
private const val APP_PREFIX = "[app]"

/**
 * Per-server Console, laid out like the Android one: back + name, Start · Stop · Restart ·
 * Force stop, the monospace log, quick commands and the command field (which stays on the
 * keyboard: every inset is applied once, and the log is what shrinks). A server whose Terraria
 * files are not installed yet gets the install card above the log.
 */
@Composable
internal fun EngineConsoleScreen(
    server: ServerConfig,
    state: AppState,
    runStatus: ServerRunStatus,
    lines: List<ConsoleLine>,
    onBack: () -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    val isThisServerActive = runStatus.activeServerId == server.id
    val isThisServerBusy = isThisServerActive && runStatus.state in ACTIVE_RUN_STATES
    val anyOtherRunning = runStatus.activeServerId != null && !isThisServerActive && runStatus.state in ACTIVE_RUN_STATES
    val installed = state.isInstalled(installKey(server))
    var commandText by remember(server.id) { mutableStateOf("") }
    var localLines by remember(server.id) { mutableStateOf<List<ConsoleLine>>(emptyList()) }
    val displayLines = lines + localLines
    val listState = rememberLazyListState()

    val imeOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    // Scrolling here races the user's own scroll and new lines from the server thread: an exception
    // is logged (crash.log + console) instead of ending the app.
    LaunchedEffect(imeOpen) {
        AppErrors.guard("Console scroll") {
            if (imeOpen && displayLines.isNotEmpty()) listState.scrollToItem(displayLines.lastIndex)
        }
    }
    // Keyed on the last line too: at the line cap the size stops changing, and progress lines replace the last one.
    LaunchedEffect(displayLines.size, displayLines.lastOrNull()) {
        AppErrors.guard("Console scroll") {
            // Don't pull the log away from a finger that is scrolling it.
            if (displayLines.isNotEmpty() && !listState.isScrollInProgress) {
                val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                if (displayLines.size <= 30 || (displayLines.lastIndex - lastVisible) <= 8) listState.scrollToItem(displayLines.lastIndex)
            }
        }
    }

    fun appMessage(text: String) {
        localLines = localLines + ConsoleLine("", "$APP_PREFIX $text")
    }

    fun dispatchCommand() {
        val trimmed = commandText.trim()
        if (trimmed.isEmpty()) return
        commandText = ""
        when {
            isThisServerActive && runStatus.state == ServerRunState.RUNNING -> if (!state.send(trimmed)) state.lastMessage?.let(::appMessage)
            trimmed.equals("start", ignoreCase = true) && !isThisServerBusy ->
                if (anyOtherRunning) appMessage("Another server is running. Stop it first.") else state.start(server)
            else -> appMessage("The server is not running. Type start or press Start.")
        }
    }

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier
                .widthIn(max = 680.dp)
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 20.dp, vertical = 10.dp),
        ) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(Res.string.back), tint = MaterialTheme.colorScheme.onSurface)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(server.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        text = runStatus.statusDetail?.takeIf { isThisServerActive } ?: stringResource(Res.string.console_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isThisServerBusy) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))

            if (installed) {
                ServerRunButtons(
                    state = runStatus.state,
                    isThisServer = isThisServerActive,
                    startEnabled = !anyOtherRunning,
                    onStart = { state.start(server) },
                    onStop = { state.stop() },
                    onRestart = { state.restart(server) },
                    onForceStop = { state.forceStop() },
                    forceStopAvailable = state.platform.forceStopSupported,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (!state.platform.forceStopSupported && isThisServerBusy) {
                    Text(
                        stringResource(Res.string.platform_force_stop_note, state.platform.displayName),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                InstallCard(state, installKey(server).orEmpty())
            }
            state.lastMessage?.takeIf { isThisServerActive || !installed }?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            state.automationNote?.takeIf { state.lastStartedId == server.id }?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
            Spacer(modifier = Modifier.height(8.dp))

            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (isThisServerActive) "● Live" else stringResource(Res.string.console_title),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (isThisServerActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = {
                        clipboard.setText(
                            AnnotatedString(displayLines.joinToString("\n") { if (it.timestamp.isNotEmpty()) "[${it.timestamp}] ${it.text}" else it.text }),
                        )
                    },
                    enabled = displayLines.isNotEmpty(),
                ) {
                    Icon(
                        Icons.Outlined.ContentCopy,
                        contentDescription = stringResource(Res.string.console_copy),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (displayLines.isNotEmpty()) 1f else 0.38f),
                    )
                }
            }
            Spacer(modifier = Modifier.height(6.dp))

            Surface(
                modifier = Modifier.fillMaxWidth().weight(1f),
                shape = RoundedCornerShape(18.dp),
                color = Color(0xFF0A0E0A),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                if (displayLines.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.Center) {
                        Text(
                            text = if (isThisServerBusy) {
                                stringResource(Res.string.platform_waiting_output, server.name)
                            } else {
                                stringResource(Res.string.platform_no_output, server.name)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF8EA184),
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                } else {
                    SelectionContainer {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(12.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            items(displayLines) { line ->
                                val textColor = when {
                                    line.isError -> Color(0xFFFF8A80)
                                    line.text.startsWith("> ") -> Color(0xFFB4F04A)
                                    line.text.startsWith(APP_PREFIX) -> Color(0xFF80D8FF)
                                    // Runtime diagnostics: the managed bootstrap, and the native Mono runtime's own log.
                                    line.text.startsWith("[bootstrap]") -> Color(0xFFB0BEC5)
                                    line.text.startsWith("[mono") || line.text.startsWith("[tph-mono]") -> Color(0xFFFFCC80)
                                    else -> Color(0xFFE3ECE0)
                                }
                                Text(
                                    text = if (line.timestamp.isNotEmpty()) "[${line.timestamp}] ${line.text}" else line.text,
                                    color = textColor,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp,
                                )
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))

            Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                QuickCommands.forEach { cmd ->
                    AssistChip(
                        onClick = { state.send(cmd) },
                        enabled = isThisServerActive && runStatus.state == ServerRunState.RUNNING,
                        label = { Text(cmd, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium) },
                    )
                }
            }
            Spacer(modifier = Modifier.height(6.dp))

            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = commandText,
                    onValueChange = { commandText = it },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    placeholder = { Text(stringResource(Res.string.console_command_placeholder), style = MaterialTheme.typography.bodySmall) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { dispatchCommand() }),
                )
                IconButton(onClick = { dispatchCommand() }, enabled = commandText.isNotBlank()) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = stringResource(Res.string.console_send), tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

/** Download of the server's Terraria files from terraria.org, with real byte progress. */
@Composable
internal fun InstallCard(state: AppState, version: String) {
    val installing = version in state.installing
    val progress = state.installing[version]
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                if (version == TML_KEY) needsInstallText(TML_KEY) else stringResource(Res.string.platform_needs_install, version),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Button(onClick = { state.install(version) }, enabled = !installing && version.isNotEmpty()) {
                Icon(Icons.Outlined.Download, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text(
                    when {
                        installing -> stringResource(Res.string.platform_installing_plain)
                        version == TML_KEY -> "Install tModLoader (official GitHub release)"
                        else -> stringResource(Res.string.platform_install_server, version)
                    },
                )
            }
            if (progress != null && progress.bytesTotal > 0) {
                LinearProgressIndicator(
                    progress = { (progress.bytesDone.toFloat() / progress.bytesTotal).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    stringResource(Res.string.platform_installing, mb(progress.bytesDone), mb(progress.bytesTotal)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            state.installErrors[version]?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        }
    }
}

internal fun mb(bytes: Long): String {
    val tenths = (bytes * 10 + 524_288) / 1_048_576
    return "${tenths / 10}.${tenths % 10} MB"
}
