package com.tml.pockethoster.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import com.tml.pockethoster.ui.components.ToolBadge
import com.tml.pockethoster.ui.components.PixelIcon
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Lan
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.tml.pockethoster.service.ConsoleCommandAction
import com.tml.pockethoster.service.ConsoleCommands
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.domain.TerrariaServerConfigGenerator
import com.tml.pockethoster.linux.MemoryAllocation
import com.tml.pockethoster.linux.ServerTelemetry
import com.tml.pockethoster.service.ConsoleLine
import com.tml.pockethoster.service.ServerRunState
import com.tml.pockethoster.service.ServerRunStatus
import com.tml.pockethoster.service.ServerAddress
import com.tml.pockethoster.service.TunnelState
import com.tml.pockethoster.ui.theme.DangerRed
import com.tml.pockethoster.ui.components.ForceStopDialog
import com.tml.pockethoster.ui.components.GridBackground
import com.tml.pockethoster.ui.components.PlayersActionSheet
import com.tml.pockethoster.ui.components.RunControls
import com.tml.pockethoster.ui.components.RunProgressLine
import com.tml.pockethoster.ui.theme.StatusAmber
import com.tml.pockethoster.ui.theme.UiTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val QuickCommands = listOf("playing", "save", "dawn", "dusk", "version")
private const val LIVE_SESSION_KEY = "__live__"

