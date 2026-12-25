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
import androidx.compose.foundation.layout.size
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.PersonRemove
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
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
import com.tml.pockethoster.service.TunnelState
import com.tml.pockethoster.ui.components.ServerRunButtons
import com.tml.pockethoster.ui.res.*
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource

private val QuickCommands = listOf("playing", "save", "dawn", "dusk", "noon", "midnight", "version", "help", "exit")
private const val APP_PREFIX = "[app]"
private val ConsoleDangerRed = Color(0xFFE5484D)
private val ConsoleAmber = Color(0xFFEAB308)

private fun sanitizeConsoleArg(value: String): String =
    value.filterNot { it.isISOControl() }.trim()

@OptIn(ExperimentalTime::class)
@Composable
internal fun EngineConsoleScreen(
    server: ServerConfig,
    state: AppState,
    runStatus: ServerRunStatus,
    lines: List<ConsoleLine>,
    onBack: () -> Unit,
) {
    val wide = LocalIsWideLayout.current
    val clipboard = LocalClipboardManager.current
    val isThisServerActive = runStatus.activeServerId == server.id
    val isThisServerBusy = isThisServerActive && runStatus.state in ACTIVE_RUN_STATES
    val canAcceptInput = isThisServerActive && (runStatus.state == ServerRunState.RUNNING || runStatus.state == ServerRunState.STARTING)
    val anyOtherRunning = runStatus.activeServerId != null && !isThisServerActive && runStatus.state in ACTIVE_RUN_STATES
    val installed = state.isInstalled(installKey(server))

    var commandText by remember(server.id) { mutableStateOf("") }
    val commandHistory = remember(server.id) { mutableStateListOf<String>() }
    var historyCursor by remember(server.id) { mutableIntStateOf(-1) }
    var localLines by remember(server.id) { mutableStateOf<List<ConsoleLine>>(emptyList()) }
    var showPlayersDialog by remember { mutableStateOf(false) }
    var showTunnelErrorDialog by remember { mutableStateOf(false) }

    val displayLines = lines + localLines
    val listState = rememberLazyListState()

    val imeOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    LaunchedEffect(imeOpen) {
        AppErrors.guard("Console scroll") {
            if (imeOpen && displayLines.isNotEmpty()) listState.scrollToItem(displayLines.lastIndex)
        }
    }
    LaunchedEffect(displayLines.size, displayLines.lastOrNull()) {
        AppErrors.guard("Console scroll") {
            if (displayLines.isNotEmpty() && !listState.isScrollInProgress) {
                val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                if (displayLines.size <= 30 || (displayLines.lastIndex - lastVisible) <= 8) {
                    listState.scrollToItem(displayLines.lastIndex)
                }
            }
        }
    }

    fun appMessage(text: String) {
        localLines = localLines + ConsoleLine("", "$APP_PREFIX $text")
    }

    fun dispatchCommand(rawInput: String = commandText) {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return
        if (rawInput == commandText) commandText = ""
        if (commandHistory.lastOrNull() != trimmed) {
            commandHistory.add(trimmed)
            if (commandHistory.size > 50) commandHistory.removeAt(0)
        }
        historyCursor = -1
        when {
            trimmed.equals("restart", ignoreCase = true) && isThisServerActive && runStatus.state == ServerRunState.RUNNING -> {
                state.restart(server)
            }
            canAcceptInput -> {
                if (!state.send(trimmed)) state.lastMessage?.let(::appMessage)
            }
            trimmed.equals("start", ignoreCase = true) && !isThisServerBusy -> {
                if (anyOtherRunning) appMessage("Another server is running. Stop it first.") else state.start(server)
            }
            else -> appMessage("The server is not running. Type start or press Start.")
        }
    }

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier
                .then(if (wide) Modifier.fillMaxSize() else Modifier.widthIn(max = 680.dp).fillMaxSize())
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 20.dp, vertical = 10.dp),
        ) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(Res.string.back), tint = MaterialTheme.colorScheme.onSurface)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        server.name,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = runStatus.statusDetail?.takeIf { isThisServerActive } ?: stringResource(Res.string.console_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isThisServerBusy) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (state.platform.worldSnapshotsSupported) {
                    IconButton(
                        onClick = {
                            if (canAcceptInput) state.send("save")
                            val err = state.platform.createWorldSnapshot(server, automatic = false)
                            appMessage(err ?: "World snapshot saved.")
                        },
                    ) {
                        Icon(Icons.Outlined.Backup, contentDescription = "Take world snapshot", tint = MaterialTheme.colorScheme.primary)
                    }
                }
                IconButton(onClick = { state.detailsServerId = server.id }) {
                    Icon(Icons.Outlined.Settings, contentDescription = "Server Settings", tint = MaterialTheme.colorScheme.onSurfaceVariant)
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
            } else {
                InstallCard(state, installKey(server).orEmpty())
            }

            if (isThisServerActive && (runStatus.state == ServerRunState.RUNNING || runStatus.state == ServerRunState.STARTING)) {
                var nowMs by remember(runStatus.startedAtMillis) {
                    mutableLongStateOf(Clock.System.now().toEpochMilliseconds())
                }
                LaunchedEffect(runStatus.startedAtMillis, runStatus.state) {
                    while (true) {
                        nowMs = Clock.System.now().toEpochMilliseconds()
                        delay(5_000L)
                    }
                }
                val ramLabel = if (runStatus.rssBytes > 0L) {
                    val used = formatRamShort(runStatus.rssBytes)
                    val cap = if (runStatus.memoryLimitMb > 0) " / ${memoryLabel(runStatus.memoryLimitMb)}" else ""
                    "$used$cap"
                } else {
                    "Measuring…"
                }
                val uptimeSecs = ((nowMs - runStatus.startedAtMillis) / 1000L).coerceAtLeast(0L)
                val uptimeLabel = when {
                    runStatus.startedAtMillis <= 0L -> "0s"
                    uptimeSecs < 60 -> "${uptimeSecs}s"
                    uptimeSecs < 3600 -> "${uptimeSecs / 60}m ${uptimeSecs % 60}s"
                    else -> "${uptimeSecs / 3600}h ${(uptimeSecs % 3600) / 60}m"
                }

                Spacer(modifier = Modifier.height(6.dp))
                Surface(
                    onClick = { if (runStatus.state == ServerRunState.RUNNING) showPlayersDialog = true },
                    enabled = runStatus.state == ServerRunState.RUNNING,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(
                        1.dp,
                        if (runStatus.onlinePlayers > 0) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                        else MaterialTheme.colorScheme.outlineVariant,
                    ),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(Icons.Outlined.Memory, contentDescription = null, modifier = Modifier.size(15.dp), tint = MaterialTheme.colorScheme.primary)
                        Text(ramLabel, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
                        Icon(Icons.Outlined.People, contentDescription = null, modifier = Modifier.size(15.dp), tint = MaterialTheme.colorScheme.primary)
                        val playerSummary = if (runStatus.onlinePlayerNames.isNotEmpty()) {
                            "${runStatus.onlinePlayers}/${server.world.maxPlayers} (${runStatus.onlinePlayerNames.take(3).joinToString()}) · Manage"
                        } else {
                            "${runStatus.onlinePlayers}/${server.world.maxPlayers} players · Manage"
                        }
                        Text(
                            text = playerSummary,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(uptimeLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            val publicEndpoint = if (isThisServerActive && runStatus.publicAddress != null) {
                runStatus.publicAddress
            } else {
                server.publicIp.takeIf { it.enabled }?.publicEndpoint()
            }
            if (publicEndpoint != null) {
                val isTunnelErr = isThisServerActive && runStatus.tunnelState == TunnelState.ERROR
                val tunnelColor = when {
                    !isThisServerActive -> MaterialTheme.colorScheme.onSurfaceVariant
                    runStatus.tunnelState == TunnelState.CONNECTED -> MaterialTheme.colorScheme.primary
                    isTunnelErr -> MaterialTheme.colorScheme.error
                    else -> ConsoleAmber
                }
                val tunnelLabel = when {
                    !isThisServerActive -> "Public IP configured: $publicEndpoint"
                    runStatus.tunnelState == TunnelState.CONNECTED -> "Public IP live: $publicEndpoint (click to copy)"
                    isTunnelErr -> "Tunnel error · Click for details"
                    runStatus.tunnelState == TunnelState.CONNECTING -> "Connecting Public IP ($publicEndpoint)…"
                    else -> "Public IP: $publicEndpoint"
                }
                Spacer(modifier = Modifier.height(6.dp))
                Surface(
                    onClick = {
                        if (isTunnelErr) {
                            showTunnelErrorDialog = true
                        } else {
                            clipboard.setText(AnnotatedString(publicEndpoint))
                            appMessage("Copied Public IP: $publicEndpoint")
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = if (isTunnelErr) MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.6f) else MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, tunnelColor.copy(alpha = 0.45f)),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = if (isTunnelErr) Icons.Outlined.ErrorOutline else Icons.Outlined.Public,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = tunnelColor,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = tunnelLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = tunnelColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (!isTunnelErr) {
                            Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy IP", modifier = Modifier.size(14.dp), tint = tunnelColor)
                        }
                    }
                }
            }

            state.automationNote?.takeIf { state.lastStartedId == server.id }?.let {
                Spacer(Modifier.height(4.dp))
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
            Spacer(modifier = Modifier.height(6.dp))

            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (isThisServerActive) "● Live Terminal" else stringResource(Res.string.console_title),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (isThisServerActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = {
                        clipboard.setText(
                            AnnotatedString(displayLines.joinToString("\n") { if (it.timestamp.isNotEmpty()) "[${it.timestamp}] ${it.text}" else it.text }),
                        )
                        appMessage("Copied ${displayLines.size} log line(s) to clipboard.")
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
            Spacer(modifier = Modifier.height(4.dp))

            Surface(
                modifier = Modifier.fillMaxWidth().weight(1f),
                shape = RoundedCornerShape(16.dp),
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
                                    line.text.startsWith(APP_PREFIX) || line.text.startsWith("[Pocket Hoster]") -> Color(0xFF80D8FF)
                                    line.text.startsWith("[frpc]") -> Color(0xFF9CCC65)
                                    line.text.startsWith("[bootstrap]") -> Color(0xFFB0BEC5)
                                    line.text.startsWith("[mono") || line.text.startsWith("[tph-mono]") -> Color(0xFFFFCC80)
                                    else -> Color(0xFFE3ECE0)
                                }
                                Text(
                                    text = if (line.timestamp.isNotEmpty()) "[${line.timestamp}] ${line.text}" else line.text,
                                    color = textColor,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.5.sp,
                                    lineHeight = 17.sp,
                                )
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                QuickCommands.forEach { cmd ->
                    AssistChip(
                        onClick = { dispatchCommand(cmd) },
                        enabled = canAcceptInput,
                        label = { Text(cmd, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium) },
                    )
                }
            }
            Spacer(modifier = Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = commandText,
                    onValueChange = { commandText = it },
                    modifier = Modifier
                        .weight(1f)
                        .onPreviewKeyEvent { ev ->
                            if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            when (ev.key) {
                                Key.Enter, Key.NumPadEnter -> {
                                    dispatchCommand()
                                    true
                                }
                                Key.DirectionUp -> {
                                    if (commandHistory.isEmpty()) return@onPreviewKeyEvent false
                                    historyCursor = if (historyCursor < 0) {
                                        commandHistory.lastIndex
                                    } else {
                                        (historyCursor - 1).coerceAtLeast(0)
                                    }
                                    commandText = commandHistory[historyCursor]
                                    true
                                }
                                Key.DirectionDown -> {
                                    if (commandHistory.isEmpty() || historyCursor < 0) return@onPreviewKeyEvent false
                                    if (historyCursor >= commandHistory.lastIndex) {
                                        historyCursor = -1
                                        commandText = ""
                                    } else {
                                        historyCursor++
                                        commandText = commandHistory[historyCursor]
                                    }
                                    true
                                }
                                else -> false
                            }
                        },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    placeholder = { Text("Type command and press Enter (e.g. help, playing, save, dawn)…", style = MaterialTheme.typography.bodySmall) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(
                        onSend = { dispatchCommand() },
                        onDone = { dispatchCommand() },
                    ),
                )
                Button(
                    onClick = { dispatchCommand() },
                    enabled = commandText.isNotBlank(),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.height(52.dp),
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = stringResource(Res.string.console_send), modifier = Modifier.size(18.dp))
                }
            }
        }
    }

    if (showPlayersDialog && isThisServerActive && runStatus.state == ServerRunState.RUNNING) {
        ConsolePlayersDialog(
            serverName = server.name,
            onlinePlayers = runStatus.onlinePlayers,
            maxPlayers = server.world.maxPlayers,
            playerNames = runStatus.onlinePlayerNames,
            onSendCommand = { cmd -> dispatchCommand(cmd) },
            onDismiss = { showPlayersDialog = false },
        )
    }

    if (showTunnelErrorDialog) {
        val fullErr = runStatus.tunnelDetail ?: "Unable to connect to the configured Public IP relay."
        AlertDialog(
            onDismissRequest = { showTunnelErrorDialog = false },
            containerColor = readableDialogContainerColor(),
            title = { Text("Public IP Tunnel Error") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(fullErr, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                    Text(
                        "Local LAN hosting still works. Restart the server or check Server Settings → Network.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showTunnelErrorDialog = false }) { Text("Close") }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        clipboard.setText(AnnotatedString(fullErr))
                        showTunnelErrorDialog = false
                    },
                ) { Text("Copy") }
            },
        )
    }
}

@Composable
private fun ConsolePlayersDialog(
    serverName: String,
    onlinePlayers: Int,
    maxPlayers: Int,
    playerNames: List<String>,
    onSendCommand: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var broadcast by remember { mutableStateOf("") }
    var kickTarget by remember { mutableStateOf<String?>(null) }
    var kickReason by remember { mutableStateOf("") }
    var banTarget by remember { mutableStateOf<String?>(null) }
    var msgTarget by remember { mutableStateOf<String?>(null) }
    var directMsg by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = readableDialogContainerColor(),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Online Players ($onlinePlayers/$maxPlayers)", fontWeight = FontWeight.Bold)
                    Text(serverName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = { onSendCommand("playing") }) {
                    Icon(Icons.Outlined.Refresh, contentDescription = "Refresh", tint = MaterialTheme.colorScheme.primary)
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (playerNames.isEmpty()) {
                    Text(
                        if (onlinePlayers > 0) "$onlinePlayers player(s) online. Click Refresh to sync names."
                        else "No players connected right now.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    playerNames.forEach { player ->
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(player, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                IconButton(onClick = { msgTarget = player; directMsg = "" }, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Outlined.ChatBubbleOutline, contentDescription = "Message", modifier = Modifier.size(17.dp), tint = MaterialTheme.colorScheme.primary)
                                }
                                IconButton(onClick = { kickTarget = player; kickReason = "" }, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Outlined.PersonRemove, contentDescription = "Kick", modifier = Modifier.size(17.dp))
                                }
                                IconButton(onClick = { banTarget = player }, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Outlined.Block, contentDescription = "Ban", modifier = Modifier.size(17.dp), tint = ConsoleDangerRed)
                                }
                            }
                        }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = broadcast,
                        onValueChange = { broadcast = it },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("Broadcast (say)…", style = MaterialTheme.typography.bodySmall) },
                    )
                    IconButton(
                        onClick = {
                            val clean = sanitizeConsoleArg(broadcast)
                            if (clean.isNotEmpty()) {
                                broadcast = ""
                                onSendCommand("say $clean")
                            }
                        },
                        enabled = broadcast.isNotBlank(),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send", tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )

    kickTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { kickTarget = null },
            containerColor = readableDialogContainerColor(),
            title = { Text("Kick $target?") },
            text = {
                OutlinedTextField(
                    value = kickReason,
                    onValueChange = { kickReason = it },
                    singleLine = true,
                    label = { Text("Reason (optional)") },
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val n = sanitizeConsoleArg(target)
                        val r = sanitizeConsoleArg(kickReason)
                        if (n.isNotEmpty()) onSendCommand(if (r.isEmpty()) "kick $n" else "kick $n $r")
                        kickTarget = null
                    },
                ) { Text("Kick") }
            },
            dismissButton = { TextButton(onClick = { kickTarget = null }) { Text("Cancel") } },
        )
    }

    banTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { banTarget = null },
            containerColor = readableDialogContainerColor(),
            title = { Text("Ban $target?") },
            text = { Text("Adds $target to banlist.txt and disconnects them immediately.") },
            confirmButton = {
                Button(
                    onClick = {
                        val n = sanitizeConsoleArg(target)
                        if (n.isNotEmpty()) onSendCommand("ban $n")
                        banTarget = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ConsoleDangerRed),
                ) { Text("Ban") }
            },
            dismissButton = { TextButton(onClick = { banTarget = null }) { Text("Cancel") } },
        )
    }

    msgTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { msgTarget = null },
            containerColor = readableDialogContainerColor(),
            title = { Text("Message @$target") },
            text = {
                OutlinedTextField(
                    value = directMsg,
                    onValueChange = { directMsg = it },
                    singleLine = true,
                    label = { Text("Message") },
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val n = sanitizeConsoleArg(target)
                        val m = sanitizeConsoleArg(directMsg)
                        if (n.isNotEmpty() && m.isNotEmpty()) onSendCommand("say @$n $m")
                        msgTarget = null
                    },
                    enabled = directMsg.isNotBlank(),
                ) { Text("Send") }
            },
            dismissButton = { TextButton(onClick = { msgTarget = null }) { Text("Cancel") } },
        )
    }
}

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
