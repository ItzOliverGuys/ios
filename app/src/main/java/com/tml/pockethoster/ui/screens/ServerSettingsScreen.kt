package com.tml.pockethoster.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Casino
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Landscape
import androidx.compose.material.icons.outlined.Lan
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.sp
import com.tml.pockethoster.data.ModRepository
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import com.tml.pockethoster.data.ServerRuntimePaths
import com.tml.pockethoster.data.WorldSnapshotMeta
import com.tml.pockethoster.data.WorldSnapshotStore
import com.tml.pockethoster.domain.ServerAutomationConfig
import com.tml.pockethoster.domain.TerrariaServerConfigGenerator
import com.tml.pockethoster.linux.FrpRelayProbe
import com.tml.pockethoster.linux.MemoryAllocation
import com.tml.pockethoster.linux.RelayProbeResult
import com.tml.pockethoster.ui.theme.UiSectionLabel
import com.tml.pockethoster.ui.theme.UiTokens
import com.tml.pockethoster.domain.FrpRelayPreset
import com.tml.pockethoster.domain.PublicIpConfig
import com.tml.pockethoster.domain.PublicIpPorts
import com.tml.pockethoster.install.ComponentId
import com.tml.pockethoster.install.LinuxSetup
import com.tml.pockethoster.service.InstallationsController
import com.tml.pockethoster.sync.ServerSyncLink
import com.tml.pockethoster.sync.SyncStore
import com.tml.pockethoster.ui.components.RamAllocationSetting
import com.tml.pockethoster.ui.components.rememberInstallStarter
import com.tml.pockethoster.ui.components.ServerInitialsTile
import com.tml.pockethoster.ui.components.readPhoneRam
import com.tml.pockethoster.ui.model.shortLabelRes
import com.tml.pockethoster.ui.model.ServerSettingsLayout
import com.tml.pockethoster.ui.model.SettingsGroup
import com.tml.pockethoster.ui.model.SettingsRow
import kotlinx.coroutines.CoroutineScope
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tml.pockethoster.R
import com.tml.pockethoster.data.ServerRepository
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.domain.ServerConfigValidator
import com.tml.pockethoster.domain.ServerDraft
import com.tml.pockethoster.domain.ValidationIssue
import com.tml.pockethoster.domain.WorldDifficulty
import com.tml.pockethoster.domain.WorldSize
import com.tml.pockethoster.ui.components.GridBackground
import com.tml.pockethoster.ui.model.icon
import com.tml.pockethoster.ui.model.labelRes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun ServerSettingsScreen(
    serverId: String,
    repository: ServerRepository,
    onServerUpdated: (ServerConfig) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    /** Opens the Mods screen for this server (the Mods row's page). */
    onOpenMods: (ServerConfig) -> Unit = {},
    /** Opens Profile → Installations if user wants to inspect or install frpc there. */
    onOpenInstallations: () -> Unit = {},
    /** Opens Shared Servers (Friend Access) for account and group management. */
    onOpenCloudSync: () -> Unit = {},
    /** Opens directly on the Friend Access & Cloud Sync sub-page when true. */
    initialOpenCloudSync: Boolean = false,
    /** True when this specific server is currently starting, running, or stopping locally. */
    isServerRunningLocally: Boolean = false,
    /** Increments whenever sync account/group state changes externally. */
    syncRefreshTick: Int = 0,
    onSyncStateChanged: () -> Unit = {},
) {
    var server by remember(serverId) { mutableStateOf<ServerConfig?>(null) }
    var loading by remember(serverId) { mutableStateOf(true) }
    var loadFailed by remember(serverId) { mutableStateOf(false) }

    LaunchedEffect(serverId, repository) {
        loading = true
        loadFailed = false
        val result = withContext(Dispatchers.IO) {
            runCatching { repository.loadServer(serverId) }
        }
        result.onSuccess { loaded ->
            if (loaded == null) loadFailed = true else server = loaded
        }.onFailure {
            loadFailed = true
        }
        loading = false
    }

    BackHandler { onBack() }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        GridBackground(modifier = Modifier.matchParentSize())
        val loadedServer = server
        when {
            loading -> SettingsLoading(
                onBack = onBack,
                modifier = Modifier
                    .widthIn(max = 680.dp)
                    .fillMaxSize(),
            )

            loadedServer != null -> ServerSettingsPages(
                initial = loadedServer,
                repository = repository,
                onServerUpdated = onServerUpdated,
                onOpenMods = onOpenMods,
                onOpenInstallations = onOpenInstallations,
                onOpenCloudSync = onOpenCloudSync,
                initialOpenCloudSync = initialOpenCloudSync,
                isServerRunningLocally = isServerRunningLocally,
                syncRefreshTick = syncRefreshTick,
                onSyncStateChanged = onSyncStateChanged,
                onBack = onBack,
                modifier = Modifier
                    .widthIn(max = 680.dp)
                    .fillMaxSize(),
            )

            loadFailed -> SettingsLoadFailed(
                onBack = onBack,
                modifier = Modifier
                    .widthIn(max = 680.dp)
                    .fillMaxSize(),
            )
        }
    }
}

@Composable
private fun SettingsLoading(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        SettingsTopBar(
            title = stringResource(R.string.server_settings_title),
            onBack = onBack,
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(28.dp),
                    strokeWidth = 3.dp,
                )
                Text(
                    text = stringResource(R.string.settings_loading),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun SettingsLoadFailed(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        SettingsTopBar(
            title = stringResource(R.string.server_settings_title),
            onBack = onBack,
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(20.dp),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ErrorOutline,
                        contentDescription = null,
                        modifier = Modifier.size(40.dp),
                        tint = MaterialTheme.colorScheme.error,
                    )
                    Text(
                        text = stringResource(R.string.settings_load_failed_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        text = stringResource(R.string.settings_load_failed_description),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Button(onClick = onBack) {
                        Text(stringResource(R.string.back))
                    }
                }
            }
        }
    }
}

/** Which page of Server settings is open: the overview (null) or one row's page. */
private enum class SettingsPage { SERVER, GAMEPLAY, WORLD, MODS, SOFTWARE, PERFORMANCE, NETWORK, CLOUD_SYNC }

