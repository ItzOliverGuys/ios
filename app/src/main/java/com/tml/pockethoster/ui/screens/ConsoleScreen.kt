package com.tml.pockethoster.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tml.pockethoster.R
import com.tml.pockethoster.data.ServerRuntimePaths
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.domain.ServerSoftware
import androidx.compose.foundation.text.selection.SelectionContainer
import com.tml.pockethoster.service.ConsoleCommandAction
import com.tml.pockethoster.service.ConsoleCommands
import com.tml.pockethoster.service.ConsoleLine
import com.tml.pockethoster.ui.components.ServerRunButtons
import com.tml.pockethoster.service.ServerRunState
import com.tml.pockethoster.service.ServerRuntimeSnapshot
import com.tml.pockethoster.ui.components.EmptyState
import com.tml.pockethoster.ui.components.ScreenHeader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val QuickCommands = listOf("playing", "save", "dawn", "dusk", "version", "exit")

@Composable
fun ConsoleScreen(
    servers: List<ServerConfig>,
    selectedServer: ServerConfig?,
    onSelectServer: (ServerConfig) -> Unit,
    runtimeSnapshot: ServerRuntimeSnapshot,
    linuxReady: Boolean,
    hasTmlInstalled: Boolean,
    onOpenMods: (ServerConfig) -> Unit,
    onStartServer: (ServerConfig) -> Unit,
    onStopServer: () -> Unit,
    onRestartServer: () -> Unit,
    onForceKillServer: () -> Unit,
    onSendCommand: (String) -> Unit,
    /** Shows an app message ("[Pocket Hoster] …") in the Console; nothing reaches the server. */
    onLocalMessage: (String) -> Unit,
    onClearConsole: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var commandText by rememberSaveable { mutableStateOf("") }
    var historicalLines by remember { mutableStateOf<List<ConsoleLine>>(emptyList()) }
    val listState = rememberLazyListState()

    val isSelectedActive = selectedServer != null && runtimeSnapshot.activeServerId == selectedServer.id
    val displayLines = if (isSelectedActive && runtimeSnapshot.consoleLines.isNotEmpty()) {
        runtimeSnapshot.consoleLines
    } else if (runtimeSnapshot.activeServerId != null && selectedServer == null) {
        runtimeSnapshot.consoleLines
    } else {
        historicalLines
    }

    LaunchedEffect(selectedServer?.id, isSelectedActive, runtimeSnapshot.state) {
        if (selectedServer != null && !isSelectedActive) {
            val loaded = withContext(Dispatchers.IO) {
                ServerRuntimePaths.readRecentLogs(context.filesDir, selectedServer.id).map { raw ->
                    ConsoleLine(timestamp = "", text = raw, isError = raw.contains("[ERR]"))
                }
            }
            historicalLines = loaded
        }
    }

    LaunchedEffect(displayLines.size) {
        if (displayLines.isNotEmpty()) {
            listState.animateScrollToItem(displayLines.lastIndex)
        }
    }

    val isRunningOrStarting = isSelectedActive && (
        runtimeSnapshot.state == ServerRunState.RUNNING ||
            runtimeSnapshot.state == ServerRunState.STARTING ||
            runtimeSnapshot.state == ServerRunState.STOPPING
        )
    val anyOtherRunning = runtimeSnapshot.activeServerId != null &&
        !isSelectedActive &&
        (runtimeSnapshot.state == ServerRunState.RUNNING || runtimeSnapshot.state == ServerRunState.STARTING)

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 680.dp)
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 12.dp),
        ) {
            ScreenHeader(
                title = stringResource(R.string.console_title),
                subtitle = runtimeSnapshot.statusDetail
                    ?.takeIf { isSelectedActive }
                    ?: stringResource(R.string.console_subtitle),
            )

            if (servers.isEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                EmptyState(
                    icon = Icons.Outlined.Terminal,
                    title = stringResource(R.string.console_empty_title),
                    description = stringResource(R.string.console_empty_description),
                    modifier = Modifier.weight(1f),
                )
                return@Column
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Server selector strip
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                servers.forEach { server ->
                    FilterChip(
                        selected = server.id == selectedServer?.id,
                        onClick = { onSelectServer(server) },
                        label = {
                            val suffix = if (runtimeSnapshot.activeServerId == server.id &&
                                runtimeSnapshot.state == ServerRunState.RUNNING
                            ) " ●" else ""
                            Text("${server.name}$suffix")
                        },
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Controls bar: Start, or Stop + Restart while running, or Force stop while busy.
            if (selectedServer != null && selectedServer.software == ServerSoftware.TMODLOADER) {
                ServerRunButtons(
                    state = runtimeSnapshot.state,
                    isThisServer = isSelectedActive,
                    startEnabled = !anyOtherRunning,
                    onStart = { onStartServer(selectedServer) },
                    onStop = onStopServer,
                    onRestart = onRestartServer,
                    onForceStop = onForceKillServer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                )
                Spacer(modifier = Modifier.height(6.dp))
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (selectedServer != null && selectedServer.software.supportsMods) {
                    OutlinedButton(onClick = { onOpenMods(selectedServer) }) {
                        Icon(Icons.Outlined.Extension, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.action_mods))
                    }
                }

                Spacer(modifier = Modifier.weight(1f))

                IconButton(
                    onClick = {
                        val joined = displayLines.joinToString("\n") { line ->
                            if (line.timestamp.isNotEmpty()) "[${line.timestamp}] ${line.text}" else line.text
                        }
                        val cm = context.getSystemService(ClipboardManager::class.java)
                        cm?.setPrimaryClip(ClipData.newPlainText("Server Console", joined))
                    },
                    enabled = displayLines.isNotEmpty(),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ContentCopy,
                        contentDescription = stringResource(R.string.console_copy),
                    )
                }

                IconButton(
                    onClick = {
                        if (isSelectedActive) onClearConsole() else historicalLines = emptyList()
                    },
                    enabled = displayLines.isNotEmpty(),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = stringResource(R.string.console_clear),
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Monospace terminal surface
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                shape = RoundedCornerShape(18.dp),
                color = Color(0xFF0A0E0A),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                if (displayLines.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(20.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.console_empty_description),
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF8EA184),
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                } else {
                    // Output can be selected and copied.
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
                                line.text.startsWith(ConsoleCommands.APP_PREFIX) || line.text.startsWith("[Hoster]") -> Color(0xFF80D8FF)
                                else -> Color(0xFFE3ECE0)
                            }
                            val formatted = if (line.timestamp.isNotEmpty()) {
                                "[${line.timestamp}] ${line.text}"
                            } else {
                                line.text
                            }
                            Text(
                                text = formatted,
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

            // Quick commands row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                QuickCommands.forEach { cmd ->
                    AssistChip(
                        onClick = { onSendCommand(cmd) },
                        enabled = isSelectedActive && runtimeSnapshot.state == ServerRunState.RUNNING,
                        label = {
                            Text(
                                text = cmd,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Medium,
                            )
                        },
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Command input bar
            // A hint shows where the user is looking: the live console, or this server's last log.
            fun showAppMessage(message: String) {
                if (isSelectedActive) {
                    onLocalMessage(message)
                } else {
                    val stamp = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())
                    historicalLines = historicalLines + ConsoleLine(stamp, message)
                }
            }

            // `start` and `restart` are handled by the app (tModLoader has neither command).
            fun dispatchCommand() {
                val trimmed = commandText.trim()
                if (trimmed.isEmpty() || selectedServer == null) return
                commandText = ""
                when (
                    val action = ConsoleCommands.interpret(
                        input = trimmed,
                        state = runtimeSnapshot.state,
                        isSelectedServerActive = isSelectedActive,
                        serverHasRestartCommand = runtimeSnapshot.serverHasRestartCommand,
                    )
                ) {
                    is ConsoleCommandAction.SendToServer -> onSendCommand(action.line)
                    ConsoleCommandAction.StartServer ->
                        if (anyOtherRunning) showAppMessage(ConsoleCommands.HINT_OTHER_RUNNING) else onStartServer(selectedServer)
                    ConsoleCommandAction.RestartServer -> onRestartServer()
                    is ConsoleCommandAction.Hint -> showAppMessage(action.message)
                    ConsoleCommandAction.Ignore -> Unit
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = commandText,
                    onValueChange = { commandText = it },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    enabled = selectedServer != null,
                    placeholder = {
                        Text(
                            text = stringResource(R.string.console_command_placeholder),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { dispatchCommand() }),
                )
                IconButton(
                    onClick = { dispatchCommand() },
                    enabled = selectedServer != null && commandText.isNotBlank(),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Send,
                        contentDescription = stringResource(R.string.console_send),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}
