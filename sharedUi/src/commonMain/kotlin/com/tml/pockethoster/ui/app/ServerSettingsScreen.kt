@file:OptIn(kotlin.time.ExperimentalTime::class)

package com.tml.pockethoster.ui.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Casino
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lan
import androidx.compose.material.icons.outlined.Landscape
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.WarningAmber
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.tml.pockethoster.domain.FreeFrpRelay
import com.tml.pockethoster.domain.PortInput
import com.tml.pockethoster.domain.PublicIpConfig
import com.tml.pockethoster.domain.PublicIpPorts
import com.tml.pockethoster.domain.ServerAutomationConfig
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.domain.ServerConfigValidator
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.domain.UnifiedPort
import com.tml.pockethoster.domain.ValidationIssue
import com.tml.pockethoster.domain.WorldDifficulty
import com.tml.pockethoster.domain.WorldSize
import com.tml.pockethoster.service.ServerRunState
import com.tml.pockethoster.storage.ServerStorageLayout
import com.tml.pockethoster.ui.components.ServerConfigEditor
import com.tml.pockethoster.ui.components.ServerInitialsTile
import com.tml.pockethoster.ui.model.ServerSettingsLayout
import com.tml.pockethoster.ui.model.SettingsGroup
import com.tml.pockethoster.ui.model.SettingsRow
import com.tml.pockethoster.ui.navigation.MainTab
import com.tml.pockethoster.ui.res.*
import org.jetbrains.compose.resources.stringResource

/**
 * Server settings, page for page like Android's: an overview (header with stats, Game and Server
 * groups, Advanced) and one page per row. Each page saves through [AppState.updateServer]; what a
 * page changes applies on the server's next start. Shown full screen over Home.
 */
@Composable
internal fun ServerSettingsScreen(server: ServerConfig, state: AppState, runState: ServerRunState, onClose: () -> Unit) {
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false),
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Box(
                modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).imePadding(),
                contentAlignment = Alignment.TopCenter,
            ) {
                val wide = LocalIsWideLayout.current
                ServerSettingsPages(server, state, runState, onClose, Modifier.widthIn(max = if (wide) 960.dp else 680.dp).fillMaxSize())
            }
        }
    }
}

private val DangerRed = Color(0xFFE5484D)

private enum class SettingsPage { SERVER, GAMEPLAY, WORLD, MODS, SOFTWARE, PERFORMANCE, NETWORK, SERVER_CONFIG }

private fun SettingsRow.page(): SettingsPage = when (this) {
    SettingsRow.GAMEPLAY -> SettingsPage.GAMEPLAY
    SettingsRow.WORLD -> SettingsPage.WORLD
    SettingsRow.MODS -> SettingsPage.MODS
    SettingsRow.SOFTWARE -> SettingsPage.SOFTWARE
    SettingsRow.PERFORMANCE -> SettingsPage.PERFORMANCE
    SettingsRow.NETWORK -> SettingsPage.NETWORK
}

private fun SettingsRow.title(): String = when (this) {
    SettingsRow.GAMEPLAY -> "Gameplay"
    SettingsRow.WORLD -> "World"
    SettingsRow.MODS -> "Mods"
    SettingsRow.SOFTWARE -> "Software"
    SettingsRow.PERFORMANCE -> "Performance"
    SettingsRow.NETWORK -> "Network"
}

private fun SettingsRow.icon(): ImageVector = when (this) {
    SettingsRow.GAMEPLAY -> Icons.Outlined.SportsEsports
    SettingsRow.WORLD -> Icons.Outlined.Landscape
    SettingsRow.MODS -> Icons.Outlined.Extension
    SettingsRow.SOFTWARE -> Icons.Outlined.Dns
    SettingsRow.PERFORMANCE -> Icons.Outlined.Bolt
    SettingsRow.NETWORK -> Icons.Outlined.Lan
}

private fun SettingsGroup.title(): String = when (this) {
    SettingsGroup.GAME -> "GAME"
    SettingsGroup.SERVER -> "SERVER"
}

private val ModsPath = listOf(ServerStorageLayout.SAVE_DATA_DIR_NAME, ServerStorageLayout.MODS_DIR_NAME)

