@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.tml.pockethoster.ui.app

import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Switch
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.tml.pockethoster.ui.components.ServerConfigEditor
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
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material3.Slider
import androidx.compose.ui.draw.clip
import com.tml.pockethoster.ui.theme.GlassAccentPreset
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.SystemUpdateAlt
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.material3.HorizontalDivider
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

/** Profile & Settings: appearance and Installations, like the Android tab. */
@Composable
internal fun ProfileTab(
    state: AppState,
    appearance: AppAppearanceConfig,
    onAppearanceChange: (AppAppearanceConfig) -> Unit,
    onOpenCloudSync: (() -> Unit)? = null,
) {
    val wide = LocalIsWideLayout.current
    val pixel = appearance.style == AppThemeStyle.PIXEL
    var showLicenses by remember { mutableStateOf(false) }

    if (showLicenses) {
        OpenSourceLicensesDialog(onDismiss = { showLicenses = false })
    }

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier.widthIn(max = if (wide) 960.dp else 680.dp).fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                WorldBannerCard(
                    title = stringResource(Res.string.settings_title),
                    detail = "${stringResource(Res.string.app_name)} · ${state.platform.displayName} Edition ${state.platform.appVersionLabel}",
                    cover = WorldCoverId.MILL,
                )
            }
            item { PixelSectionLabel(title = "Preferences") }
            item {
                SettingsCard(Icons.Outlined.Palette, stringResource(Res.string.platform_appearance)) {
                    WorldBannerCard(
                        title = appearance.style.label,
                        detail = "${appearance.mode.label}  ·  ${appearance.accent.label}",
                        cover = WorldCoverId.BLOSSOM,
                    )
                    Text(stringResource(Res.string.platform_theme_style), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        AppThemeStyle.entries.forEach { style ->
                            FilterChip(selected = appearance.style == style, onClick = { onAppearanceChange(appearance.copy(style = style)) }, label = { Text(style.label) })
                        }
                    }
                    Text(appearance.style.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Animated worlds", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                            Text("Play cover GIFs and dashboard transitions (turn off to save CPU/RAM)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(
                            checked = appearance.animatedWorlds,
                            onCheckedChange = { onAppearanceChange(appearance.copy(animatedWorlds = it)) },
                        )
                    }
                    Text(stringResource(Res.string.platform_theme_mode), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AppThemeMode.entries.forEach { mode ->
                            FilterChip(selected = appearance.mode == mode, onClick = { onAppearanceChange(appearance.copy(mode = mode)) }, label = { Text(mode.label) })
                        }
                    }
                    Text("Accent Color", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        GlassAccentPreset.entries.forEach { preset ->
                            FilterChip(
                                selected = appearance.accent == preset,
                                onClick = { onAppearanceChange(appearance.copy(accent = preset)) },
                                leadingIcon = {
                                    Box(modifier = Modifier.size(12.dp).clip(CircleShape).background(preset.darkAccent))
                                },
                                label = { Text(preset.label) },
                            )
                        }
                    }
                    if (appearance.style.isGlassLike) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Glass Transparency", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("${appearance.glassTransparency}%", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        }
                        Slider(
                            value = appearance.glassTransparency.toFloat(),
                            onValueChange = { onAppearanceChange(appearance.copy(glassTransparency = it.toInt().coerceIn(20, 85))) },
                            valueRange = 20f..85f,
                        )
                    }
                }
            }
            item { PixelSectionLabel(title = "Hosting") }
            item {
                ListRow(
                    leading = {
                        if (pixel) PixelIcon(Res.drawable.pixel_chest, Modifier.size(24.dp))
                        else Icon(Icons.Outlined.Inventory2, null, tint = MaterialTheme.colorScheme.primary)
                    },
                    title = stringResource(Res.string.installations_title),
                    subtitle = stringResource(Res.string.platform_installations_description),
                    onClick = { state.showInstallations = true },
                )
            }
            if (onOpenCloudSync != null) {
                item {
                    ListRow(
                        leading = {
                            if (pixel) PixelIcon(Res.drawable.pixel_cloud, Modifier.size(24.dp))
                            else Icon(Icons.Outlined.CloudSync, null, tint = MaterialTheme.colorScheme.primary)
                        },
                        title = "Shared Servers & Cloud Sync",
                        subtitle = "Friend hosting, automatic world sync, and custom mod sync",
                        onClick = onOpenCloudSync,
                    )
                }
            }
            if (!state.platform.tModLoaderSupported) {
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
            if (state.platform.appUpdaterSupported) {
                item { PixelSectionLabel(title = "App Updates") }
                item { AppUpdaterSettingsCard(state = state) }
            }
            item { PixelSectionLabel(title = "Community & About") }
            item { CommunityAndSupportCard() }
            item {
                ListRow(
                    leading = {
                        if (pixel) PixelIcon(Res.drawable.pixel_book, Modifier.size(24.dp))
                        else Icon(Icons.Outlined.Description, null, tint = MaterialTheme.colorScheme.primary)
                    },
                    title = stringResource(Res.string.oss_title),
                    subtitle = stringResource(Res.string.oss_entry_description),
                    onClick = { showLicenses = true },
                )
            }
        }
    }
}