/**
 * Isolated, terminal-first console screen for a single [server].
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
    onLocalMessage: (String) -> Unit = {},
    onClearConsole: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenSettings: ((ServerConfig) -> Unit)? = null,
) {
    BackHandler { onBack() }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var commandText by rememberSaveable(server.id) { mutableStateOf("") }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var confirmForceStop by remember { mutableStateOf(false) }
    var deleteLog by remember(server.id) { mutableStateOf<String?>(null) }
    var showTunnelErrorDialog by remember { mutableStateOf(false) }
    var showPlayersSheet by remember { mutableStateOf(false) }

    val activeLines by liveConsoleLines.collectAsState()
    val isThisServerActive = runStatus.activeServerId == server.id
    val isThisServerBusy = isThisServerActive && (
        runStatus.state == ServerRunState.RUNNING ||
            runStatus.state == ServerRunState.STARTING ||
            runStatus.state == ServerRunState.STOPPING
        )
    val anyOtherRunning = runStatus.activeServerId != null &&
        runStatus.activeServerId != server.id &&
        (runStatus.state == ServerRunState.RUNNING ||
            runStatus.state == ServerRunState.STARTING ||
            runStatus.state == ServerRunState.STOPPING)

    val controls = RunControls.of(runStatus.state, isThisServer = isThisServerActive)
    LaunchedEffect(controls.showForceStop) { if (!controls.showForceStop) confirmForceStop = false }

    val sessionStore = remember(server.id) {
        ConsoleSessionStore(ServerRuntimePaths.logsDir(context.filesDir, server.id))
    }
    var sessions by remember(server.id) { mutableStateOf<List<ConsoleSessionMeta>>(emptyList()) }
    var selectedSessionId by remember(server.id) {
        mutableStateOf(if (isThisServerActive) LIVE_SESSION_KEY else "")
    }
    var sessionLines by remember(server.id) { mutableStateOf<List<ConsoleLine>>(emptyList()) }
    var sessionsRefreshTick by remember { mutableIntStateOf(0) }

    LaunchedEffect(isThisServerActive, runStatus.activeSessionId, runStatus.state) {
        if (isThisServerActive && (runStatus.state == ServerRunState.STARTING || runStatus.state == ServerRunState.RUNNING)) {
            selectedSessionId = LIVE_SESSION_KEY
        }
        sessionsRefreshTick++
    }

    LaunchedEffect(server.id, sessionsRefreshTick) {
        val list = withContext(Dispatchers.IO) { sessionStore.listSessions() }
        sessions = list
        if (selectedSessionId.isEmpty() ||
            (selectedSessionId == LIVE_SESSION_KEY && !isThisServerActive) ||
            (selectedSessionId != LIVE_SESSION_KEY && list.none { it.id == selectedSessionId })
        ) {
            selectedSessionId = when {
                isThisServerActive -> LIVE_SESSION_KEY
                list.isNotEmpty() -> list.first().id
                else -> ""
            }
        }
    }

    LaunchedEffect(server.id, selectedSessionId, sessionsRefreshTick) {
        sessionLines = emptyList()
        if (selectedSessionId.isNotEmpty() && selectedSessionId != LIVE_SESSION_KEY) {
            val requested = selectedSessionId
            sessionLines = withContext(Dispatchers.IO) {
                sessionStore.readSessionLines(requested)
            }
        }
    }

    val viewingLive = selectedSessionId == LIVE_SESSION_KEY && isThisServerActive
    val archivedWhileRunning = isThisServerBusy && !viewingLive
    val displayLines = if (viewingLive) activeLines else sessionLines

    val imeOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    LaunchedEffect(imeOpen) {
        if (imeOpen && displayLines.isNotEmpty()) listState.scrollToItem(displayLines.lastIndex)
    }

    var firstOutput by remember(server.id, selectedSessionId) { mutableStateOf(true) }
    LaunchedEffect(displayLines.size, displayLines.lastOrNull(), viewingLive, selectedSessionId) {
        if (displayLines.isNotEmpty()) {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            val nearBottom = (displayLines.lastIndex - lastVisible) <= 3
            if (firstOutput || nearBottom) {
                listState.scrollToItem(displayLines.lastIndex)
                firstOutput = false
            }
        }
    }

    val statusDotColor = when {
        isThisServerActive && runStatus.state == ServerRunState.RUNNING -> MaterialTheme.colorScheme.primary
        isThisServerActive && (runStatus.state == ServerRunState.STARTING || runStatus.state == ServerRunState.STOPPING) -> StatusAmber
        isThisServerActive && runStatus.state == ServerRunState.ERROR -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        GridBackground(modifier = Modifier.matchParentSize())
        Column(
            modifier = Modifier
                .widthIn(max = UiTokens.MaxContentWidth)
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = UiTokens.ScreenPadding, vertical = 8.dp),
        ) {
            // Compact top bar: Back · Server name + status dot · Mods · Snapshot · More menu
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack, modifier = Modifier.size(38.dp)) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.back),
                    )
                }
                ToolBadge(R.drawable.pixel_terminal, small = true)
                Spacer(modifier = Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(statusDotColor),
                        )
                        Spacer(modifier = Modifier.width(7.dp))
                        Text(
                            text = server.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = when {
                            archivedWhileRunning -> "Saved log · read only"
                            viewingLive -> runStatus.statusDetail ?: "Live console"
                            sessions.isNotEmpty() -> "Console · ${sessions.size} saved"
                            else -> "Console · Offline"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isThisServerBusy) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (server.software.supportsMods) {
                    IconButton(onClick = { onOpenMods(server) }, modifier = Modifier.size(38.dp)) {
                        Icon(
                            imageVector = Icons.Outlined.Extension,
                            contentDescription = stringResource(R.string.action_mods),
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                IconButton(
                    onClick = {
                        scope.launch {
                            if (isThisServerActive && runStatus.state == ServerRunState.RUNNING) {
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
                    modifier = Modifier.size(38.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Backup,
                        contentDescription = "Take world snapshot",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Box {
                    IconButton(onClick = { showOverflowMenu = true }, modifier = Modifier.size(38.dp)) {
                        Icon(
                            imageVector = Icons.Outlined.MoreVert,
                            contentDescription = "More console actions",
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    DropdownMenu(
                        expanded = showOverflowMenu,
                        onDismissRequest = { showOverflowMenu = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.console_copy)) },
                            leadingIcon = { Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            enabled = displayLines.isNotEmpty(),
                            onClick = {
                                showOverflowMenu = false
                                val joined = displayLines.joinToString("\n") { line ->
                                    if (line.timestamp.isNotEmpty()) "[${line.timestamp}] ${line.text}" else line.text
                                }
                                val cm = context.getSystemService(ClipboardManager::class.java)
                                cm?.setPrimaryClip(ClipData.newPlainText("${server.name} Console", joined))
                                Toast.makeText(context, "Console log copied", Toast.LENGTH_SHORT).show()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(if (viewingLive) stringResource(R.string.console_clear) else "Delete saved session") },
                            leadingIcon = { Icon(Icons.Outlined.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            enabled = displayLines.isNotEmpty() || (!viewingLive && selectedSessionId.isNotEmpty()),
                            onClick = {
                                showOverflowMenu = false
                                if (viewingLive) {
                                    onClearConsole()
                                } else if (selectedSessionId.isNotEmpty()) {
                                    deleteLog = selectedSessionId
                                }
                            },
                        )
                        if (onOpenSettings != null) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.server_settings_title)) },
                                leadingIcon = { Icon(Icons.Outlined.Settings, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                onClick = {
                                    showOverflowMenu = false
                                    onOpenSettings(server)
                                },
                            )
                        }
                        if (server.software.hostable && controls.showForceStop) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.force_stop), color = DangerRed) },
                                leadingIcon = { Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = DangerRed, modifier = Modifier.size(18.dp)) },
                                onClick = {
                                    showOverflowMenu = false
                                    confirmForceStop = true
                                },
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Compact merged control + live telemetry strip
            if (server.software.hostable) {
                var nowMs by remember(runStatus.startedAtMillis) { mutableLongStateOf(System.currentTimeMillis()) }
                LaunchedEffect(runStatus.startedAtMillis, isThisServerBusy) {
                    if (isThisServerBusy) {
                        while (true) {
                            nowMs = System.currentTimeMillis()
                            delay(5_000L)
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val compact = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
                    when {
                        controls.showStopRestart -> {
                            Button(
                                onClick = onStopServer,
                                enabled = controls.stopEnabled,
                                modifier = Modifier.height(34.dp),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = compact,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = DangerRed.copy(alpha = 0.20f),
                                    contentColor = DangerRed,
                                ),
                            ) {
                                Icon(Icons.Filled.Stop, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(stringResource(R.string.action_stop), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                            }
                            OutlinedButton(
                                onClick = onRestartServer,
                                enabled = controls.restartEnabled,
                                modifier = Modifier.height(34.dp),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = compact,
                            ) {
                                Icon(Icons.Filled.RestartAlt, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(stringResource(R.string.action_restart), style = MaterialTheme.typography.labelMedium)
                            }
                        }
                        controls.showStart -> {
                            Button(
                                onClick = { onStartServer(server) },
                                enabled = !anyOtherRunning,
                                modifier = Modifier.height(34.dp),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = compact,
                            ) {
                                Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(stringResource(R.string.action_start), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        else -> {
                            Button(
                                onClick = {},
                                enabled = false,
                                modifier = Modifier.height(34.dp),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = compact,
                            ) {
                                Text(stringResource(R.string.status_stopping), style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }

                    if (isThisServerActive && (runStatus.state == ServerRunState.RUNNING || runStatus.state == ServerRunState.STARTING)) {
                        val ramText = if (runStatus.rssBytes > 0L) {
                            val used = MemoryAllocation.formatBytes(runStatus.rssBytes)
                            val cap = if (runStatus.memoryLimitMb > 0) "/${MemoryAllocation.label(runStatus.memoryLimitMb)}" else ""
                            "$used$cap"
                        } else {
                            "…"
                        }
                        val uptimeText = if (runStatus.startedAtMillis > 0L) {
                            ServerTelemetry.formatUptime(nowMs - runStatus.startedAtMillis)
                        } else {
                            "0s"
                        }
                        Surface(
                            onClick = {
                                if (runStatus.state == ServerRunState.RUNNING) {
                                    showPlayersSheet = true
                                }
                            },
                            enabled = runStatus.state == ServerRunState.RUNNING,
                            modifier = Modifier
                                .weight(1f)
                                .height(34.dp),
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(
                                1.dp,
                                if (runStatus.onlinePlayers > 0) {
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant
                                },
                            ),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Memory,
                                    contentDescription = null,
                                    modifier = Modifier.size(13.dp),
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                                Text(
                                    text = ramText,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(modifier = Modifier.weight(1f))
                                Icon(
                                    imageVector = Icons.Outlined.People,
                                    contentDescription = null,
                                    modifier = Modifier.size(13.dp),
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                                Text(
                                    text = "${runStatus.onlinePlayers}/${server.world.maxPlayers}",
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                )
                                Text(
                                    text = "· $uptimeText",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }

                if (controls.showProgress) {
                    Spacer(modifier = Modifier.height(6.dp))
                    RunProgressLine(if (isThisServerActive) runStatus.state else ServerRunState.STOPPED)
                }
                Spacer(modifier = Modifier.height(6.dp))
            }

            // One address per server, in one place (live public > configured public > LAN).
            val endpoint = ServerAddress.of(server, if (isThisServerActive) runStatus else null)
            val isTunnelErr = isThisServerActive && runStatus.tunnelState == TunnelState.ERROR
            val tunnelColor = when {
                endpoint.isLive -> MaterialTheme.colorScheme.primary
                !isThisServerActive -> MaterialTheme.colorScheme.onSurfaceVariant
                isTunnelErr -> MaterialTheme.colorScheme.error
                endpoint.kind == ServerAddress.Kind.PUBLIC -> StatusAmber
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            val tunnelLabel = when {
                endpoint.isLive -> "Public IP live: ${endpoint.text}"
                isTunnelErr -> "Tunnel error · Tap for details"
                isThisServerActive && runStatus.tunnelState == TunnelState.CONNECTING -> "Connecting tunnel (${endpoint.text})…"
                endpoint.kind == ServerAddress.Kind.PUBLIC -> "Public IP: ${endpoint.text}"
                else -> "LAN IP: ${endpoint.text}"
            }
            Surface(
                onClick = {
                    if (isTunnelErr) {
                        showTunnelErrorDialog = true
                    } else {
                        val cm = context.getSystemService(ClipboardManager::class.java)
                        cm?.setPrimaryClip(ClipData.newPlainText("Server address", endpoint.text))
                        Toast.makeText(
                            context,
                            context.getString(R.string.ss_public_ip_copied, endpoint.text),
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                color = if (isTunnelErr) {
                    MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f)
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                },
                border = BorderStroke(1.dp, tunnelColor.copy(alpha = 0.4f)),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = when {
                            isTunnelErr -> Icons.Outlined.ErrorOutline
                            endpoint.kind == ServerAddress.Kind.LAN -> Icons.Outlined.Lan
                            else -> Icons.Outlined.Public
                        },
                        contentDescription = null,
                        modifier = Modifier.size(15.dp),
                        tint = tunnelColor,
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = tunnelLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = tunnelColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (!isTunnelErr) {
                        Icon(
                            imageVector = Icons.Outlined.ContentCopy,
                            contentDescription = stringResource(R.string.ss_public_ip_copy),
                            modifier = Modifier.size(14.dp),
                            tint = tunnelColor,
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(6.dp))

            // Saved session chips — only shown when history exists so live runs stay ultra-clean
            val pastSessions = sessions.filterNot { isThisServerBusy && it.id == runStatus.activeSessionId }
            if (pastSessions.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (isThisServerActive) {
                        FilterChip(
                            selected = selectedSessionId == LIVE_SESSION_KEY,
                            onClick = { selectedSessionId = LIVE_SESSION_KEY },
                            label = { Text("● Live", style = MaterialTheme.typography.labelSmall) },
                        )
                    }
                    pastSessions.forEach { session ->
                        FilterChip(
                            selected = selectedSessionId == session.id,
                            onClick = { selectedSessionId = session.id },
                            label = { Text(session.formatLabel(), style = MaterialTheme.typography.labelSmall) },
                        )
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
            }

            // Full-height monospace terminal
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                shape = RoundedCornerShape(UiTokens.CardRadius),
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
                        Column(horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            PixelIcon(R.drawable.pixel_terminal, Modifier.size(44.dp))
                            Text(
                                text = when {
                                    !viewingLive && selectedSessionId.isNotEmpty() -> "No output in this saved log."
                                    isThisServerBusy -> "Waiting for server output…"
                                    anyOtherRunning -> "Another server is running."
                                    else -> "Start the server to see output."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFFA8CABC),
                                fontFamily = FontFamily.Monospace,
                            )
                        }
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

            Spacer(modifier = Modifier.height(6.dp))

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
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                            )
                        },
                    )
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            fun showAppMessage(message: String) {
                if (viewingLive) {
                    onLocalMessage(message)
                } else {
                    val stamp = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())
                    sessionLines = sessionLines + ConsoleLine(stamp, message)
                }
            }

            fun dispatchCommand() {
                if (archivedWhileRunning) return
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
                    enabled = !archivedWhileRunning,
                    onValueChange = { commandText = it },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    placeholder = {
                        Text(
                            text = if (archivedWhileRunning) "Select Live to send commands" else stringResource(R.string.console_command_placeholder),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { dispatchCommand() }),
                )
                Surface(
                    onClick = { dispatchCommand() },
                    enabled = !archivedWhileRunning && commandText.isNotBlank(),
                    modifier = Modifier.size(48.dp),
                    shape = RoundedCornerShape(14.dp),
                    color = if (!archivedWhileRunning && commandText.isNotBlank()) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Send,
                            contentDescription = stringResource(R.string.console_send),
                            modifier = Modifier.size(20.dp),
                            tint = if (!archivedWhileRunning && commandText.isNotBlank()) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                            },
                        )
                    }
                }
            }
        }
    }

    if (confirmForceStop) {
        ForceStopDialog(
            onConfirm = {
                confirmForceStop = false
                onForceKillServer()
            },
            onDismiss = { confirmForceStop = false },
        )
    }

    deleteLog?.let { id ->
        AlertDialog(
            onDismissRequest = { deleteLog = null },
            title = { Text("Delete saved log?") },
            text = { Text("This removes one console log for ${server.name}. It cannot be undone.") },
            dismissButton = { TextButton(onClick = { deleteLog = null }) { Text(stringResource(R.string.cancel)) } },
            confirmButton = {
                TextButton(enabled = id != runStatus.activeSessionId || !isThisServerBusy, onClick = {
                    deleteLog = null
                    scope.launch {
                        withContext(Dispatchers.IO) { sessionStore.deleteSession(id) }
                        if (selectedSessionId == id) selectedSessionId = ""
                        sessionsRefreshTick++
                    }
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
        )
    }

    if (showPlayersSheet && isThisServerActive && runStatus.state == ServerRunState.RUNNING) {
        PlayersActionSheet(
            serverName = server.name,
            onlinePlayers = runStatus.onlinePlayers,
            maxPlayers = server.world.maxPlayers,
            playerNames = runStatus.onlinePlayerNames,
            onSendCommand = onSendCommand,
            onDismiss = { showPlayersSheet = false },
        )
    }

    if (showTunnelErrorDialog) {
        val fullErr = runStatus.tunnelDetail ?: "Unable to connect to the configured Public IP relay."
        AlertDialog(
            onDismissRequest = { showTunnelErrorDialog = false },
            containerColor = UiTokens.sheetContainerColor(),
            title = { Text("Public IP Tunnel Error") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = fullErr,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                    )
                    Text(
                        text = "Your server is still reachable on local Wi-Fi. Try switching relays or picking another remote port in Server Settings → Network.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                if (onOpenSettings != null) {
                    Button(
                        onClick = {
                            showTunnelErrorDialog = false
                            onOpenSettings(server)
                        },
                    ) {
                        Text("Network Settings")
                    }
                } else {
                    TextButton(onClick = { showTunnelErrorDialog = false }) {
                        Text(stringResource(R.string.oss_close))
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        val cm = context.getSystemService(ClipboardManager::class.java)
                        cm?.setPrimaryClip(ClipData.newPlainText("Tunnel Error", fullErr))
                        Toast.makeText(context, "Error copied", Toast.LENGTH_SHORT).show()
                        showTunnelErrorDialog = false
                    },
                ) {
                    Text("Copy")
                }
            },
        )
    }
}
