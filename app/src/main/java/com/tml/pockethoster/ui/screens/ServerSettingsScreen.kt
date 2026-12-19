package com.tml.pockethoster.ui.screens

import android.app.ActivityManager
import android.content.Context
import androidx.activity.compose.BackHandler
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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.tml.pockethoster.linux.MemoryAllocation
import com.tml.pockethoster.ui.components.GridBackground
import com.tml.pockethoster.ui.model.icon
import com.tml.pockethoster.ui.model.labelRes
import kotlin.math.roundToInt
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

            loadedServer != null -> ServerSettingsForm(
                server = loadedServer,
                repository = repository,
                onSaved = { updated ->
                    onServerUpdated(updated)
                    onBack()
                },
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

@Composable
private fun ServerSettingsForm(
    server: ServerConfig,
    repository: ServerRepository,
    onSaved: (ServerConfig) -> Unit,
    onBack: () -> Unit,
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
    var memoryAutomatic by rememberSaveable(server.id) { mutableStateOf(server.memoryLimitMb == null) }
    var memoryChosenMb by rememberSaveable(server.id) { mutableStateOf(server.memoryLimitMb) }
    var showErrors by rememberSaveable { mutableStateOf(false) }
    var isSaving by remember { mutableStateOf(false) }
    var saveFailed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    BackHandler(enabled = isSaving) {}

    val nameIssue = ServerConfigValidator.validateName(name)
    val worldNameIssue = ServerConfigValidator.validateWorldName(worldName)
    val seedIssue = ServerConfigValidator.validateSeed(seed)
    val maxPlayers = maxPlayersText.trim().toIntOrNull()
    val maxPlayersIssue = maxPlayers?.let(ServerConfigValidator::validateMaxPlayers)
        ?: ValidationIssue.MAX_PLAYERS_OUT_OF_RANGE
    val port = portText.trim().toIntOrNull()
    val portIssue = port?.let(ServerConfigValidator::validatePort)
        ?: ValidationIssue.PORT_OUT_OF_RANGE

    fun draftOrNull(): ServerDraft? {
        val players = maxPlayersText.trim().toIntOrNull() ?: return null
        val portNumber = portText.trim().toIntOrNull() ?: return null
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
        if (draft == null || ServerConfigValidator.validate(draft).isNotEmpty()) {
            showErrors = true
            return
        }
        isSaving = true
        saveFailed = false
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    repository.updateServer(server.id, draft)
                    repository.setMemoryLimit(server.id, if (memoryAutomatic) null else memoryChosenMb)
                }
            }
            isSaving = false
            result.onSuccess { updated -> onSaved(updated) }.onFailure { saveFailed = true }
        }
    }

    Column(
        modifier = modifier
            .statusBarsPadding()
            .imePadding()
            .navigationBarsPadding(),
    ) {
        SettingsTopBar(
            title = stringResource(R.string.server_settings_title),
            onBack = onBack,
            backEnabled = !isSaving,
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            SettingsSection(
                title = stringResource(R.string.settings_section_general),
                icon = Icons.Outlined.Settings,
            ) {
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
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
                )
                ReadOnlySettingRow(
                    icon = server.software.icon(),
                    label = stringResource(R.string.software_section),
                    value = stringResource(server.software.labelRes()),
                    hint = stringResource(R.string.software_read_only_hint),
                )
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
                )
                ReadOnlySettingRow(
                    icon = Icons.Outlined.Info,
                    label = stringResource(R.string.version_setting_label),
                    value = server.version ?: stringResource(R.string.version_not_selected),
                    hint = stringResource(R.string.version_read_only_hint),
                )
            }
            SettingsSection(
                title = stringResource(R.string.settings_section_world),
                icon = Icons.Outlined.Public,
            ) {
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
                Text(
                    text = stringResource(R.string.world_size_label),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                SettingsChoiceGroup(
                    options = WorldSize.entries,
                    selected = worldSize,
                    labelRes = { it.labelRes() },
                    onSelected = {
                        if (!isSaving) worldSize = it
                    },
                    enabled = !isSaving,
                )
                Text(
                    text = stringResource(R.string.difficulty_label),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                SettingsChoiceGroup(
                    options = WorldDifficulty.entries,
                    selected = difficulty,
                    labelRes = { it.labelRes() },
                    onSelected = {
                        if (!isSaving) difficulty = it
                    },
                    enabled = !isSaving,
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
            }
            SettingsSection(
                title = stringResource(R.string.settings_section_network),
                icon = Icons.Outlined.Dns,
            ) {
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
                    modifier = Modifier.fillMaxWidth(),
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
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            SettingsSection(
                title = stringResource(R.string.ram_allocation_title),
                icon = Icons.Outlined.Memory,
            ) {
                RamAllocationSetting(
                    automatic = memoryAutomatic,
                    chosenMb = memoryChosenMb,
                    enabled = !isSaving,
                    onAutomaticChange = { memoryAutomatic = it },
                    onChosenChange = { memoryChosenMb = it },
                )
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
            Spacer(modifier = Modifier.height(4.dp))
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
                onClick = onBack,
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

/** The phone's RAM as Android reports it now (ActivityManager.MemoryInfo). */
private data class PhoneRam(val totalBytes: Long, val availableBytes: Long)

private fun readPhoneRam(context: Context): PhoneRam? = runCatching {
    val info = ActivityManager.MemoryInfo()
    context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(info)
    PhoneRam(info.totalMem, info.availMem).takeIf { it.totalBytes > 0 }
}.getOrNull()

/**
 * RAM allocation for this server's .NET runtime (its GC heap limit): automatic (half the phone's
 * RAM, 768 MB–4 GB) or a chosen value from 512 MB to 16 GB. The phone's RAM is read when the
 * screen opens; values above ~70 % of it, and above all of it, are allowed but warned about.
 */
@Composable
private fun RamAllocationSetting(
    automatic: Boolean,
    chosenMb: Int?,
    enabled: Boolean,
    onAutomaticChange: (Boolean) -> Unit,
    onChosenChange: (Int) -> Unit,
) {
    val context = LocalContext.current
    var phone by remember { mutableStateOf<PhoneRam?>(null) }
    LaunchedEffect(Unit) { phone = withContext(Dispatchers.IO) { readPhoneRam(context) } }
    val total = phone?.totalBytes
    val autoMb = MemoryAllocation.automaticMb(total)
    val shownMb = if (automatic) autoMb else MemoryAllocation.clamp(chosenMb ?: autoMb)
    val options = MemoryAllocation.options

    Text(
        text = phone?.let {
            stringResource(R.string.ram_phone_line, MemoryAllocation.gb(it.totalBytes, 1), MemoryAllocation.gb(it.availableBytes, 1))
        } ?: stringResource(R.string.ram_phone_unknown),
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
    )
    Text(
        text = MemoryAllocation.label(shownMb),
        style = MaterialTheme.typography.headlineMedium,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.ram_automatic_label),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = stringResource(R.string.ram_automatic_hint, MemoryAllocation.label(autoMb)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = automatic,
            enabled = enabled,
            onCheckedChange = { on ->
                onAutomaticChange(on)
                if (!on && chosenMb == null) onChosenChange(autoMb)
            },
        )
    }
    Slider(
        value = MemoryAllocation.indexOf(shownMb).toFloat(),
        onValueChange = { pos ->
            val i = pos.roundToInt().coerceIn(0, options.lastIndex)
            onChosenChange(options[i])
        },
        valueRange = 0f..options.lastIndex.toFloat(),
        steps = (options.size - 2).coerceAtLeast(0),
        enabled = enabled && !automatic,
        modifier = Modifier.fillMaxWidth(),
    )
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = MemoryAllocation.label(MemoryAllocation.MIN_MB),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = MemoryAllocation.label(MemoryAllocation.MAX_MB),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    when (MemoryAllocation.warning(shownMb, total)) {
        MemoryAllocation.Warning.HIGH -> Text(
            text = stringResource(R.string.ram_warning_high),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.tertiary,
        )
        MemoryAllocation.Warning.ABOVE_DEVICE -> Text(
            text = stringResource(R.string.ram_warning_above_device),
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.error,
        )
        MemoryAllocation.Warning.NONE -> Unit
    }
    Text(
        text = stringResource(R.string.ram_allocation_hint),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun SettingsSection(
    title: String,
    icon: ImageVector,
    content: @Composable () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                content()
            }
        }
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
