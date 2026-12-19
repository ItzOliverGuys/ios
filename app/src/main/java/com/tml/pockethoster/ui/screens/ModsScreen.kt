package com.tml.pockethoster.ui.screens

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ClearAll
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.tml.pockethoster.R
import com.tml.pockethoster.data.InstalledModItem
import com.tml.pockethoster.data.ModPack
import com.tml.pockethoster.data.ModRepository
import com.tml.pockethoster.data.ServerModMemoryState
import com.tml.pockethoster.data.ServerRuntimePaths
import com.tml.pockethoster.provider.ServerDocumentsProvider
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.ui.components.EmptyState
import com.tml.pockethoster.ui.components.GridBackground
import com.tml.pockethoster.ui.components.ModDetailBottomSheet
import com.tml.pockethoster.ui.components.ModFilter
import com.tml.pockethoster.ui.components.ModItemCard
import com.tml.pockethoster.ui.components.ModPacksDialog
import com.tml.pockethoster.ui.components.ModSearchAndFilterBar
import com.tml.pockethoster.ui.components.ModSummaryBanner
import com.tml.pockethoster.ui.components.ScreenHeader
import com.tml.pockethoster.ui.components.SteamWorkshopPanel
import com.tml.pockethoster.ui.components.WorkshopBrowseMode
import com.tml.pockethoster.ui.components.filterMods
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class ModsSubTab(val label: String) {
    INSTALLED("Installed"),
    STEAM_MODS("Steam Mods"),
    STEAM_PLUGINS("Steam Plugins"),
}