/** (.tmod files in the server's Mods folder, names listed in its enabled.json). */
private fun modCounts(state: AppState, server: ServerConfig): Pair<Int, Int> {
    if (!server.software.supportsMods) return 0 to 0
    val installed = state.platform.listServerFolder(server.id, ModsPath).count { !it.isDirectory && it.name.endsWith(".tmod") }
    val enabled = when (val r = state.platform.readTextFile(server.id, ModsPath + "enabled.json")) {
        is TextFileResult.Text -> Regex("\"([^\"]+)\"").findAll(r.text).count()
        else -> 0
    }
    return installed to enabled
}

private fun ramLabel(server: ServerConfig): String = memoryLabel(server.memoryLimitMb ?: DEFAULT_MEMORY_MB)

private fun softwareLabel(server: ServerConfig): String =
    if (server.software == ServerSoftware.TMODLOADER) "tModLoader" else "Terraria ${server.version ?: ""}".trim()

@Composable
private fun ServerSettingsPages(
    server: ServerConfig,
    state: AppState,
    runState: ServerRunState,
    onClose: () -> Unit,
    modifier: Modifier,
) {
    var page by remember(server.id) { mutableStateOf<SettingsPage?>(null) }
    val running = runState != ServerRunState.STOPPED && runState != ServerRunState.ERROR
    val back = { page = null }

    /** Saves [updated]; true when it was saved (the page then closes). */
    fun save(updated: ServerConfig): Boolean {
        val ok = state.updateServer(updated)
        if (ok) page = null
        return ok
    }

    when (page) {
        null -> SettingsOverview(server, state, runState, onOpen = { page = it }, onClose = onClose, modifier = modifier)
        SettingsPage.SERVER -> NamePage(server, ::save, back, modifier)
        SettingsPage.GAMEPLAY -> GameplayPage(server, state, running, ::save, back, modifier)
        SettingsPage.WORLD -> WorldPage(server, ::save, back, modifier)
        SettingsPage.MODS -> ModsPage(server, state, onOpenFiles = {
            state.filesServerId = server.id
            state.filesPath = ModsPath
            state.selectedTab = MainTab.Files
            onClose()
        }, back, modifier)
        SettingsPage.SOFTWARE -> SoftwarePage(server, state, back, modifier)
        SettingsPage.PERFORMANCE -> PerformancePage(server, state, ::save, back, modifier)
        SettingsPage.NETWORK -> NetworkPage(server, state, ::save, back, modifier)
        SettingsPage.SERVER_CONFIG -> Column(modifier = modifier) {
            SettingsTopBar("Server config", back)
            var saveError by remember(server.id) { mutableStateOf<String?>(null) }
            ServerConfigEditor(
                server = server,
                serverRunning = running,
                saving = false,
                saveError = saveError,
                onSave = { updated ->
                    saveError = if (state.updateServer(updated)) null else "Could not save. Your changes are still here; try Save again."
                },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun SettingsOverview(
    server: ServerConfig,
    state: AppState,
    runState: ServerRunState,
    onOpen: (SettingsPage) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier,
) {
    val counts = remember(server, state.filesRevision) { modCounts(state, server) }
    val stopped = runState == ServerRunState.STOPPED || runState == ServerRunState.ERROR
    Column(modifier = modifier) {
        SettingsTopBar("Server settings", onClose)
        Column(
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            ServerHeaderCard(server, onClick = { onOpen(SettingsPage.SERVER) })
            val coverStore = LocalWorldCoverStore.current
            if (coverStore != null) {
                @Suppress("UNUSED_VARIABLE")
                val rev = coverStore.revision
                WorldCoverSettingRow(
                    cover = WorldCoverId.fromKey(coverStore.getCoverKey(server.id)),
                    onSelect = { coverStore.setCoverKey(server.id, it.key) },
                )
            }
            val syncBadge = state.syncBadges[server.id]
            if (syncBadge != null) {
                SettingsSectionCard("CLOUD SYNC") {
                    SettingsNavRow(
                        icon = Icons.Outlined.Public,
                        title = "Shared · ${syncBadge.groupName}",
                        summary = syncBadge.hostedByOtherUsername?.let { "Currently hosted by $it" }
                            ?: "Auto-sync interval: ${if (syncBadge.syncIntervalMinutes == 0) "On stop only" else "Every ${syncBadge.syncIntervalMinutes} min"}",
                    ) {
                        onClose()
                        state.showCloudSync = true
                    }
                }
            }
            ServerSettingsLayout.sections(server.software).forEach { section ->
                SettingsSectionCard(section.group.title()) {
                    section.rows.forEachIndexed { index, row ->
                        if (index > 0) RowDivider()
                        SettingsNavRow(row.icon(), row.title(), rowSummary(row, server, counts)) { onOpen(row.page()) }
                    }
                }
            }
            SettingsSectionCard("ADVANCED") {
                val custom = server.customConfig.size
                SettingsNavRow(
                    Icons.Outlined.Description,
                    "Server config (serverconfig.txt)",
                    when (custom) {
                        0 -> "Language, Journey powers, priority and more"
                        1 -> "1 custom parameter"
                        else -> "$custom custom parameters"
                    },
                ) { onOpen(SettingsPage.SERVER_CONFIG) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = {
                        onClose()
                        state.deleteServerId = server.id
                    },
                    enabled = stopped,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = DangerRed),
                    modifier = Modifier.weight(1f),
                ) { Text(stringResource(Res.string.delete_server)) }
                Button(
                    onClick = {
                        onClose()
                        state.consoleServerId = server.id
                    },
                    modifier = Modifier.weight(1f),
                ) { Text(stringResource(Res.string.platform_open_console)) }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun rowSummary(row: SettingsRow, server: ServerConfig, counts: Pair<Int, Int>): String = when (row) {
    SettingsRow.GAMEPLAY -> stringResource(server.world.difficulty.label())
    SettingsRow.WORLD -> stringResource(server.world.worldSize.label()) + " · " +
        if (server.world.seed.isBlank()) "random seed" else "seed ${server.world.seed}"
    SettingsRow.MODS -> "${counts.first} installed · ${counts.second} enabled"
    SettingsRow.SOFTWARE -> softwareLabel(server)
    SettingsRow.PERFORMANCE -> "RAM ${ramLabel(server)}" +
        if (server.automation.autoRestartOnCrash) " · watchdog on" else ""
    SettingsRow.NETWORK -> {
        val pw = if (server.password.isEmpty()) "no password" else "password on"
        val endpoint = server.publicIp.takeIf { it.enabled }?.publicEndpoint(server.world.port)
        if (endpoint != null) "Public $endpoint · $pw" else "Port ${server.world.port} · ${server.world.maxPlayers} players · $pw"
    }
}

@Composable
private fun ServerHeaderCard(server: ServerConfig, onClick: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ServerInitialsTile(server.name, size = 48)
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(server.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(softwareLabel(server), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, maxLines = 1)
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Rename", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
            Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                HeaderStat("VERSION", if (server.software == ServerSoftware.TMODLOADER) "Latest" else server.version ?: "—", Modifier.weight(1f))
                VerticalDivider(modifier = Modifier.fillMaxHeight(), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                HeaderStat("RAM", ramLabel(server), Modifier.weight(1f))
                VerticalDivider(modifier = Modifier.fillMaxHeight(), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                HeaderStat("MAX PLAYERS", server.world.maxPlayers.toString(), Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun HeaderStat(label: String, value: String, modifier: Modifier) {
    Column(modifier = modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, letterSpacing = 1.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun SettingsSectionCard(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            title,
            style = MaterialTheme.typography.labelMedium,
            letterSpacing = 1.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp),
        )
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) { Column { content() } }
    }
}

@Composable
private fun RowDivider() {
    HorizontalDivider(modifier = Modifier.padding(start = 64.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
}

@Composable
private fun SettingsNavRow(icon: ImageVector, title: String, summary: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(modifier = Modifier.size(38.dp), shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)) {
            Box(contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
            Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SettingsTopBar(title: String, onBack: () -> Unit) {
    Row(modifier = Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(Res.string.back))
        }
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A page: back arrow and title, its settings in one card, and Cancel / Save at the bottom when it edits. */
@Composable
private fun SettingsSubPage(
    title: String,
    onBack: () -> Unit,
    saveFailed: Boolean,
    onSave: (() -> Unit)?,
    modifier: Modifier,
    extra: @Composable () -> Unit = {},
    content: @Composable () -> Unit,
) {
    Column(modifier = modifier) {
        SettingsTopBar(title, onBack)
        Column(
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) { content() }
            }
            extra()
            if (saveFailed) {
                Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.errorContainer) {
                    Row(modifier = Modifier.padding(14.dp)) {
                        Icon(Icons.Outlined.ErrorOutline, null, tint = MaterialTheme.colorScheme.onErrorContainer)
                        Spacer(Modifier.width(10.dp))
                        Text("Could not save. Your changes are still here; try Save again.", color = MaterialTheme.colorScheme.onErrorContainer)
                    }
                }
            }
        }
        if (onSave != null) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = onBack, modifier = Modifier.weight(1f)) { Text(stringResource(Res.string.cancel)) }
                Button(onClick = onSave, modifier = Modifier.weight(1f)) { Text(stringResource(Res.string.save_changes)) }
            }
        }
    }
}

@Composable
private fun NextStartHint() {
    Text("Changes apply the next time the server starts.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun FieldError(text: String) {
    Text(text, color = MaterialTheme.colorScheme.error)
}

@Composable
private fun PageHeading(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun <T> ChoiceGroup(options: List<T>, selected: T, label: @Composable (T) -> String, onSelected: (T) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        options.chunked(2).forEach { rowOptions ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                rowOptions.forEach { option ->
                    FilterChip(selected = option == selected, onClick = { onSelected(option) }, label = { Text(label(option)) }, modifier = Modifier.weight(1f))
                }
                if (rowOptions.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun NamePage(server: ServerConfig, save: (ServerConfig) -> Boolean, onBack: () -> Unit, modifier: Modifier) {
    var name by remember(server.id) { mutableStateOf(server.name) }
    var showErrors by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val issue = ServerConfigValidator.validateName(name)
    SettingsSubPage("Server", onBack, failed, onSave = {
        if (issue != null) showErrors = true else failed = !save(server.copy(name = name.trim()))
    }, modifier) {
        OutlinedTextField(
            value = name,
            onValueChange = { name = it; showErrors = false },
            label = { Text(stringResource(Res.string.field_server_name)) },
            singleLine = true,
            isError = showErrors && issue != null,
            supportingText = {
                if (showErrors && issue != null) FieldError(issueMessage(issue))
                else Text("Up to ${ServerConfigValidator.MAX_NAME_LENGTH} characters.")
            },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun GameplayPage(server: ServerConfig, state: AppState, running: Boolean, save: (ServerConfig) -> Boolean, onBack: () -> Unit, modifier: Modifier) {
    var difficulty by remember(server.id) { mutableStateOf(server.world.difficulty) }
    var failed by remember { mutableStateOf(false) }
    SettingsSubPage(
        "Gameplay",
        onBack,
        failed,
        onSave = { failed = !save(server.copy(world = server.world.copy(difficulty = difficulty))) },
        modifier,
        extra = { if (state.platform.worldSnapshotsSupported) WorldSnapshotsSection(server, state, running) },
    ) {
        PageHeading(stringResource(Res.string.difficulty_label))
        ChoiceGroup(WorldDifficulty.entries, difficulty, { stringResource(it.label()) }) { difficulty = it }
        Text(
            "Difficulty is set when the world is generated; an existing world keeps its own.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        NextStartHint()
    }
}

/** World backups: back up now, restore (server stopped) and delete; pre-start backups are listed too. */
@Composable
private fun WorldSnapshotsSection(server: ServerConfig, state: AppState, running: Boolean) {
    var tick by remember { mutableIntStateOf(0) }
    val snapshots = remember(server, tick, state.filesRevision) { state.platform.listWorldSnapshots(server) }
    var message by remember { mutableStateOf<String?>(null) }
    var restoreTarget by remember { mutableStateOf<WorldSnapshotInfo?>(null) }
    var now by remember { mutableStateOf(nowMs()) }
    LaunchedEffect(tick) { now = nowMs() }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Backup, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    PageHeading("World backups")
                    Text(
                        "Copies of this world's files. Pre-start backups keep the newest $AUTO_SNAPSHOTS_KEPT. Shown in Files under WorldBackups.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            OutlinedButton(
                onClick = {
                    if (running) state.send("save")
                    message = state.platform.createWorldSnapshot(server, automatic = false) ?: "Backup saved."
                    tick++
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Outlined.Backup, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Back up world now")
            }
            if (running) {
                Text(
                    "The server is running: it saves first, but the newest minute may be missing. Restore needs the server stopped.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
            if (snapshots.isEmpty()) {
                Text("No backups yet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            snapshots.forEach { snap ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(ago(now - snap.createdAtMs), fontWeight = FontWeight.SemiBold)
                        Text(
                            "${if (snap.automatic) "Pre-start" else "Manual"} · ${sizeLabel(snap.sizeBytes)} · ${snap.fileCount} file(s)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = { restoreTarget = snap }, enabled = !running) {
                        Icon(Icons.Outlined.Restore, contentDescription = "Restore")
                    }
                    IconButton(onClick = {
                        message = state.platform.deleteWorldSnapshot(server, snap.id) ?: "Backup deleted."
                        tick++
                    }) {
                        Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete", tint = DangerRed)
                    }
                }
            }
        }
    }

    restoreTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { restoreTarget = null },
            title = { Text("Restore this backup?") },
            text = { Text("The world from ${ago(now - target.createdAtMs)} replaces the current one. The current world is backed up first, so you can undo this.") },
            confirmButton = {
                Button(onClick = {
                    message = state.platform.restoreWorldSnapshot(server, target.id) ?: "World restored."
                    restoreTarget = null
                    tick++
                }) { Text("Restore") }
            },
            dismissButton = { TextButton(onClick = { restoreTarget = null }) { Text(stringResource(Res.string.cancel)) } },
        )
    }
}

private fun nowMs(): Long = kotlin.time.Clock.System.now().toEpochMilliseconds()

private fun ago(ms: Long): String {
    val min = (ms / 60_000).coerceAtLeast(0)
    return when {
        min < 1 -> "Just now"
        min < 60 -> "$min min ago"
        min < 24 * 60 -> "${min / 60} h ${min % 60} min ago"
        else -> "${min / (24 * 60)} day(s) ago"
    }
}

@Composable
private fun WorldPage(server: ServerConfig, save: (ServerConfig) -> Boolean, onBack: () -> Unit, modifier: Modifier) {
    var worldName by remember(server.id) { mutableStateOf(server.world.worldName) }
    var worldSize by remember(server.id) { mutableStateOf(server.world.worldSize) }
    var seed by remember(server.id) { mutableStateOf(server.world.seed) }
    var showErrors by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val nameIssue = ServerConfigValidator.validateWorldName(worldName)
    val seedIssue = ServerConfigValidator.validateSeed(seed)
    SettingsSubPage("World", onBack, failed, onSave = {
        if (nameIssue != null || seedIssue != null) {
            showErrors = true
        } else {
            failed = !save(server.copy(world = server.world.copy(worldName = worldName.trim(), worldSize = worldSize, seed = seed.trim())))
        }
    }, modifier) {
        OutlinedTextField(
            value = worldName,
            onValueChange = { worldName = it; showErrors = false },
            label = { Text(stringResource(Res.string.field_world_name)) },
            singleLine = true,
            isError = showErrors && nameIssue != null,
            supportingText = {
                if (showErrors && nameIssue != null) FieldError(issueMessage(nameIssue))
                else Text("A new name starts a new world; the old world file stays in Files.")
            },
            modifier = Modifier.fillMaxWidth(),
        )
        PageHeading(stringResource(Res.string.world_size_label))
        ChoiceGroup(WorldSize.entries, worldSize, { stringResource(it.label()) }) { worldSize = it }
        OutlinedTextField(
            value = seed,
            onValueChange = { seed = it; showErrors = false },
            label = { Text(stringResource(Res.string.field_seed)) },
            singleLine = true,
            isError = showErrors && seedIssue != null,
            supportingText = {
                if (showErrors && seedIssue != null) FieldError(issueMessage(seedIssue))
                else Text("Empty for a random seed. Size and seed only apply when a world is generated.")
            },
            modifier = Modifier.fillMaxWidth(),
        )
        NextStartHint()
    }
}

@Composable
private fun ModsPage(server: ServerConfig, state: AppState, onOpenFiles: () -> Unit, onBack: () -> Unit, modifier: Modifier) {
    val counts = remember(server, state.filesRevision) { modCounts(state, server) }
    SettingsSubPage("Mods", onBack, saveFailed = false, onSave = null, modifier = modifier) {
        Text(
            "${counts.first} installed · ${counts.second} enabled",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            "Mods are .tmod files in this server's Mods folder, and enabled.json lists the enabled ones. Add them with Files " +
                "(Import) or the Files app. On iPhone tModLoader runs without JIT: mods that need IL edits or native detours " +
                "are skipped, and the console lists them.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(onClick = onOpenFiles, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Outlined.Folder, null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Open the Mods folder")
        }
    }
}

@Composable
private fun SoftwarePage(server: ServerConfig, state: AppState, onBack: () -> Unit, modifier: Modifier) {
    val isTml = server.software == ServerSoftware.TMODLOADER
    SettingsSubPage("Software", onBack, saveFailed = false, onSave = null, modifier = modifier) {
        ReadOnlyRow(Icons.Outlined.Extension, stringResource(Res.string.software_section), if (isTml) "tModLoader" else "Terraria (vanilla)", stringResource(Res.string.software_read_only_hint))
        ReadOnlyRow(
            Icons.Outlined.Info,
            stringResource(Res.string.version_setting_label),
            if (isTml) "Latest installed tModLoader" else server.version ?: stringResource(Res.string.version_not_selected),
            stringResource(Res.string.version_read_only_hint),
        )
        val installed = state.isInstalled(installKey(server))
        ReadOnlyRow(
            if (installed) Icons.Outlined.CheckCircle else Icons.Outlined.ErrorOutline,
            "Installed",
            if (installed) "Yes" else "Not yet",
            if (installed) "Reinstall from Settings › Installations." else "Install it from Settings › Installations before starting.",
        )
        ReadOnlyRow(
            Icons.Outlined.Memory,
            "Runtime",
            if (isTml) (if (state.platform.singleSessionTml) ".NET ${ServerSettingsLayout.dotnetMajor(server.dotnetRuntime)} on Mono, no JIT" else "Native .NET 8 (Adaptive GC)") else (if (state.platform.singleSessionTml) "Mono, inside the app" else "Native dedicated binary"),
            "Runs inside the app on ${state.platform.displayName}; nothing else to install.",
        )
        val singleSession = isTml && state.platform.singleSessionTml
        ReadOnlyRow(Icons.Outlined.Terminal, "Started", if (singleSession) "Once per app session" else "Any number of times", if (singleSession) "To start tModLoader again, close the app fully and reopen it." else "Runs in its own native OS process.")
        if (!installed) {
            OutlinedButton(onClick = { installKey(server)?.let { state.install(it) } }, enabled = installKey(server) !in state.installing, modifier = Modifier.fillMaxWidth()) {
                Text(if (installKey(server) in state.installing) "Installing…" else "Install now")
            }
        }
    }
}

@Composable
private fun ReadOnlyRow(icon: ImageVector, label: String, value: String, hint: String) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Surface(modifier = Modifier.size(40.dp), shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)) {
            Box(contentAlignment = Alignment.Center) { Icon(icon, null, modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary) }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            if (hint.isNotEmpty()) Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun PerformancePage(server: ServerConfig, state: AppState, save: (ServerConfig) -> Boolean, onBack: () -> Unit, modifier: Modifier) {
    val isTml = server.software == ServerSoftware.TMODLOADER
    val singleSession = isTml && state.platform.singleSessionTml
    var memory by remember(server.id) { mutableStateOf((server.memoryLimitMb ?: DEFAULT_MEMORY_MB).toFloat()) }
    var autoRestart by remember(server.id) { mutableStateOf(server.automation.autoRestartOnCrash) }
    var autoSnapshot by remember(server.id) { mutableStateOf(server.automation.autoSnapshotOnStart) }
    var worldGenRestart by remember(server.id) { mutableStateOf(server.automation.restartAfterFirstWorldGen) }
    var antiCheat by remember(server.id) { mutableStateOf(server.automation.antiCheat) }
    var autoSave by remember(server.id) { mutableStateOf(ServerAutomationConfig.normalizeAutoSaveMinutes(server.automation.autoSaveIntervalMinutes)) }
    var failed by remember { mutableStateOf(false) }
    SettingsSubPage("Performance", onBack, failed, onSave = {
        failed = !save(
            server.copy(
                memoryLimitMb = if (state.platform.memoryAllocationSupported) snapMemory(memory, state.platform.maxMemoryMb) else server.memoryLimitMb,
                automation = server.automation.copy(
                    autoRestartOnCrash = autoRestart,
                    autoSaveIntervalMinutes = autoSave,
                    autoSnapshotOnStart = autoSnapshot,
                    restartAfterFirstWorldGen = worldGenRestart,
                    antiCheat = antiCheat,
                ),
            ),
        )
    }, modifier) {
        if (state.platform.memoryAllocationSupported) {
            PageHeading("RAM allocation")
            MemorySlider(value = memory, onChange = { memory = it }, maxMemoryMb = state.platform.maxMemoryMb, singleSessionTml = state.platform.singleSessionTml)
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
        }
        PageHeading("Reliability & Automation")
        ToggleRow(
            "Auto-restart on crash (Watchdog)",
            if (singleSession) "Restarts after unexpected crashes (max 3 per 10 min). On iPhone tModLoader starts once per app session, so a crash needs the app reopened." else "Restarts after unexpected crashes (max 3 restarts per 10 min to prevent loops).",
            autoRestart,
        ) { autoRestart = it }
        if (state.platform.worldSnapshotsSupported) {
            ToggleRow("Pre-start world backup", "Backs up the world files before each start (keeps the newest $AUTO_SNAPSHOTS_KEPT).", autoSnapshot) { autoSnapshot = it }
        }
        ToggleRow(
            "Clean restart after first WorldGen",
            if (singleSession) "Not available for tModLoader on iPhone: it can start only once per app session." else "When a brand-new world is generated, saves and restarts once right after generation to release its peak RAM.",
            worldGenRestart && !singleSession,
            enabled = !singleSession,
        ) { worldGenRestart = it }
        ToggleRow(
            "Anti-cheat",
            "Terraria's built-in cheat checks. Can kick players for \"Projectile spam\" with heavy mods like Fargo's Souls.",
            antiCheat,
        ) { antiCheat = it }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Periodic auto-save", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            Text("Sends save to the console automatically while running.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ServerAutomationConfig.AUTO_SAVE_OPTIONS.forEach { mins ->
                    FilterChip(selected = autoSave == mins, onClick = { autoSave = mins }, label = { Text(if (mins == 0) "Off" else "${mins}m") })
                }
            }
        }
        NextStartHint()
    }
}

@Composable
private fun ToggleRow(title: String, subtitle: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

@Composable
private fun NetworkPage(server: ServerConfig, state: AppState, save: (ServerConfig) -> Boolean, onBack: () -> Unit, modifier: Modifier) {
    val publicIpAvailable = state.platform.publicIpSupported
    var maxPlayersText by remember(server.id) { mutableStateOf(server.world.maxPlayers.toString()) }
    var portText by remember(server.id) { mutableStateOf(server.world.port.toString()) }
    var password by remember(server.id) { mutableStateOf(server.password) }
    var motd by remember(server.id) { mutableStateOf(server.motd) }
    var passwordVisible by remember { mutableStateOf(false) }
    var publicIpEnabled by remember(server.id) { mutableStateOf(server.publicIp.enabled && publicIpAvailable) }
    var showErrors by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var probe by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }

    val maxPlayers = PortInput.parse(maxPlayersText)
    val maxPlayersIssue = if (maxPlayers == null) ValidationIssue.MAX_PLAYERS_OUT_OF_RANGE else ServerConfigValidator.validateMaxPlayers(maxPlayers)
    val passwordIssue = ServerConfigValidator.validatePassword(password)
    val motdIssue = ServerConfigValidator.validateMotd(motd.trim())
    val draftPublicIp = PublicIpConfig(enabled = publicIpEnabled)
    val port = PortInput.parse(portText)
    val portIssue = UnifiedPort.issue(portText, draftPublicIp)
    val range = UnifiedPort.allowedRange(draftPublicIp)
    val endpoint = if (publicIpEnabled && port != null && portIssue == null) draftPublicIp.publicEndpoint(port) else null

    SettingsSubPage("Network", onBack, failed, onSave = {
        if (maxPlayers == null || port == null || maxPlayersIssue != null || portIssue != null || passwordIssue != null || motdIssue != null) {
            showErrors = true
        } else {
            failed = !save(
                server.copy(
                    world = server.world.copy(maxPlayers = maxPlayers, port = port),
                    password = password,
                    motd = motd.trim(),
                    publicIp = publicIpConfig(publicIpEnabled, port),
                ),
            )
        }
    }, modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Public, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                PageHeading("Public IP")
                Text(
                    if (publicIpAvailable) "Friends on other networks join through the ${FreeFrpRelay.LABEL} relay."
                    else "Not available in this build (the relay client is missing).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = publicIpEnabled,
                enabled = publicIpAvailable,
                onCheckedChange = { on ->
                    publicIpEnabled = on
                    showErrors = false
                    if (on) {
                        val fitted = UnifiedPort.fit(PortInput.parse(portText), PublicIpConfig(enabled = true))
                        portText = fitted.toString()
                    }
                },
            )
        }
        if (publicIpEnabled) {
            Text(
                "Relay: ${FreeFrpRelay.LABEL} (${FreeFrpRelay.HOST}:${FreeFrpRelay.CONTROL_PORT}). The relay client runs inside the app.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        OutlinedTextField(
            value = portText,
            onValueChange = { portText = it; showErrors = false },
            label = { Text(stringResource(Res.string.port_label)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            trailingIcon = if (publicIpEnabled) {
                {
                    IconButton(onClick = { portText = PublicIpPorts.pickNonRoundPort(FreeFrpRelay.PORT_RANGE).toString(); showErrors = false }) {
                        Icon(Icons.Outlined.Casino, contentDescription = "Random port")
                    }
                }
            } else null,
            isError = showErrors && portIssue != null,
            supportingText = {
                when {
                    showErrors && portIssue == ValidationIssue.FRP_PORT_OUTSIDE_RELAY_RANGE ->
                        FieldError("With Public IP on, use a port from ${range.first} to ${range.last}.")
                    showErrors && portIssue != null -> FieldError(issueMessage(portIssue))
                    publicIpEnabled -> Text("Players and the relay use this one port (${range.first}–${range.last}).")
                    else -> Text("Players on the same Wi-Fi join on this port.")
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
        if (publicIpEnabled) {
            OutlinedButton(
                onClick = {
                    testing = true
                    probe = null
                    state.platform.testRelay { ok, msg ->
                        testing = false
                        probe = ok to msg
                    }
                },
                enabled = !testing,
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (testing) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("Testing ${FreeFrpRelay.LABEL}…")
                } else {
                    Icon(Icons.Outlined.Lan, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Test Relay Connection")
                }
            }
            probe?.let { (ok, msg) ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = if (ok) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f) else MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f),
                ) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (ok) Icons.Outlined.CheckCircle else Icons.Outlined.ErrorOutline, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(msg, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            if (endpoint != null) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
                ) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(if (copied) "Copied" else "Friends join at", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
                            Text(endpoint, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                        IconButton(onClick = {
                            clipboard.setText(AnnotatedString(endpoint))
                            copied = true
                        }) {
                            Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy", tint = MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                    }
                }
                if (password.isEmpty()) {
                    Row(verticalAlignment = Alignment.Top) {
                        Icon(Icons.Outlined.WarningAmber, null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "Anyone with $endpoint can join. Set a password below to keep it to your friends.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            Text(
                "Terraria traffic through the relay is not encrypted. Test on Wi-Fi first: join from another device on the same network.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
        }
        OutlinedTextField(
            value = maxPlayersText,
            onValueChange = { maxPlayersText = it; showErrors = false },
            label = { Text(stringResource(Res.string.max_players_label)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            isError = showErrors && maxPlayersIssue != null,
            supportingText = if (showErrors && maxPlayersIssue != null) { { FieldError(issueMessage(maxPlayersIssue)) } } else null,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = password,
            onValueChange = { password = it; showErrors = false },
            label = { Text("Server password") },
            singleLine = true,
            visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            trailingIcon = {
                IconButton(onClick = { passwordVisible = !passwordVisible }) {
                    Icon(
                        if (passwordVisible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                        contentDescription = if (passwordVisible) "Hide password" else "Show password",
                    )
                }
            },
            isError = showErrors && passwordIssue != null,
            supportingText = {
                if (showErrors && passwordIssue != null) FieldError(issueMessage(passwordIssue))
                else Text("Empty means anyone can join.")
            },
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = motd,
            onValueChange = { motd = it; showErrors = false },
            label = { Text("Message of the day") },
            singleLine = true,
            isError = showErrors && motdIssue != null,
            supportingText = {
                if (showErrors && motdIssue != null) FieldError(issueMessage(motdIssue))
                else Text("Shown to players when they join.")
            },
            modifier = Modifier.fillMaxWidth(),
        )
        NextStartHint()
    }
}
