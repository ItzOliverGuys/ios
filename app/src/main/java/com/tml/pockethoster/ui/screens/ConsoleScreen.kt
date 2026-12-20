package com.tml.pockethoster.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material3.AssistChip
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tml.pockethoster.R
import com.tml.pockethoster.data.ConsoleSessionMeta
import com.tml.pockethoster.data.ConsoleSessionStore
import com.tml.pockethoster.data.ServerRuntimePaths
import com.tml.pockethoster.data.WorldSnapshotStore
import com.tml.pockethoster.domain.TerrariaServerConfigGenerator
import com.tml.pockethoster.linux.MemoryAllocation
import com.tml.pockethoster.linux.ServerTelemetry
import kotlinx.coroutines.delay
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.service.ConsoleCommandAction
import com.tml.pockethoster.service.ConsoleCommands
import com.tml.pockethoster.service.ConsoleLine
import com.tml.pockethoster.service.ServerRunState
import com.tml.pockethoster.service.ServerRunStatus
import com.tml.pockethoster.service.TunnelState
import com.tml.pockethoster.ui.components.GridBackground
import com.tml.pockethoster.ui.components.ServerRunButtons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val QuickCommands = listOf("playing", "save", "dawn", "dusk", "version", "exit")
private const val LIVE_SESSION_KEY = "__live__"

/**
 * Per-server Console overlay opened directly from Home (or Server Details).
 *
 * Consoles are strictly isolated per server:
 * - Only streams live output if [runStatus.activeServerId] == [server.id].
 * - Saves and lists this server's own past console sessions from `logs/sessions/`.
 */