private fun SettingsRow.page(): SettingsPage = when (this) {
    SettingsRow.GAMEPLAY -> SettingsPage.GAMEPLAY
    SettingsRow.WORLD -> SettingsPage.WORLD
    SettingsRow.MODS -> SettingsPage.MODS
    SettingsRow.SOFTWARE -> SettingsPage.SOFTWARE
    SettingsRow.PERFORMANCE -> SettingsPage.PERFORMANCE
    SettingsRow.NETWORK -> SettingsPage.NETWORK
}

private fun SettingsRow.titleRes(): Int = when (this) {
    SettingsRow.GAMEPLAY -> R.string.ss_row_gameplay
    SettingsRow.WORLD -> R.string.ss_row_world
    SettingsRow.MODS -> R.string.ss_row_mods
    SettingsRow.SOFTWARE -> R.string.ss_row_software
    SettingsRow.PERFORMANCE -> R.string.ss_row_performance
    SettingsRow.NETWORK -> R.string.ss_row_network
}

private fun SettingsRow.icon(): ImageVector = when (this) {
    SettingsRow.GAMEPLAY -> Icons.Outlined.SportsEsports
    SettingsRow.WORLD -> Icons.Outlined.Landscape
    SettingsRow.MODS -> Icons.Outlined.Extension
    SettingsRow.SOFTWARE -> Icons.Outlined.Dns
    SettingsRow.PERFORMANCE -> Icons.Outlined.Bolt
    SettingsRow.NETWORK -> Icons.Outlined.Lan
}

private fun SettingsGroup.labelRes(): Int = when (this) {
    SettingsGroup.GAME -> R.string.ss_group_game
    SettingsGroup.SERVER -> R.string.ss_group_server
}

/** The draft [ServerRepository.updateServer] takes, from the saved server with some fields changed. */
private fun ServerConfig.toDraft(
    name: String = this.name,
    worldName: String = world.worldName,
    worldSize: WorldSize = world.worldSize,
    difficulty: WorldDifficulty = world.difficulty,
    seed: String = world.seed,
    maxPlayers: Int = world.maxPlayers,
    port: Int = world.port,
) = ServerDraft(
    name = name,
    software = software,
    version = version,
    worldName = worldName,
    worldSize = worldSize,
    difficulty = difficulty,
    seed = seed,
    maxPlayers = maxPlayers,
    port = port,
)

private fun readPhoneTotalBytes(context: Context): Long? = readPhoneRam(context)?.totalBytes

@Composable
private fun memoryLabel(server: ServerConfig, phoneTotal: Long?): String {
    val limit = server.memoryLimitMb
    return if (limit == null) {
        stringResource(R.string.ss_memory_auto, MemoryAllocation.label(MemoryAllocation.automaticMb(phoneTotal)))
    } else {
        MemoryAllocation.label(limit)
    }
}

@Composable
private fun ServerSettingsPages(
    initial: ServerConfig,
    repository: ServerRepository,
    onServerUpdated: (ServerConfig) -> Unit,
    onOpenMods: (ServerConfig) -> Unit,
    onOpenInstallations: () -> Unit,
    onOpenCloudSync: () -> Unit,
    initialOpenCloudSync: Boolean = false,
    isServerRunningLocally: Boolean = false,
    syncRefreshTick: Int = 0,
    onSyncStateChanged: () -> Unit = {},
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var server by remember(initial.id) { mutableStateOf(initial) }
    var page by rememberSaveable(initial.id, initialOpenCloudSync) {
        mutableStateOf<SettingsPage?>(if (initialOpenCloudSync) SettingsPage.CLOUD_SYNC else null)
    }
    var phoneTotal by remember { mutableStateOf<Long?>(null) }
    var modCounts by remember(initial.id) { mutableStateOf(0 to 0) }
    var syncLink by remember(initial.id) { mutableStateOf<ServerSyncLink?>(null) }
    LaunchedEffect(Unit) { phoneTotal = withContext(Dispatchers.IO) { readPhoneTotalBytes(context) } }
    LaunchedEffect(initial.id, page, syncRefreshTick) {
        syncLink = withContext(Dispatchers.IO) { SyncStore(context.filesDir).getLinkForServer(initial.id) }
        if (server.software.supportsMods) {
            modCounts = withContext(Dispatchers.IO) {
                runCatching {
                    val mods = ModRepository(ServerRuntimePaths.modsDir(context.filesDir, server.id), ServerRuntimePaths.sharedModsLibraryDir(context.filesDir))
                    mods.listMods().size to mods.readEnabledIds().size
                }.getOrDefault(0 to 0)
            }
        }
    }

    fun saved(updated: ServerConfig) {
        server = updated
        onServerUpdated(updated)
        page = null
    }

    when (page) {
        null -> SettingsOverview(
            server = server,
            phoneTotal = phoneTotal,
            modCounts = modCounts,
            syncLink = syncLink,
            onOpen = { page = it },
            onBack = onBack,
            modifier = modifier,
        )
        SettingsPage.SERVER -> NamePage(server, repository, ::saved, onBack = { page = null }, modifier = modifier)
        SettingsPage.GAMEPLAY -> GameplayPage(server, repository, ::saved, onBack = { page = null }, modifier = modifier)
        SettingsPage.WORLD -> WorldPage(server, repository, ::saved, onBack = { page = null }, modifier = modifier)
        SettingsPage.MODS -> ModsPage(
            installed = modCounts.first,
            enabled = modCounts.second,
            onOpenMods = { onOpenMods(server) },
            onBack = { page = null },
            modifier = modifier,
        )
        SettingsPage.SOFTWARE -> SoftwarePage(server, onBack = { page = null }, modifier = modifier)
        SettingsPage.PERFORMANCE -> PerformancePage(server, repository, ::saved, onBack = { page = null }, modifier = modifier)
        SettingsPage.NETWORK -> NetworkPage(server, repository, ::saved, onOpenInstallations = onOpenInstallations, onBack = { page = null }, modifier = modifier)
        SettingsPage.CLOUD_SYNC -> ServerCloudSyncPage(
            server = server,
            isServerRunningLocally = isServerRunningLocally,
            syncRefreshTick = syncRefreshTick,
            onOpenCloudSyncAccount = onOpenCloudSync,
            onSyncStateChanged = onSyncStateChanged,
            onBack = { if (initialOpenCloudSync) onBack() else page = null },
            modifier = modifier,
        )
    }
}