private const val COMMUNITY_DISCORD_URL = "https://discord.gg/96U5MwkqQG"
private const val COMMUNITY_QQ_URL = "https://qm.qq.com/q/260HNI4rsU"
private const val SUPPORT_PATREON_URL = "https://www.patreon.com/cw/tMLPocketLauncher"
private const val SUPPORT_AFDIAN_URL = "https://ifdian.net/a/FireworkSky"

@Composable
private fun AppUpdaterSettingsCard(state: AppState) {
    val uriHandler = LocalUriHandler.current
    val update = state.availableUpdate
    val dl = state.updateDownloadProgress

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(
            width = 1.dp,
            color = if (update != null) MaterialTheme.colorScheme.primary.copy(alpha = 0.55f) else MaterialTheme.colorScheme.outlineVariant,
        ),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.Outlined.SystemUpdateAlt, contentDescription = null, modifier = Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
                Column(Modifier.weight(1f)) {
                    Text(
                        text = if (update != null) "Update Available: ${update.versionLabel}" else "Up-to-Date In-Place Updater",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "Installed: ${state.platform.appVersionLabel} · New installers upgrade in-place automatically.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (update != null && update.releaseNotes.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                ) {
                    Text(
                        text = update.releaseNotes.take(420),
                        modifier = Modifier.fillMaxWidth().padding(10.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 5,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (dl != null) {
                val (done, total) = dl
                if (total > 0L) {
                    LinearProgressIndicator(
                        progress = { (done.toFloat() / total.toFloat()).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text("${mb(done)} / ${mb(total)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }

            state.updateStatusMessage?.let { msg ->
                Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (update != null) {
                    Button(
                        onClick = { state.installAvailableUpdate() },
                        enabled = dl == null,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        val sizeLabel = if (update.sizeBytes > 0L) " (${mb(update.sizeBytes)})" else ""
                        Text(if (dl != null) "Downloading…" else "Download & Install$sizeLabel", maxLines = 1)
                    }
                    if (update.releaseUrl.isNotBlank()) {
                        OutlinedButton(
                            onClick = { runCatching { uriHandler.openUri(update.releaseUrl) } },
                            shape = RoundedCornerShape(12.dp),
                        ) { Text("Release Page") }
                    }
                } else {
                    OutlinedButton(
                        onClick = { state.checkForAppUpdate(silent = false) },
                        enabled = !state.checkingUpdate && dl == null,
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text(if (state.checkingUpdate) "Checking…" else "Check for Updates")
                    }
                }
            }
        }
    }
}

@Composable
private fun CommunityAndSupportCard() {
    val uriHandler = LocalUriHandler.current
    fun open(url: String) {
        runCatching { uriHandler.openUri(url) }
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Groups, contentDescription = null, modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Column {
                    Text(
                        text = "${stringResource(Res.string.community)} & ${stringResource(Res.string.support_us_title)}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = stringResource(Res.string.support_us_description),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { open(COMMUNITY_DISCORD_URL) }, modifier = Modifier.weight(1f)) {
                    Text(stringResource(Res.string.community_discord), maxLines = 1)
                }
                OutlinedButton(onClick = { open(COMMUNITY_QQ_URL) }, modifier = Modifier.weight(1f)) {
                    Text(stringResource(Res.string.community_qq), maxLines = 1)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { open(SUPPORT_PATREON_URL) }, modifier = Modifier.weight(1f)) {
                    Text(stringResource(Res.string.support_us_patreon), maxLines = 1)
                }
                OutlinedButton(onClick = { open(SUPPORT_AFDIAN_URL) }, modifier = Modifier.weight(1f)) {
                    Text(stringResource(Res.string.support_us_afdian), maxLines = 1)
                }
            }
        }
    }
}

private data class OssItem(val name: String, val license: String, val usage: String, val source: String)

private val SHARED_OSS_ITEMS = listOf(
    OssItem("tML Pocket Hoster", "GPL-3.0", "Free software under GNU GPL v3 (same license as tML Pocket Launcher).", "https://github.com/ItzOliverGuys/tML-Pocket-Hoster"),
    OssItem("JetBrains Compose Multiplatform & Kotlin", "Apache-2.0", "Cross-platform UI framework, Material 3, coroutines, and Kotlin runtime.", "https://github.com/JetBrains/compose-multiplatform"),
    OssItem("Apache Commons Compress 1.28.0", "Apache-2.0", "Extracts .tar.gz archives (frpc & Microsoft .NET 8 runtime) preserving Unix permissions.", "https://commons.apache.org/proper/commons-compress/"),
    OssItem("SteamKit2 (Workshop Bridge)", "LGPL-2.1", "Anonymous Steam Workshop query, collection lookup, and depot download helper.", "https://github.com/SteamRE/SteamKit"),
    OssItem("Jersey 10 Font", "SIL OFL 1.1", "Pixel display typeface used by the Pixel Worlds theme.", "https://fonts.google.com/specimen/Jersey+10"),
    OssItem("Microsoft .NET 8 Runtime (downloaded on demand)", "MIT", "Runs tModLoader dedicated servers and the Steam Workshop helper natively.", "https://github.com/dotnet/runtime"),
    OssItem("frp / frpc (downloaded on demand)", "Apache-2.0", "Public IP TCP tunnel client via freefrp.com.", "https://github.com/fatedier/frp"),
    OssItem("tModLoader (downloaded on demand)", "MIT", "Open-source mod loader for Terraria dedicated servers.", "https://github.com/tModLoader/tModLoader"),
)

@Composable
private fun OpenSourceLicensesDialog(onDismiss: () -> Unit) {
    val uriHandler = LocalUriHandler.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = readableDialogContainerColor(),
        title = { Text(stringResource(Res.string.oss_title)) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SHARED_OSS_ITEMS.forEachIndexed { idx, item ->
                    if (idx > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("${item.name} · ${item.license}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text(item.usage, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            text = item.source,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.clickable { runCatching { uriHandler.openUri(item.source) } },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(Res.string.oss_close)) }
        },
    )
}

/** Installations: the Terraria server versions on this device, and tModLoader (not on every platform). */
@Composable
internal fun InstallationsScreen(state: AppState, onBack: () -> Unit) {
    val wide = LocalIsWideLayout.current
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
    Column(modifier = Modifier.widthIn(max = if (wide) 960.dp else 680.dp).fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 20.dp, vertical = 10.dp)) {
        var importNote by remember { mutableStateOf<String?>(null) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(Res.string.back), tint = MaterialTheme.colorScheme.onSurface) }
            PixelToolHeading(
                title = stringResource(Res.string.installations_title),
                icon = Res.drawable.pixel_chest,
                detail = stringResource(Res.string.platform_installations_description),
                modifier = Modifier.weight(1f),
            )
        }
        if (importNote != null) {
            Spacer(Modifier.height(6.dp))
            NoteCard(Icons.Outlined.Info, importNote!!)
        }
        Spacer(Modifier.height(8.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            if (state.platform.tmlZipImportSupported) {
                item {
                    ListRow(
                        leading = { Icon(Icons.Outlined.UploadFile, null, tint = MaterialTheme.colorScheme.primary) },
                        title = "Import custom tModLoader.zip",
                        subtitle = "Install or replace tModLoader from a local .zip archive on your PC",
                        onClick = {
                            state.platform.importTmlZip { err ->
                                state.onMain {
                                    if (err == null) {
                                        importNote = "Custom tModLoader.zip imported! Click Install / Reinstall on tModLoader below to apply it."
                                        state.installRevision++
                                    } else {
                                        importNote = err
                                    }
                                }
                            }
                        },
                    )
                }
            }
            item { PixelSectionLabel(title = "Server Runtimes") }
            item {
                if (!state.platform.tModLoaderSupported) {
                    ListRow(
                        leading = { Icon(Icons.Outlined.Extension, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                        title = stringResource(Res.string.server_type_tmodloader),
                        subtitle = stringResource(Res.string.platform_tmodloader_cannot_run, state.platform.displayName),
                        onClick = null,
                        enabled = false,
                    )
                } else {
                    TmlInstallRow(state)
                }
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
                            Text("Terraria $version", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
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
}

/**
 * tModLoader: the official release from GitHub (github.com/tModLoader/tModLoader, tModLoader.zip), or a
 * tModLoader.zip the user put in the app's folder with the Files app (On My iPhone › Pocket Hoster),
 * which Install unpacks instead of downloading. Nothing of tModLoader ships with the app.
 */
@Composable
private fun TmlInstallRow(state: AppState) {
    val installed = state.isInstalled(TML_KEY)
    val installing = TML_KEY in state.installing
    val progress = state.installing[TML_KEY]
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Extension, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("tModLoader", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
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
                }
                OutlinedButton(onClick = { state.install(TML_KEY) }, enabled = !installing) {
                    Text(if (installed) "Reinstall" else "Install")
                }
            }
            Text(
                if (state.platform.singleSessionTml) {
                    "Downloads the official tModLoader.zip release from GitHub. To use your own copy instead, put tModLoader.zip in " +
                        "On My iPhone › Pocket Hoster with the Files app, then tap Install. Runs without JIT: mods that need IL edits or " +
                        "native detours are skipped (the console lists them). One tModLoader start per app session."
                } else {
                    "Downloads the official tModLoader.zip release from GitHub and automatically sets up .NET 8 if needed. " +
                        "Runs natively with full JIT support and GC memory tuning on ${state.platform.displayName}."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            state.installErrors[TML_KEY]?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        }
    }
}

/** Server details: the saved configuration, with Console and Delete. */
@Composable
internal fun ServerDetailsDialog(server: ServerConfig, state: AppState, runState: ServerRunState, onDismiss: () -> Unit) {
    var configEditorOpen by remember(server.id) { mutableStateOf(false) }
    if (configEditorOpen) {
        ServerConfigEditorScreen(server, state, runState, onClose = { configEditorOpen = false })
        return
    }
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
                if (server.publicIp.enabled) {
                    DetailLine("Public IP", "${com.tml.pockethoster.domain.FreeFrpRelay.HOST}:${server.world.port}")
                }
                if (state.platform.memoryAllocationSupported) {
                    // Saved when the finger lifts; applies from the next app session's first start (see MemorySlider).
                    var memory by remember(server.id) { mutableStateOf((server.memoryLimitMb ?: DEFAULT_MEMORY_MB).toFloat()) }
                    MemorySlider(
                        value = memory,
                        onChange = { memory = it },
                        onChangeFinished = {
                            val mb = snapMemory(memory)
                            if (mb != server.memoryLimitMb) state.updateServer(server.copy(memoryLimitMb = mb))
                        },
                    )
                }
                // Terraria's built-in anti-cheat (secure=1); off by default because heavy mods trip
                // its "Projectile spam" kick. Written to serverconfig.txt on the next start.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Anti-cheat", fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                        Text(
                            "Can kick players for \"Projectile spam\" with heavy mods. Applies on next start.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = server.automation.antiCheat,
                        onCheckedChange = { on ->
                            state.updateServer(server.copy(automation = server.automation.copy(antiCheat = on)))
                        },
                    )
                }
                // Every other serverconfig.txt parameter (language, Journey powers, priority…).
                OutlinedButton(onClick = { configEditorOpen = true }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Outlined.Description, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Server config (serverconfig.txt)")
                }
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

/** The shared serverconfig.txt editor, full screen over the Home tab; Save goes through state.updateServer. */
@Composable
private fun ServerConfigEditorScreen(server: ServerConfig, state: AppState, runState: ServerRunState, onClose: () -> Unit) {
    var saveError by remember(server.id) { mutableStateOf<String?>(null) }
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false),
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            ServerConfigEditor(
                server = server,
                serverRunning = runState != ServerRunState.STOPPED && runState != ServerRunState.ERROR,
                saving = false,
                saveError = saveError,
                onSave = { updated ->
                    saveError = if (state.updateServer(updated)) null else "Could not save serverconfig.txt settings. Try again."
                },
                onClose = onClose,
                modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing),
            )
        }
    }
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
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
            }
            content()
        }
    }
}

@Composable
internal fun ListRow(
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
