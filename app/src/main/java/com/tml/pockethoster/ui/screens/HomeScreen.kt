package com.tml.pockethoster.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tml.pockethoster.R
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.linux.MemoryAllocation
import com.tml.pockethoster.linux.ServerTelemetry
import com.tml.pockethoster.service.LocalNetwork
import com.tml.pockethoster.service.ServerRunState
import com.tml.pockethoster.service.ServerRunStatus
import com.tml.pockethoster.service.TunnelState
import com.tml.pockethoster.sync.ServerSyncLink
import com.tml.pockethoster.sync.SyncGroup
import com.tml.pockethoster.ui.components.PlayersActionSheet
import com.tml.pockethoster.ui.components.ServerCard
import com.tml.pockethoster.ui.components.ServerCopyUi
import com.tml.pockethoster.ui.theme.StatusAmber
import com.tml.pockethoster.ui.theme.UiSectionLabel
import com.tml.pockethoster.ui.theme.UiStatusPill
import com.tml.pockethoster.ui.theme.UiTokens
import kotlinx.coroutines.delay

private val ACTIVE_STATES = setOf(ServerRunState.STARTING, ServerRunState.RUNNING, ServerRunState.STOPPING)

@Composable
fun HomeScreen(
    servers: List<ServerConfig>?,
    loadFailed: Boolean,
    onOpenServer: (ServerConfig) -> Unit,
    onDeleteServer: (ServerConfig) -> Unit,
    onOpenConsole: (ServerConfig) -> Unit = {},
    onOpenFiles: (ServerConfig) -> Unit,
    onOpenServerSettings: (ServerConfig) -> Unit,
    onOpenCloudSync: () -> Unit = {},
    onOpenServerSync: (ServerConfig) -> Unit = {},
    syncLinks: Map<String, ServerSyncLink> = emptyMap(),
    remoteGroupsById: Map<String, SyncGroup> = emptyMap(),
    currentSyncUserId: String? = null,
    onCreateServer: () -> Unit = {},
    runStatus: ServerRunStatus = ServerRunStatus(),
    linuxReady: Boolean = false,
    hasTmlInstalled: Boolean = false,
    copyStates: Map<String, ServerCopyUi> = emptyMap(),
    onStartServer: (ServerConfig) -> Unit = {},
    onStopServer: () -> Unit = {},
    onRestartServer: () -> Unit = {},
    onForceStopServer: () -> Unit = {},
    onSendCommand: (String) -> Unit = {},
    /** "Server created…" after Create landed here; null when there is none. */
    notice: String? = null,
    onDismissNotice: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val serverList = servers.orEmpty()
    val activeServer = runStatus.activeServerId?.let { id -> serverList.firstOrNull { it.id == id } }
    val anyActive = activeServer != null && runStatus.state in ACTIVE_STATES

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyColumn(
            modifier = Modifier
                .widthIn(max = UiTokens.MaxContentWidth)
                .fillMaxSize(),
            contentPadding = PaddingValues(
                start = UiTokens.ScreenPadding,
                end = UiTokens.ScreenPadding,
                top = 12.dp,
                bottom = 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(UiTokens.SectionGap),
        ) {
            item(key = "header") {
                ServersTopBar(
                    onCreateServer = onCreateServer,
                    onOpenCloudSync = onOpenCloudSync,
                )
            }

            if (anyActive && activeServer != null) {
                item(key = "live-banner") {
                    ActiveHostingBanner(
                        server = activeServer,
                        runStatus = runStatus,
                        onOpenConsole = { onOpenConsole(activeServer) },
                        onSendCommand = onSendCommand,
                    )
                }
            }

            notice?.let { text ->
                item(key = "created-notice") {
                    CreatedNoticeCard(text, onDismissNotice)
                }
            }

            if (!loadFailed && servers != null && servers.isNotEmpty()) {
                item(key = "servers-label") {
                    UiSectionLabel(
                        title = stringResource(R.string.servers_section),
                        trailing = stringResource(R.string.server_count, servers.size),
                    )
                }
            }

            when {
                loadFailed -> item { LoadFailedHint() }
                servers == null -> item { LoadingServers() }
                servers.isEmpty() -> item { NoServersHint(onCreateServer = onCreateServer) }
                else -> items(servers, key = { it.id }) { server ->
                    val link = syncLinks[server.id]
                    val remoteGroup = link?.let { remoteGroupsById[it.groupId] }
                    ServerCard(
                        server = server,
                        onOpenDetails = { onOpenServer(server) },
                        onDelete = { onDeleteServer(server) },
                        onOpenConsole = { onOpenConsole(server) },
                        onOpenFiles = { onOpenFiles(server) },
                        onOpenSettings = { onOpenServerSettings(server) },
                        runState = if (runStatus.activeServerId == server.id) runStatus.state else ServerRunState.STOPPED,
                        activeRunStatus = runStatus.takeIf { it.activeServerId == server.id },
                        linuxReady = linuxReady,
                        hasTmlInstalled = hasTmlInstalled,
                        copyState = copyStates[server.id] ?: ServerCopyUi.Missing,
                        startEnabled = !anyActive,
                        onStart = { onStartServer(server) },
                        onStop = onStopServer,
                        onRestart = onRestartServer,
                        onForceStop = onForceStopServer,
                        syncLink = link,
                        remoteSyncGroup = remoteGroup,
                        currentSyncUserId = currentSyncUserId,
                        onOpenSync = { onOpenServerSync(server) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ServersTopBar(
    onCreateServer: () -> Unit,
    onOpenCloudSync: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            painter = painterResource(R.drawable.ic_brand_logo),
            contentDescription = null,
            modifier = Modifier.size(36.dp),
        )
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(modifier = Modifier.width(6.dp))
        OutlinedButton(
            onClick = onOpenCloudSync,
            shape = RoundedCornerShape(50),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            modifier = Modifier.height(38.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.Groups,
                contentDescription = null,
                modifier = Modifier.size(17.dp),
            )
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = "Shared",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Spacer(modifier = Modifier.width(6.dp))
        Button(
            onClick = onCreateServer,
            shape = RoundedCornerShape(50),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            modifier = Modifier.height(38.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.Add,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = stringResource(R.string.action_new_server),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun ActiveHostingBanner(
    server: ServerConfig,
    runStatus: ServerRunStatus,
    onOpenConsole: () -> Unit,
    onSendCommand: (String) -> Unit,
) {
    val context = LocalContext.current
    var showPlayersSheet by remember { mutableStateOf(false) }
    var nowMs by remember(runStatus.startedAtMillis) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(runStatus.startedAtMillis, runStatus.state) {
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(15_000L)
        }
    }

    val tunnelReady = runStatus.tunnelState == TunnelState.CONNECTED && runStatus.publicAddress != null
    val localAddress = remember(server.id, server.world.port) { LocalNetwork.lanEndpoint(server.world.port) }
    val displayAddress = if (tunnelReady) runStatus.publicAddress!! else localAddress

    val accent = when (runStatus.state) {
        ServerRunState.RUNNING -> MaterialTheme.colorScheme.primary
        ServerRunState.STARTING, ServerRunState.STOPPING -> StatusAmber
        else -> MaterialTheme.colorScheme.error
    }
    val statusText = when (runStatus.state) {
        ServerRunState.RUNNING -> stringResource(R.string.card_status_online)
        ServerRunState.STARTING -> stringResource(R.string.card_status_starting)
        ServerRunState.STOPPING -> stringResource(R.string.card_status_stopping)
        else -> stringResource(R.string.card_status_offline)
    }
    val metricsLine = buildList {
        if (runStatus.rssBytes > 0L) {
            val used = MemoryAllocation.formatBytes(runStatus.rssBytes)
            val cap = if (runStatus.memoryLimitMb > 0) " / ${MemoryAllocation.label(runStatus.memoryLimitMb)}" else ""
            add("RAM $used$cap")
        }
        if (runStatus.state == ServerRunState.RUNNING) {
            add("${runStatus.onlinePlayers}/${server.world.maxPlayers} players")
        }
        if (runStatus.startedAtMillis > 0L) {
            add(ServerTelemetry.formatUptime(nowMs - runStatus.startedAtMillis))
        }
    }.joinToString(" · ")

    Surface(
        onClick = onOpenConsole,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(UiTokens.CardRadius),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
    ) {
        Column(
            modifier = Modifier.padding(UiTokens.CardPadding),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = if (tunnelReady) Icons.Outlined.Public else Icons.Outlined.Link,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = accent,
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = server.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                UiStatusPill(text = statusText, accentColor = accent)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (tunnelReady) "Public IP · $displayAddress" else "Local Wi-Fi · $displayAddress",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (metricsLine.isNotEmpty()) {
                        Text(
                            text = metricsLine,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                IconButton(
                    onClick = {
                        val cm = context.getSystemService(ClipboardManager::class.java)
                        cm?.setPrimaryClip(ClipData.newPlainText("Server IP", displayAddress))
                        Toast.makeText(
                            context,
                            context.getString(R.string.ss_public_ip_copied, displayAddress),
                            Toast.LENGTH_SHORT,
                        ).show()
                    },
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ContentCopy,
                        contentDescription = stringResource(R.string.ss_public_ip_copy),
                        modifier = Modifier.size(17.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
                Spacer(modifier = Modifier.width(2.dp))
                if (runStatus.state == ServerRunState.RUNNING) {
                    Spacer(modifier = Modifier.width(2.dp))
                    IconButton(
                        onClick = { showPlayersSheet = true },
                        modifier = Modifier.size(34.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.People,
                            contentDescription = "Manage online players",
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                Spacer(modifier = Modifier.width(2.dp))
                IconButton(
                    onClick = onOpenConsole,
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Terminal,
                        contentDescription = stringResource(R.string.action_console),
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }

    if (showPlayersSheet && runStatus.state == ServerRunState.RUNNING) {
        PlayersActionSheet(
            serverName = server.name,
            onlinePlayers = runStatus.onlinePlayers,
            maxPlayers = server.world.maxPlayers,
            playerNames = runStatus.onlinePlayerNames,
            onSendCommand = onSendCommand,
            onDismiss = { showPlayersSheet = false },
        )
    }
}

@Composable
private fun CreatedNoticeCard(text: String, onDismiss: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(UiTokens.CardRadius),
        color = MaterialTheme.colorScheme.primaryContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
    ) {
        Row(
            modifier = Modifier.padding(start = 14.dp, top = 6.dp, bottom = 6.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Outlined.CheckCircle,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.weight(1f).padding(vertical = 6.dp),
            )
            IconButton(onClick = onDismiss) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = stringResource(R.string.create_landed_dismiss),
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }
    }
}

@Composable
private fun LoadingServers() {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(UiTokens.CardRadius),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 36.dp),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
        }
    }
}

@Composable
private fun LoadFailedHint() {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(UiTokens.CardRadius),
        color = MaterialTheme.colorScheme.errorContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.4f)),
    ) {
        Text(
            text = stringResource(R.string.servers_load_failed),
            modifier = Modifier.padding(16.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onErrorContainer,
        )
    }
}

@Composable
private fun NoServersHint(onCreateServer: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(UiTokens.CardRadius),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.8f)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                imageVector = Icons.Outlined.Dns,
                contentDescription = null,
                modifier = Modifier.size(44.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = stringResource(R.string.servers_empty_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.servers_empty_description),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(18.dp))
            Button(
                onClick = onCreateServer,
                shape = RoundedCornerShape(50),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
            ) {
                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = stringResource(R.string.action_create_first_server),
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}
