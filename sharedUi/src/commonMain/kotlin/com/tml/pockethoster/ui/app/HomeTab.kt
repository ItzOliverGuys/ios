@file:OptIn(ExperimentalMaterial3Api::class)

package com.tml.pockethoster.ui.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.engine.EngineAvailability
import com.tml.pockethoster.service.ServerRunState
import com.tml.pockethoster.service.ServerRunStatus
import com.tml.pockethoster.ui.components.ForceStopPill
import com.tml.pockethoster.ui.components.RunControls
import com.tml.pockethoster.ui.components.RunProgressLine
import com.tml.pockethoster.ui.components.ServerInitialsTile
import com.tml.pockethoster.ui.model.ServerCardMenu
import com.tml.pockethoster.ui.model.ServerCardStatus
import com.tml.pockethoster.ui.model.ServerMenuAction
import com.tml.pockethoster.ui.res.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val StatusAmber = Color(0xFFEAB308)
private val DangerRed = Color(0xFFE5484D)
private const val COMMUNITY_DISCORD_URL = "https://discord.gg/96U5MwkqQG"
private const val COMMUNITY_QQ_URL = "https://qm.qq.com/q/260HNI4rsU"

@Composable
internal fun HomeTab(state: AppState, runStatus: ServerRunStatus) {
    val wide = LocalIsWideLayout.current
    val anyActive = runStatus.activeServerId != null && runStatus.state in ACTIVE_RUN_STATES
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier.widthIn(max = if (wide) 1240.dp else 680.dp).fillMaxSize(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (!wide) {
                item { BrandHeader() }
            }
            if (anyActive || !wide) {
                item { ConnectionStatusCard(state, runStatus) }
            }
            if (!wide) {
                item { EngineCard(state) }
                item { CommunityCard() }
            }
            state.createdNotice?.let { (_, name) ->
                item(key = "created-notice") {
                    CreatedNoticeCard(stringResource(Res.string.create_landed_plain, name)) { state.createdNotice = null }
                }
            }
            item { ServersSectionHeader(count = state.servers.size) }
            if (state.servers.isEmpty()) {
                item { NoServersHint(state.platform) }
            } else if (wide) {
                val rows = state.servers.chunked(2)
                items(rows, key = { pair -> pair.joinToString("-") { it.id } }) { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        pair.forEach { server ->
                            Box(modifier = Modifier.weight(1f)) {
                                EngineServerCard(
                                    server = server,
                                    state = state,
                                    runState = if (runStatus.activeServerId == server.id) runStatus.state else ServerRunState.STOPPED,
                                    startEnabled = !anyActive,
                                )
                            }
                        }
                        if (pair.size == 1) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            } else {
                items(state.servers, key = { it.id }) { server ->
                    EngineServerCard(
                        server = server,
                        state = state,
                        runState = if (runStatus.activeServerId == server.id) runStatus.state else ServerRunState.STOPPED,
                        startEnabled = !anyActive,
                    )
                }
            }
        }
    }
    state.detailsServerId?.let { id ->
        state.servers.firstOrNull { it.id == id }?.let { server ->
            ServerSettingsScreen(
                server = server,
                state = state,
                runState = if (runStatus.activeServerId == id) runStatus.state else ServerRunState.STOPPED,
                onClose = { state.detailsServerId = null },
            )
        }
    }
}

@Composable
private fun BrandHeader() {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        // The app's logo (same artwork as the launcher icon), as the brand mark.
        Image(
            painter = painterResource(Res.drawable.ic_brand_logo),
            contentDescription = null,
            modifier = Modifier.size(44.dp),
        )
        Column {
            Text(
                text = stringResource(Res.string.app_name),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(Res.string.home_tagline),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                letterSpacing = 1.5.sp,
            )
        }
    }
}

