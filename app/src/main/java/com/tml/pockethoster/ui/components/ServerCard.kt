package com.tml.pockethoster.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp
import com.tml.pockethoster.domain.WorldSize
import com.tml.pockethoster.service.LocalNetwork
import com.tml.pockethoster.service.TunnelState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tml.pockethoster.R
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.linux.MemoryAllocation
import com.tml.pockethoster.linux.ServerTelemetry
import com.tml.pockethoster.service.ServerRunState
import com.tml.pockethoster.service.ServerRunStatus
import com.tml.pockethoster.sync.ServerSyncLink
import com.tml.pockethoster.sync.SyncGroup
import com.tml.pockethoster.ui.model.ServerCardMenu
import com.tml.pockethoster.ui.model.ServerCardStatus
import com.tml.pockethoster.ui.model.ServerMenuAction
import com.tml.pockethoster.ui.model.shortLabelRes
import com.tml.pockethoster.ui.theme.DangerRed
import com.tml.pockethoster.ui.theme.StatusAmber
import com.tml.pockethoster.ui.theme.UiTokens
import kotlinx.coroutines.delay

/** Whether a server's own copy of its server software is in place, being copied, or missing. */
sealed class ServerCopyUi {
    data object Present : ServerCopyUi()
    data class Copying(val percent: Int) : ServerCopyUi()
    data object Missing : ServerCopyUi()
    data class Failed(val message: String) : ServerCopyUi()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServerCard(
    server: ServerConfig,
    featured: Boolean,
    play: Boolean,
    isTabActive: Boolean,
    enabledMods: Int?,
    onSendCommand: (String) -> Unit,
    onSelect: () -> Unit,
    onOpenConsole: () -> Unit = {},
    onOpenFiles: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenDetails: () -> Unit,
    onDelete: () -> Unit,
    runState: ServerRunState = ServerRunState.STOPPED,
    activeRunStatus: ServerRunStatus? = null,
    linuxReady: Boolean = false,
    hasTmlInstalled: Boolean = false,
    copyState: ServerCopyUi = ServerCopyUi.Missing,
    startEnabled: Boolean = true,
    onStart: () -> Unit = {},
    onStop: () -> Unit = {},
    onRestart: () -> Unit = {},
    onForceStop: () -> Unit = {},
    syncLink: ServerSyncLink? = null,
    remoteSyncGroup: SyncGroup? = null,
    currentSyncUserId: String? = null,
    onOpenSync: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val isTml = server.software == ServerSoftware.TMODLOADER
    val hostable = server.software.hostable
    val copying = copyState as? ServerCopyUi.Copying
    val status = ServerCardStatus.of(runState)
    val statusAccent = when {
        runState == ServerRunState.ERROR -> MaterialTheme.colorScheme.error
        status == ServerCardStatus.ONLINE -> MaterialTheme.colorScheme.primary
        status == ServerCardStatus.STARTING || status == ServerCardStatus.STOPPING || copying != null -> StatusAmber
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val statusLabel = when {
        runState == ServerRunState.ERROR -> stringResource(R.string.status_error)
        copying != null -> "${copying.percent}%"
        else -> stringResource(status.labelRes())
    }
    val readinessHint: String? = when {
        runState == ServerRunState.ERROR -> activeRunStatus?.statusDetail ?: stringResource(R.string.status_error)
        status != ServerCardStatus.OFFLINE -> null
        copying != null -> stringResource(if (isTml) R.string.server_copying_tml else R.string.server_copying_terraria, copying.percent)
        !hostable -> stringResource(R.string.runtime_unavailable)
        !linuxReady -> stringResource(R.string.runtime_linux_needed)
        !isTml || copyState == ServerCopyUi.Present || hasTmlInstalled -> null
        else -> stringResource(R.string.runtime_tml_needed)
    }
    val controls = RunControls.of(runState, isThisServer = true)
    var confirmForce by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    var chooseCover by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val cover = rememberCover(server.id)
    if (chooseCover) {
        CoverPicker(cover, onDismiss = { chooseCover = false }) {
            WorldCover.save(context, server.id, it)
            chooseCover = false
        }
    }
    LaunchedEffect(controls.showForceStop) { if (!controls.showForceStop) confirmForce = false }

    if (confirmForce) {
        ForceStopDialog(
            onConfirm = {
                confirmForce = false
                onForceStop()
            },
            onDismiss = { confirmForce = false },
        )
    }
    if (showMenu) {
        ModalBottomSheet(
            onDismissRequest = { showMenu = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = UiTokens.sheetContainerColor(),
            scrimColor = UiTokens.sheetScrimColor(),
        ) {
            ServerMenuSheet(
                server = server,
                runState = runState,
                hostable = hostable,
                onCover = { showMenu = false; chooseCover = true },
                onFiles = { showMenu = false; onOpenFiles() },
                onSettings = { showMenu = false; onOpenSettings() },
                onSync = onOpenSync?.let { open -> { showMenu = false; open() } },
                canForceStop = hostable && controls.showForceStop,
                onOpenConsole = {
                    showMenu = false
                    onOpenConsole()
                },
                onForceStop = {
                    showMenu = false
                    confirmForce = true
                },
                onAction = { action ->
                    showMenu = false
                    when (action) {
                        ServerMenuAction.DETAILS -> onOpenDetails()
                        ServerMenuAction.DELETE -> onDelete()
                    }
                },
            )
        }
    }

    val remote = remoteSyncGroup?.host?.takeIf { it.active && syncLink != null }
    // A stale lease belonging to this account must not block a restart after a crash.
    val friend = remote?.takeIf {
        status == ServerCardStatus.OFFLINE && (currentSyncUserId == null || it.userId != currentSyncUserId)
    }
    val startAllowed = hostable && startEnabled && copying == null && friend == null && controls.showStart
    val colors = MaterialTheme.colorScheme
    val animate = play && !showMenu && !chooseCover
    val hint = if (runState == ServerRunState.STOPPED && copyState is ServerCopyUi.Failed) copyState.message else readinessHint
    val endpoint = server.publicIp.takeIf { it.enabled }?.publicEndpoint(server.world.port)
    val liveAddress = activeRunStatus?.publicAddress?.takeIf {
        it.isNotBlank() && runState == ServerRunState.RUNNING && activeRunStatus.tunnelState == TunnelState.CONNECTED
    }
    val friendLabel = friend?.let { stringResource(R.string.dashboard_hosted_by, it.username ?: "friend") }
    val visibleStatus = friendLabel ?: statusLabel
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(if (featured) 22.dp else 16.dp),
        color = colors.surfaceContainerHigh,
        border = BorderStroke(1.dp, colors.outlineVariant),
        shadowElevation = 3.dp,
    ) {
        Column(if (animate) Modifier.animateContentSize(tween(240)) else Modifier) {
            if (featured) {
                WorldHeader(
                    server, cover, visibleStatus, if (friend != null) colors.primary else statusAccent,
                    enabledMods, animate, live = status == ServerCardStatus.ONLINE || friend != null,
                    onCover = { chooseCover = true }, onMenu = { showMenu = true },
                )
                ServerMetrics(server, activeRunStatus, isTabActive, onSendCommand)
            } else {
                Row(
                    Modifier.fillMaxWidth().padding(start = 11.dp, top = 10.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(Modifier.weight(1f).clickable(onClick = onSelect), verticalAlignment = Alignment.CenterVertically) {
                        CoverArt(cover, Modifier.size(62.dp).clip(RoundedCornerShape(11.dp)), animate)
                        Column(Modifier.weight(1f).padding(horizontal = 10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text(server.name, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                "$visibleStatus · ${stringResource(server.software.shortLabelRes())}",
                                color = colors.onSurfaceVariant, fontSize = 12.sp, lineHeight = 16.sp,
                                maxLines = 2, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Surface(
                        onClick = onStart, enabled = startAllowed, shape = RoundedCornerShape(13.dp),
                        color = colors.primary.copy(alpha = .12f), border = BorderStroke(1.dp, colors.primary.copy(alpha = .22f)),
                        modifier = Modifier.size(44.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Filled.PlayArrow, "${stringResource(R.string.action_start)} ${server.name}",
                                tint = colors.primary.copy(alpha = if (startAllowed) 1f else .32f),
                            )
                        }
                    }
                    IconButton(onClick = { showMenu = true }) {
                        Icon(Icons.Outlined.MoreVert, stringResource(R.string.card_more_actions, server.name))
                    }
                }
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                if (hint != null && friend == null) {
                    Text(
                        hint, color = if (runState == ServerRunState.ERROR || copyState is ServerCopyUi.Failed) colors.error else colors.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(bottom = 6.dp),
                    )
                }
                if (copying != null) {
                    LinearProgressIndicator(progress = { (copying.percent / 100f).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                }
                if (syncLink != null) {
                    Text(
                        "${stringResource(R.string.dashboard_shared)} · ${syncLink.groupName}",
                        Modifier.fillMaxWidth().clickable { onOpenSync?.invoke() }.padding(vertical = 9.dp),
                        style = MaterialTheme.typography.labelLarge, color = colors.primary,
                    )
                }
                when {
                    friend != null -> friend.address?.takeIf { it.isNotBlank() }?.let { AddressBar(it, true) }
                    liveAddress != null -> AddressBar(liveAddress, true)
                    activeRunStatus != null && runState == ServerRunState.RUNNING -> {
                        val address by produceState<String?>(null, server.world.port, isTabActive) {
                            if (isTabActive) while (true) {
                                value = withContext(Dispatchers.IO) { LocalNetwork.lanEndpoint(server.world.port) }
                                delay(15_000)
                            }
                        }
                        address?.let { AddressBar(it, false) }
                    }
                    endpoint != null -> AddressBar(endpoint, true)
                }
                if (hostable && controls.showProgress) RunProgressLine(runState)
                if (featured) {
                    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 15.dp)) {
                        val small = maxWidth < 310.dp || androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.16f
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (controls.showStart) {
                                DashAction(
                                    Icons.Filled.PlayArrow, stringResource(R.string.dashboard_start), Modifier.weight(1f),
                                    startAllowed, colors.primary, colors.onPrimary, false, onStart,
                                )
                                DashAction(Icons.Outlined.FolderOpen, stringResource(R.string.files_shortcut), Modifier.width(48.dp), iconOnly = true, onClick = onOpenFiles)
                                DashAction(Icons.Outlined.Settings, stringResource(R.string.settings_shortcut), Modifier.width(48.dp), iconOnly = true, onClick = onOpenSettings)
                            } else {
                                DashAction(
                                    Icons.Outlined.Terminal, stringResource(R.string.action_console), Modifier.weight(1.25f),
                                    hostable, colors.primary, colors.onPrimary, false, onOpenConsole,
                                )
                                if (controls.showStopRestart) {
                                    DashAction(
                                        Icons.Filled.RestartAlt, stringResource(R.string.action_restart),
                                        if (small) Modifier.width(49.dp) else Modifier.weight(1.06f),
                                        enabled = controls.restartEnabled, iconOnly = small, onClick = onRestart,
                                    )
                                    DashAction(
                                        Icons.Filled.Stop, stringResource(R.string.action_stop), Modifier.weight(.92f),
                                        controls.stopEnabled, colors.error.copy(alpha = .13f), colors.error, false, onStop,
                                    )
                                }
                                if (controls.showForceStop && !controls.showStopRestart) {
                                    DashAction(
                                        Icons.Outlined.WarningAmber, stringResource(R.string.force_stop), Modifier.weight(1.2f),
                                        foreground = colors.error, onClick = { confirmForce = true },
                                    )
                                }
                            }
                        }
                    }
                } else if (syncLink != null || endpoint != null || copying != null) Spacer(Modifier.height(2.dp))
            }
        }
    }
}

@Composable
private fun WorldHeader(
    server: ServerConfig, cover: WorldCover, status: String, accent: Color, mods: Int?, play: Boolean, live: Boolean,
    onCover: () -> Unit, onMenu: () -> Unit,
) {
    val version = listOfNotNull(stringResource(server.software.shortLabelRes()), server.version).joinToString(" ")
    val subtitle = if (mods != null) "$version  ·  ${stringResource(R.string.dashboard_mods, mods)}" else version
    BoxWithConstraints(Modifier.fillMaxWidth().clickable(onClickLabel = stringResource(R.string.world_cover), onClick = onCover)) {
        Spacer(Modifier.height((maxWidth * (120f / 224f)).coerceAtMost(260.dp)))
        CoverArt(cover, Modifier.matchParentSize(), play)
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(
            0f to Color.Transparent, .46f to Color.Transparent, .79f to Color(0xAD10152C), 1f to Color(0xFA141932),
        )))
        Column(
            Modifier.fillMaxWidth().align(Alignment.BottomStart).padding(start = 16.dp, end = 14.dp, top = 58.dp, bottom = 11.dp),
        ) {
            Text(
                server.name, fontFamily = PixelTitle, fontSize = 40.sp, lineHeight = 40.sp, color = Color.White,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = androidx.compose.ui.text.TextStyle(shadow = androidx.compose.ui.graphics.Shadow(Color(0xFF0B1027), androidx.compose.ui.geometry.Offset(0f, 4f), 2f)),
            )
            Text(subtitle, color = Color(0xFFE1E6FF), fontWeight = FontWeight.Medium, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(
            Modifier.fillMaxWidth().padding(start = 13.dp, top = 6.dp, end = 7.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Surface(modifier = Modifier.weight(1f, fill = false), color = Color(0xE910152C), shape = RoundedCornerShape(50), border = BorderStroke(1.dp, Color(0x558699BE))) {
                Row(Modifier.padding(horizontal = 11.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    val pulse = if (live && play) {
                        rememberInfiniteTransition(label = "Hosting").animateFloat(
                            0f, 1f, infiniteRepeatable(tween(1800)), label = "Online halo",
                        )
                    } else null
                    Box(Modifier.size(8.dp).drawBehind {
                        pulse?.value?.let { t ->
                            drawCircle(accent.copy(alpha = .42f * (1f - t)), size.width * (.6f + .65f * t))
                        }
                        drawCircle(accent)
                    })
                    Spacer(Modifier.width(7.dp))
                    Text(status, color = Color.White, fontSize = 12.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            IconButton(onClick = onMenu) {
                Box(Modifier.size(36.dp).background(Color(0xCF121632), RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.MoreHoriz, stringResource(R.string.card_more_actions, server.name), tint = Color.White)
                }
            }
        }
    }
}

@Composable
private fun ServerMetrics(server: ServerConfig, run: ServerRunStatus?, visible: Boolean, send: (String) -> Unit) {
    var roster by remember(server.id, run?.state) { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val live = run != null && run.state == ServerRunState.RUNNING
    LaunchedEffect(live, visible, run?.startedAtMillis) {
        if (live && visible) while (true) { now = System.currentTimeMillis(); delay(15_000L) }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
        if (run != null && live) {
            Metric(R.drawable.pixel_players, R.string.dashboard_players, "${run.onlinePlayers} / ${server.world.maxPlayers}") { roster = true }
            MetricDivider()
            Metric(R.drawable.pixel_ram, R.string.dashboard_memory, if (run.rssBytes > 0) MemoryAllocation.formatBytes(run.rssBytes) else "—")
            MetricDivider()
            Metric(R.drawable.pixel_time, R.string.dashboard_uptime, if (run.startedAtMillis > 0) ServerTelemetry.formatUptime((now - run.startedAtMillis).coerceAtLeast(0)) else "—")
            if (roster && visible) PlayersActionSheet(
                serverName = server.name, onlinePlayers = run.onlinePlayers, maxPlayers = server.world.maxPlayers,
                playerNames = run.onlinePlayerNames, onSendCommand = send, onDismiss = { roster = false },
            )
        } else {
            Metric(R.drawable.pixel_players, R.string.dashboard_players, server.world.maxPlayers.toString())
            MetricDivider()
            Metric(R.drawable.pixel_ram, R.string.dashboard_limits, server.memoryLimitMb?.let { MemoryAllocation.label(it) } ?: stringResource(R.string.dashboard_auto))
            MetricDivider()
            val label = when (server.world.worldSize) {
                WorldSize.SMALL -> R.string.world_size_small
                WorldSize.MEDIUM -> R.string.world_size_medium
                WorldSize.LARGE -> R.string.world_size_large
            }
            Metric(R.drawable.pixel_leaf, R.string.dashboard_world, stringResource(label))
        }
    }
}

@Composable
private fun MetricDivider() {
    Box(Modifier.size(1.dp, 34.dp).background(MaterialTheme.colorScheme.outlineVariant))
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.Metric(icon: Int, label: Int, value: String, action: (() -> Unit)? = null) {
    Column(
        Modifier.weight(1f).heightIn(min = 48.dp).then(if (action == null) Modifier else Modifier.clickable(onClick = action)),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            PixelIcon(icon, Modifier.size(18.dp))
            Text(stringResource(label), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, lineHeight = 16.sp)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(value, fontWeight = FontWeight.Bold, fontSize = 17.sp, lineHeight = 23.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (action != null) Icon(Icons.Outlined.ChevronRight, null, Modifier.size(14.dp))
        }
    }
}

@Composable
private fun AddressBar(address: String, public: Boolean) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = {
            context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Server IP", address))
            Toast.makeText(context, R.string.files_copied, Toast.LENGTH_SHORT).show()
        },
        color = colors.surfaceContainer, border = BorderStroke(1.dp, colors.outlineVariant), shape = RoundedCornerShape(12.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(if (public) Icons.Outlined.Public else Icons.Outlined.Wifi, null, Modifier.size(19.dp), tint = colors.primary)
            Text(address, Modifier.weight(1f), fontSize = 13.sp, lineHeight = 17.sp, fontFamily = FontFamily.Monospace)
            Surface(color = colors.surfaceVariant, shape = RoundedCornerShape(5.dp)) {
                Text(
                    stringResource(if (public) R.string.dashboard_public else R.string.dashboard_lan),
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelSmall,
                )
            }
            Icon(Icons.Outlined.ContentCopy, stringResource(R.string.ss_public_ip_copy), Modifier.size(18.dp))
        }
    }
}

@Composable
private fun DashAction(
    icon: ImageVector, title: String, modifier: Modifier, enabled: Boolean = true,
    background: Color = MaterialTheme.colorScheme.surfaceVariant, foreground: Color = MaterialTheme.colorScheme.onSurface,
    iconOnly: Boolean = false, onClick: () -> Unit,
) {
    Surface(
        onClick = onClick, enabled = enabled, modifier = modifier.heightIn(min = 48.dp),
        shape = RoundedCornerShape(12.dp), color = background.copy(alpha = if (enabled) background.alpha else .18f),
        contentColor = if (enabled) foreground else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .65f),
        border = BorderStroke(1.dp, foreground.copy(alpha = .14f)), shadowElevation = 2.dp,
    ) {
        Row(Modifier.padding(horizontal = 3.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            Icon(icon, if (iconOnly) title else null, Modifier.size(if (iconOnly) 21.dp else 17.dp))
            if (!iconOnly) {
                Spacer(Modifier.width(5.dp))
                Text(title, fontWeight = FontWeight.Bold, fontSize = 14.sp, lineHeight = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun cardSubtitle(server: ServerConfig): String = stringResource(
    R.string.card_subtitle,
    stringResource(server.software.shortLabelRes()),
    server.version ?: stringResource(R.string.version_not_selected),
    server.world.maxPlayers,
).replace("  ", " ")

private fun ServerCardStatus.labelRes(): Int = when (this) {
    ServerCardStatus.OFFLINE -> R.string.card_menu_status_offline
    ServerCardStatus.STARTING -> R.string.card_status_starting
    ServerCardStatus.ONLINE -> R.string.card_menu_status_online
    ServerCardStatus.STOPPING -> R.string.card_status_stopping
}

@Composable
private fun ServerMenuSheet(
    server: ServerConfig,
    runState: ServerRunState,
    hostable: Boolean,
    canForceStop: Boolean,
    onOpenConsole: () -> Unit,
    onForceStop: () -> Unit,
    onCover: () -> Unit,
    onFiles: () -> Unit,
    onSettings: () -> Unit,
    onSync: (() -> Unit)?,
    onAction: (ServerMenuAction) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(bottom = 24.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ServerInitialsTile(name = server.name, size = 40)
            Spacer(modifier = Modifier.width(12.dp))
            Column {
                Text(
                    server.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    cardSubtitle(server),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(modifier = Modifier.height(14.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(modifier = Modifier.height(6.dp))

        val tint = MaterialTheme.colorScheme.onSurface
        SheetActionRow(Icons.Outlined.Image, stringResource(R.string.world_cover), null, tint, true, onCover)
        SheetActionRow(Icons.Outlined.FolderOpen, stringResource(R.string.files_shortcut), null, tint, true, onFiles)
        SheetActionRow(Icons.Outlined.Settings, stringResource(R.string.settings_shortcut), null, tint, true, onSettings)
        if (onSync != null) SheetActionRow(Icons.Outlined.CloudSync, stringResource(R.string.dashboard_shared), null, tint, true, onSync)

        if (hostable) {
            SheetActionRow(
                icon = Icons.Outlined.Terminal,
                title = stringResource(R.string.action_console),
                subtitle = "View live logs and send commands",
                tint = MaterialTheme.colorScheme.onSurface,
                enabled = true,
                onClick = onOpenConsole,
            )
        }

        if (canForceStop) {
            SheetActionRow(
                icon = Icons.Outlined.WarningAmber,
                title = stringResource(R.string.force_stop),
                subtitle = "Immediately terminate the server process",
                tint = DangerRed,
                enabled = true,
                onClick = onForceStop,
            )
        }

        ServerCardMenu.actions().forEach { action ->
            val enabled = ServerCardMenu.enabled(action, runState)
            val danger = action == ServerMenuAction.DELETE
            val color = when {
                !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                danger -> MaterialTheme.colorScheme.error
                else -> MaterialTheme.colorScheme.onSurface
            }
            val hint = when {
                danger && !enabled -> stringResource(R.string.card_menu_delete_running)
                !danger -> stringResource(R.string.card_menu_details_hint)
                else -> null
            }
            SheetActionRow(
                icon = if (danger) Icons.Outlined.Delete else Icons.Outlined.Info,
                title = stringResource(if (danger) R.string.delete_server else R.string.card_menu_details),
                subtitle = hint,
                tint = color,
                enabled = enabled,
                onClick = { onAction(action) },
            )
        }
    }
}

@Composable
private fun SheetActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String?,
    tint: Color,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(22.dp), tint = tint)
        Spacer(modifier = Modifier.width(14.dp))
        Column {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = tint,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
