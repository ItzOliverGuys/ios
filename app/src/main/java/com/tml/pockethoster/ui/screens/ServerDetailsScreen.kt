package com.tml.pockethoster.ui.screens

import androidx.activity.compose.BackHandler
import com.tml.pockethoster.ui.components.ToolHeading
import com.tml.pockethoster.ui.components.CoverArt
import com.tml.pockethoster.ui.components.rememberCover
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tml.pockethoster.R
import com.tml.pockethoster.data.ServerRepository
import com.tml.pockethoster.domain.PortInput
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.domain.UnifiedPort
import com.tml.pockethoster.domain.ServerConfigValidator
import com.tml.pockethoster.domain.ServerDraft
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.service.ServerRunState
import com.tml.pockethoster.domain.ValidationIssue
import com.tml.pockethoster.domain.WorldDifficulty
import com.tml.pockethoster.domain.WorldSize
import com.tml.pockethoster.ui.components.GridBackground
import com.tml.pockethoster.ui.components.RunProgressLine
import com.tml.pockethoster.ui.components.ServerRunButtons
import com.tml.pockethoster.ui.model.icon
import com.tml.pockethoster.ui.model.labelRes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun ServerDetailsScreen(
    server: ServerConfig,
    repository: ServerRepository,
    enabledModsCount: Int = 0,
    isActiveServer: Boolean = false,
    runState: ServerRunState = ServerRunState.STOPPED,
    anotherServerRunning: Boolean = false,
    linuxReady: Boolean = false,
    hasTmlInstalled: Boolean = false,
    onStartServer: () -> Unit = {},
    onStopServer: () -> Unit = {},
    onRestartServer: () -> Unit = {},
    onForceStopServer: () -> Unit = {},
    onOpenMods: () -> Unit = {},
    onOpenConsole: () -> Unit = {},
    onServerUpdated: (ServerConfig) -> Unit,
    onServerDeleted: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    /** Opens Installations from the Readiness card. */
    onOpenInstallations: (() -> Unit)? = null,
    /** Opens full ServerSettingsScreen (RAM, snapshots, automation, Public IP, password). */
    onOpenSettings: (() -> Unit)? = null,
) {
    var editing by rememberSaveable(server.id) { mutableStateOf(false) }
    var showDeleteConfirmation by rememberSaveable(server.id) { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var deleteFailed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    BackHandler(enabled = !showDeleteConfirmation && !deleting) {
        if (editing) editing = false else onBack()
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        GridBackground(modifier = Modifier.matchParentSize())
        if (editing) {
            EditServerScreen(
                server = server,
                repository = repository,
                onCancel = { editing = false },
                onSaved = { updated ->
                    onServerUpdated(updated)
                    editing = false
                },
                modifier = Modifier
                    .widthIn(max = 680.dp)
                    .fillMaxSize(),
            )
        } else {
            ServerDetailsContent(
                server = server,
                enabledModsCount = enabledModsCount,
                isActiveServer = isActiveServer,
                runState = runState,
                anotherServerRunning = anotherServerRunning,
                linuxReady = linuxReady,
                hasTmlInstalled = hasTmlInstalled,
                onStartServer = onStartServer,
                onStopServer = onStopServer,
                onRestartServer = onRestartServer,
                onForceStopServer = onForceStopServer,
                onOpenMods = onOpenMods,
                onOpenConsole = onOpenConsole,
                onOpenInstallations = onOpenInstallations,
                onOpenSettings = onOpenSettings,
                onBack = onBack,
                onEdit = { editing = true },
                onDelete = {
                    deleteFailed = false
                    showDeleteConfirmation = true
                },
                modifier = Modifier
                    .widthIn(max = 680.dp)
                    .fillMaxSize(),
            )
        }
    }

    if (showDeleteConfirmation) {
        AlertDialog(
            onDismissRequest = {
                if (!deleting) {
                    showDeleteConfirmation = false
                    deleteFailed = false
                }
            },
            title = {
                Text(stringResource(R.string.delete_server_confirm_title))
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        stringResource(
                            R.string.delete_server_confirm_description,
                            server.name,
                        ),
                    )
                    if (deleteFailed) {
                        Text(
                            text = stringResource(R.string.delete_failed),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleting = true
                        deleteFailed = false
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                runCatching { repository.deleteServer(server.id) }
                            }
                            deleting = false
                            result.onSuccess {
                                showDeleteConfirmation = false
                                onServerDeleted(server.id)
                            }.onFailure {
                                deleteFailed = true
                            }
                        }
                    },
                    enabled = !deleting,
                ) {
                    if (deleting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.deleting_profile))
                    } else {
                        Text(
                            text = stringResource(R.string.delete_server),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirmation = false
                        deleteFailed = false
                    },
                    enabled = !deleting,
                ) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

@Composable
private fun ServerDetailsContent(
    server: ServerConfig,
    enabledModsCount: Int,
    isActiveServer: Boolean,
    runState: ServerRunState,
    anotherServerRunning: Boolean,
    linuxReady: Boolean,
    hasTmlInstalled: Boolean,
    onStartServer: () -> Unit,
    onStopServer: () -> Unit,
    onRestartServer: () -> Unit,
    onForceStopServer: () -> Unit,
    onOpenMods: () -> Unit,
    onOpenConsole: () -> Unit,
    onOpenInstallations: (() -> Unit)?,
    onOpenSettings: (() -> Unit)?,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        DetailsTopBar(
            title = stringResource(R.string.server_details_title),
            onBack = onBack,
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            ServerIdentityCard(server, if (isActiveServer) runState else ServerRunState.STOPPED,
                setupReady = linuxReady && (!server.software.supportsMods || hasTmlInstalled))
            if (server.software.hostable) {
                ServerHostingActionsCard(
                    showMods = server.software.supportsMods,
                    enabledModsCount = enabledModsCount,
                    isActiveServer = isActiveServer,
                    runState = runState,
                    anotherServerRunning = anotherServerRunning,
                    onStart = onStartServer,
                    onStop = onStopServer,
                    onRestart = onRestartServer,
                    onForceStop = onForceStopServer,
                    onOpenMods = onOpenMods,
                    onOpenConsole = onOpenConsole,
                )
            }
            ReadinessSection(server = server, onOpenInstallations = onOpenInstallations)
            DetailSection(title = stringResource(R.string.configuration_section)) {
                DetailRow(
                    label = stringResource(R.string.field_server_name),
                    value = server.name,
                )
                DetailRow(
                    label = stringResource(R.string.review_software),
                    value = stringResource(server.software.labelRes()),
                )
                DetailRow(
                    label = stringResource(R.string.review_version),
                    value = server.version ?: stringResource(R.string.version_not_selected),
                )
            }
            DetailSection(title = stringResource(R.string.step_world_title)) {
                DetailRow(
                    label = stringResource(R.string.field_world_name),
                    value = server.world.worldName,
                )
                DetailRow(
                    label = stringResource(R.string.world_size_label),
                    value = stringResource(server.world.worldSize.labelRes()),
                )
                DetailRow(
                    label = stringResource(R.string.difficulty_label),
                    value = stringResource(server.world.difficulty.labelRes()),
                )
                DetailRow(
                    label = stringResource(R.string.field_seed_short),
                    value = if (server.world.seed.isEmpty()) {
                        stringResource(R.string.review_random_seed)
                    } else {
                        server.world.seed
                    },
                )
                DetailRow(
                    label = stringResource(R.string.max_players_label),
                    value = server.world.maxPlayers.toString(),
                )
                DetailRow(
                    label = stringResource(R.string.port_label),
                    value = server.world.port.toString(),
                )
                DetailRow(
                    label = stringResource(R.string.public_ip_details_label),
                    value = server.publicIp.takeIf { it.enabled }?.publicEndpoint(server.world.port)
                        ?.let { stringResource(R.string.public_ip_enabled_value, it) }
                        ?: stringResource(R.string.public_ip_disabled),
                )
            }
            if (onOpenSettings != null) {
                Button(
                    onClick = onOpenSettings,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Settings,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Open Full Settings")
                }
                OutlinedButton(
                    onClick = onEdit,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Edit,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Quick Edit Basics")
                }
            } else {
                Button(
                    onClick = onEdit,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Edit,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.edit_server))
                }
            }
            OutlinedButton(
                onClick = onDelete,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = MaterialTheme.colorScheme.error,
                ),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Delete,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.delete_server))
            }
            Spacer(modifier = Modifier.height(4.dp))
        }
    }
}