@Composable
fun ModsScreen(
    servers: List<ServerConfig>,
    selectedServer: ServerConfig?,
    linuxReady: Boolean,
    onSelectServer: (ServerConfig) -> Unit,
    onOpenFiles: (ServerConfig) -> Unit,
    onModsChanged: () -> Unit,
    onBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    /** Opens straight on the Steam Workshop browser (Steam Mods) instead of Installed. */
    openOnWorkshop: Boolean = false,
    /** Opens on Steam Mods with this search filled in (a missing dependency's name). */
    workshopSearch: String? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var subTab by rememberSaveable {
        mutableStateOf(if (openOnWorkshop || workshopSearch != null) ModsSubTab.STEAM_MODS else ModsSubTab.INSTALLED)
    }
    LaunchedEffect(openOnWorkshop, workshopSearch) {
        if (openOnWorkshop || workshopSearch != null) {
            subTab = ModsSubTab.STEAM_MODS
        }
    }
    var mods by remember { mutableStateOf<List<InstalledModItem>>(emptyList()) }
    var packs by remember { mutableStateOf<List<ModPack>>(emptyList()) }
    var serverMemory by remember { mutableStateOf(ServerModMemoryState()) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var activeFilter by rememberSaveable { mutableStateOf(ModFilter.ALL) }
    var feedbackBanner by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var inspectingModId by remember { mutableStateOf<String?>(null) }
    var showPacksDialog by remember { mutableStateOf(false) }
    var showCopyFromServerDialog by remember { mutableStateOf(false) }

    if (onBack != null) {
        BackHandler { onBack() }
    }
    val filesDir = context.filesDir
    val modRepo = remember(selectedServer?.id) {
        selectedServer?.let { ModRepository(ServerRuntimePaths.modsDir(filesDir, it.id)) }
    }

    val importModsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        val repo = modRepo ?: return@rememberLauncherForActivityResult
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            val (imported, failed) = withContext(Dispatchers.IO) {
                importModUris(context, uris, repo)
            }
            feedbackBanner = when {
                failed.isEmpty() -> "Imported ${imported.size} mod(s): ${imported.take(3).joinToString()}" to false
                imported.isEmpty() -> "Import failed: ${failed.first()}" to true
                else -> "Imported ${imported.size} mod(s), ${failed.size} failed (${failed.first()})" to true
            }
            runCatching { ServerDocumentsProvider.notifyAll(context) }
            refreshTick++
            onModsChanged()
        }
    }

    val importLocalPluginLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        val server = selectedServer ?: return@rememberLauncherForActivityResult
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val name = queryDocDisplayName(context, uri) ?: "plugin.dll"
                    if (name.endsWith(".tmod", ignoreCase = true)) {
                        val repo = ModRepository(ServerRuntimePaths.modsDir(filesDir, server.id))
                        val meta = context.contentResolver.openInputStream(uri)?.use { stream ->
                            repo.importModStream(stream, name)
                        } ?: error("Unable to open selected file")
                        repo.memoryStore.recordWorkshopModInstalled(
                            modId = meta.name,
                            workshopId = "",
                            title = meta.cleanTitle,
                            version = meta.version,
                            isPlugin = true,
                        )
                        "Imported plugin mod: ${meta.cleanTitle}"
                    } else {
                        val pluginsDir = ServerRuntimePaths.pluginsDir(filesDir, server.id).apply { mkdirs() }
                        val safeName = name.replace(Regex("""[\\/:*?"<>|]"""), "_")
                        val dest = File(pluginsDir, safeName)
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            FileOutputStream(dest).use { out -> input.copyTo(out) }
                        } ?: error("Unable to open selected file")
                        "Imported plugin file '${dest.name}' to SaveData/Plugins/"
                    }
                }
            }
            feedbackBanner = result.fold(
                onSuccess = { msg -> msg to false },
                onFailure = { err -> "Plugin import failed: ${err.message}" to true },
            )
            runCatching { ServerDocumentsProvider.notifyAll(context) }
            refreshTick++
            onModsChanged()
        }
    }

    LaunchedEffect(selectedServer?.id, refreshTick) {
        val repo = modRepo ?: return@LaunchedEffect
        val (loadedMods, loadedPacks, loadedMemory) = withContext(Dispatchers.IO) {
            selectedServer?.let { ServerRuntimePaths.ensureSubdirectories(filesDir, it.id) }
            Triple(repo.listMods(), repo.listModPacks(), repo.memoryStore.load())
        }
        mods = loadedMods
        packs = loadedPacks
        serverMemory = loadedMemory
    }

    fun handleToggle(mod: InstalledModItem, enable: Boolean) {
        val repo = modRepo ?: return
        scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                repo.setModEnabled(mod.id, enable)
            }
            if (outcome.succeeded) {
                if (outcome.autoChangedIds.isNotEmpty()) {
                    val verb = if (enable) "Auto-enabled dependencies" else "Auto-disabled dependents"
                    feedbackBanner = "$verb: ${outcome.autoChangedIds.joinToString(", ")}" to false
                } else {
                    feedbackBanner = null
                }
            } else {
                feedbackBanner = (outcome.errorMessage ?: "Unable to toggle ${mod.displayName}") to true
            }
            runCatching { ServerDocumentsProvider.notifyAll(context) }
            refreshTick++
            onModsChanged()
        }
    }

    val visibleMods = remember(mods, searchQuery, activeFilter) {
        filterMods(mods, searchQuery, activeFilter)
    }
    val installedIdsLower = remember(mods) {
        mods.map { it.id.lowercase(Locale.US) }.toSet()
    }
    val currentEnabledSorted = remember(mods) {
        mods.filter { it.enabled }.map { it.id }.sorted()
    }
    val hasDifferentLastRun = serverMemory.lastRunAtMillis > 0L &&
        serverMemory.lastRunModIds.sorted() != currentEnabledSorted

    Box(
        modifier = modifier
            .fillMaxSize()
            .then(if (onBack != null) Modifier.statusBarsPadding().navigationBarsPadding() else Modifier),
        contentAlignment = Alignment.TopCenter,
    ) {
        GridBackground(modifier = Modifier.matchParentSize())
        Column(
            modifier = Modifier
                .widthIn(max = 680.dp)
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onBack != null) {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.back),
                        )
                    }
                }
                ScreenHeader(
                    title = stringResource(R.string.mods_title),
                    subtitle = stringResource(R.string.mods_subtitle),
                    modifier = Modifier.weight(1f),
                )
                if (selectedServer != null) {
                    IconButton(onClick = { onOpenFiles(selectedServer) }) {
                        Icon(
                            imageVector = Icons.Outlined.FolderOpen,
                            contentDescription = stringResource(R.string.files_shortcut),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }

            if (servers.isEmpty() || selectedServer == null) {
                Spacer(modifier = Modifier.height(8.dp))
                EmptyState(
                    icon = Icons.Outlined.Extension,
                    title = stringResource(R.string.mods_empty_server_title),
                    description = stringResource(R.string.mods_empty_server_description),
                    modifier = Modifier.weight(1f),
                )
                return@Column
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Server selector strip (each server has its own isolated Mods/ & mod-memory.json)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                servers.forEach { server ->
                    FilterChip(
                        selected = server.id == selectedServer.id,
                        onClick = {
                            onSelectServer(server)
                            feedbackBanner = null
                        },
                        label = { Text(server.name) },
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // 3-way Segmented Sub-Tab Bar: Installed | Steam Mods | Steam Plugins
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    ModsSubTab.entries.forEach { tab ->
                        val selected = subTab == tab
                        Surface(
                            onClick = { subTab = tab },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0f)
                            },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (tab != ModsSubTab.INSTALLED) {
                                    Icon(
                                        imageVector = Icons.Outlined.CloudDownload,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp),
                                        tint = if (selected) {
                                            MaterialTheme.colorScheme.onPrimary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                }
                                Text(
                                    text = tab.label,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.onPrimary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Sub-tab content
            when (subTab) {
                ModsSubTab.STEAM_MODS -> {
                    SteamWorkshopPanel(
                        mode = WorkshopBrowseMode.MODS,
                        server = selectedServer,
                        serverMemory = serverMemory,
                        installedModIdsLower = installedIdsLower,
                        linuxReady = linuxReady,
                        onItemInstalled = { msg ->
                            feedbackBanner = msg to false
                            refreshTick++
                            onModsChanged()
                        },
                        modifier = Modifier.weight(1f),
                        initialSearch = workshopSearch,
                    )
                }

                ModsSubTab.STEAM_PLUGINS -> {
                    SteamWorkshopPanel(
                        mode = WorkshopBrowseMode.PLUGINS,
                        server = selectedServer,
                        serverMemory = serverMemory,
                        installedModIdsLower = installedIdsLower,
                        linuxReady = linuxReady,
                        onImportLocalPlugin = { importLocalPluginLauncher.launch(arrayOf("*/*")) },
                        onItemInstalled = { msg ->
                            feedbackBanner = msg to false
                            refreshTick++
                            onModsChanged()
                        },
                        modifier = Modifier.weight(1f),
                    )
                }

                ModsSubTab.INSTALLED -> {
                    ModSummaryBanner(
                        mods = mods,
                        onDisableClientOnly = {
                            val repo = modRepo ?: return@ModSummaryBanner
                            scope.launch {
                                val disabledCount = withContext(Dispatchers.IO) { repo.disableClientOnlyMods() }
                                feedbackBanner = "Disabled $disabledCount client-only mod(s)." to false
                                refreshTick++
                                onModsChanged()
                            }
                        },
                    )

                    if (hasDifferentLastRun) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.History,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Last run memory: ${serverMemory.lastRunModIds.size} mod(s)",
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(
                                    onClick = {
                                        val repo = modRepo ?: return@TextButton
                                        scope.launch {
                                            val out = withContext(Dispatchers.IO) { repo.restoreLastRunMods() }
                                            feedbackBanner = (out.errorMessage
                                                ?: "Restored ${selectedServer.name}'s last run (${out.autoChangedIds.size} mod(s)).") to (out.errorMessage != null)
                                            refreshTick++
                                            onModsChanged()
                                        }
                                    },
                                ) {
                                    Text("Restore", fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    // Action strip
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = { importModsLauncher.launch(arrayOf("*/*")) },
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        ) {
                            Icon(Icons.Outlined.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.mods_import))
                        }

                        OutlinedButton(
                            onClick = { showPacksDialog = true },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        ) {
                            Icon(Icons.Outlined.Inventory2, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("${stringResource(R.string.mods_packs)} (${packs.size})")
                        }

                        if (servers.size > 1) {
                            OutlinedButton(
                                onClick = { showCopyFromServerDialog = true },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            ) {
                                Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Copy Server")
                            }
                        }

                        OutlinedButton(
                            onClick = {
                                val repo = modRepo ?: return@OutlinedButton
                                scope.launch {
                                    val outcome = withContext(Dispatchers.IO) { repo.enableAllServerSafe() }
                                    feedbackBanner = (outcome.errorMessage ?: "Enabled ${outcome.autoChangedIds.size} server-safe mod(s).") to (outcome.errorMessage != null)
                                    refreshTick++
                                    onModsChanged()
                                }
                            },
                            enabled = mods.isNotEmpty(),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        ) {
                            Icon(Icons.Outlined.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.mods_enable_safe))
                        }

                        OutlinedButton(
                            onClick = {
                                val repo = modRepo ?: return@OutlinedButton
                                scope.launch {
                                    withContext(Dispatchers.IO) { repo.disableAll() }
                                    feedbackBanner = "Disabled all mods." to false
                                    refreshTick++
                                    onModsChanged()
                                }
                            },
                            enabled = mods.any { it.enabled },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        ) {
                            Icon(Icons.Outlined.ClearAll, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.mods_disable_all))
                        }
                    }

                    feedbackBanner?.let { (message, isErr) ->
                        Spacer(modifier = Modifier.height(8.dp))
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            color = if (isErr) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer,
                        ) {
                            Text(
                                text = message,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isErr) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                    }

                    if (mods.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(10.dp))
                        ModSearchAndFilterBar(
                            query = searchQuery,
                            onQueryChange = { searchQuery = it },
                            selectedFilter = activeFilter,
                            onSelectFilter = { activeFilter = it },
                            mods = mods,
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    if (mods.isEmpty()) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(24.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 24.dp, vertical = 28.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Extension,
                                    contentDescription = null,
                                    modifier = Modifier.size(46.dp),
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                                Spacer(modifier = Modifier.height(10.dp))
                                Text(
                                    text = stringResource(R.string.mods_empty_list_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.Center,
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = "Browse Steam Mods or Steam Plugins above, or import local .tmod files into '${selectedServer.name}'.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                )
                                Spacer(modifier = Modifier.height(14.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(onClick = { subTab = ModsSubTab.STEAM_MODS }) {
                                        Icon(Icons.Outlined.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Steam Mods")
                                    }
                                    OutlinedButton(onClick = { importModsLauncher.launch(arrayOf("*/*")) }) {
                                        Text("Import .tmod")
                                    }
                                }
                            }
                        }
                    } else if (visibleMods.isEmpty()) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                        ) {
                            Text(
                                text = "No mods match your current search or filter.",
                                modifier = Modifier.padding(16.dp),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            contentPadding = PaddingValues(bottom = 20.dp),
                        ) {
                            items(visibleMods, key = { it.file.absolutePath }) { mod ->
                                ModItemCard(
                                    mod = mod,
                                    onToggle = { enabled -> handleToggle(mod, enabled) },
                                    onClick = { inspectingModId = mod.id },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    val inspectingMod = mods.firstOrNull { it.id == inspectingModId }
    if (inspectingMod != null) {
        ModDetailBottomSheet(
            mod = inspectingMod,
            onDismiss = { inspectingModId = null },
            onToggle = { enabled -> handleToggle(inspectingMod, enabled) },
            onDelete = {
                val repo = modRepo ?: return@ModDetailBottomSheet
                scope.launch {
                    withContext(Dispatchers.IO) { repo.deleteMod(inspectingMod) }
                    feedbackBanner = "Deleted ${inspectingMod.displayName}." to false
                    refreshTick++
                    onModsChanged()
                }
            },
        )
    }

    if (showPacksDialog && modRepo != null) {
        ModPacksDialog(
            packs = packs,
            enabledCount = mods.count { it.enabled },
            onSavePack = { packName ->
                scope.launch {
                    val saved = withContext(Dispatchers.IO) { modRepo.saveModPack(packName) }
                    feedbackBanner = "Saved Mod Pack '${saved.name}' (${saved.modIds.size} mod(s))." to false
                    refreshTick++
                }
            },
            onApplyPack = { pack ->
                scope.launch {
                    val outcome = withContext(Dispatchers.IO) { modRepo.applyModPack(pack) }
                    feedbackBanner = if (outcome.errorMessage != null) {
                        "Applied '${pack.name}' with warnings: ${outcome.errorMessage}" to true
                    } else {
                        "Applied Mod Pack '${pack.name}' (${outcome.autoChangedIds.size} mod(s))." to false
                    }
                    showPacksDialog = false
                    refreshTick++
                    onModsChanged()
                }
            },
            onDeletePack = { pack ->
                scope.launch {
                    withContext(Dispatchers.IO) { modRepo.deleteModPack(pack.name) }
                    refreshTick++
                }
            },
            onDismiss = { showPacksDialog = false },
        )
    }

    if (showCopyFromServerDialog && selectedServer != null && modRepo != null) {
        val otherServers = servers.filter { it.id != selectedServer.id }
        var copyEnabledState by remember { mutableStateOf(true) }
        AlertDialog(
            onDismissRequest = { showCopyFromServerDialog = false },
            title = { Text("Copy Mods to ${selectedServer.name}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Copy .tmod files from another server profile without sharing mutable mod memory.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = copyEnabledState, onCheckedChange = { copyEnabledState = it })
                        Text("Also copy enabled selection", style = MaterialTheme.typography.bodySmall)
                    }
                    otherServers.forEach { source ->
                        OutlinedButton(
                            onClick = {
                                showCopyFromServerDialog = false
                                scope.launch {
                                    val copied = withContext(Dispatchers.IO) {
                                        val srcRepo = ModRepository(ServerRuntimePaths.modsDir(filesDir, source.id))
                                        modRepo.copyModsFrom(srcRepo, copyEnabledState)
                                    }
                                    feedbackBanner = "Copied $copied mod(s) from '${source.name}' into '${selectedServer.name}'." to false
                                    refreshTick++
                                    onModsChanged()
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Copy from ${source.name}")
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showCopyFromServerDialog = false }) {
                    Text("Close")
                }
            },
        )
    }
}

internal fun importModUris(
    context: Context,
    uris: List<Uri>,
    repo: ModRepository,
): Pair<List<String>, List<String>> {
    val imported = mutableListOf<String>()
    val failed = mutableListOf<String>()
    for (uri in uris) {
        val displayName = queryDocDisplayName(context, uri) ?: "mod.tmod"
        val result = runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                repo.importModStream(stream, displayName)
            } ?: error("Unable to open selected document")
        }
        result.onSuccess { meta ->
            imported.add(meta.cleanTitle)
        }.onFailure { err ->
            failed.add("$displayName: ${err.message}")
        }
    }
    return imported to failed
}

private fun queryDocDisplayName(context: Context, uri: Uri): String? {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0) return cursor.getString(idx)
        }
    }
    return uri.lastPathSegment?.substringAfterLast('/')
}
