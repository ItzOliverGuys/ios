package com.tml.pockethoster.ui.screens

import androidx.compose.animation.core.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.TextButton
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.outlined.Groups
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tml.pockethoster.R
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.service.ServerRunState
import com.tml.pockethoster.service.ServerRunStatus
import com.tml.pockethoster.sync.ServerSyncLink
import com.tml.pockethoster.sync.SyncGroup
import com.tml.pockethoster.ui.components.PixelIcon
import com.tml.pockethoster.ui.components.PixelTitle
import com.tml.pockethoster.ui.components.worldMotion
import com.tml.pockethoster.ui.components.ServerCard
import com.tml.pockethoster.ui.components.ServerCopyUi
import com.tml.pockethoster.ui.theme.UiTokens

private val ACTIVE_STATES = setOf(ServerRunState.STARTING, ServerRunState.RUNNING, ServerRunState.STOPPING)

internal enum class WorldSort(val title: Int) {
    RECENT(R.string.sort_recent), NAME(R.string.sort_title), TYPE(R.string.sort_type),
}

internal fun orderedWorlds(servers: List<ServerConfig>, pinnedId: String?, order: WorldSort): List<ServerConfig> {
    val pinned = servers.firstOrNull { it.id == pinnedId } ?: servers.maxByOrNull { it.createdAt } ?: return emptyList()
    val rest = servers.filterNot { it.id == pinned.id }
    return listOf(pinned) + when (order) {
        WorldSort.RECENT -> rest.sortedByDescending { it.createdAt }
        WorldSort.NAME -> rest.sortedBy { it.name.lowercase() }
        WorldSort.TYPE -> rest.sortedWith(compareBy({ it.software.name }, { it.name.lowercase() }))
    }
}