@Composable
private fun ServerIdentityCard(server: ServerConfig, state: ServerRunState, setupReady: Boolean) {
    val status = when {
        !server.software.hostable -> stringResource(R.string.runtime_unavailable)
        state == ServerRunState.ERROR -> stringResource(R.string.status_error)
        state == ServerRunState.STARTING -> stringResource(R.string.status_starting)
        state == ServerRunState.STOPPING -> stringResource(R.string.status_stopping)
        state == ServerRunState.RUNNING -> stringResource(R.string.status_running)
        else -> stringResource(R.string.card_menu_status_offline)
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.8f)),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    modifier = Modifier.size(width = 90.dp, height = 60.dp),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                ) {
                    CoverArt(rememberCover(server.id), Modifier.fillMaxSize())
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = server.name,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stringResource(server.software.labelRes()),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(when (state) {
                            ServerRunState.RUNNING -> MaterialTheme.colorScheme.primary
                            ServerRunState.ERROR -> MaterialTheme.colorScheme.error
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = status,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            if (!server.software.hostable || (state == ServerRunState.STOPPED && !setupReady)) Text(
                text = if (server.software.hostable) "Check Readiness below for setup and installation details."
                    else stringResource(R.string.runtime_unavailable_profile_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun DetailSection(
    title: String,
    content: @Composable () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                content()
            }
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1.4f),
        )
    }
}

@Composable
private fun DetailsTopBar(
    title: String,
    onBack: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = stringResource(R.string.back),
                tint = MaterialTheme.colorScheme.onSurface,
            )
        }
        ToolHeading(title, R.drawable.pixel_servers, Modifier.weight(1f))
    }
}

