@file:OptIn(ExperimentalLayoutApi::class)

package com.tml.pockethoster.desktop.mods

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ClearAll
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.CollectionsBookmark
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SystemUpdateAlt
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.tml.pockethoster.desktop.DesktopAppPlatform
import com.tml.pockethoster.desktop.DesktopPaths
import com.tml.pockethoster.domain.ModSide
import com.tml.pockethoster.domain.TerrariaTextCleaner
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.ui.app.LocalIsWideLayout
import com.tml.pockethoster.ui.app.readableDialogContainerColor
import java.io.File
import java.io.FileInputStream
import java.util.Locale
import javax.swing.JFileChooser
import javax.swing.SwingUtilities
import javax.swing.filechooser.FileNameExtensionFilter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class DesktopModsSubTab(val label: String) {
    INSTALLED("Installed"),
    STEAM_MODS("Steam Mods"),
    STEAM_PLUGINS("Steam Plugins"),
}

private enum class DesktopModFilter(val label: String) {
    ALL("All"),
    ENABLED("Enabled"),
    SERVER_SAFE("Server-Safe"),
    CLIENT_ONLY("Client-Only"),
    ISSUES("Issues"),
}

private val SteamBlue = Color(0xFF66C0F4)
private val SteamBg = Color(0xFF17283A)
private val AmberFg = Color(0xFFF59E0B)
private val AmberBg = Color(0xFF3B2A0C)

