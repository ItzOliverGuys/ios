package com.tml.pockethoster.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.unit.sp
import com.tml.pockethoster.R
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.linux.MemoryAllocation
import com.tml.pockethoster.linux.ServerTelemetry
import com.tml.pockethoster.service.ServerRunState
import com.tml.pockethoster.service.ServerRunStatus
import kotlinx.coroutines.delay
import com.tml.pockethoster.ui.model.ServerCardMenu
import com.tml.pockethoster.ui.model.ServerCardStatus
import com.tml.pockethoster.ui.model.ServerInitials
import com.tml.pockethoster.ui.model.ServerMenuAction
import com.tml.pockethoster.ui.model.shortLabelRes

/** How far a server's own tModLoader copy is. */
sealed class ServerCopyUi {
    data object Present : ServerCopyUi()
    data object Missing : ServerCopyUi()
    data class Copying(val percent: Int) : ServerCopyUi()
    data class Failed(val message: String) : ServerCopyUi()
}

private val StatusAmber = Color(0xFFEAB308)
private val DangerRed = Color(0xFFE5484D)

/**
 * Home server card: status dot + label, initials tile, name, "tModLoader <ver> · Max N players",
 * then Start (wide) · Files · Settings · ⋮. While the server runs: Stop + Restart; while it starts
 * or stops: the Force stop pill. Tapping the card itself does nothing; every action is a button.
 */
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
    modifier: Modifier = Modifier,
) {
    val isTml = server.software == ServerSoftware.TMODLOADER
    val hostable = server.software.hostable
    val copying = copyState as? ServerCopyUi.Copying
    val status = ServerCardStatus.of(runState)
    val statusDotColor = when {
        runState == ServerRunState.ERROR -> MaterialTheme.colorScheme.error
        status == ServerCardStatus.ONLINE -> MaterialTheme.colorScheme.primary
        status == ServerCardStatus.STARTING || status == ServerCardStatus.STOPPING || copying != null -> StatusAmber
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    // A short line under the subtitle only when something stands before Start.
    val readinessHint: String? = when {
        runState == ServerRunState.ERROR -> stringResource(R.string.status_error)
        status != ServerCardStatus.OFFLINE -> null
        copying != null -> stringResource(if (isTml) R.string.server_copying_tml else R.string.server_copying_terraria, copying.percent)
        !hostable -> stringResource(R.string.runtime_unavailable)
        !linuxReady -> stringResource(R.string.runtime_linux_needed)
        // Vanilla Terraria's server files are copied in on the first Start when missing.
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
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            ServerMenuSheet(
                server = server,
                runState = runState,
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
    // No onClick: the card body is not a button.
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.8f)),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(statusDotColor),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = stringResource(status.labelRes()),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                if (hostable && status != ServerCardStatus.OFFLINE) {
                    Surface(
                        onClick = onOpenConsole,
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.20f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Terminal,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = stringResource(R.string.action_console),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                    if (controls.showForceStop) {
                        Spacer(modifier = Modifier.width(6.dp))
                    }
                }
                if (hostable && controls.showForceStop) {
                    ForceStopPill(onClick = { confirmForce = true })
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                ServerInitialsTile(server.name, size = 44)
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
                    if (readinessHint != null) {
                        Text(
                            text = readinessHint,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (runState == ServerRunState.ERROR) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (activeRunStatus != null && (runState == ServerRunState.RUNNING || runState == ServerRunState.STARTING)) {
                        var nowMs by remember(activeRunStatus.startedAtMillis) { mutableStateOf(System.currentTimeMillis()) }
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
                            Text(
                                text = telemetryText,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    val publicEndpoint = server.publicIp.takeIf { it.enabled }?.publicEndpoint(server.world.port)
                    if (publicEndpoint != null) {
                        val context = LocalContext.current
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(top = 2.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Public,
                                contentDescription = null,
                                modifier = Modifier.size(13.dp),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = stringResource(R.string.public_ip_card_label, publicEndpoint),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Icon(
                                imageVector = Icons.Outlined.ContentCopy,
                                contentDescription = stringResource(R.string.ss_public_ip_copy),
                                modifier = Modifier
                                    .size(16.dp)
                                    .clickable {
                                        val cm = context.getSystemService(ClipboardManager::class.java)
                                        cm?.setPrimaryClip(ClipData.newPlainText("Public IP", publicEndpoint))
                                        Toast.makeText(
                                            context,
                                            context.getString(R.string.ss_public_ip_copied, publicEndpoint),
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                    },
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
                val compact = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
                when {
                    controls.showStopRestart -> {
                        Button(
                            onClick = onStop,
                            enabled = controls.stopEnabled,
                            modifier = Modifier.weight(1f).height(40.dp),
                            contentPadding = compact,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = DangerRed.copy(alpha = 0.22f),
                                contentColor = DangerRed,
                            ),
                        ) {
                            Icon(Icons.Filled.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(stringResource(R.string.action_stop), maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = onRestart,
                            enabled = controls.restartEnabled,
                            modifier = Modifier.weight(1f).height(40.dp),
                            contentPadding = compact,
                        ) {
                            Icon(Icons.Filled.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(stringResource(R.string.action_restart), maxLines = 1)
                        }
                    }
                    controls.showStart -> Button(
                        onClick = onStart,
                        enabled = hostable && startEnabled && copying == null,
                        modifier = Modifier.weight(1f).height(40.dp),
                        contentPadding = compact,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f),
                            contentColor = MaterialTheme.colorScheme.primary,
                        ),
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.action_start), fontWeight = FontWeight.SemiBold)
                    }
                    // Stopping: nothing to press but the Force stop pill above.
                    else -> Button(
                        onClick = {},
                        enabled = false,
                        modifier = Modifier.weight(1f).height(40.dp),
                        contentPadding = compact,
                    ) {
                        Text(stringResource(R.string.status_stopping), maxLines = 1)
                    }
                }
                if (hostable) {
                    CardIconButton(Icons.Outlined.Terminal, stringResource(R.string.action_console), onOpenConsole)
                }
                CardIconButton(Icons.Outlined.FolderOpen, stringResource(R.string.files_shortcut), onOpenFiles)
                CardIconButton(Icons.Outlined.Settings, stringResource(R.string.settings_shortcut), onOpenSettings)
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
private fun CardIconButton(icon: ImageVector, description: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.size(40.dp),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = description, modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurface)
        }
    }
}

/** The ⋮ sheet: the server at the top, then only actions that work. Delete is red. */
@Composable
private fun ServerMenuSheet(
    server: ServerConfig,
    runState: ServerRunState,
    onAction: (ServerMenuAction) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 12.dp)) {
        Row(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ServerInitialsTile(server.name, size = 44)
            Spacer(modifier = Modifier.width(12.dp))
            Column {
                Text(server.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    text = cardSubtitle(server) + " · " + stringResource(
                        if (ServerCardStatus.of(runState) == ServerCardStatus.OFFLINE) R.string.card_menu_status_offline else R.string.card_menu_status_online,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        ServerCardMenu.actions().forEach { action ->
            val enabled = ServerCardMenu.enabled(action, runState)
            val danger = action == ServerMenuAction.DELETE
            if (danger) HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp), color = MaterialTheme.colorScheme.outlineVariant)
            val color = when {
                !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                danger -> DangerRed
                else -> MaterialTheme.colorScheme.onSurface
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = enabled) { onAction(action) }
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = if (danger) Icons.Outlined.Delete else Icons.Outlined.Info,
                    contentDescription = null,
                    tint = color,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(modifier = Modifier.width(16.dp))
                Column {
                    Text(
                        text = stringResource(if (danger) R.string.delete_server else R.string.card_menu_details),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        color = color,
                    )
                    val hint = when {
                        danger && !enabled -> stringResource(R.string.card_menu_delete_running)
                        !danger -> stringResource(R.string.card_menu_details_hint)
                        else -> null
                    }
                    if (hint != null) {
                        Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

/** Lime-tinted two-letter tile for a server. */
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