@Composable
private fun SettingsOverview(
    server: ServerConfig,
    phoneTotal: Long?,
    modCounts: Pair<Int, Int>,
    syncLink: ServerSyncLink?,
    onOpen: (SettingsPage) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        SettingsTopBar(title = stringResource(R.string.ss_title), onBack = onBack)
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            ServerHeaderCard(
                server = server,
                memory = memoryLabel(server, phoneTotal),
                onClick = { onOpen(SettingsPage.SERVER) },
            )
            ServerSettingsLayout.sections(server.software).forEach { section ->
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    UiSectionLabel(title = stringResource(section.group.labelRes()))
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Column {
                            section.rows.forEachIndexed { index, row ->
                                if (index > 0) {
                                    HorizontalDivider(
                                        modifier = Modifier.padding(start = 64.dp),
                                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                                    )
                                }
                                SettingsNavRow(
                                    icon = row.icon(),
                                    title = stringResource(row.titleRes()),
                                    summary = rowSummary(row, server, phoneTotal, modCounts),
                                    onClick = { onOpen(row.page()) },
                                )
                            }
                        }
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                UiSectionLabel(title = "Friend Access & Cloud Sync")
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    SettingsNavRow(
                        icon = Icons.Outlined.CloudSync,
                        title = "Shared Hosting & Sync",
                        summary = syncLink?.let {
                            val interval = if (it.syncIntervalMinutes == 0) "backup on stop" else "auto-backup ${it.syncIntervalMinutes}m"
                            "Shared as '${it.groupName}' · v${it.localWorldRevision} · $interval"
                        } ?: "Share this server with friends (Aternos-style)",
                        onClick = { onOpen(SettingsPage.CLOUD_SYNC) },
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@Composable
private fun rowSummary(row: SettingsRow, server: ServerConfig, phoneTotal: Long?, modCounts: Pair<Int, Int>): String =
    when (row) {
        SettingsRow.GAMEPLAY -> stringResource(server.world.difficulty.labelRes())
        SettingsRow.WORLD -> stringResource(
            R.string.ss_world_summary,
            stringResource(server.world.worldSize.labelRes()),
            if (server.world.seed.isBlank()) {
                stringResource(R.string.ss_seed_random)
            } else {
                stringResource(R.string.ss_seed_value, server.world.seed)
            },
        )
        SettingsRow.MODS -> stringResource(R.string.ss_mods_summary, modCounts.first, modCounts.second)
        SettingsRow.SOFTWARE -> stringResource(
            R.string.ss_software_summary,
            listOfNotNull(stringResource(server.software.shortLabelRes()), server.version).joinToString(" "),
            ServerSettingsLayout.dotnetMajor(server.dotnetRuntime),
            server.linuxEnvironment?.let { stringResource(it.labelRes()) } ?: stringResource(R.string.ss_linux_unknown),
        )
        SettingsRow.PERFORMANCE -> server.memoryLimitMb?.let {
            stringResource(R.string.ss_performance_fixed, MemoryAllocation.label(it))
        } ?: stringResource(
            R.string.ss_performance_auto,
            MemoryAllocation.label(MemoryAllocation.automaticMb(phoneTotal)),
        )
        SettingsRow.NETWORK -> {
            val endpoint = server.publicIp.takeIf { it.enabled }?.publicEndpoint()
            val passwordLabel = stringResource(if (server.password.isEmpty()) R.string.ss_password_off else R.string.ss_password_on)
            if (endpoint != null) {
                stringResource(R.string.ss_network_summary_public, server.world.port, endpoint, passwordLabel)
            } else {
                stringResource(R.string.ss_network_summary, server.world.port, server.world.maxPlayers, passwordLabel)
            }
        }
    }

@Composable
private fun ServerHeaderCard(server: ServerConfig, memory: String, onClick: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(UiTokens.CardRadius),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onClick)
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ServerInitialsTile(server.name, size = 48)
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = server.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = listOfNotNull(stringResource(server.software.shortLabelRes()), server.version).joinToString(" "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                    contentDescription = stringResource(R.string.ss_open_page, stringResource(R.string.ss_page_server)),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
            Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                HeaderStat(stringResource(R.string.ss_stat_version), server.version ?: stringResource(R.string.version_not_selected), Modifier.weight(1f))
                VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                HeaderStat(stringResource(R.string.ss_stat_memory), memory, Modifier.weight(1f))
                VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                HeaderStat(stringResource(R.string.ss_stat_max_players), server.world.maxPlayers.toString(), Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun HeaderStat(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            letterSpacing = 1.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SettingsNavRow(icon: ImageVector, title: String, summary: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            modifier = Modifier.size(38.dp),
            shape = RoundedCornerShape(UiTokens.InnerRadius),
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
            }
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * A row's page: back arrow + title, its settings in one card, and Save at the bottom when the
 * page edits something ([onSave] null for a read-only page).
 */
@Composable
private fun SettingsSubPage(
    title: String,
    onBack: () -> Unit,
    saving: Boolean,
    saveFailed: Boolean,
    onSave: (() -> Unit)?,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    BackHandler(enabled = !saving) { onBack() }
    Column(
        modifier = modifier
            .statusBarsPadding()
            .imePadding()
            .navigationBarsPadding(),
    ) {
        SettingsTopBar(title = title, onBack = onBack, backEnabled = !saving)
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(UiTokens.CardRadius),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) { content() }
            }
            if (saveFailed) SaveFailedNotice()
        }
        if (onSave != null) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = UiTokens.ScreenPadding, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onBack,
                    enabled = !saving,
                    shape = RoundedCornerShape(UiTokens.InnerRadius),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.cancel))
                }
                Button(
                    onClick = onSave,
                    enabled = !saving,
                    shape = RoundedCornerShape(UiTokens.InnerRadius),
                    modifier = Modifier.weight(1f),
                ) {
                    if (saving) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.saving_changes))
                    } else {
                        Text(stringResource(R.string.save_changes))
                    }
                }
            }
        }
    }
}