@Composable
private fun ConnectionStatusCard(state: AppState, runStatus: ServerRunStatus) {
    val clipboard = LocalClipboardManager.current
    val activeServer = runStatus.activeServerId?.let { id -> state.servers.firstOrNull { it.id == id } }
    val isActive = activeServer != null && runStatus.state in ACTIVE_RUN_STATES
    val localAddress = if (isActive) state.platform.lanEndpoint(activeServer!!.world.port) else null
    val subtitle = when {
        !isActive -> stringResource(Res.string.connection_placeholder)
        else -> localAddress ?: "${activeServer!!.name} · port ${activeServer.world.port}"
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            CircleIcon(Icons.Outlined.Link)
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(Res.string.connection_label),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    letterSpacing = 1.sp,
                )
                Text(text = subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            }
            if (localAddress != null) {
                IconButton(onClick = { clipboard.setText(AnnotatedString(localAddress)) }) {
                    Icon(
                        imageVector = Icons.Outlined.ContentCopy,
                        contentDescription = stringResource(Res.string.ss_public_ip_copy),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}

/** Which engine hosts servers here and whether it can right now (the engine's own words). */
@Composable
private fun EngineCard(state: AppState) {
    val availability = remember(state.engine) { state.engine.availability() }
    val available = availability is EngineAvailability.Available
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(10.dp).clip(CircleShape).background(
                    if (available) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                ),
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(Res.string.platform_engine_label),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    letterSpacing = 1.sp,
                )
                Text(
                    text = state.engine.displayName,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (availability is EngineAvailability.Unavailable) {
                    Text(availability.reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (!state.platform.profilesPersisted) {
                    Text(
                        stringResource(Res.string.platform_profiles_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** Community links: the Discord server and the QQ group. */
@Composable
private fun CommunityCard() {
    val uriHandler = LocalUriHandler.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Groups, contentDescription = null, modifier = Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = stringResource(Res.string.community),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = { runCatching { uriHandler.openUri(COMMUNITY_DISCORD_URL) } }, modifier = Modifier.weight(1f)) {
                    Text(stringResource(Res.string.community_discord))
                }
                OutlinedButton(onClick = { runCatching { uriHandler.openUri(COMMUNITY_QQ_URL) } }, modifier = Modifier.weight(1f)) {
                    Text(stringResource(Res.string.community_qq))
                }
            }
        }
    }
}

@Composable
private fun CreatedNoticeCard(text: String, onDismiss: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, top = 6.dp, bottom = 6.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.CheckCircle, contentDescription = null, modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.weight(1f).padding(vertical = 8.dp),
            )
            IconButton(onClick = onDismiss) {
                Icon(
                    Icons.Outlined.Close,
                    contentDescription = stringResource(Res.string.create_landed_dismiss),
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }
    }
}

@Composable
private fun ServersSectionHeader(count: Int) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = stringResource(Res.string.servers_section),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceVariant) {
            Text(
                text = stringResource(Res.string.server_count, count),
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun NoServersHint(platform: AppPlatform) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.8f)),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(Icons.Outlined.Dns, contentDescription = null, modifier = Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = stringResource(Res.string.servers_empty_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = stringResource(Res.string.servers_empty_description),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/**
 * The Home server card, laid out like the Android one: status, initials tile, name and subtitle,
 * then Start (or Stop + Restart) · Console · Files · Settings · ⋮.
 */
@Composable
private fun EngineServerCard(server: ServerConfig, state: AppState, runState: ServerRunState, startEnabled: Boolean) {
    val status = ServerCardStatus.of(runState)
    val key = installKey(server)
    val installing = key != null && key in state.installing
    val installed = state.isInstalled(key)
    val statusDotColor = when {
        runState == ServerRunState.ERROR -> MaterialTheme.colorScheme.error
        status == ServerCardStatus.ONLINE -> MaterialTheme.colorScheme.primary
        status == ServerCardStatus.STARTING || status == ServerCardStatus.STOPPING || installing -> StatusAmber
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val readinessHint: String? = when {
        runState == ServerRunState.ERROR -> stringResource(Res.string.status_error)
        status != ServerCardStatus.OFFLINE -> null
        installing -> stringResource(Res.string.platform_installing_plain)
        !installed -> if (key == TML_KEY) needsInstallText(TML_KEY) else stringResource(Res.string.platform_needs_install, server.version.orEmpty())
        else -> null
    }
    val controls = RunControls.of(runState, isThisServer = true)
    var showMenu by remember { mutableStateOf(false) }
    if (showMenu) {
        ServerMenuDialog(
            server = server,
            runState = runState,
            onAction = { action ->
                showMenu = false
                when (action) {
                    ServerMenuAction.DETAILS -> state.detailsServerId = server.id
                    ServerMenuAction.DELETE -> state.deleteServerId = server.id
                }
            },
            onDismiss = { showMenu = false },
        )
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.8f)),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(statusDotColor))
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = stringResource(status.label()),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                if (status != ServerCardStatus.OFFLINE) {
                    Surface(
                        onClick = { state.consoleServerId = server.id },
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.20f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
                    ) {
                        Row(modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.Terminal, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = stringResource(Res.string.action_console),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                    if (controls.showForceStop) Spacer(modifier = Modifier.width(6.dp))
                }
                if (controls.showForceStop) {
                    // Same pill as Android, disabled where the platform cannot kill the server.
                    ForceStopPill(onClick = { state.forceStop() }, enabled = state.platform.forceStopSupported)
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
                }
            }
            if (controls.showProgress) {
                Spacer(modifier = Modifier.height(8.dp))
                RunProgressLine(runState)
            }
            Spacer(modifier = Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                val compact = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
                when {
                    controls.showStopRestart -> {
                        Button(
                            onClick = { state.stop() },
                            enabled = controls.stopEnabled,
                            modifier = Modifier.weight(1f).height(40.dp),
                            contentPadding = compact,
                            colors = ButtonDefaults.buttonColors(containerColor = DangerRed.copy(alpha = 0.22f), contentColor = DangerRed),
                        ) {
                            Icon(Icons.Filled.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(stringResource(Res.string.action_stop), maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = { state.restart(server) },
                            enabled = controls.restartEnabled,
                            modifier = Modifier.weight(1f).height(40.dp),
                            contentPadding = compact,
                        ) {
                            Icon(Icons.Filled.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(stringResource(Res.string.action_restart), maxLines = 1)
                        }
                    }
                    controls.showStart -> Button(
                        // Not installed yet: the Console shows the install first.
                        onClick = { if (installed) state.start(server) else state.consoleServerId = server.id },
                        enabled = startEnabled && !installing,
                        modifier = Modifier.weight(1f).height(40.dp),
                        contentPadding = compact,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f),
                            contentColor = MaterialTheme.colorScheme.primary,
                        ),
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(Res.string.action_start), fontWeight = FontWeight.SemiBold)
                    }
                    else -> Button(onClick = {}, enabled = false, modifier = Modifier.weight(1f).height(40.dp), contentPadding = compact) {
                        Text(stringResource(Res.string.status_stopping), maxLines = 1)
                    }
                }
                CardIconButton(Icons.Outlined.Terminal, stringResource(Res.string.action_console)) { state.consoleServerId = server.id }
                CardIconButton(Icons.Outlined.FolderOpen, stringResource(Res.string.files_shortcut)) {
                    state.filesPath = emptyList()
                    state.filesServerId = server.id
                    state.selectedTab = com.tml.pockethoster.ui.navigation.MainTab.Files
                }
                CardIconButton(Icons.Outlined.Settings, stringResource(Res.string.settings_shortcut)) { state.detailsServerId = server.id }
                CardIconButton(Icons.Outlined.MoreVert, stringResource(Res.string.card_more_actions, server.name)) { showMenu = true }
            }
        }
    }
}

@Composable
internal fun cardSubtitle(server: ServerConfig): String = stringResource(
    Res.string.card_subtitle,
    stringResource(if (server.software == ServerSoftware.TMODLOADER) Res.string.card_software_tml else Res.string.card_software_terraria),
    if (server.software == ServerSoftware.TMODLOADER) "" else server.version ?: stringResource(Res.string.version_not_selected),
    server.world.maxPlayers,
).replace("  ", " ")

private fun ServerCardStatus.label() = when (this) {
    ServerCardStatus.OFFLINE -> Res.string.card_status_offline
    ServerCardStatus.STARTING -> Res.string.card_status_starting
    ServerCardStatus.ONLINE -> Res.string.card_status_online
    ServerCardStatus.STOPPING -> Res.string.card_status_stopping
}

@Composable
private fun CircleIcon(icon: ImageVector) {
    Surface(modifier = Modifier.size(40.dp), shape = CircleShape, color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
        }
    }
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

/** The ⋮ menu: the server at the top, then only actions that work. Delete is red. */
@Composable
private fun ServerMenuDialog(
    server: ServerConfig,
    runState: ServerRunState,
    onAction: (ServerMenuAction) -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                Row(modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    ServerInitialsTile(server.name, size = 44)
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(server.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            text = cardSubtitle(server) + " · " + stringResource(
                                if (ServerCardStatus.of(runState) == ServerCardStatus.OFFLINE) Res.string.card_menu_status_offline else Res.string.card_menu_status_online,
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
                        modifier = Modifier.fillMaxWidth().clickable(enabled = enabled) { onAction(action) }.padding(horizontal = 20.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(if (danger) Icons.Outlined.Delete else Icons.Outlined.Info, contentDescription = null, tint = color, modifier = Modifier.size(22.dp))
                        Spacer(modifier = Modifier.width(16.dp))
                        Column {
                            Text(
                                text = stringResource(if (danger) Res.string.delete_server else Res.string.card_menu_details),
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium,
                                color = color,
                            )
                            val hint = when {
                                danger && !enabled -> stringResource(Res.string.card_menu_delete_running)
                                !danger -> stringResource(Res.string.card_menu_details_hint)
                                else -> null
                            }
                            if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}
