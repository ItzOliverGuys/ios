package com.tml.pockethoster.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tml.pockethoster.R
import androidx.compose.ui.graphics.Color
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.service.ServerRunState
import com.tml.pockethoster.ui.model.icon
import com.tml.pockethoster.ui.model.labelRes

/** How far a server's own tModLoader copy is. */
sealed class ServerCopyUi {
    data object Present : ServerCopyUi()
    data object Missing : ServerCopyUi()
    data class Copying(val percent: Int) : ServerCopyUi()
    data class Failed(val message: String) : ServerCopyUi()
}

@Composable
fun ServerCard(
    server: ServerConfig,
    onClick: () -> Unit,
    onOpenFiles: () -> Unit,
    onOpenSettings: () -> Unit,
    runState: ServerRunState = ServerRunState.STOPPED,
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
    val copying = copyState as? ServerCopyUi.Copying
    val readyToStart = isTml && linuxReady && (copyState == ServerCopyUi.Present || hasTmlInstalled)
    val statusDotColor = when {
        runState == ServerRunState.RUNNING -> MaterialTheme.colorScheme.primary
        runState == ServerRunState.STARTING || runState == ServerRunState.STOPPING || copying != null -> Color(0xFFEAB308)
        runState == ServerRunState.ERROR -> MaterialTheme.colorScheme.error
        readyToStart -> MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val statusText = when {
        runState == ServerRunState.RUNNING -> stringResource(R.string.status_running)
        runState == ServerRunState.STARTING -> stringResource(R.string.status_starting)
        runState == ServerRunState.STOPPING -> stringResource(R.string.status_stopping)
        runState == ServerRunState.ERROR -> stringResource(R.string.status_error)
        copying != null -> stringResource(R.string.server_copying_tml, copying.percent)
        !isTml -> stringResource(R.string.runtime_unavailable)
        !linuxReady -> stringResource(R.string.runtime_linux_needed)
        copyState == ServerCopyUi.Present -> stringResource(R.string.runtime_ready_to_start)
        hasTmlInstalled -> stringResource(R.string.runtime_ready_copy_on_start)
        else -> stringResource(R.string.runtime_tml_needed)
    }
    val controls = RunControls.of(runState, isThisServer = true)
    var confirmForce by remember { mutableStateOf(false) }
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
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.8f)),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Surface(
                    modifier = Modifier.size(48.dp),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = server.software.icon(),
                            contentDescription = null,
                            modifier = Modifier.size(26.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = server.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(modifier = Modifier.size(2.dp))
                    Text(
                        text = stringResource(server.software.labelRes()),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stringResource(
                            R.string.software_version_summary,
                            server.version ?: stringResource(R.string.version_not_selected),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (isTml && controls.showForceStop) {
                    Spacer(modifier = Modifier.width(8.dp))
                    ForceStopPill(onClick = { confirmForce = true })
                }
            }
            if (isTml && controls.showProgress) {
                Spacer(modifier = Modifier.size(8.dp))
                RunProgressLine(runState)
            }

            Spacer(modifier = Modifier.size(14.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(statusDotColor),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(modifier = Modifier.width(12.dp))
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Person,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = stringResource(
                                R.string.max_players_configured,
                                server.world.maxPlayers,
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.size(14.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
            Spacer(modifier = Modifier.size(12.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = server.world.worldName,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stringResource(
                            R.string.world_summary,
                            stringResource(server.world.worldSize.labelRes()),
                            stringResource(server.world.difficulty.labelRes()),
                            stringResource(R.string.review_port_value, server.world.port),
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = onOpenFiles) {
                    Icon(
                        imageVector = Icons.Outlined.FolderOpen,
                        contentDescription = stringResource(R.string.files_shortcut),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onOpenSettings) {
                    Icon(
                        imageVector = Icons.Outlined.Settings,
                        contentDescription = stringResource(R.string.settings_shortcut),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (isTml && (controls.showStart || controls.showStopRestart)) {
                Spacer(modifier = Modifier.size(10.dp))
                if (controls.showStart) {
                    Button(
                        onClick = onStart,
                        enabled = startEnabled && copying == null,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.action_start))
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onStop,
                            enabled = controls.stopEnabled,
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError,
                            ),
                        ) {
                            Icon(Icons.Filled.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(stringResource(R.string.action_stop))
                        }
                        OutlinedButton(
                            onClick = onRestart,
                            enabled = controls.restartEnabled,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Filled.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(stringResource(R.string.action_restart))
                        }
                    }
                }
            }
        }
    }
}