@Composable
fun HomeScreen(
    servers: List<ServerConfig>?,
    loadFailed: Boolean,
    onOpenServer: (ServerConfig) -> Unit,
    onDeleteServer: (ServerConfig) -> Unit,
    onOpenConsole: (ServerConfig) -> Unit,
    onOpenFiles: (ServerConfig) -> Unit,
    onOpenServerSettings: (ServerConfig) -> Unit,
    onOpenCloudSync: () -> Unit,
    onOpenServerSync: (ServerConfig) -> Unit,
    syncLinks: Map<String, ServerSyncLink>,
    remoteGroupsById: Map<String, SyncGroup>,
    currentSyncUserId: String?,
    onCreateServer: () -> Unit,
    runStatus: ServerRunStatus,
    linuxReady: (ServerConfig) -> Boolean,
    hasTmlInstalled: Boolean = false,
    copyStates: Map<String, ServerCopyUi> = emptyMap(),
    onStartServer: (ServerConfig) -> Unit,
    onStopServer: () -> Unit,
    onRestartServer: () -> Unit,
    onForceStopServer: () -> Unit,
    onSendCommand: (String) -> Unit,
    /** "Server created…" after Create landed here; null when there is none. */
    notice: String? = null,
    onDismissNotice: () -> Unit = {},
    isTabActive: Boolean = true,
    enabledModCounts: Map<String, Int> = emptyMap(),
    justCreatedId: String? = null,
    modifier: Modifier = Modifier,
) {
    val serverList = servers.orEmpty()
    val anyActive = runStatus.state in ACTIVE_STATES
    var sort by rememberSaveable { mutableStateOf(WorldSort.RECENT) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    // Keep the failed server in view, but don't lock the dashboard to it after the host exits.
    LaunchedEffect(justCreatedId, runStatus.activeServerId, runStatus.state) {
        if (anyActive || runStatus.state == ServerRunState.ERROR) selectedId = runStatus.activeServerId
        else if (justCreatedId != null) selectedId = justCreatedId
    }
    val priority = if (anyActive) runStatus.activeServerId else selectedId
    val ordered = remember(serverList, priority, sort) { orderedWorlds(serverList, priority, sort) }
    val list = rememberLazyListState()
    val motion = isTabActive && worldMotion()
    LaunchedEffect(priority, anyActive, isTabActive) {
        if (priority != null && isTabActive && ordered.isNotEmpty()) {
            if (motion) list.animateScrollToItem(0) else list.scrollToItem(0)
        }
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyColumn(
            state = list,
            modifier = Modifier
                .widthIn(max = UiTokens.MaxContentWidth)
                .fillMaxSize(),
            contentPadding = PaddingValues(
                start = UiTokens.ScreenPadding,
                end = UiTokens.ScreenPadding,
                top = 6.dp,
                bottom = 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "header") {
                ServersTopBar(motion, onOpenCloudSync)
            }

            notice?.let { text ->
                item(key = "created-notice") {
                    CreatedNoticeCard(text, onDismissNotice)
                }
            }

            when {
                loadFailed -> item { LoadFailedHint() }
                servers == null -> item { LoadingServers() }
                servers.isEmpty() -> item { NoServersHint(motion, onCreateServer) }
                else -> items(ordered, key = { "server:${it.id}" }) { server ->
                    val featured = server.id == ordered.first().id
                    val link = syncLinks[server.id]
                    val remoteGroup = link?.let { remoteGroupsById[it.groupId] }
                    Column(if (motion) Modifier.animateItem() else Modifier) {
                        ServerCard(
                            server = server,
                            featured = featured,
                            play = motion,
                            isTabActive = isTabActive,
                            enabledMods = enabledModCounts[server.id],
                            onSendCommand = onSendCommand,
                            onSelect = {
                                if (anyActive) onOpenServer(server)
                                else selectedId = server.id
                            },
                            onOpenDetails = { onOpenServer(server) },
                            onDelete = { onDeleteServer(server) },
                            onOpenConsole = { onOpenConsole(server) },
                            onOpenFiles = { onOpenFiles(server) },
                            onOpenSettings = { onOpenServerSettings(server) },
                            runState = if (runStatus.activeServerId == server.id) runStatus.state else ServerRunState.STOPPED,
                            activeRunStatus = runStatus.takeIf { it.activeServerId == server.id },
                            linuxReady = linuxReady(server),
                            hasTmlInstalled = hasTmlInstalled,
                            copyState = copyStates[server.id] ?: ServerCopyUi.Missing,
                            startEnabled = !anyActive,
                            onStart = { selectedId = server.id; onStartServer(server) },
                            onStop = onStopServer,
                            onRestart = onRestartServer,
                            onForceStop = onForceStopServer,
                            syncLink = link,
                            remoteSyncGroup = remoteGroup,
                            currentSyncUserId = currentSyncUserId,
                            onOpenSync = { onOpenServerSync(server) },
                        )
                        if (featured && ordered.size > 1) {
                            OtherServers(ordered.size - 1, sort) { sort = it }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Island(size: Int, motion: Boolean) {
    val lift = if (motion) {
        rememberInfiniteTransition(label = "Floating island").animateFloat(
            -1.8f, 1.8f, infiniteRepeatable(tween(1600), RepeatMode.Reverse), label = "Island lift",
        )
    } else null
    PixelIcon(R.drawable.pixel_isle, Modifier.size(size.dp).graphicsLayer {
        translationY = ((lift?.value ?: 0f) * size / 44f).dp.toPx()
    })
}

@Composable
private fun ServersTopBar(motion: Boolean, onShared: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Island(42, motion)
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(color = MaterialTheme.colorScheme.primary)) { append("tML ") }
                append(stringResource(R.string.app_name).removePrefix("tML "))
            },
            Modifier.weight(1f), fontFamily = PixelTitle, fontSize = 28.sp, lineHeight = 28.sp,
            maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurface,
        )
        OutlinedButton(onClick = onShared, shape = RoundedCornerShape(12.dp), contentPadding = PaddingValues(horizontal = 11.dp)) {
            Icon(Icons.Outlined.Groups, null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.dashboard_shared), color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
private fun OtherServers(count: Int, order: WorldSort, change: (WorldSort) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.other_servers), fontSize = 19.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.width(9.dp))
        Surface(shape = RoundedCornerShape(7.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
            Text(count.toString(), Modifier.padding(horizontal = 8.dp, vertical = 2.dp), fontSize = 12.sp)
        }
        Spacer(Modifier.weight(1f))
        Box {
            TextButton(onClick = { open = true }, contentPadding = PaddingValues(horizontal = 5.dp)) {
                Icon(Icons.AutoMirrored.Outlined.Sort, null, Modifier.size(18.dp))
                Spacer(Modifier.width(5.dp))
                Text(stringResource(order.title))
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                WorldSort.entries.forEach { value ->
                    DropdownMenuItem(text = { Text(stringResource(value.title)) }, onClick = { open = false; change(value) })
                }
            }
        }
    }
}

@Composable
private fun NoServersHint(motion: Boolean, onCreate: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 64.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Island(150, motion)
            PixelIcon(R.drawable.pixel_star, Modifier.size(21.dp).align(Alignment.TopStart))
            PixelIcon(R.drawable.pixel_star, Modifier.size(17.dp).align(Alignment.BottomEnd))
        }
        Text(stringResource(R.string.dashboard_welcome), fontFamily = PixelTitle, fontSize = 34.sp, lineHeight = 36.sp)
        Text(stringResource(R.string.dashboard_welcome_hint), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button(onClick = onCreate, shape = RoundedCornerShape(13.dp), modifier = Modifier.height(48.dp)) {
            Icon(Icons.Filled.Add, null)
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.action_create_first_server))
        }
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