@Composable
fun ConsoleScreen(
    server: ServerConfig,
    runStatus: ServerRunStatus,
    liveConsoleLines: StateFlow<List<ConsoleLine>>,
    onOpenMods: (ServerConfig) -> Unit,
    onStartServer: (ServerConfig) -> Unit,
    onStopServer: () -> Unit,
    onRestartServer: () -> Unit,
    onForceKillServer: () -> Unit,
    onSendCommand: (String) -> Unit,
    onLocalMessage: (String) -> Unit,
    onClearConsole: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sessionStore = remember(server.id) {
        ConsoleSessionStore(ServerRuntimePaths.logsDir(context.filesDir, server.id))
    }

    val isThisServerActive = runStatus.activeServerId == server.id
    val isThisServerBusy = isThisServerActive && (
        runStatus.state == ServerRunState.RUNNING ||
            runStatus.state == ServerRunState.STARTING ||
            runStatus.state == ServerRunState.STOPPING
        )
    val anyOtherRunning = runStatus.activeServerId != null &&
        !isThisServerActive &&
        (runStatus.state == ServerRunState.RUNNING ||
            runStatus.state == ServerRunState.STARTING ||
            runStatus.state == ServerRunState.STOPPING)

    // Collect batched console lines ONLY inside this Console overlay
    val activeLines by liveConsoleLines.collectAsState()

    var sessions by remember(server.id) { mutableStateOf<List<ConsoleSessionMeta>>(emptyList()) }
    var selectedSessionId by rememberSaveable(server.id) {
        mutableStateOf(if (isThisServerActive) LIVE_SESSION_KEY else "")
    }
    var sessionLines by remember(server.id) { mutableStateOf<List<ConsoleLine>>(emptyList()) }
    var sessionsRefreshTick by remember { mutableIntStateOf(0) }
    var commandText by rememberSaveable(server.id) { mutableStateOf("") }
    val listState = rememberLazyListState()

    BackHandler { onBack() }

    // Automatically jump to Live when this server starts or restarts
    LaunchedEffect(isThisServerActive, runStatus.activeSessionId, runStatus.state) {
        if (isThisServerActive && (runStatus.state == ServerRunState.STARTING || runStatus.state == ServerRunState.RUNNING)) {
            selectedSessionId = LIVE_SESSION_KEY
        }
        sessionsRefreshTick++
    }

    // Load this server's saved sessions list
    LaunchedEffect(server.id, sessionsRefreshTick) {
        val loaded = withContext(Dispatchers.IO) { sessionStore.listSessions() }
        sessions = loaded
        if (selectedSessionId.isEmpty() ||
            (selectedSessionId != LIVE_SESSION_KEY && loaded.none { it.id == selectedSessionId })
        ) {
            selectedSessionId = when {
                isThisServerActive -> LIVE_SESSION_KEY
                loaded.isNotEmpty() -> loaded.first().id
                else -> ""
            }
        }
    }

    // Load historical lines when viewing a saved session
    LaunchedEffect(server.id, selectedSessionId, sessionsRefreshTick) {
        if (selectedSessionId.isNotEmpty() && selectedSessionId != LIVE_SESSION_KEY) {
            sessionLines = withContext(Dispatchers.IO) {
                sessionStore.readSessionLines(selectedSessionId)
            }
        }
    }

    val viewingLive = selectedSessionId == LIVE_SESSION_KEY && isThisServerActive
    val displayLines = if (viewingLive) activeLines else sessionLines

    // When the keyboard opens the log box shrinks from the bottom; keep the newest line in view
    // so the user still sees what their command printed.
    val imeOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    LaunchedEffect(imeOpen) {
        if (imeOpen && displayLines.isNotEmpty()) listState.scrollToItem(displayLines.lastIndex)
    }

    // Snap smoothly without piling up overlapping smooth-scroll animations during log bursts
    LaunchedEffect(displayLines.size, viewingLive) {
        if (displayLines.isNotEmpty()) {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            val nearBottom = displayLines.size <= 30 || (displayLines.lastIndex - lastVisible) <= 8
            if (nearBottom || !viewingLive) {
                listState.scrollToItem(displayLines.lastIndex)
            }
        }
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        GridBackground(modifier = Modifier.matchParentSize())
        Column(
            modifier = Modifier
                .widthIn(max = 680.dp)
                .fillMaxSize()
                // Every inset exactly once: status bar on top, and at the bottom the larger of the
                // navigation bar and the keyboard (safeDrawing is their union), never their sum.
                // The activity is adjustResize, so the window is not panned on top of this. The
                // log Surface below is weight(1f), so it is what shrinks while the header, chips
                // and command field stay on screen and sit directly on the keyboard.
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 20.dp, vertical = 10.dp),
        ) {
            // Single-server header with Back arrow
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.back),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = server.name,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = runStatus.statusDetail
                            ?.takeIf { isThisServerActive }
                            ?: if (sessions.isNotEmpty()) {
                                "${sessions.size} saved session(s)"
                            } else {
                                stringResource(R.string.console_subtitle)
                            },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isThisServerBusy) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (server.software.supportsMods) {
                    OutlinedButton(
                        onClick = { onOpenMods(server) },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Icon(Icons.Outlined.Extension, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(stringResource(R.string.action_mods), style = MaterialTheme.typography.labelMedium)
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Controls bar for THIS server only
            if (server.software.hostable) {
                ServerRunButtons(
                    state = runStatus.state,
                    isThisServer = isThisServerActive,
                    startEnabled = !anyOtherRunning,
                    onStart = { onStartServer(server) },
                    onStop = onStopServer,
                    onRestart = onRestartServer,
                    onForceStop = onForceKillServer,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(modifier = Modifier.height(8.dp))
            }

            if (isThisServerActive && (runStatus.state == ServerRunState.RUNNING || runStatus.state == ServerRunState.STARTING)) {
                var nowMs by remember(runStatus.startedAtMillis) { mutableStateOf(System.currentTimeMillis()) }
                LaunchedEffect(runStatus.startedAtMillis, runStatus.state) {
                    while (true) {
                        nowMs = System.currentTimeMillis()
                        delay(5_000L)
                    }
                }
                val ramLabel = if (runStatus.rssBytes > 0L) {
                    val used = MemoryAllocation.formatBytes(runStatus.rssBytes)
                    val cap = if (runStatus.memoryLimitMb > 0) " / ${MemoryAllocation.label(runStatus.memoryLimitMb)}" else ""
                    "$used$cap"
                } else {
                    "Measuring…"
                }
                val playersLabel = if (runStatus.onlinePlayerNames.isNotEmpty()) {
                    "${runStatus.onlinePlayers}/${server.world.maxPlayers} (${runStatus.onlinePlayerNames.take(3).joinToString()})"
                } else {
                    "${runStatus.onlinePlayers}/${server.world.maxPlayers}"
                }
                val uptimeLabel = if (runStatus.startedAtMillis > 0L) {
                    ServerTelemetry.formatUptime(nowMs - runStatus.startedAtMillis)
                } else {
                    "0s"
                }
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Memory,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = ramLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                        )
                        Icon(
                            imageVector = Icons.Outlined.People,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = playersLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = uptimeLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                        IconButton(
                            onClick = {
                                scope.launch {
                                    if (runStatus.state == ServerRunState.RUNNING) {
                                        onSendCommand("save")
                                    }
                                    val result = withContext(Dispatchers.IO) {
                                        runCatching {
                                            WorldSnapshotStore(ServerRuntimePaths.worldSnapshotsDir(context.filesDir, server.id))
                                                .takeSnapshot(
                                                    worldsDir = ServerRuntimePaths.worldsDir(context.filesDir, server.id),
                                                    worldFileName = TerrariaServerConfigGenerator.worldFileName(server),
                                                    reason = "Console",
                                                )
                                        }
                                    }
                                    val msg = result.fold(
                                        onSuccess = { snap ->
                                            if (snap != null) {
                                                "World snapshot saved (${MemoryAllocation.formatBytes(snap.sizeBytes)})"
                                            } else {
                                                "World file not created yet"
                                            }
                                        },
                                        onFailure = { err -> "Snapshot failed: ${err.message}" },
                                    )
                                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                }
                            },
                            modifier = Modifier.size(28.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Backup,
                                contentDescription = "Take world snapshot",
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
            }

            val publicEndpoint = if (isThisServerActive && runStatus.publicAddress != null) {
                runStatus.publicAddress
            } else {
                server.publicIp.takeIf { it.enabled }?.publicEndpoint(server.world.port)
            }
            if (publicEndpoint != null) {
                val tunnelColor = when {
                    !isThisServerActive -> MaterialTheme.colorScheme.onSurfaceVariant
                    runStatus.tunnelState == TunnelState.CONNECTED -> MaterialTheme.colorScheme.primary
                    runStatus.tunnelState == TunnelState.ERROR -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.onSurface
                }
                val tunnelText = when {
                    !isThisServerActive -> "Public IP configured: $publicEndpoint"
                    runStatus.tunnelState == TunnelState.CONNECTED -> "Public IP active: $publicEndpoint"
                    runStatus.tunnelState == TunnelState.ERROR -> runStatus.tunnelDetail ?: "Tunnel error ($publicEndpoint)"
                    runStatus.tunnelState == TunnelState.CONNECTING -> runStatus.tunnelDetail ?: "Connecting $publicEndpoint…"
                    else -> "Public IP: $publicEndpoint"
                }
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Public,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = tunnelColor,
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = tunnelText,
                            style = MaterialTheme.typography.labelMedium,
                            color = tunnelColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = {
                                val cm = context.getSystemService(ClipboardManager::class.java)
                                cm?.setPrimaryClip(ClipData.newPlainText("Public IP", publicEndpoint))
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.ss_public_ip_copied, publicEndpoint),
                                    Toast.LENGTH_SHORT,
                                ).show()
                            },
                            modifier = Modifier.size(28.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.ContentCopy,
                                contentDescription = stringResource(R.string.ss_public_ip_copy),
                                modifier = Modifier.size(15.dp),
                                tint = tunnelColor,
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
            }

            // Per-server saved sessions strip + Copy / Delete actions
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (isThisServerActive) {
                        FilterChip(
                            selected = selectedSessionId == LIVE_SESSION_KEY,
                            onClick = { selectedSessionId = LIVE_SESSION_KEY },
                            label = { Text("● Live") },
                        )
                    }
                    sessions
                        .filterNot { isThisServerBusy && it.id == runStatus.activeSessionId }
                        .forEach { session ->
                            FilterChip(
                                selected = selectedSessionId == session.id,
                                onClick = { selectedSessionId = session.id },
                                label = { Text(session.formatLabel()) },
                            )
                        }
                }

                IconButton(
                    onClick = {
                        val joined = displayLines.joinToString("\n") { line ->
                            if (line.timestamp.isNotEmpty()) "[${line.timestamp}] ${line.text}" else line.text
                        }
                        val cm = context.getSystemService(ClipboardManager::class.java)
                        cm?.setPrimaryClip(ClipData.newPlainText("${server.name} Console", joined))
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
                        if (viewingLive) {
                            onClearConsole()
                        } else if (selectedSessionId.isNotEmpty()) {
                            val idToDelete = selectedSessionId
                            scope.launch {
                                withContext(Dispatchers.IO) { sessionStore.deleteSession(idToDelete) }
                                sessionLines = emptyList()
                                selectedSessionId = ""
                                sessionsRefreshTick++
                            }
                        }
                    },
                    enabled = displayLines.isNotEmpty() || (!viewingLive && selectedSessionId.isNotEmpty()),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = stringResource(R.string.console_clear),
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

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
                            text = if (isThisServerBusy) {
                                "Waiting for output from ${server.name}…"
                            } else {
                                "No saved console session for ${server.name} yet. Tap Start to launch."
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
                                    line.text.startsWith(ConsoleCommands.APP_PREFIX) ||
                                        line.text.startsWith("[Hoster]") -> Color(0xFF80D8FF)
                                    line.text.startsWith("[frpc]") -> Color(0xFF9CCC65)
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
                        enabled = viewingLive && runStatus.state == ServerRunState.RUNNING,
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

            fun showAppMessage(message: String) {
                if (viewingLive) {
                    onLocalMessage(message)
                } else {
                    val stamp = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())
                    sessionLines = sessionLines + ConsoleLine(stamp, message)
                }
            }

            fun dispatchCommand() {
                val trimmed = commandText.trim()
                if (trimmed.isEmpty()) return
                commandText = ""
                when (
                    val action = ConsoleCommands.interpret(
                        input = trimmed,
                        state = runStatus.state,
                        isSelectedServerActive = isThisServerActive,
                        serverHasRestartCommand = runStatus.serverHasRestartCommand,
                    )
                ) {
                    is ConsoleCommandAction.SendToServer -> onSendCommand(action.line)
                    ConsoleCommandAction.StartServer ->
                        if (anyOtherRunning) showAppMessage(ConsoleCommands.HINT_OTHER_RUNNING) else onStartServer(server)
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
                    enabled = commandText.isNotBlank(),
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