@Composable
private fun SaveFailedNotice() {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.errorContainer,
    ) {
        Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.Top) {
            Icon(Icons.Outlined.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer)
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                Text(
                    text = stringResource(R.string.edit_failed_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
                Text(
                    text = stringResource(R.string.edit_failed_description),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
        }
    }
}

/** Saving state shared by the editable pages: runs [block] off the main thread. */
private class PageSaver(private val scope: CoroutineScope, private val onSaved: (ServerConfig) -> Unit) {
    var saving by mutableStateOf(false)
    var failed by mutableStateOf(false)

    fun save(block: () -> ServerConfig) {
        if (saving) return
        saving = true
        failed = false
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching(block) }
            saving = false
            result.onSuccess(onSaved).onFailure { failed = true }
        }
    }
}

@Composable
private fun rememberPageSaver(onSaved: (ServerConfig) -> Unit): PageSaver {
    val scope = rememberCoroutineScope()
    val latest by rememberUpdatedState(onSaved)
    return remember(scope) { PageSaver(scope) { latest(it) } }
}

@Composable
private fun NextStartHint() {
    Text(
        text = stringResource(R.string.ss_applies_next_start),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun NamePage(
    server: ServerConfig,
    repository: ServerRepository,
    onSaved: (ServerConfig) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val saver = rememberPageSaver(onSaved)
    var name by rememberSaveable(server.id) { mutableStateOf(server.name) }
    var showErrors by rememberSaveable { mutableStateOf(false) }
    val nameIssue = ServerConfigValidator.validateName(name)
    SettingsSubPage(
        title = stringResource(R.string.ss_page_server),
        onBack = onBack,
        saving = saver.saving,
        saveFailed = saver.failed,
        onSave = {
            if (nameIssue != null) {
                showErrors = true
            } else {
                saver.save { repository.updateServer(server.id, server.toDraft(name = name)) }
            }
        },
        modifier = modifier,
    ) {
        OutlinedTextField(
            value = name,
            onValueChange = {
                name = it
                showErrors = false
            },
            label = { Text(stringResource(R.string.field_server_name)) },
            singleLine = true,
            enabled = !saver.saving,
            isError = showErrors && nameIssue != null,
            supportingText = if (showErrors && nameIssue != null) {
                { ValidationMessage(issueMessage(nameIssue)) }
            } else {
                { Text(stringResource(R.string.name_length_hint, ServerConfigValidator.MAX_NAME_LENGTH)) }
            },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun GameplayPage(
    server: ServerConfig,
    repository: ServerRepository,
    onSaved: (ServerConfig) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val saver = rememberPageSaver(onSaved)
    var difficulty by rememberSaveable(server.id) { mutableStateOf(server.world.difficulty) }
    SettingsSubPage(
        title = stringResource(R.string.ss_row_gameplay),
        onBack = onBack,
        saving = saver.saving,
        saveFailed = saver.failed,
        onSave = { saver.save { repository.updateServer(server.id, server.toDraft(difficulty = difficulty)) } },
        modifier = modifier,
    ) {
        Text(
            text = stringResource(R.string.difficulty_label),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        SettingsChoiceGroup(
            options = WorldDifficulty.entries,
            selected = difficulty,
            labelRes = { it.labelRes() },
            onSelected = { difficulty = it },
            enabled = !saver.saving,
        )
        NextStartHint()
        WorldSnapshotsSection(server = server)
    }
}

@Composable
private fun WorldSnapshotsSection(server: ServerConfig) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember(server.id) {
        WorldSnapshotStore(ServerRuntimePaths.worldSnapshotsDir(context.filesDir, server.id))
    }
    val worldsDir = remember(server.id) { ServerRuntimePaths.worldsDir(context.filesDir, server.id) }
    val worldFileName = remember(server.world.worldName) { TerrariaServerConfigGenerator.worldFileName(server) }

    var snapshots by remember(server.id) { mutableStateOf<List<WorldSnapshotMeta>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var restoreTarget by remember { mutableStateOf<WorldSnapshotMeta?>(null) }
    var refreshTick by remember { mutableStateOf(0) }

    LaunchedEffect(server.id, refreshTick) {
        snapshots = withContext(Dispatchers.IO) { store.listSnapshots() }
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(UiTokens.CardRadius),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Outlined.Backup,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "World Snapshots (${snapshots.size}/${WorldSnapshotStore.MAX_SNAPSHOTS_PER_SERVER})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "Rolling .wld / .twld backups stored safely outside the shared server folder.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Button(
                onClick = {
                    busy = true
                    statusMessage = null
                    scope.launch {
                        val res = withContext(Dispatchers.IO) {
                            runCatching { store.takeSnapshot(worldsDir, worldFileName, reason = "Manual") }
                        }
                        busy = false
                        statusMessage = res.fold(
                            onSuccess = { snap ->
                                if (snap != null) {
                                    "Saved snapshot (${MemoryAllocation.formatBytes(snap.sizeBytes)})."
                                } else {
                                    "No world file found yet for '$worldFileName'. Start the server once to generate it."
                                }
                            },
                            onFailure = { err -> "Snapshot failed: ${err.message}" },
                        )
                        refreshTick++
                    }
                },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Outlined.Backup, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(if (busy) "Working…" else "Take Snapshot Now")
            }

            statusMessage?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            if (snapshots.isEmpty()) {
                Text(
                    text = "No snapshots yet. Pre-start snapshots are created automatically when enabled in Performance settings.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                snapshots.forEach { snap ->
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${snap.formatTimestamp()} · ${snap.reason}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                )
                                val extNote = if (snap.includesTwld) ".wld + .twld" else ".wld"
                                Text(
                                    text = "${snap.worldFileName} · $extNote · ${MemoryAllocation.formatBytes(snap.sizeBytes)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(
                                onClick = { restoreTarget = snap },
                                enabled = !busy,
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Restore,
                                    contentDescription = "Restore snapshot",
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            }
                            IconButton(
                                onClick = {
                                    busy = true
                                    scope.launch {
                                        withContext(Dispatchers.IO) { store.deleteSnapshot(snap.id) }
                                        busy = false
                                        statusMessage = "Deleted snapshot (${snap.formatTimestamp()})."
                                        refreshTick++
                                    }
                                },
                                enabled = !busy,
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.DeleteOutline,
                                    contentDescription = "Delete snapshot",
                                    tint = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    restoreTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { restoreTarget = null },
            title = { Text("Restore World Snapshot?") },
            text = {
                Text(
                    "Replace '${target.worldFileName}' with the snapshot from ${target.formatTimestamp()} (${target.reason})? " +
                        "Make sure the server is stopped first so the restored world is not overwritten.",
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        restoreTarget = null
                        busy = true
                        scope.launch {
                            val res = withContext(Dispatchers.IO) {
                                runCatching { store.restoreSnapshot(target.id, worldsDir) }
                            }
                            busy = false
                            statusMessage = res.fold(
                                onSuccess = { files -> "Restored ${files.joinToString(", ")}." },
                                onFailure = { err -> "Restore failed: ${err.message}" },
                            )
                        }
                    },
                ) {
                    Text("Restore")
                }
            },
            dismissButton = {
                TextButton(onClick = { restoreTarget = null }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

@Composable
private fun WorldPage(
    server: ServerConfig,
    repository: ServerRepository,
    onSaved: (ServerConfig) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val saver = rememberPageSaver(onSaved)
    var worldName by rememberSaveable(server.id) { mutableStateOf(server.world.worldName) }
    var worldSize by rememberSaveable(server.id) { mutableStateOf(server.world.worldSize) }
    var seed by rememberSaveable(server.id) { mutableStateOf(server.world.seed) }
    var showErrors by rememberSaveable { mutableStateOf(false) }
    val worldNameIssue = ServerConfigValidator.validateWorldName(worldName)
    val seedIssue = ServerConfigValidator.validateSeed(seed)
    SettingsSubPage(
        title = stringResource(R.string.ss_row_world),
        onBack = onBack,
        saving = saver.saving,
        saveFailed = saver.failed,
        onSave = {
            if (worldNameIssue != null || seedIssue != null) {
                showErrors = true
            } else {
                saver.save {
                    repository.updateServer(
                        server.id,
                        server.toDraft(worldName = worldName, worldSize = worldSize, seed = seed),
                    )
                }
            }
        },
        modifier = modifier,
    ) {
        OutlinedTextField(
            value = worldName,
            onValueChange = {
                worldName = it
                showErrors = false
            },
            label = { Text(stringResource(R.string.field_world_name)) },
            singleLine = true,
            enabled = !saver.saving,
            isError = showErrors && worldNameIssue != null,
            supportingText = if (showErrors && worldNameIssue != null) {
                { ValidationMessage(issueMessage(worldNameIssue)) }
            } else {
                null
            },
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            text = stringResource(R.string.world_size_label),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        SettingsChoiceGroup(
            options = WorldSize.entries,
            selected = worldSize,
            labelRes = { it.labelRes() },
            onSelected = { worldSize = it },
            enabled = !saver.saving,
        )
        OutlinedTextField(
            value = seed,
            onValueChange = {
                seed = it
                showErrors = false
            },
            label = { Text(stringResource(R.string.field_seed)) },
            singleLine = true,
            enabled = !saver.saving,
            isError = showErrors && seedIssue != null,
            supportingText = if (showErrors && seedIssue != null) {
                { ValidationMessage(issueMessage(seedIssue)) }
            } else {
                null
            },
            modifier = Modifier.fillMaxWidth(),
        )
        NextStartHint()
    }
}

@Composable
private fun ModsPage(
    installed: Int,
    enabled: Int,
    onOpenMods: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    SettingsSubPage(
        title = stringResource(R.string.ss_row_mods),
        onBack = onBack,
        saving = false,
        saveFailed = false,
        onSave = null,
        modifier = modifier,
    ) {
        Text(
            text = stringResource(R.string.ss_mods_summary, installed, enabled),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            text = stringResource(R.string.ss_mods_page_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(onClick = onOpenMods, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Outlined.Extension, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text(stringResource(R.string.ss_mods_open))
        }
    }
}

@Composable
private fun SoftwarePage(server: ServerConfig, onBack: () -> Unit, modifier: Modifier = Modifier) {
    SettingsSubPage(
        title = stringResource(R.string.ss_row_software),
        onBack = onBack,
        saving = false,
        saveFailed = false,
        onSave = null,
        modifier = modifier,
    ) {
        ReadOnlySettingRow(
            icon = server.software.icon(),
            label = stringResource(R.string.software_section),
            value = stringResource(server.software.labelRes()),
            hint = stringResource(R.string.software_read_only_hint),
        )
        ReadOnlySettingRow(
            icon = Icons.Outlined.Info,
            label = stringResource(R.string.version_setting_label),
            value = server.version ?: stringResource(R.string.version_not_selected),
            hint = stringResource(R.string.version_read_only_hint),
        )
        ReadOnlySettingRow(
            icon = Icons.Outlined.Memory,
            label = stringResource(R.string.ss_software_dotnet),
            value = stringResource(
                R.string.ss_software_dotnet_value,
                server.dotnetRuntime ?: ServerSettingsLayout.dotnetMajor(null),
            ),
            hint = "",
        )
        ReadOnlySettingRow(
            icon = server.linuxEnvironment?.icon() ?: Icons.Outlined.Terminal,
            label = stringResource(R.string.ss_software_linux),
            value = server.linuxEnvironment?.let { stringResource(it.labelRes()) } ?: stringResource(R.string.ss_linux_unknown),
            hint = "",
        )
        Text(
            text = stringResource(R.string.ss_software_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun PerformancePage(
    server: ServerConfig,
    repository: ServerRepository,
    onSaved: (ServerConfig) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val saver = rememberPageSaver(onSaved)
    var memoryAutomatic by rememberSaveable(server.id) { mutableStateOf(server.memoryLimitMb == null) }
    var memoryChosenMb by rememberSaveable(server.id) { mutableStateOf(server.memoryLimitMb) }
    var autoRestartOnCrash by rememberSaveable(server.id) { mutableStateOf(server.automation.autoRestartOnCrash) }
    var autoSaveMinutes by rememberSaveable(server.id) { mutableStateOf(server.automation.autoSaveIntervalMinutes) }
    var autoSnapshotOnStart by rememberSaveable(server.id) { mutableStateOf(server.automation.autoSnapshotOnStart) }
    var restartAfterWorldGen by rememberSaveable(server.id) { mutableStateOf(server.automation.restartAfterFirstWorldGen) }

    SettingsSubPage(
        title = stringResource(R.string.ss_row_performance),
        onBack = onBack,
        saving = saver.saving,
        saveFailed = saver.failed,
        onSave = {
            saver.save {
                repository.setMemoryLimit(server.id, if (memoryAutomatic) null else memoryChosenMb)
                repository.setAutomation(
                    server.id,
                    ServerAutomationConfig(
                        autoRestartOnCrash = autoRestartOnCrash,
                        autoSaveIntervalMinutes = autoSaveMinutes,
                        autoSnapshotOnStart = autoSnapshotOnStart,
                        restartAfterFirstWorldGen = restartAfterWorldGen,
                    ),
                )
            }
        },
        modifier = modifier,
    ) {
        Text(
            text = stringResource(R.string.ram_allocation_title),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        RamAllocationSetting(
            automatic = memoryAutomatic,
            chosenMb = memoryChosenMb,
            enabled = !saver.saving,
            onAutomaticChange = { memoryAutomatic = it },
            onChosenChange = { memoryChosenMb = it },
        )

        Spacer(modifier = Modifier.height(6.dp))

        Text(
            text = "Reliability & Automation",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(UiTokens.CardRadius),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AutomationToggleRow(
                    title = "Auto-restart on crash (Watchdog)",
                    subtitle = "Restarts after unexpected crashes (max 3 restarts per 10 min to prevent loops).",
                    checked = autoRestartOnCrash,
                    enabled = !saver.saving,
                    onCheckedChange = { autoRestartOnCrash = it },
                )
                AutomationToggleRow(
                    title = "Pre-start world snapshot",
                    subtitle = "Saves a rolling .wld/.twld backup before each server launch (keeps last 5).",
                    checked = autoSnapshotOnStart,
                    enabled = !saver.saving,
                    onCheckedChange = { autoSnapshotOnStart = it },
                )
                AutomationToggleRow(
                    title = "Clean restart after first WorldGen",
                    subtitle = "When generating a brand-new world, saves and restarts cleanly right after generation to release peak WorldGen RAM.",
                    checked = restartAfterWorldGen,
                    enabled = !saver.saving,
                    onCheckedChange = { restartAfterWorldGen = it },
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Periodic auto-save",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "Sends 'save' to the console automatically while running.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ServerAutomationConfig.AUTO_SAVE_OPTIONS.forEach { mins ->
                            FilterChip(
                                selected = autoSaveMinutes == mins,
                                onClick = { autoSaveMinutes = mins },
                                enabled = !saver.saving,
                                label = { Text(if (mins == 0) "Off" else "${mins}m") },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AutomationToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
        )
    }
}

@Composable
private fun NetworkPage(
    server: ServerConfig,
    repository: ServerRepository,
    onSaved: (ServerConfig) -> Unit,
    onOpenInstallations: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val installs by InstallationsController.state.collectAsState()
    val catalog by InstallationsController.catalog.collectAsState()
    val installStarter = rememberInstallStarter()
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { InstallationsController.manager(appContext) }
        InstallationsController.refresh(appContext)
        InstallationsController.loadCatalog()
    }

    val scope = rememberCoroutineScope()
    val saver = rememberPageSaver(onSaved)
    var maxPlayersText by rememberSaveable(server.id) { mutableStateOf(server.world.maxPlayers.toString()) }
    var portText by rememberSaveable(server.id) { mutableStateOf(server.world.port.toString()) }
    var password by rememberSaveable(server.id) { mutableStateOf(server.password) }
    var motd by rememberSaveable(server.id) { mutableStateOf(server.motd) }
    var passwordVisible by rememberSaveable { mutableStateOf(false) }

    var publicIpEnabled by rememberSaveable(server.id) { mutableStateOf(server.publicIp.enabled) }
    var relayPreset by rememberSaveable(server.id) { mutableStateOf(server.publicIp.preset) }
    var relayAddr by rememberSaveable(server.id) { mutableStateOf(server.publicIp.serverAddr) }
    var relayControlPortText by rememberSaveable(server.id) { mutableStateOf(server.publicIp.serverPort.toString()) }
    var relayToken by rememberSaveable(server.id) { mutableStateOf(server.publicIp.authToken) }
    var remotePortText by rememberSaveable(server.id) { mutableStateOf(server.publicIp.remotePort?.toString().orEmpty()) }
    var showErrors by rememberSaveable { mutableStateOf(false) }

    val maxPlayers = maxPlayersText.trim().toIntOrNull()
    val maxPlayersIssue = if (maxPlayers == null) {
        ValidationIssue.MAX_PLAYERS_OUT_OF_RANGE
    } else {
        ServerConfigValidator.validateMaxPlayers(maxPlayers)
    }
    val port = portText.trim().toIntOrNull()
    val portIssue = if (port == null) {
        ValidationIssue.PORT_OUT_OF_RANGE
    } else {
        ServerConfigValidator.validatePort(port)
    }
    val passwordIssue = ServerConfigValidator.validatePassword(password)
    val motdIssue = ServerConfigValidator.validateMotd(motd.trim())

    val relayControlPort = relayControlPortText.trim().toIntOrNull()
    val remotePort = remotePortText.trim().toIntOrNull()
    val effectiveAddr = if (relayPreset == FrpRelayPreset.CUSTOM) relayAddr.trim() else relayAddr.trim().ifEmpty { relayPreset.serverAddr }
    val effectiveToken = if (relayPreset == FrpRelayPreset.CUSTOM) relayToken else relayToken.ifEmpty { relayPreset.authToken }

    val frpAddrIssue = if (publicIpEnabled) ServerConfigValidator.validateFrpServerAddr(effectiveAddr) else null
    val frpControlPortIssue = if (publicIpEnabled) {
        if (relayControlPort == null) {
            ValidationIssue.FRP_CONTROL_PORT_OUT_OF_RANGE
        } else {
            ServerConfigValidator.validateFrpPort(relayControlPort)
        }
    } else {
        null
    }
    val frpRemotePortIssue = if (publicIpEnabled) {
        if (remotePort == null) {
            ValidationIssue.FRP_REMOTE_PORT_OUT_OF_RANGE
        } else {
            ServerConfigValidator.validateFrpRemotePort(remotePort)
        }
    } else {
        null
    }
    val frpTokenIssue = if (publicIpEnabled) ServerConfigValidator.validateFrpToken(effectiveToken) else null

    val frpInstalled = installs.installed.firstOrNull { it.component == ComponentId.FRP_CLIENT }
    val frpJob = installs.jobs.firstOrNull { it.isArchive && it.component == ComponentId.FRP_CLIENT && it.phase.active }
    val frpArtifact = remember(catalog.entries) { LinuxSetup.frpArtifact(catalog.entries) }

    var testingRelay by remember { mutableStateOf(false) }
    var relayProbeResult by remember { mutableStateOf<RelayProbeResult?>(null) }
    LaunchedEffect(relayPreset, effectiveAddr, relayControlPort) {
        relayProbeResult = null
    }

    val previewEndpoint = if (publicIpEnabled && effectiveAddr.isNotBlank() && remotePort != null && remotePort in 1..65535) {
        "$effectiveAddr:$remotePort"
    } else {
        null
    }

    SettingsSubPage(
        title = stringResource(R.string.ss_row_network),
        onBack = onBack,
        saving = saver.saving,
        saveFailed = saver.failed,
        onSave = {
            if (maxPlayers == null ||
                port == null ||
                maxPlayersIssue != null ||
                portIssue != null ||
                passwordIssue != null ||
                motdIssue != null ||
                frpAddrIssue != null ||
                frpControlPortIssue != null ||
                frpRemotePortIssue != null ||
                frpTokenIssue != null
            ) {
                showErrors = true
            } else {
                val nextPublicIp = PublicIpConfig(
                    enabled = publicIpEnabled,
                    preset = relayPreset,
                    serverAddr = effectiveAddr,
                    serverPort = relayControlPort ?: relayPreset.serverPort,
                    authToken = effectiveToken,
                    remotePort = remotePort,
                )
                saver.save {
                    repository.updateServer(server.id, server.toDraft(maxPlayers = maxPlayers, port = port))
                    repository.setPassword(server.id, password)
                    repository.setMotd(server.id, motd)
                    repository.setPublicIp(server.id, nextPublicIp)
                }
            }
        },
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Outlined.Public,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp),
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.ss_public_ip_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = stringResource(R.string.ss_public_ip_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Switch(
                checked = publicIpEnabled,
                onCheckedChange = { checked ->
                    publicIpEnabled = checked
                    showErrors = false
                    if (checked) {
                        if (relayAddr.isBlank() && relayPreset != FrpRelayPreset.CUSTOM) {
                            relayAddr = relayPreset.serverAddr
                            relayControlPortText = relayPreset.serverPort.toString()
                            relayToken = relayPreset.authToken
                        }
                        if (remotePortText.trim().toIntOrNull() == null) {
                            remotePortText = PublicIpPorts.pickNonRoundPort(relayPreset.portRange).toString()
                        }
                    }
                },
                enabled = !saver.saving,
            )
        }

        if (publicIpEnabled) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = if (frpInstalled != null) Icons.Outlined.CheckCircle else Icons.Outlined.ErrorOutline,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = if (frpInstalled != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = when {
                            frpInstalled != null -> stringResource(R.string.ss_public_ip_frpc_installed, frpInstalled.version)
                            frpJob != null -> stringResource(R.string.ss_public_ip_frpc_installing)
                            else -> stringResource(R.string.ss_public_ip_frpc_missing)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                    if (frpInstalled == null && frpJob == null) {
                        TextButton(
                            onClick = {
                                if (frpArtifact != null) {
                                    installStarter.start {
                                        InstallationsController.install(appContext, frpArtifact) { }
                                    }
                                } else {
                                    onOpenInstallations()
                                }
                            },
                        ) {
                            Text(stringResource(R.string.ss_public_ip_frpc_install))
                        }
                    }
                }
            }

            Text(
                text = stringResource(R.string.ss_public_ip_preset_label),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FrpRelayPreset.entries.forEach { preset ->
                    FilterChip(
                        selected = relayPreset == preset,
                        onClick = {
                            relayPreset = preset
                            showErrors = false
                            if (preset != FrpRelayPreset.CUSTOM) {
                                relayAddr = preset.serverAddr
                                relayControlPortText = preset.serverPort.toString()
                                relayToken = preset.authToken
                            }
                            val currentRp = remotePortText.trim().toIntOrNull()
                            if (currentRp == null || currentRp !in preset.portRange) {
                                remotePortText = PublicIpPorts.pickNonRoundPort(preset.portRange).toString()
                            }
                        },
                        enabled = !saver.saving,
                        label = { Text(preset.label) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            OutlinedTextField(
                value = remotePortText,
                onValueChange = {
                    remotePortText = it
                    showErrors = false
                },
                label = { Text(stringResource(R.string.ss_public_ip_remote_port_label)) },
                singleLine = true,
                enabled = !saver.saving,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                trailingIcon = {
                    IconButton(
                        onClick = {
                            remotePortText = PublicIpPorts.pickNonRoundPort(relayPreset.portRange).toString()
                            showErrors = false
                        },
                        enabled = !saver.saving,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Casino,
                            contentDescription = stringResource(R.string.ss_public_ip_randomize_port),
                        )
                    }
                },
                isError = showErrors && frpRemotePortIssue != null,
                supportingText = {
                    if (showErrors && frpRemotePortIssue != null) {
                        ValidationMessage(issueMessage(frpRemotePortIssue))
                    } else {
                        Text(
                            stringResource(
                                R.string.ss_public_ip_remote_port_hint,
                                relayPreset.portRange.first,
                                relayPreset.portRange.last,
                            ),
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )

            if (relayPreset == FrpRelayPreset.CUSTOM) {
                OutlinedTextField(
                    value = relayAddr,
                    onValueChange = {
                        relayAddr = it
                        showErrors = false
                    },
                    label = { Text(stringResource(R.string.ss_public_ip_addr_label)) },
                    singleLine = true,
                    enabled = !saver.saving,
                    isError = showErrors && frpAddrIssue != null,
                    supportingText = if (showErrors && frpAddrIssue != null) {
                        { ValidationMessage(issueMessage(frpAddrIssue)) }
                    } else {
                        null
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = relayControlPortText,
                    onValueChange = {
                        relayControlPortText = it
                        showErrors = false
                    },
                    label = { Text(stringResource(R.string.ss_public_ip_control_port_label)) },
                    singleLine = true,
                    enabled = !saver.saving,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    isError = showErrors && frpControlPortIssue != null,
                    supportingText = if (showErrors && frpControlPortIssue != null) {
                        { ValidationMessage(issueMessage(frpControlPortIssue)) }
                    } else {
                        null
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = relayToken,
                    onValueChange = {
                        relayToken = it
                        showErrors = false
                    },
                    label = { Text(stringResource(R.string.ss_public_ip_token_label)) },
                    singleLine = true,
                    enabled = !saver.saving,
                    isError = showErrors && frpTokenIssue != null,
                    supportingText = if (showErrors && frpTokenIssue != null) {
                        { ValidationMessage(issueMessage(frpTokenIssue)) }
                    } else {
                        null
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            OutlinedButton(
                onClick = {
                    val hostToTest = effectiveAddr
                    val portToTest = relayControlPort ?: relayPreset.serverPort
                    if (hostToTest.isBlank() || portToTest !in 1..65535) {
                        showErrors = true
                        return@OutlinedButton
                    }
                    testingRelay = true
                    relayProbeResult = null
                    scope.launch {
                        val res = withContext(Dispatchers.IO) {
                            FrpRelayProbe.probe(hostToTest, portToTest, timeoutMs = 3_000)
                        }
                        testingRelay = false
                        relayProbeResult = res
                    }
                },
                enabled = !saver.saving && !testingRelay && effectiveAddr.isNotBlank(),
                shape = RoundedCornerShape(UiTokens.InnerRadius),
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (testingRelay) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Testing relay (${effectiveAddr}:${relayControlPort ?: relayPreset.serverPort})…")
                } else {
                    Icon(
                        imageVector = Icons.Outlined.Lan,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Test Relay Connection")
                }
            }

            relayProbeResult?.let { probe ->
                val isOk = probe is RelayProbeResult.Reachable
                val probeColor = if (isOk) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(UiTokens.InnerRadius),
                    color = if (isOk) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                    } else {
                        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f)
                    },
                    border = BorderStroke(1.dp, probeColor.copy(alpha = 0.45f)),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = if (isOk) Icons.Outlined.CheckCircle else Icons.Outlined.ErrorOutline,
                            contentDescription = null,
                            tint = probeColor,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = when (probe) {
                                is RelayProbeResult.Reachable ->
                                    "Relay reachable: ${probe.host}:${probe.port} (${probe.latencyMs} ms)"
                                is RelayProbeResult.Unreachable ->
                                    "Relay unreachable (${probe.host}:${probe.port}): ${probe.reason}"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isOk) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onErrorContainer,
                        )
                    }
                }
            }

            if (previewEndpoint != null) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.ss_public_ip_join_label),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                            Text(
                                text = previewEndpoint,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                        IconButton(
                            onClick = {
                                val cm = context.getSystemService(ClipboardManager::class.java)
                                cm?.setPrimaryClip(ClipData.newPlainText("Public IP", previewEndpoint))
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.ss_public_ip_copied, previewEndpoint),
                                    Toast.LENGTH_SHORT,
                                ).show()
                            },
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.ContentCopy,
                                contentDescription = stringResource(R.string.ss_public_ip_copy),
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                    }
                }
            }

            if (password.isEmpty() && previewEndpoint != null) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.WarningAmber,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.ss_public_ip_password_tip, previewEndpoint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            Text(
                text = stringResource(R.string.ss_public_ip_plaintext_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
        }

        OutlinedTextField(
            value = portText,
            onValueChange = {
                portText = it
                showErrors = false
            },
            label = { Text(stringResource(R.string.port_label)) },
            singleLine = true,
            enabled = !saver.saving,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            isError = showErrors && portIssue != null,
            supportingText = if (showErrors && portIssue != null) {
                { ValidationMessage(issueMessage(portIssue)) }
            } else {
                null
            },
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = maxPlayersText,
            onValueChange = {
                maxPlayersText = it
                showErrors = false
            },
            label = { Text(stringResource(R.string.max_players_label)) },
            singleLine = true,
            enabled = !saver.saving,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            isError = showErrors && maxPlayersIssue != null,
            supportingText = if (showErrors && maxPlayersIssue != null) {
                { ValidationMessage(issueMessage(maxPlayersIssue)) }
            } else {
                null
            },
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = password,
            onValueChange = {
                password = it
                showErrors = false
            },
            label = { Text(stringResource(R.string.ss_password_label)) },
            singleLine = true,
            enabled = !saver.saving,
            visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            trailingIcon = {
                IconButton(onClick = { passwordVisible = !passwordVisible }) {
                    Icon(
                        imageVector = if (passwordVisible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                        contentDescription = stringResource(
                            if (passwordVisible) R.string.ss_password_hide else R.string.ss_password_show,
                        ),
                    )
                }
            },
            isError = showErrors && passwordIssue != null,
            supportingText = if (showErrors && passwordIssue != null) {
                { ValidationMessage(issueMessage(passwordIssue)) }
            } else {
                { Text(stringResource(R.string.ss_password_hint)) }
            },
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = motd,
            onValueChange = {
                motd = it
                showErrors = false
            },
            label = { Text(stringResource(R.string.ss_motd_label)) },
            singleLine = true,
            enabled = !saver.saving,
            isError = showErrors && motdIssue != null,
            supportingText = if (showErrors && motdIssue != null) {
                { ValidationMessage(issueMessage(motdIssue)) }
            } else {
                { Text(stringResource(R.string.ss_motd_hint)) }
            },
            modifier = Modifier.fillMaxWidth(),
        )
        NextStartHint()
    }
}

@Composable
private fun ReadOnlySettingRow(
    icon: ImageVector,
    label: String,
    value: String,
    hint: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            modifier = Modifier.size(40.dp),
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = hint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun <T> SettingsChoiceGroup(
    options: List<T>,
    selected: T,
    labelRes: (T) -> Int,
    onSelected: (T) -> Unit,
    enabled: Boolean,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        options.chunked(2).forEach { rowOptions ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                rowOptions.forEach { option ->
                    FilterChip(
                        selected = option == selected,
                        onClick = { onSelected(option) },
                        enabled = enabled,
                        label = { Text(stringResource(labelRes(option))) },
                        modifier = Modifier.weight(1f),
                    )
                }
                if (rowOptions.size == 1) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun SettingsTopBar(
    title: String,
    onBack: () -> Unit,
    backEnabled: Boolean = true,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(
            onClick = onBack,
            enabled = backEnabled,
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = stringResource(R.string.back),
                tint = MaterialTheme.colorScheme.onSurface,
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
