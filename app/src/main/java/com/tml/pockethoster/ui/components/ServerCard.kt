package com.tml.pockethoster.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lan
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import com.tml.pockethoster.service.ServerAddress
import com.tml.pockethoster.service.ServerRunState
import com.tml.pockethoster.service.ServerRunStatus
import com.tml.pockethoster.sync.ServerSyncLink
import com.tml.pockethoster.sync.SyncGroup
import com.tml.pockethoster.ui.model.ServerCardMenu
import com.tml.pockethoster.ui.model.ServerCardStatus
import com.tml.pockethoster.ui.model.ServerInitials
import com.tml.pockethoster.ui.model.ServerMenuAction
import com.tml.pockethoster.ui.model.shortLabelRes
import com.tml.pockethoster.ui.theme.DangerRed
import com.tml.pockethoster.ui.theme.StatusAmber
import com.tml.pockethoster.ui.theme.UiStatusPill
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

    // Tapping the card opens the server's Console (or Settings if non-hostable).
    Surface(
        onClick = { if (hostable) onOpenConsole() else onOpenSettings() },
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(UiTokens.CardRadius),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(
            width = if (status == ServerCardStatus.ONLINE) 1.5.dp else 1.dp,
            color = if (status == ServerCardStatus.ONLINE) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.8f)
            },
        ),
    ) {
        Column(modifier = Modifier.padding(UiTokens.CardPadding)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ServerInitialsTile(name = server.name, size = 42)
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = server.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = cardSubtitle(server),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                UiStatusPill(text = statusLabel, accentColor = statusAccent)
            }

            if (activeRunStatus != null && (runState == ServerRunState.RUNNING || runState == ServerRunState.STARTING)) {
                var nowMs by remember(activeRunStatus.startedAtMillis) { mutableLongStateOf(System.currentTimeMillis()) }
                LaunchedEffect(activeRunStatus.startedAtMillis, runState) {
                    while (true) {
                        nowMs = System.currentTimeMillis()
                        delay(15_000L)
                    }
                }
                val telemetryText = buildList {
                    if (activeRunStatus.rssBytes > 0L) {
                        val used = MemoryAllocation.formatBytes(activeRunStatus.rssBytes)
                        val limit = if (activeRunStatus.memoryLimitMb > 0) " / ${MemoryAllocation.label(activeRunStatus.memoryLimitMb)}" else ""
                        add("RAM $used$limit")
                    }
                    if (runState == ServerRunState.RUNNING) {
                        add("${activeRunStatus.onlinePlayers}/${server.world.maxPlayers} players")
                    }
                    if (activeRunStatus.startedAtMillis > 0L) {
                        add(ServerTelemetry.formatUptime(nowMs - activeRunStatus.startedAtMillis))
                    }
                }.joinToString(" · ")
                if (telemetryText.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = telemetryText,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (readinessHint != null) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = readinessHint,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (runState == ServerRunState.ERROR) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            // One address per server: the live tunnel one while running, else the configured
            // public one; the LAN address is shown while the server actually runs.
            val endpoint = ServerAddress.of(server, activeRunStatus)
            val showEndpoint = endpoint.kind != ServerAddress.Kind.LAN ||
                runState == ServerRunState.RUNNING || runState == ServerRunState.STARTING
            if (showEndpoint) {
                val context = LocalContext.current
                Spacer(modifier = Modifier.height(6.dp))
                Surface(
                    onClick = {
                        val cm = context.getSystemService(ClipboardManager::class.java)
                        cm?.setPrimaryClip(ClipData.newPlainText("Server address", endpoint.text))
                        Toast.makeText(
                            context,
                            context.getString(R.string.ss_public_ip_copied, endpoint.text),
                            Toast.LENGTH_SHORT,
                        ).show()
                    },
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(
                        1.dp,
                        if (endpoint.isLive) {
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                        } else {
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
                        },
                    ),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = if (endpoint.kind == ServerAddress.Kind.LAN) Icons.Outlined.Lan else Icons.Outlined.Public,
                            contentDescription = null,
                            modifier = Modifier.size(13.dp),
                            tint = if (endpoint.isLive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = endpoint.text,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (endpoint.isLive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Icon(
                            imageVector = Icons.Outlined.ContentCopy,
                            contentDescription = stringResource(R.string.ss_public_ip_copy),
                            modifier = Modifier.size(13.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }

            val remoteHost = remoteSyncGroup?.host?.takeIf { it.active }
            // Do not block our own user ID from reclaiming a stale lease after an app crash.
            val hostedByFriend = remoteHost != null &&
                status == ServerCardStatus.OFFLINE &&
                (currentSyncUserId == null || remoteHost.userId != currentSyncUserId)
            if (syncLink != null) {
                val context = LocalContext.current
                Spacer(modifier = Modifier.height(6.dp))
                Surface(
                    onClick = {
                        if (hostedByFriend && !remoteHost?.address.isNullOrBlank()) {
                            val cm = context.getSystemService(ClipboardManager::class.java)
                            cm?.setPrimaryClip(ClipData.newPlainText("Server IP", remoteHost!!.address))
                            Toast.makeText(context, "Copied ${remoteHost.address}", Toast.LENGTH_SHORT).show()
                        } else {
                            onOpenSync?.invoke()
                        }
                    },
                    shape = RoundedCornerShape(10.dp),
                    color = if (hostedByFriend) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
                    } else {
                        MaterialTheme.colorScheme.surfaceContainer
                    },
                    border = BorderStroke(
                        1.dp,
                        if (hostedByFriend) {
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                        } else {
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
                        },
                    ),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = if (hostedByFriend) Icons.Outlined.Groups else Icons.Outlined.CloudSync,
                            contentDescription = null,
                            modifier = Modifier.size(13.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        val label = when {
                            hostedByFriend && !remoteHost?.address.isNullOrBlank() ->
                                "Hosted by @${remoteHost?.username ?: "friend"} · ${remoteHost?.address}"
                            hostedByFriend ->
                                "Hosted by @${remoteHost?.username ?: "friend"}"
                            else ->
                                "Shared · ${syncLink.groupName}"
                        }
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (hostedByFriend) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (hostedByFriend) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (hostedByFriend && !remoteHost?.address.isNullOrBlank()) {
                            Spacer(modifier = Modifier.width(6.dp))
                            Icon(
                                imageVector = Icons.Outlined.ContentCopy,
                                contentDescription = "Copy IP",
                                modifier = Modifier.size(13.dp),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }

            if (hostable && controls.showProgress) {
                Spacer(modifier = Modifier.height(8.dp))
                RunProgressLine(runState)
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val compact = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
                when {
                    controls.showStopRestart -> {
                        Button(
                            onClick = onStop,
                            enabled = controls.stopEnabled,
                            modifier = Modifier.weight(1f).height(38.dp),
                            shape = RoundedCornerShape(UiTokens.InnerRadius),
                            contentPadding = compact,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = DangerRed.copy(alpha = 0.20f),
                                contentColor = DangerRed,
                            ),
                        ) {
                            Icon(Icons.Filled.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(stringResource(R.string.action_stop), maxLines = 1, fontWeight = FontWeight.SemiBold)
                        }
                        CardIconButton(
                            icon = Icons.Filled.RestartAlt,
                            description = stringResource(R.string.action_restart),
                            enabled = controls.restartEnabled,
                            onClick = onRestart,
                        )
                    }
                    controls.showStart -> Button(
                        onClick = onStart,
                        enabled = hostable && startEnabled && copying == null && !hostedByFriend,
                        modifier = Modifier.weight(1f).height(38.dp),
                        shape = RoundedCornerShape(UiTokens.InnerRadius),
                        contentPadding = compact,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.20f),
                            contentColor = MaterialTheme.colorScheme.primary,
                        ),
                    ) {
                        Icon(
                            if (hostedByFriend) Icons.Outlined.Groups else Icons.Filled.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = if (hostedByFriend) "Hosted by @${remoteHost?.username ?: "friend"}" else stringResource(R.string.action_start),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    else -> Button(
                        onClick = {},
                        enabled = false,
                        modifier = Modifier.weight(1f).height(38.dp),
                        shape = RoundedCornerShape(UiTokens.InnerRadius),
                        contentPadding = compact,
                    ) {
                        Text(stringResource(R.string.status_stopping), maxLines = 1)
                    }
                }
                CardIconButton(Icons.Outlined.FolderOpen, stringResource(R.string.files_shortcut), onClick = onOpenFiles)
                CardIconButton(Icons.Outlined.Settings, stringResource(R.string.settings_shortcut), onClick = onOpenSettings)
                CardIconButton(Icons.Outlined.MoreVert, stringResource(R.string.card_more_actions, server.name)) { showMenu = true }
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
    ServerCardStatus.OFFLINE -> R.string.card_status_offline
    ServerCardStatus.STARTING -> R.string.card_status_starting
    ServerCardStatus.ONLINE -> R.string.card_status_online
    ServerCardStatus.STOPPING -> R.string.card_status_stopping
}

@Composable
private fun CardIconButton(
    icon: ImageVector,
    description: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(38.dp),
        shape = RoundedCornerShape(UiTokens.InnerRadius),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = description,
                modifier = Modifier.size(19.dp),
                tint = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
            )
        }
    }
}

@Composable
private fun ServerMenuSheet(
    server: ServerConfig,
    runState: ServerRunState,
    hostable: Boolean,
    canForceStop: Boolean,
    onOpenConsole: () -> Unit,
    onForceStop: () -> Unit,
    onAction: (ServerMenuAction) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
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

/** Accent-tinted two-letter tile for a server. */
@Composable
fun ServerInitialsTile(name: String, size: Int = 44, modifier: Modifier = Modifier) {
    val primary = MaterialTheme.colorScheme.primary
    Surface(
        modifier = modifier.size(size.dp),
        shape = RoundedCornerShape((size / 3.4f).dp),
        color = primary.copy(alpha = 0.16f),
        border = BorderStroke(1.dp, primary.copy(alpha = 0.45f)),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = ServerInitials.of(name),
                style = if (size >= 44) MaterialTheme.typography.titleMedium else MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Black,
                color = primary,
            )
        }
    }
}
