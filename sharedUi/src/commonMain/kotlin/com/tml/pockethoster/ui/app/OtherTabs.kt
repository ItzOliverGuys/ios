@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.tml.pockethoster.ui.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Storefront
import androidx.compose.material.icons.outlined.VideogameAsset
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.install.TerrariaServerPackageSpec
import com.tml.pockethoster.service.ServerRunState
import com.tml.pockethoster.ui.components.EmptyState
import com.tml.pockethoster.ui.components.ScreenHeader
import com.tml.pockethoster.ui.components.ServerInitialsTile
import com.tml.pockethoster.ui.res.*
import com.tml.pockethoster.ui.theme.AppAppearanceConfig
import com.tml.pockethoster.ui.theme.AppThemeMode
import com.tml.pockethoster.ui.theme.AppThemeStyle
import org.jetbrains.compose.resources.stringResource

private val DangerRed = Color(0xFFE5484D)

/** Mods & Workshop: the same tab, disabled where tModLoader cannot run. */
@Composable
internal fun ModsTab(platform: AppPlatform) {
    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 12.dp)) {
        ScreenHeader(
            title = stringResource(Res.string.nav_mods),
            subtitle = stringResource(Res.string.platform_not_available, platform.displayName),
        )
        Spacer(Modifier.height(16.dp))
        if (!platform.tModLoaderSupported) {
            NoteCard(Icons.Outlined.Block, stringResource(Res.string.platform_mods_note, platform.displayName))
        }
        EmptyState(
            icon = Icons.Outlined.Extension,
            title = stringResource(Res.string.mods_empty_server_title),
            description = stringResource(Res.string.mods_empty_server_description),
        )
    }
}

/**
 * Files, scoped to servers: the root lists servers by name, and a server shows its own folder.
 * App-internal paths (the data folder, server ids) are never shown.
 */