@Composable
private fun EditServerScreen(
    server: ServerConfig,
    repository: ServerRepository,
    onCancel: () -> Unit,
    onSaved: (ServerConfig) -> Unit,
    modifier: Modifier = Modifier,
) {
    var name by rememberSaveable(server.id) { mutableStateOf(server.name) }
    var worldName by rememberSaveable(server.id) { mutableStateOf(server.world.worldName) }
    var worldSize by rememberSaveable(server.id) { mutableStateOf(server.world.worldSize) }
    var difficulty by rememberSaveable(server.id) { mutableStateOf(server.world.difficulty) }
    var seed by rememberSaveable(server.id) { mutableStateOf(server.world.seed) }
    var maxPlayersText by rememberSaveable(server.id) {
        mutableStateOf(server.world.maxPlayers.toString())
    }
    var portText by rememberSaveable(server.id) { mutableStateOf(server.world.port.toString()) }
    var showErrors by rememberSaveable { mutableStateOf(false) }
    var isSaving by remember { mutableStateOf(false) }
    var saveFailed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val leave = guardedServerExit(
        dirty = name != server.name || worldName != server.world.worldName ||
            worldSize != server.world.worldSize || difficulty != server.world.difficulty ||
            seed != server.world.seed || maxPlayersText != server.world.maxPlayers.toString() ||
            portText != server.world.port.toString(),
        saving = isSaving,
        onExit = onCancel,
    )

    val nameIssue = ServerConfigValidator.validateName(name)
    val worldNameIssue = ServerConfigValidator.validateWorldName(worldName)
    val seedIssue = ServerConfigValidator.validateSeed(seed)
    val maxPlayers = maxPlayersText.trim().toIntOrNull()
    val maxPlayersIssue = if (maxPlayers == null) {
        ValidationIssue.MAX_PLAYERS_OUT_OF_RANGE
    } else {
        ServerConfigValidator.validateMaxPlayers(maxPlayers)
    }
    // One port: with Public IP on a shared relay it must also be one that relay opens.
    val portIssue = UnifiedPort.issue(portText, server.publicIp)

    fun draftOrNull(): ServerDraft? {
        val players = maxPlayersText.trim().toIntOrNull() ?: return null
        val portNumber = PortInput.parse(portText) ?: return null
        return ServerDraft(
            name = name,
            software = server.software,
            version = server.version,
            worldName = worldName,
            worldSize = worldSize,
            difficulty = difficulty,
            seed = seed,
            maxPlayers = players,
            port = portNumber,
        )
    }

    fun save() {
        val draft = draftOrNull()
        if (draft == null || portIssue != null || ServerConfigValidator.validate(draft).isNotEmpty()) {
            showErrors = true
            return
        }
        isSaving = true
        saveFailed = false
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { repository.updateServer(server.id, draft) }
            }
            isSaving = false
            result.onSuccess { updated -> onSaved(updated) }.onFailure { saveFailed = true }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .imePadding()
            .navigationBarsPadding(),
    ) {
        DetailsTopBar(
            title = stringResource(R.string.edit_server_title),
            onBack = leave,
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            EditSection(title = stringResource(R.string.step_basics_title)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it
                        showErrors = false
                    },
                    label = { Text(stringResource(R.string.field_server_name)) },
                    singleLine = true,
                    isError = showErrors && nameIssue != null,
                    supportingText = if (showErrors && nameIssue != null) {
                        { ValidationMessage(issueMessage(nameIssue)) }
                    } else {
                        {
                            Text(
                                stringResource(
                                    R.string.name_length_hint,
                                    ServerConfigValidator.MAX_NAME_LENGTH,
                                ),
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = stringResource(R.string.software_section),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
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
                                imageVector = server.software.icon(),
                                contentDescription = null,
                                modifier = Modifier.size(22.dp),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(server.software.labelRes()),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = stringResource(R.string.software_read_only_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            EditSection(title = stringResource(R.string.step_world_title)) {
                OutlinedTextField(
                    value = worldName,
                    onValueChange = {
                        worldName = it
                        showErrors = false
                    },
                    label = { Text(stringResource(R.string.field_world_name)) },
                    singleLine = true,
                    isError = showErrors && worldNameIssue != null,
                    supportingText = if (showErrors && worldNameIssue != null) {
                        { ValidationMessage(issueMessage(worldNameIssue)) }
                    } else {
                        null
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = seed,
                    onValueChange = {
                        seed = it
                        showErrors = false
                    },
                    label = { Text(stringResource(R.string.field_seed)) },
                    singleLine = true,
                    isError = showErrors && seedIssue != null,
                    supportingText = if (showErrors && seedIssue != null) {
                        { ValidationMessage(issueMessage(seedIssue)) }
                    } else {
                        null
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = stringResource(R.string.world_size_label),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    WorldSize.entries.forEach { size ->
                        FilterChip(
                            selected = size == worldSize,
                            onClick = {
                                if (!isSaving) worldSize = size
                            },
                            label = { Text(stringResource(size.labelRes())) },
                        )
                    }
                }
                Text(
                    text = stringResource(R.string.difficulty_label),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    WorldDifficulty.entries.chunked(2).forEach { rowItems ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            rowItems.forEach { option ->
                                FilterChip(
                                    selected = option == difficulty,
                                    onClick = {
                                        if (!isSaving) difficulty = option
                                    },
                                    label = { Text(stringResource(option.labelRes())) },
                                )
                            }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = maxPlayersText,
                        onValueChange = {
                            maxPlayersText = it
                            showErrors = false
                        },
                        label = { Text(stringResource(R.string.max_players_label)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        isError = showErrors && maxPlayersIssue != null,
                        supportingText = if (showErrors && maxPlayersIssue != null) {
                            { ValidationMessage(issueMessage(maxPlayersIssue)) }
                        } else {
                            null
                        },
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = portText,
                        onValueChange = {
                            portText = it
                            showErrors = false
                        },
                        label = { Text(stringResource(R.string.port_label)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        isError = showErrors && portIssue != null,
                        supportingText = if (showErrors && portIssue != null) {
                            { ValidationMessage(issueMessage(portIssue)) }
                        } else {
                            null
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            if (saveFailed) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                        )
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
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(
                onClick = leave,
                enabled = !isSaving,
                modifier = Modifier.weight(1f),
            ) {
                Text(stringResource(R.string.cancel))
            }
            Button(
                onClick = { save() },
                enabled = !isSaving,
                modifier = Modifier.weight(1f),
            ) {
                if (isSaving) {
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

@Composable
private fun EditSection(
    title: String,
    content: @Composable () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                content()
            }
        }
    }
}


@Composable
private fun ServerHostingActionsCard(
    showMods: Boolean,
    enabledModsCount: Int,
    isActiveServer: Boolean,
    runState: ServerRunState,
    anotherServerRunning: Boolean,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onRestart: () -> Unit,
    onForceStop: () -> Unit,
    onOpenMods: () -> Unit,
    onOpenConsole: () -> Unit,
) {
    val effectiveState = if (isActiveServer) runState else ServerRunState.STOPPED

    DetailSection(title = stringResource(R.string.server_controls_section)) {
        // Start · Stop · Restart · Force stop in one compact row, enabled by state. Start checks the
        // Linux components and the tModLoader package itself (MainScreen).
        ServerRunButtons(
            state = effectiveState,
            isThisServer = true,
            startEnabled = !anotherServerRunning,
            onStart = onStart,
            onStop = onStop,
            onRestart = onRestart,
            onForceStop = onForceStop,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (showMods) {
                OutlinedButton(
                    onClick = onOpenMods,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Outlined.Extension, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("${stringResource(R.string.action_mods)} ($enabledModsCount)")
                }
            }
            OutlinedButton(
                onClick = onOpenConsole,
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Outlined.Terminal, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.open_console))
            }
        }
    }
}
