package com.tml.pockethoster.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tml.pockethoster.R
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.service.ServerRunState
import com.tml.pockethoster.service.ServerRunStatus
import com.tml.pockethoster.service.TunnelState
import com.tml.pockethoster.ui.components.ServerCard
import com.tml.pockethoster.ui.components.ServerCopyUi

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
    runStatus: ServerRunStatus = ServerRunStatus(),
    linuxReady: Boolean = false,
    hasTmlInstalled: Boolean = false,
    copyStates: Map<String, ServerCopyUi> = emptyMap(),
    onStartServer: (ServerConfig) -> Unit = {},
    onStopServer: () -> Unit = {},
    onRestartServer: () -> Unit = {},
    onForceStopServer: () -> Unit = {},
    /** "Server created…" after Create landed here; null when there is none. */
    notice: String? = null,
    onDismissNotice: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val anyActive = runStatus.activeServerId != null && runStatus.state in ACTIVE_STATES
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyColumn(
            modifier = Modifier
                .widthIn(max = 680.dp)
                .fillMaxSize(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item { BrandHeader() }
            item { ConnectionStatusCard(runStatus = runStatus, servers = servers.orEmpty()) }
            item { CommunityCard() }
            notice?.let { text -> item(key = "created-notice") { CreatedNoticeCard(text, onDismissNotice) } }
            item { ServersSectionHeader(count = servers?.size ?: 0) }
            when {
                loadFailed -> item { LoadFailedHint() }
                servers == null -> item { LoadingServers() }
                servers.isEmpty() -> item { NoServersHint() }
                else -> items(servers, key = { it.id }) { server ->
                    ServerCard(
                        server = server,
                        // The card body does nothing; Server details is in the ⋮ sheet.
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
                        // One server runs at a time.
                        startEnabled = !anyActive,
                        onStart = { onStartServer(server) },
                        onStop = onStopServer,
                        onRestart = onRestartServer,
                        onForceStop = onForceStopServer,
                    )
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
            Icon(
                imageVector = Icons.Outlined.CheckCircle,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.weight(1f).padding(vertical = 8.dp),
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
private fun BrandHeader() {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // The app's logo (same artwork as the launcher icon), as the brand mark.
        Image(
            painter = painterResource(R.drawable.ic_brand_logo),
            contentDescription = null,
            modifier = Modifier.size(44.dp),
        )
        Column {
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(R.string.home_tagline),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                letterSpacing = 1.5.sp,
            )
        }
    }
}

@Composable
private fun ConnectionStatusCard(runStatus: ServerRunStatus, servers: List<ServerConfig>) {
    val context = LocalContext.current
    val activeServer = runStatus.activeServerId?.let { id -> servers.firstOrNull { it.id == id } }
    val isActive = activeServer != null && runStatus.state in ACTIVE_STATES
    val tunnelReady = isActive && runStatus.tunnelState == TunnelState.CONNECTED && runStatus.publicAddress != null
    val localAddress = remember(isActive, runStatus.activeServerId) {
        if (isActive && activeServer != null) com.tml.pockethoster.service.LocalNetwork.lanEndpoint(activeServer.world.port) else null
    }
    val copyAddress = if (tunnelReady) runStatus.publicAddress else localAddress
    val subtitle = when {
        !isActive -> stringResource(R.string.connection_placeholder)
        runStatus.tunnelState == TunnelState.CONNECTED && runStatus.publicAddress != null ->
            stringResource(R.string.connection_tunnel_ready, activeServer!!.name, runStatus.publicAddress)
        runStatus.tunnelState == TunnelState.CONNECTING && runStatus.publicAddress != null ->
            stringResource(R.string.connection_tunnel_connecting, activeServer!!.name, runStatus.publicAddress)
        runStatus.tunnelState == TunnelState.ERROR ->
            stringResource(R.string.connection_tunnel_error, activeServer!!.name, activeServer.world.port)
        else ->
            stringResource(R.string.connection_local_only, localAddress ?: "127.0.0.1:${activeServer!!.world.port}")
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                modifier = Modifier.size(40.dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (tunnelReady) Icons.Outlined.Public else Icons.Outlined.Link,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.connection_label),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    letterSpacing = 1.sp,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            if (copyAddress != null) {
                IconButton(
                    onClick = {
                        val cm = context.getSystemService(ClipboardManager::class.java)
                        cm?.setPrimaryClip(ClipData.newPlainText("Server IP", copyAddress))
                        Toast.makeText(
                            context,
                            context.getString(R.string.ss_public_ip_copied, copyAddress),
                            Toast.LENGTH_SHORT,
                        ).show()
                    },
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ContentCopy,
                        contentDescription = stringResource(R.string.ss_public_ip_copy),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}

private const val COMMUNITY_DISCORD_URL = "https://discord.gg/96U5MwkqQG"
private const val COMMUNITY_QQ_URL = "https://qm.qq.com/q/260HNI4rsU"

/** Community links: the Discord server and the QQ group, opened in the browser or their app. */
@Composable
private fun CommunityCard() {
    val context = LocalContext.current
    fun open(url: String) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
            .onFailure { Toast.makeText(context, url, Toast.LENGTH_LONG).show() }
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Outlined.Groups,
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = stringResource(R.string.community),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = { open(COMMUNITY_DISCORD_URL) }, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.community_discord))
                }
                OutlinedButton(onClick = { open(COMMUNITY_QQ_URL) }, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.community_qq))
                }
            }
        }
    }
}

@Composable
private fun ServersSectionHeader(count: Int) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.servers_section),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        Surface(
            shape = RoundedCornerShape(50),
            color = MaterialTheme.colorScheme.surfaceVariant,
        ) {
            Text(
                text = stringResource(R.string.server_count, count),
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun LoadingServers() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 24.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = stringResource(R.string.loading_servers),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun LoadFailedHint() {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.errorContainer,
    ) {
        Text(
            text = stringResource(R.string.servers_load_failed),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.padding(16.dp),
        )
    }
}

@Composable
private fun NoServersHint() {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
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
                modifier = Modifier.size(48.dp),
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
        }
    }
}