@Composable
fun DesktopModsTab(
    paths: DesktopPaths,
    platform: DesktopAppPlatform,
    workshop: DesktopWorkshopBridge,
    servers: List<ServerConfig>,
    onOpenConfigEditor: (serverId: String, relativePath: List<String>) -> Unit,
    onOpenServerFiles: (serverId: String) -> Unit,
) {
    val wide = LocalIsWideLayout.current
    val scope = rememberCoroutineScope()
    val tmlServers = remember(servers) { servers.filter { it.software == ServerSoftware.TMODLOADER } }

    var selectedServerId by remember(tmlServers) {
        mutableStateOf(tmlServers.firstOrNull()?.id)
    }
    val selectedServer = tmlServers.firstOrNull { it.id == selectedServerId } ?: tmlServers.firstOrNull()

    var subTab by remember { mutableStateOf(DesktopModsSubTab.INSTALLED) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var mods by remember { mutableStateOf<List<InstalledModItem>>(emptyList()) }
    var packs by remember { mutableStateOf<List<ModPack>>(emptyList()) }
    var serverMemory by remember { mutableStateOf(ServerModMemoryState()) }
    var libraryMemory by remember { mutableStateOf(ServerModMemoryState()) }
    var searchQuery by remember { mutableStateOf("") }
    var activeFilter by remember { mutableStateOf(DesktopModFilter.ALL) }
    var banner by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var availableUpdates by remember { mutableStateOf<List<DesktopModUpdate>>(emptyList()) }
    var busyMessage by remember { mutableStateOf<String?>(null) }

    var inspectingModId by remember { mutableStateOf<String?>(null) }
    var inspectedConfigs by remember { mutableStateOf<List<ModConfigFile>>(emptyList()) }
    var allServerConfigs by remember { mutableStateOf<List<ModConfigFile>>(emptyList()) }
    var showAllConfigsDialog by remember { mutableStateOf(false) }
    var showServerMenu by remember { mutableStateOf(false) }
    var showActionsMenu by remember { mutableStateOf(false) }
    var showPacksDialog by remember { mutableStateOf(false) }
    var showCopyDialog by remember { mutableStateOf(false) }

    val libDir = remember(paths) { paths.sharedModsLibraryDir }
    val modRepo = remember(selectedServer?.id, libDir) {
        if (selectedServer != null) {
            DesktopModRepository(paths.modsDir(selectedServer.id), libDir)
        } else {
            DesktopModRepository(libDir, libDir)
        }
    }

    LaunchedEffect(selectedServer?.id, refreshTick) {
        val loaded = withContext(Dispatchers.IO) {
            val list = runCatching { modRepo.listMods() }.getOrDefault(emptyList())
            val pks = runCatching { modRepo.listModPacks() }.getOrDefault(emptyList())
            val sMem = runCatching { modRepo.memoryStore.load() }.getOrDefault(ServerModMemoryState())
            val lMem = runCatching { DesktopModMemoryStore(libDir).load() }.getOrDefault(ServerModMemoryState())
            listOf(list, pks, sMem, lMem)
        }
        @Suppress("UNCHECKED_CAST")
        mods = loaded[0] as List<InstalledModItem>
        @Suppress("UNCHECKED_CAST")
        packs = loaded[1] as List<ModPack>
        serverMemory = loaded[2] as ServerModMemoryState
        libraryMemory = loaded[3] as ServerModMemoryState
    }

    fun pickAndImportTmods() {
        SwingUtilities.invokeLater {
            val chooser = JFileChooser().apply {
                dialogTitle = "Import .tmod Files into Shared Library"
                isMultiSelectionEnabled = true
                fileFilter = FileNameExtensionFilter("tModLoader Mods (*.tmod)", "tmod")
            }
            if (chooser.showOpenDialog(null) != JFileChooser.APPROVE_OPTION) return@invokeLater
            val files = chooser.selectedFiles?.toList().orEmpty()
            scope.launch {
                var imported = 0
                val errors = mutableListOf<String>()
                withContext(Dispatchers.IO) {
                    for (f in files) {
                        runCatching {
                            FileInputStream(f).use { modRepo.importModStream(it, f.name) }
                            imported++
                        }.onFailure { errors.add("${f.name}: ${it.message}") }
                    }
                }
                banner = if (errors.isEmpty()) {
                    "Imported $imported mod(s) into Shared Library." to false
                } else {
                    "Imported $imported; failed: ${errors.first()}" to true
                }
                refreshTick++
            }
        }
    }

    fun handleToggle(mod: InstalledModItem, enable: Boolean) {
        if (selectedServer == null) {
            banner = "Create a tModLoader server first to toggle active mods." to true
            return
        }
        scope.launch {
            val outcome = withContext(Dispatchers.IO) { modRepo.setModEnabled(mod.id, enable) }
            banner = when {
                outcome.errorMessage != null -> outcome.errorMessage to true
                outcome.autoChangedIds.isNotEmpty() ->
                    "${if (enable) "Enabled" else "Disabled"} ${mod.displayName} (+ ${outcome.autoChangedIds.size} linked)." to false
                else -> null
            }
            refreshTick++
        }
    }

    val installedIdsLower = remember(mods) { mods.map { it.id.lowercase(Locale.US) }.toSet() }
    val enabledCount = mods.count { it.enabled }
    val hasWorkshopMods = mods.any { !it.workshopId.isNullOrBlank() }

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier
                .widthIn(max = if (wide) 1240.dp else 680.dp)
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Top bar: Mods title + Server picker pill + Import + Overflow actions
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "Mods & Workshop",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.width(12.dp))
                if (selectedServer != null) {
                    Box {
                        Surface(
                            onClick = { if (tmlServers.size > 1) showServerMenu = true },
                            shape = RoundedCornerShape(50),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "${selectedServer.name} · $enabledCount/${mods.size} active",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (tmlServers.size > 1) {
                                    Icon(Icons.Filled.ArrowDropDown, contentDescription = "Switch server", modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                        DropdownMenu(expanded = showServerMenu, onDismissRequest = { showServerMenu = false }) {
                            tmlServers.forEach { srv ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            srv.name,
                                            fontWeight = if (srv.id == selectedServer.id) FontWeight.Bold else FontWeight.Normal,
                                            color = if (srv.id == selectedServer.id) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                        )
                                    },
                                    onClick = {
                                        showServerMenu = false
                                        selectedServerId = srv.id
                                        banner = null
                                    },
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                OutlinedButton(
                    onClick = { pickAndImportTmods() },
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Icon(Icons.Outlined.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Import .tmod", style = MaterialTheme.typography.labelMedium)
                }
                Spacer(Modifier.width(6.dp))
                Box {
                    IconButton(onClick = { showActionsMenu = true }) {
                        Icon(Icons.Outlined.MoreVert, contentDescription = "More actions")
                    }
                    DropdownMenu(expanded = showActionsMenu, onDismissRequest = { showActionsMenu = false }) {
                        if (hasWorkshopMods) {
                            DropdownMenuItem(
                                text = { Text("Check Steam Workshop Updates") },
                                leadingIcon = { Icon(Icons.Outlined.SystemUpdateAlt, null, Modifier.size(18.dp)) },
                                enabled = busyMessage == null,
                                onClick = {
                                    showActionsMenu = false
                                    busyMessage = "Checking Steam Workshop for mod updates…"
                                    scope.launch {
                                        val res = withContext(Dispatchers.IO) {
                                            runCatching { workshop.checkLibraryUpdates(mods, libraryMemory) }
                                        }
                                        busyMessage = null
                                        res.onSuccess { found ->
                                            availableUpdates = found
                                            banner = if (found.isEmpty()) "All Steam Workshop mods are up to date." to false
                                            else "${found.size} mod update(s) available." to false
                                        }.onFailure { err ->
                                            banner = "Update check failed: ${err.message}" to true
                                        }
                                    }
                                },
                            )
                        }
                        if (selectedServer != null) {
                            DropdownMenuItem(
                                text = { Text("Mod Packs (${packs.size})") },
                                leadingIcon = { Icon(Icons.Outlined.Inventory2, null, Modifier.size(18.dp)) },
                                onClick = { showActionsMenu = false; showPacksDialog = true },
                            )
                            if (tmlServers.size > 1) {
                                DropdownMenuItem(
                                    text = { Text("Copy Active Mods from Server") },
                                    leadingIcon = { Icon(Icons.Outlined.ContentCopy, null, Modifier.size(18.dp)) },
                                    onClick = { showActionsMenu = false; showCopyDialog = true },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Enable All Server-Safe") },
                                leadingIcon = { Icon(Icons.Outlined.CheckCircle, null, Modifier.size(18.dp)) },
                                enabled = mods.isNotEmpty(),
                                onClick = {
                                    showActionsMenu = false
                                    scope.launch {
                                        val out = withContext(Dispatchers.IO) { modRepo.enableAllServerSafe() }
                                        banner = (out.errorMessage ?: "Enabled ${out.autoChangedIds.size} server-safe mod(s).") to (out.errorMessage != null)
                                        refreshTick++
                                    }
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Disable All Mods") },
                                leadingIcon = { Icon(Icons.Outlined.ClearAll, null, Modifier.size(18.dp)) },
                                enabled = enabledCount > 0,
                                onClick = {
                                    showActionsMenu = false
                                    scope.launch {
                                        withContext(Dispatchers.IO) { modRepo.disableAll() }
                                        banner = "Disabled all mods for ${selectedServer.name}." to false
                                        refreshTick++
                                    }
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Open Mods Folder") },
                                leadingIcon = { Icon(Icons.Outlined.FolderOpen, null, Modifier.size(18.dp)) },
                                onClick = {
                                    showActionsMenu = false
                                    platform.openDirectoryInOs(paths.modsDir(selectedServer.id))
                                },
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Open Shared Library Folder") },
                            leadingIcon = { Icon(Icons.Outlined.FolderOpen, null, Modifier.size(18.dp)) },
                            onClick = {
                                showActionsMenu = false
                                platform.openDirectoryInOs(libDir)
                            },
                        )
                    }
                }
            }

            // Segmented sub-tabs: Installed · Steam Mods · Steam Plugins
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Row(modifier = Modifier.fillMaxWidth().padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    DesktopModsSubTab.entries.forEach { tab ->
                        val active = subTab == tab
                        Surface(
                            onClick = { subTab = tab },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            color = if (active) MaterialTheme.colorScheme.primary else Color.Transparent,
                        ) {
                            Row(
                                modifier = Modifier.padding(vertical = 8.dp, horizontal = 8.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (tab != DesktopModsSubTab.INSTALLED) {
                                    Icon(
                                        Icons.Outlined.CloudDownload,
                                        contentDescription = null,
                                        modifier = Modifier.size(15.dp),
                                        tint = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Spacer(Modifier.width(6.dp))
                                }
                                Text(
                                    text = tab.label,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                    color = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }

            if (busyMessage != null) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(busyMessage.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
            }

            banner?.let { (msg, isErr) ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = if (isErr) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Row(
                        modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isErr) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = { banner = null }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Outlined.Close, contentDescription = "Dismiss", modifier = Modifier.size(15.dp))
                        }
                    }
                }
            }

            when (subTab) {
                DesktopModsSubTab.STEAM_MODS -> {
                    DesktopWorkshopBrowser(
                        workshop = workshop,
                        appId = DesktopWorkshopBridge.APP_TMODLOADER,
                        isPluginMode = false,
                        selectedServer = selectedServer,
                        libraryMemory = libraryMemory,
                        serverMemory = serverMemory,
                        installedModIdsLower = installedIdsLower,
                        onInstalled = { msg ->
                            banner = msg to false
                            refreshTick++
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
                DesktopModsSubTab.STEAM_PLUGINS -> {
                    DesktopWorkshopBrowser(
                        workshop = workshop,
                        appId = DesktopWorkshopBridge.APP_TMODLOADER,
                        isPluginMode = true,
                        selectedServer = selectedServer,
                        libraryMemory = libraryMemory,
                        serverMemory = serverMemory,
                        installedModIdsLower = installedIdsLower,
                        onInstalled = { msg ->
                            banner = msg to false
                            refreshTick++
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
                DesktopModsSubTab.INSTALLED -> {
                    if (availableUpdates.isNotEmpty() && busyMessage == null) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Outlined.SystemUpdateAlt, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "${availableUpdates.size} update(s): " + availableUpdates.take(3).joinToString { "${it.displayName} (${it.installedVersion} → ${it.latestVersion})" },
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.weight(1f),
                                )
                                Button(
                                    onClick = {
                                        val batch = availableUpdates
                                        busyMessage = "Updating ${batch.size} mod(s)…"
                                        scope.launch {
                                            var ok = 0
                                            val fails = mutableListOf<String>()
                                            withContext(Dispatchers.IO) {
                                                batch.forEachIndexed { idx, cand ->
                                                    try {
                                                        busyMessage = "[${idx + 1}/${batch.size}] Downloading ${cand.displayName}…"
                                                        val dl = workshop.download(DesktopWorkshopBridge.APP_TMODLOADER, cand.workshopId) { m, _ ->
                                                            busyMessage = "[${idx + 1}/${batch.size}] ${cand.displayName}: $m"
                                                        }
                                                        workshop.installDownload(dl, selectedServer?.id, cand.isPlugin, autoEnable = false)
                                                        ok++
                                                    } catch (e: Throwable) {
                                                        fails.add("${cand.displayName}: ${e.message}")
                                                    }
                                                }
                                            }
                                            busyMessage = null
                                            availableUpdates = emptyList()
                                            banner = if (fails.isEmpty()) "Updated $ok mod(s)." to false else "Updated $ok, ${fails.size} failed (${fails.first()})." to true
                                            refreshTick++
                                        }
                                    },
                                ) { Text("Update All") }
                            }
                        }
                    }

                    val lastRunIds = serverMemory.lastRunModIds
                    val currentEnabledSet = mods.filter { it.enabled }.map { it.id.lowercase(Locale.US) }.toSet()
                    val lastRunSet = lastRunIds.map { it.lowercase(Locale.US) }.toSet()
                    if (selectedServer != null && lastRunIds.isNotEmpty() && lastRunSet != currentEnabledSet) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
                        ) {
                            Row(modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Outlined.History, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Last run used ${lastRunIds.size} mod(s)", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                                TextButton(
                                    onClick = {
                                        scope.launch {
                                            val out = withContext(Dispatchers.IO) { modRepo.restoreLastRunMods() }
                                            banner = (out.errorMessage ?: "Restored last run (${out.autoChangedIds.size} mod(s)).") to (out.errorMessage != null)
                                            refreshTick++
                                        }
                                    },
                                ) { Text("Restore") }
                            }
                        }
                    }

                    // Search + Filter chips
                    if (mods.isNotEmpty()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                modifier = Modifier.weight(1f),
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                                trailingIcon = if (searchQuery.isNotEmpty()) {
                                    { IconButton(onClick = { searchQuery = "" }) { Icon(Icons.Outlined.Close, contentDescription = "Clear") } }
                                } else null,
                                placeholder = { Text("Search installed mods…", style = MaterialTheme.typography.bodySmall) },
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            DesktopModFilter.entries.forEach { f ->
                                val count = when (f) {
                                    DesktopModFilter.ALL -> mods.size
                                    DesktopModFilter.ENABLED -> enabledCount
                                    DesktopModFilter.SERVER_SAFE -> mods.count { it.parseError == null && it.side.isServerRelevant }
                                    DesktopModFilter.CLIENT_ONLY -> mods.count { it.side == ModSide.CLIENT }
                                    DesktopModFilter.ISSUES -> mods.count { it.hasIssues }
                                }
                                if (count > 0 || f == DesktopModFilter.ALL || f == DesktopModFilter.ENABLED) {
                                    FilterChip(
                                        selected = activeFilter == f,
                                        onClick = { activeFilter = f },
                                        label = { Text("${f.label} ($count)") },
                                    )
                                }
                            }
                        }
                    }

                    val filtered = remember(mods, searchQuery, activeFilter) {
                        val q = searchQuery.trim().lowercase(Locale.US)
                        mods.filter { m ->
                            val matchesQ = q.isEmpty() ||
                                m.displayName.lowercase(Locale.US).contains(q) ||
                                m.id.lowercase(Locale.US).contains(q) ||
                                (m.metadata?.author?.lowercase(Locale.US)?.contains(q) == true)
                            val matchesF = when (activeFilter) {
                                DesktopModFilter.ALL -> true
                                DesktopModFilter.ENABLED -> m.enabled
                                DesktopModFilter.SERVER_SAFE -> m.parseError == null && m.side.isServerRelevant
                                DesktopModFilter.CLIENT_ONLY -> m.side == ModSide.CLIENT
                                DesktopModFilter.ISSUES -> m.hasIssues
                            }
                            matchesQ && matchesF
                        }
                    }

                    if (mods.isEmpty()) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(32.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(Icons.Outlined.Extension, null, modifier = Modifier.size(44.dp), tint = MaterialTheme.colorScheme.primary)
                                Text("No Mods Installed Yet", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Text(
                                    "Download mods directly from Steam Mods or import local .tmod files. Every server shares your library and chooses its own active mods.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Button(onClick = { subTab = DesktopModsSubTab.STEAM_MODS }) {
                                        Icon(Icons.Outlined.CloudDownload, null, Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Browse Steam Mods")
                                    }
                                    OutlinedButton(onClick = { pickAndImportTmods() }) { Text("Import .tmod") }
                                }
                            }
                        }
                    } else if (filtered.isEmpty()) {
                        Text("No mods match your search/filter.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        LazyColumn(
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(bottom = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (wide) {
                                val pairs = filtered.chunked(2)
                                items(pairs, key = { p -> p.joinToString("-") { it.id } }) { pair ->
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        pair.forEach { mod ->
                                            Box(modifier = Modifier.weight(1f)) {
                                                DesktopModCard(
                                                    mod = mod,
                                                    onToggle = { handleToggle(mod, it) },
                                                    onClick = { inspectingModId = mod.id },
                                                )
                                            }
                                        }
                                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                                    }
                                }
                            } else {
                                items(filtered, key = { it.id }) { mod ->
                                    DesktopModCard(
                                        mod = mod,
                                        onToggle = { handleToggle(mod, it) },
                                        onClick = { inspectingModId = mod.id },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Inspect Installed Mod + Direct Mod Configs Dialog
    val inspectingMod = mods.firstOrNull { it.id == inspectingModId }
    if (inspectingMod != null) {
        LaunchedEffect(inspectingMod.id, selectedServer?.id, refreshTick) {
            if (selectedServer != null) {
                val cfgDir = paths.modConfigsDir(selectedServer.id)
                val (forMod, allCfgs) = withContext(Dispatchers.IO) {
                    ModConfigLocator.findConfigsForMod(cfgDir, inspectingMod.id) to ModConfigLocator.listAllConfigs(cfgDir)
                }
                inspectedConfigs = forMod
                allServerConfigs = allCfgs
            } else {
                inspectedConfigs = emptyList()
                allServerConfigs = emptyList()
            }
        }

        DesktopModDetailDialog(
            mod = inspectingMod,
            hasServer = selectedServer != null,
            modConfigs = inspectedConfigs,
            allConfigsCount = allServerConfigs.size,
            onToggle = { handleToggle(inspectingMod, it) },
            onOpenConfig = { cfg ->
                if (selectedServer != null) {
                    inspectingModId = null
                    onOpenConfigEditor(selectedServer.id, cfg.relativePath)
                }
            },
            onBrowseAllConfigs = {
                inspectingModId = null
                showAllConfigsDialog = true
            },
            onDownloadMissingDeps = { depNames ->
                inspectingModId = null
                busyMessage = "Downloading ${depNames.size} missing dependency(s)…"
                scope.launch {
                    var ok = 0
                    val fails = mutableListOf<String>()
                    withContext(Dispatchers.IO) {
                        for (depName in depNames) {
                            try {
                                busyMessage = "Searching Workshop for $depName…"
                                val found = workshop.findModByInternalName(depName)
                                    ?: throw IllegalStateException("Not found on Steam Workshop")
                                val dl = workshop.download(DesktopWorkshopBridge.APP_TMODLOADER, found.id) { m, _ ->
                                    busyMessage = "$depName: $m"
                                }
                                workshop.installDownload(dl, selectedServer?.id, isPlugin = false, autoEnable = true)
                                ok++
                            } catch (e: Throwable) {
                                fails.add("$depName: ${e.message}")
                            }
                        }
                        if (selectedServer != null && ok > 0) {
                            modRepo.setModEnabled(inspectingMod.id, true)
                        }
                    }
                    busyMessage = null
                    banner = if (fails.isEmpty()) "Downloaded $ok dependency(s) and enabled ${inspectingMod.displayName}." to false
                    else "Downloaded $ok; failed: ${fails.first()}" to true
                    refreshTick++
                }
            },
            onDelete = {
                inspectingModId = null
                scope.launch {
                    withContext(Dispatchers.IO) { modRepo.deleteMod(inspectingMod) }
                    banner = "Deleted ${inspectingMod.displayName} from Shared Library." to false
                    refreshTick++
                }
            },
            onDismiss = { inspectingModId = null },
        )
    }

    if (showAllConfigsDialog && selectedServer != null) {
        AlertDialog(
            onDismissRequest = { showAllConfigsDialog = false },
            containerColor = readableDialogContainerColor(),
            title = { Text("${selectedServer.name} Mod Configs") },
            text = {
                if (allServerConfigs.isEmpty()) {
                    Text("No SaveData/ModConfigs JSON files exist yet. Start the server once with mods enabled.", style = MaterialTheme.typography.bodySmall)
                } else {
                    LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(allServerConfigs, key = { it.fileName }) { cfg ->
                            Surface(
                                onClick = {
                                    showAllConfigsDialog = false
                                    onOpenConfigEditor(selectedServer.id, cfg.relativePath)
                                },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            ) {
                                Text(cfg.fileName, modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showAllConfigsDialog = false }) { Text("Close") } },
        )
    }

    if (showPacksDialog && selectedServer != null) {
        var newPackName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showPacksDialog = false },
            containerColor = readableDialogContainerColor(),
            title = { Text("Mod Packs (${selectedServer.name})") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = newPackName,
                            onValueChange = { newPackName = it },
                            singleLine = true,
                            label = { Text("Save current ($enabledCount mods)") },
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            onClick = {
                                val nm = newPackName.trim()
                                if (nm.isNotEmpty()) {
                                    newPackName = ""
                                    scope.launch {
                                        val saved = withContext(Dispatchers.IO) { modRepo.saveModPack(nm) }
                                        banner = "Saved pack '${saved.name}' (${saved.modIds.size} mods)." to false
                                        refreshTick++
                                    }
                                }
                            },
                            enabled = newPackName.isNotBlank(),
                        ) { Text("Save") }
                    }
                    if (packs.isEmpty()) {
                        Text("No saved packs yet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        packs.forEach { pack ->
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            ) {
                                Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(pack.name, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                                        Text("${pack.modIds.size} mod(s)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    TextButton(
                                        onClick = {
                                            showPacksDialog = false
                                            scope.launch {
                                                val out = withContext(Dispatchers.IO) { modRepo.applyModPack(pack) }
                                                banner = (out.errorMessage ?: "Applied pack '${pack.name}'.") to (out.errorMessage != null)
                                                refreshTick++
                                            }
                                        },
                                    ) { Text("Apply") }
                                    IconButton(
                                        onClick = {
                                            scope.launch {
                                                withContext(Dispatchers.IO) { modRepo.deleteModPack(pack.name) }
                                                refreshTick++
                                            }
                                        },
                                    ) { Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete pack") }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showPacksDialog = false }) { Text("Close") } },
        )
    }

    if (showCopyDialog && selectedServer != null) {
        val others = tmlServers.filter { it.id != selectedServer.id }
        AlertDialog(
            onDismissRequest = { showCopyDialog = false },
            containerColor = readableDialogContainerColor(),
            title = { Text("Copy Active Mods into ${selectedServer.name}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    others.forEach { src ->
                        OutlinedButton(
                            onClick = {
                                showCopyDialog = false
                                scope.launch {
                                    val count = withContext(Dispatchers.IO) {
                                        val srcRepo = DesktopModRepository(paths.modsDir(src.id), libDir)
                                        modRepo.copyModsFrom(srcRepo, copyEnabledState = true)
                                    }
                                    banner = "Copied $count active mod(s) from ${src.name}." to false
                                    refreshTick++
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(src.name) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showCopyDialog = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun DesktopModCard(
    mod: InstalledModItem,
    onToggle: (Boolean) -> Unit,
    onClick: () -> Unit,
) {
    val iconBitmap by produceState<ImageBitmap?>(null, mod.file.absolutePath, mod.file.lastModified()) {
        value = withContext(Dispatchers.IO) { DesktopImageCache.loadTmodIcon(mod.file) }
    }
    val borderColor = when {
        mod.parseError != null || (mod.enabled && mod.missingRequiredDeps.isNotEmpty()) -> MaterialTheme.colorScheme.error.copy(alpha = 0.65f)
        mod.enabled && mod.side == ModSide.CLIENT -> AmberFg.copy(alpha = 0.65f)
        mod.enabled -> MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
        else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
    }

    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = if (mod.enabled) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(if (mod.enabled) 1.5.dp else 1.dp, borderColor),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                modifier = Modifier.size(44.dp),
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
            ) {
                if (iconBitmap != null) {
                    Image(iconBitmap!!, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                } else {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Outlined.Extension, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(mod.displayName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val sub = buildList {
                    mod.metadata?.version?.takeIf { it.isNotBlank() }?.let { add("v$it") }
                    mod.metadata?.author?.takeIf { it.isNotBlank() }?.let { add(it) }
                    add(formatBytes(mod.sizeBytes))
                }.joinToString(" · ")
                Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    SmallTagPill(
                        text = when (mod.side) {
                            ModSide.BOTH -> "Both"
                            ModSide.SERVER -> "Server"
                            ModSide.NO_SYNC -> "NoSync"
                            ModSide.CLIENT -> "Client-Only"
                        },
                        bg = if (mod.side == ModSide.CLIENT) AmberBg else MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                        fg = if (mod.side == ModSide.CLIENT) AmberFg else MaterialTheme.colorScheme.primary,
                    )
                    if (!mod.workshopId.isNullOrBlank()) {
                        SmallTagPill("Steam", SteamBg, SteamBlue)
                    }
                    if (mod.metadata?.isLegacyLoaderVersion == true) {
                        SmallTagPill("Legacy tML", AmberBg, AmberFg)
                    }
                    if (mod.missingRequiredDeps.isNotEmpty()) {
                        SmallTagPill("Missing ${mod.missingRequiredDeps.size} dep(s)", MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer)
                    }
                }
            }
            Spacer(Modifier.width(8.dp))
            Switch(checked = mod.enabled, onCheckedChange = onToggle, enabled = mod.parseError == null)
        }
    }
}

@Composable
private fun DesktopModDetailDialog(
    mod: InstalledModItem,
    hasServer: Boolean,
    modConfigs: List<ModConfigFile>,
    allConfigsCount: Int,
    onToggle: (Boolean) -> Unit,
    onOpenConfig: (ModConfigFile) -> Unit,
    onBrowseAllConfigs: () -> Unit,
    onDownloadMissingDeps: (List<String>) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val missingDepNames = (mod.missingRequiredDeps.map { it.modId } + mod.startBlockingDeps.map { it.dependency }).distinctBy { it.lowercase() }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = readableDialogContainerColor(),
        title = {
            Column {
                Text(mod.displayName, fontWeight = FontWeight.Bold)
                Text(mod.id, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                mod.metadata?.let { meta ->
                    Text("Version ${meta.version} · Author: ${meta.author.ifBlank { "Unknown" }} · ${formatBytes(mod.sizeBytes)}", style = MaterialTheme.typography.bodySmall)
                    if (meta.description.isNotBlank()) {
                        Text(TerrariaTextCleaner.stripTags(meta.description).take(800), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (missingDepNames.isNotEmpty()) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Missing required dependencies: ${missingDepNames.joinToString()}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
                            Button(onClick = { onDownloadMissingDeps(missingDepNames) }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Outlined.CloudDownload, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Download Missing Dependencies")
                            }
                        }
                    }
                }

                if (hasServer) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Outlined.Tune, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Mod Config (${modConfigs.size})", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                if (allConfigsCount > modConfigs.size) {
                                    TextButton(onClick = onBrowseAllConfigs) { Text("All ($allConfigsCount)") }
                                }
                            }
                            if (modConfigs.isEmpty()) {
                                Text(
                                    "No SaveData/ModConfigs/${mod.id}_*.json file yet. Start the server once with this mod enabled to generate its default config.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            } else {
                                modConfigs.forEach { cfg ->
                                    Surface(
                                        onClick = { onOpenConfig(cfg) },
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(8.dp),
                                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                    ) {
                                        Row(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Text(cfg.displayName, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Edit", modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onDelete) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                Button(onClick = { onToggle(!mod.enabled); onDismiss() }, enabled = mod.parseError == null) {
                    Text(if (mod.enabled) "Disable" else "Enable")
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

@Composable
private fun DesktopWorkshopBrowser(
    workshop: DesktopWorkshopBridge,
    appId: Int,
    isPluginMode: Boolean,
    selectedServer: ServerConfig?,
    libraryMemory: ServerModMemoryState,
    serverMemory: ServerModMemoryState,
    installedModIdsLower: Set<String>,
    onInstalled: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val wide = LocalIsWideLayout.current
    val scope = rememberCoroutineScope()
    val bridgeReady = remember { workshop.isBridgeAvailable() }

    var searchInput by remember { mutableStateOf("") }
    var submittedSearch by remember { mutableStateOf("") }
    var selectedSort by remember { mutableStateOf("popular") }
    var page by remember { mutableIntStateOf(1) }
    var reloadNonce by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var items by remember { mutableStateOf<List<DesktopWorkshopItem>>(emptyList()) }
    var total by remember { mutableStateOf(0L) }
    var downloadingId by remember { mutableStateOf<String?>(null) }
    var downloadStatus by remember { mutableStateOf<String?>(null) }
    var inspectingItem by remember { mutableStateOf<DesktopWorkshopItem?>(null) }
    var showCollectionDialog by remember { mutableStateOf(false) }

    val sortOptions = listOf("popular" to "Popular", "subscribed" to "Most Subscribed", "updated" to "Updated", "rated" to "Top Rated")
    val categoryTag = if (isPluginMode) "Server" else null

    LaunchedEffect(bridgeReady, appId, categoryTag, selectedSort, submittedSearch, page, reloadNonce) {
        if (!bridgeReady) return@LaunchedEffect
        loading = true
        errorText = null
        val res = withContext(Dispatchers.IO) {
            runCatching {
                val numeric = submittedSearch.trim().takeIf { it.length >= 5 && it.all(Char::isDigit) }
                if (numeric != null) {
                    val one = workshop.getDetails(appId, numeric)
                    DesktopWorkshopQueryResult(appId, 1L, listOf(one))
                } else {
                    workshop.query(appId, selectedSort, page, 24, submittedSearch.ifBlank { null }, categoryTag)
                }
            }
        }
        loading = false
        res.onSuccess {
            items = it.items
            total = it.total
        }.onFailure { err ->
            errorText = err.message ?: "Workshop query failed."
        }
    }

    fun startDownload(item: DesktopWorkshopItem, includeDeps: Boolean) {
        if (downloadingId != null) return
        downloadingId = item.id
        downloadStatus = "Downloading ${TerrariaTextCleaner.stripTags(item.title)}…"
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val installedWids = (libraryMemory.workshopRecords.values.map { it.workshopId } +
                        serverMemory.workshopRecords.values.map { it.workshopId }).toSet()
                    if (includeDeps && item.dependencyIds.isNotEmpty()) {
                        for (depId in item.dependencyIds) {
                            if (depId in installedWids) continue
                            downloadStatus = "Downloading dependency #$depId…"
                            val depDl = workshop.download(appId, depId) { m, _ -> downloadStatus = "Dependency #$depId: $m" }
                            workshop.installDownload(depDl, selectedServer?.id, isPlugin = false, autoEnable = true)
                        }
                    }
                    val dl = workshop.download(appId, item.id) { m, _ -> downloadStatus = "${item.title}: $m" }
                    workshop.installDownload(dl, selectedServer?.id, isPlugin = isPluginMode, autoEnable = selectedServer != null)
                }
            }
            downloadingId = null
            downloadStatus = null
            res.onSuccess { name -> onInstalled("Installed $name from Steam Workshop.") }
                .onFailure { err -> errorText = "Download failed: ${err.message}" }
        }
    }

    if (!bridgeReady) {
        Surface(
            modifier = modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Column(modifier = Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Steam Workshop Bridge Not Bundled", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    "Build via GitHub Actions (which publishes and bundles workshop-bridge/) or run `dotnet publish workshop-bridge/PocketHoster.Workshop.csproj -c Release -o workshop-bridge/publish` locally. Local .tmod import still works right now.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        return
    }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = searchInput,
                onValueChange = { searchInput = it },
                modifier = Modifier
                    .weight(1f)
                    .onPreviewKeyEvent { ev ->
                        if (ev.type == KeyEventType.KeyDown && (ev.key == Key.Enter || ev.key == Key.NumPadEnter)) {
                            submittedSearch = searchInput.trim()
                            page = 1
                            true
                        } else false
                    },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                placeholder = { Text("Search Steam Workshop or paste Mod ID and press Enter…", style = MaterialTheme.typography.bodySmall) },
                trailingIcon = {
                    Row {
                        if (searchInput.isNotEmpty()) {
                            IconButton(onClick = { searchInput = ""; submittedSearch = ""; page = 1 }) {
                                Icon(Icons.Outlined.Close, contentDescription = "Clear")
                            }
                        }
                        IconButton(onClick = { submittedSearch = searchInput.trim(); page = 1; reloadNonce++ }) {
                            Icon(Icons.Outlined.Refresh, contentDescription = "Search")
                        }
                    }
                },
            )
            if (!isPluginMode) {
                OutlinedButton(
                    onClick = { showCollectionDialog = true },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.height(52.dp),
                ) {
                    Icon(Icons.Outlined.CollectionsBookmark, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Import Collection")
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            sortOptions.forEach { (key, label) ->
                FilterChip(
                    selected = selectedSort == key,
                    onClick = { selectedSort = key; page = 1 },
                    label = { Text(label) },
                )
            }
            if (total > 0) {
                Spacer(Modifier.width(8.dp))
                Text("${total} results · Page $page", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        if (downloadStatus != null) {
            Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(downloadStatus.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
        }

        errorText?.let { err ->
            Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.errorContainer) {
                Text(err, modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
            }
        }

        if (loading && items.isEmpty()) {
            Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val rows = if (wide) items.chunked(2) else items.map { listOf(it) }
                items(rows, key = { r -> r.joinToString("-") { it.id } }) { pair ->
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        pair.forEach { item ->
                            val isInstalled = libraryMemory.isWorkshopItemInstalled(item.appId, item.id) ||
                                (item.internalName.isNotBlank() && item.internalName.lowercase(Locale.US) in installedModIdsLower)
                            Box(modifier = Modifier.weight(1f)) {
                                DesktopWorkshopCard(
                                    item = item,
                                    isInstalled = isInstalled,
                                    busy = downloadingId != null,
                                    onClick = { inspectingItem = item },
                                    onInstall = { startDownload(item, includeDeps = item.dependencyIds.isNotEmpty()) },
                                )
                            }
                        }
                        if (wide && pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(onClick = { if (page > 1) page-- }, enabled = page > 1 && !loading) { Text("Previous") }
                        Spacer(Modifier.width(12.dp))
                        Text("Page $page", style = MaterialTheme.typography.labelMedium)
                        Spacer(Modifier.width(12.dp))
                        OutlinedButton(onClick = { page++ }, enabled = items.size >= 20 && !loading) { Text("Next") }
                    }
                }
            }
        }
    }

    inspectingItem?.let { item ->
        val cleanTitle = TerrariaTextCleaner.stripTags(item.title).ifBlank { "#${item.id}" }
        val cleanDesc = TerrariaTextCleaner.stripTags(item.fullDescription.ifBlank { item.description })
        AlertDialog(
            onDismissRequest = { inspectingItem = null },
            containerColor = readableDialogContainerColor(),
            title = { Text(cleanTitle, fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SmallTagPill("ID ${item.id}", SteamBg, SteamBlue)
                        if (item.author.isNotBlank()) SmallTagPill("By ${item.author}", MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant)
                        if (item.subscriptions > 0) SmallTagPill("${compactCount(item.subscriptions)} subs", MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant)
                        if (item.fileSizeBytes > 0) SmallTagPill(formatBytes(item.fileSizeBytes), MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (item.dependencyIds.isNotEmpty()) {
                        Text("Required Dependencies: ${item.dependencyIds.joinToString { "#$it" }}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                    Text(cleanDesc.take(2500).ifBlank { "No description." }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (item.dependencyIds.isNotEmpty()) {
                        OutlinedButton(
                            onClick = { inspectingItem = null; startDownload(item, includeDeps = false) },
                            enabled = downloadingId == null,
                        ) { Text("Mod Only") }
                        Button(
                            onClick = { inspectingItem = null; startDownload(item, includeDeps = true) },
                            enabled = downloadingId == null,
                        ) { Text("Install + ${item.dependencyIds.size} Dep(s)") }
                    } else {
                        Button(
                            onClick = { inspectingItem = null; startDownload(item, includeDeps = false) },
                            enabled = downloadingId == null,
                        ) { Text("Install") }
                    }
                }
            },
            dismissButton = { TextButton(onClick = { inspectingItem = null }) { Text("Close") } },
        )
    }

    if (showCollectionDialog) {
        var input by remember { mutableStateOf("") }
        var colLoading by remember { mutableStateOf(false) }
        var colInstalling by remember { mutableStateOf(false) }
        var colProgress by remember { mutableStateOf<String?>(null) }
        var colErr by remember { mutableStateOf<String?>(null) }
        var preview by remember { mutableStateOf<DesktopCollectionPreview?>(null) }
        var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
        val installedWids = remember(libraryMemory, serverMemory) {
            (libraryMemory.workshopRecords.values.map { it.workshopId } + serverMemory.workshopRecords.values.map { it.workshopId }).filter { it.isNotBlank() }.toSet()
        }

        AlertDialog(
            onDismissRequest = { if (!colInstalling) showCollectionDialog = false },
            containerColor = readableDialogContainerColor(),
            title = { Text("Import Steam Workshop Collection") },
            text = {
                Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = input,
                            onValueChange = { input = it; colErr = null },
                            singleLine = true,
                            enabled = !colLoading && !colInstalling,
                            placeholder = { Text("Paste Collection URL or ID…", style = MaterialTheme.typography.bodySmall) },
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            onClick = {
                                colLoading = true; colErr = null
                                scope.launch {
                                    val res = withContext(Dispatchers.IO) {
                                        runCatching { workshop.previewCollection(input, installedWids, installedModIdsLower) }
                                    }
                                    colLoading = false
                                    res.onSuccess { p ->
                                        preview = p
                                        selectedIds = p.entries.filter { it.selectedByDefault }.map { it.summary.id }.toSet()
                                    }.onFailure { colErr = it.message }
                                }
                            },
                            enabled = input.isNotBlank() && !colLoading && !colInstalling,
                        ) { Text(if (colLoading) "…" else "Load") }
                    }
                    if (colLoading || colInstalling) {
                        colProgress?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    colErr?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                    preview?.let { col ->
                        Text("${col.entries.size} mod(s) · ${selectedIds.size} selected (Server-Safe pre-selected)", style = MaterialTheme.typography.labelMedium)
                        LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(col.entries, key = { it.summary.id }) { entry ->
                                val checked = entry.summary.id in selectedIds
                                Row(
                                    modifier = Modifier.fillMaxWidth().clickable(enabled = !colInstalling) {
                                        selectedIds = if (checked) selectedIds - entry.summary.id else selectedIds + entry.summary.id
                                    },
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Checkbox(
                                        checked = checked,
                                        enabled = !colInstalling,
                                        onCheckedChange = { c ->
                                            selectedIds = if (c) selectedIds + entry.summary.id else selectedIds - entry.summary.id
                                        },
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(TerrariaTextCleaner.stripTags(entry.summary.title).ifBlank { "#${entry.summary.id}" }, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        val tags = buildList {
                                            if (entry.summary.modSide.isNotBlank()) add(entry.summary.modSide)
                                            if (entry.alreadyInstalled) add("Installed")
                                            if (entry.isClientOnly) add("Client-Only")
                                        }.joinToString(" · ")
                                        if (tags.isNotEmpty()) Text(tags, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                val chosen = preview?.entries?.filter { it.summary.id in selectedIds }?.map { it.summary }.orEmpty()
                Button(
                    onClick = {
                        colInstalling = true
                        colProgress = "Installing ${chosen.size} mod(s)…"
                        scope.launch {
                            val r = withContext(Dispatchers.IO) {
                                workshop.installCollection(chosen, selectedServer?.id, installedWids) { colProgress = it }
                            }
                            colInstalling = false
                            showCollectionDialog = false
                            onInstalled("Installed ${r.installedCount} collection mod(s) (+ ${r.dependenciesInstalled} dep(s)).")
                        }
                    },
                    enabled = chosen.isNotEmpty() && !colInstalling,
                ) { Text("Install (${chosen.size})") }
            },
            dismissButton = { TextButton(onClick = { showCollectionDialog = false }, enabled = !colInstalling) { Text("Cancel") } },
        )
    }
}

@Composable
private fun DesktopWorkshopCard(
    item: DesktopWorkshopItem,
    isInstalled: Boolean,
    busy: Boolean,
    onClick: () -> Unit,
    onInstall: () -> Unit,
) {
    val thumb by produceState<ImageBitmap?>(null, item.previewUrl) {
        value = withContext(Dispatchers.IO) { DesktopImageCache.loadRemoteThumbnail(item.previewUrl) }
    }
    val cleanTitle = remember(item.title) { TerrariaTextCleaner.stripTags(item.title).ifBlank { "#${item.id}" } }
    val cleanDesc = remember(item.description) { TerrariaTextCleaner.stripTags(item.description) }

    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(modifier = Modifier.size(54.dp), shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                if (thumb != null) {
                    Image(thumb!!, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                } else {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Outlined.Extension, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(cleanTitle, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (cleanDesc.isNotBlank()) {
                    Text(cleanDesc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                val meta = buildList {
                    if (item.subscriptions > 0) add("${compactCount(item.subscriptions)} subs")
                    if (item.fileSizeBytes > 0) add(formatBytes(item.fileSizeBytes))
                    if (item.modSide.isNotBlank()) add(item.modSide)
                }.joinToString(" · ")
                Text(meta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = onInstall,
                enabled = !busy,
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text(if (isInstalled) "Reinstall" else "Install", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun SmallTagPill(text: String, bg: Color, fg: Color) {
    Surface(shape = RoundedCornerShape(50), color = bg) {
        Text(text, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall, color = fg, fontWeight = FontWeight.Medium)
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> "${bytes / 1024L} KB"
    else -> "$bytes B"
}

private fun compactCount(count: Long): String = when {
    count >= 1_000_000L -> String.format(Locale.US, "%.1fM", count / 1_000_000.0)
    count >= 1_000L -> String.format(Locale.US, "%.1fK", count / 1_000.0)
    else -> count.toString()
}