@Composable
internal fun FilesTab(state: AppState) {
    val server = state.filesServerId?.let { id -> state.servers.firstOrNull { it.id == id } }
    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 12.dp)) {
        if (server == null) {
            ScreenHeader(title = stringResource(Res.string.nav_files), subtitle = stringResource(Res.string.platform_files_root))
            Spacer(Modifier.height(12.dp))
            if (state.servers.isEmpty()) {
                EmptyState(
                    icon = Icons.Outlined.Folder,
                    title = stringResource(Res.string.servers_empty_title),
                    description = stringResource(Res.string.servers_empty_description),
                )
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
                    items(state.servers, key = { it.id }) { s ->
                        ListRow(
                            leading = { ServerInitialsTile(s.name, size = 40) },
                            title = s.name,
                            subtitle = cardSubtitle(s),
                            onClick = { state.filesServerId = s.id },
                        )
                    }
                }
            }
        } else {
            val entries = state.platform.serverFolderEntries(server.id)
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { state.filesServerId = null }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(Res.string.back))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(server.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(stringResource(Res.string.platform_files_root) + " / " + server.name, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(8.dp))
            if (!state.platform.fileOperationsSupported) {
                NoteCard(Icons.Outlined.Info, stringResource(Res.string.platform_files_note, state.platform.displayName))
                Spacer(Modifier.height(10.dp))
            }
            if (entries.isEmpty()) {
                EmptyState(
                    icon = Icons.Outlined.Folder,
                    title = stringResource(Res.string.files_empty_title),
                    description = stringResource(Res.string.platform_files_empty),
                )
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
                    items(entries) { entry ->
                        Column {
                            ListRow(
                                leading = { Icon(if (entry.isDirectory) Icons.Outlined.Folder else Icons.Outlined.Description, null, tint = MaterialTheme.colorScheme.primary) },
                                title = entry.name,
                                subtitle = if (entry.isDirectory) "${entry.children.size} item(s)" else entry.sizeBytes?.let(::sizeLabel).orEmpty(),
                                onClick = null,
                            )
                            entry.children.forEach { child ->
                                ListRow(
                                    leading = { Icon(if (child.isDirectory) Icons.Outlined.Folder else Icons.Outlined.Description, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                                    title = child.name,
                                    subtitle = child.sizeBytes?.let(::sizeLabel).orEmpty(),
                                    onClick = null,
                                    modifier = Modifier.padding(start = 28.dp, top = 6.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Profile & Settings: appearance and Installations, like the Android tab. */
@Composable
internal fun ProfileTab(state: AppState, appearance: AppAppearanceConfig, onAppearanceChange: (AppAppearanceConfig) -> Unit) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item { ScreenHeader(title = stringResource(Res.string.settings_title), subtitle = stringResource(Res.string.settings_subtitle)) }
        item {
            SettingsCard(Icons.Outlined.Palette, stringResource(Res.string.platform_appearance)) {
                Text(stringResource(Res.string.platform_theme_mode), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppThemeMode.entries.forEach { mode ->
                        FilterChip(selected = appearance.mode == mode, onClick = { onAppearanceChange(appearance.copy(mode = mode)) }, label = { Text(mode.label) })
                    }
                }
                Text(stringResource(Res.string.platform_theme_style), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppThemeStyle.entries.forEach { style ->
                        FilterChip(selected = appearance.style == style, onClick = { onAppearanceChange(appearance.copy(style = style)) }, label = { Text(style.label) })
                    }
                }
            }
        }
        item {
            ListRow(
                leading = { Icon(Icons.Outlined.Inventory2, null, tint = MaterialTheme.colorScheme.primary) },
                title = stringResource(Res.string.installations_title),
                subtitle = stringResource(Res.string.platform_installations_description),
                onClick = { state.showInstallations = true },
            )
        }
        item {
            ListRow(
                leading = { Icon(Icons.Outlined.Storefront, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                title = "Steam Workshop",
                subtitle = stringResource(Res.string.platform_not_available, state.platform.displayName),
                onClick = null,
                enabled = false,
            )
        }
    }
}

/** Installations: the Terraria server versions on this device, and tModLoader (not on every platform). */
@Composable
internal fun InstallationsScreen(state: AppState, onBack: () -> Unit) {
    Column(modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 20.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(Res.string.back)) }
            Column(modifier = Modifier.weight(1f)) {
                Text(stringResource(Res.string.installations_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(stringResource(Res.string.platform_installations_description), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.height(8.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                ListRow(
                    leading = { Icon(Icons.Outlined.Extension, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                    title = stringResource(Res.string.server_type_tmodloader),
                    subtitle = if (state.platform.tModLoaderSupported) "" else stringResource(Res.string.platform_tmodloader_cannot_run, state.platform.displayName),
                    onClick = null,
                    enabled = state.platform.tModLoaderSupported,
                )
            }
            items(TerrariaServerPackageSpec.KNOWN_VERSIONS) { version ->
                val installed = state.isInstalled(version)
                val installing = version in state.installing
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.VideogameAsset, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Terraria $version", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            val progress = state.installing[version]
                            Text(
                                when {
                                    installing && progress != null && progress.bytesTotal > 0 ->
                                        stringResource(Res.string.platform_installing, mb(progress.bytesDone), mb(progress.bytesTotal))
                                    installing -> stringResource(Res.string.platform_installing_plain)
                                    installed -> stringResource(Res.string.platform_installed)
                                    else -> stringResource(Res.string.platform_not_installed)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (installed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            state.installErrors[version]?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                        }
                        if (!installed) {
                            OutlinedButton(onClick = { state.install(version) }, enabled = !installing) {
                                Text(stringResource(Res.string.installations_install_version, version))
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Server details: the saved configuration, with Console and Delete. */
@Composable
internal fun ServerDetailsDialog(server: ServerConfig, state: AppState, runState: ServerRunState, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(server.name) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(cardSubtitle(server), color = MaterialTheme.colorScheme.onSurfaceVariant)
                DetailLine(stringResource(Res.string.field_world_name), server.world.worldName)
                DetailLine(stringResource(Res.string.world_size_label), stringResource(server.world.worldSize.label()))
                DetailLine(stringResource(Res.string.difficulty_label), stringResource(server.world.difficulty.label()))
                DetailLine(stringResource(Res.string.field_seed_short), server.world.seed.ifEmpty { stringResource(Res.string.review_random_seed) })
                DetailLine(stringResource(Res.string.port_label), server.world.port.toString())
                DetailLine(stringResource(Res.string.max_players_label), server.world.maxPlayers.toString())
            }
        },
        confirmButton = {
            Button(onClick = {
                onDismiss()
                state.consoleServerId = server.id
            }) { Text(stringResource(Res.string.platform_open_console)) }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    onDismiss()
                    state.deleteServerId = server.id
                },
                enabled = runState == ServerRunState.STOPPED || runState == ServerRunState.ERROR,
                colors = ButtonDefaults.textButtonColors(contentColor = DangerRed),
            ) { Text(stringResource(Res.string.delete_server)) }
        },
    )
}

@Composable
internal fun DeleteServerConfirm(server: ServerConfig, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.delete_server_confirm_title)) },
        text = { Text(stringResource(Res.string.delete_server_confirm_description, server.name)) },
        confirmButton = {
            Button(onClick = onConfirm, colors = ButtonDefaults.buttonColors(containerColor = DangerRed, contentColor = Color.White)) {
                Text(stringResource(Res.string.delete_server))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.cancel)) } },
    )
}

@Composable
private fun DetailLine(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        Text(value, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun SettingsCard(icon: ImageVector, title: String, content: @Composable () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(10.dp))
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            content()
        }
    }
}

@Composable
private fun ListRow(
    leading: @Composable () -> Unit,
    title: String,
    subtitle: String,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val alpha = if (enabled) 1f else 0.5f
    Surface(
        modifier = modifier.fillMaxWidth().then(if (onClick != null && enabled) Modifier.clickable(onClick = onClick) else Modifier),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(modifier = Modifier.size(40.dp), contentAlignment = Alignment.Center) { leading() }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (subtitle.isNotEmpty()) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (onClick != null && enabled) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

internal fun sizeLabel(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "${bytes / 1024} KB"
    else -> mb(bytes)
}
