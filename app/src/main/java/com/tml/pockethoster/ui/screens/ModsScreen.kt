package com.tml.pockethoster.ui.screens

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.ui.text.style.TextOverflow
import com.tml.pockethoster.ui.theme.UiTokens
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import com.tml.pockethoster.data.ModConfigFile
import com.tml.pockethoster.data.ModConfigLocator
import com.tml.pockethoster.data.ModPack
import com.tml.pockethoster.data.ModRepository
import com.tml.pockethoster.data.ServerModMemoryState
import com.tml.pockethoster.data.ServerModMemoryStore
import com.tml.pockethoster.data.ServerRuntimePaths
import com.tml.pockethoster.domain.ServerConfig
import androidx.compose.material3.LinearProgressIndicator
import com.tml.pockethoster.provider.ServerDocumentsProvider
import com.tml.pockethoster.runtime.WorkshopBridgeClient
import com.tml.pockethoster.runtime.WorkshopDependencyInstaller
import androidx.compose.material.icons.outlined.SystemUpdateAlt
import com.tml.pockethoster.runtime.ModUpdateCandidate
import com.tml.pockethoster.runtime.WorkshopImageLoader
import com.tml.pockethoster.runtime.WorkshopUpdateChecker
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
    onOpenModConfig: ((ServerConfig, List<String>) -> Unit)? = null,
    onBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    openOnWorkshop: Boolean = false,
    workshopSearch: String? = null,
    isTabActive: Boolean = true,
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
    var libraryMemory by remember { mutableStateOf(ServerModMemoryState()) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var activeFilter by rememberSaveable { mutableStateOf(ModFilter.ALL) }
    var feedbackBanner by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var missingDepsForBanner by remember { mutableStateOf<List<String>>(emptyList()) }
    var pendingEnableModIdAfterDeps by remember { mutableStateOf<String?>(null) }
    var isDownloadingDeps by remember { mutableStateOf(false) }
    var depDownloadProgress by remember { mutableStateOf<String?>(null) }
    var availableUpdates by remember { mutableStateOf<List<ModUpdateCandidate>>(emptyList()) }
    var isCheckingUpdates by remember { mutableStateOf(false) }
    var isApplyingUpdates by remember { mutableStateOf(false) }
    var updateProgressText by remember { mutableStateOf<String?>(null) }
    var inspectingModId by remember { mutableStateOf<String?>(null) }
    var showPacksDialog by remember { mutableStateOf(false) }
    var showCopySelectionDialog by remember { mutableStateOf(false) }
    var showServerMenu by remember { mutableStateOf(false) }
    var showActionsMenu by remember { mutableStateOf(false) }
    var inspectedModConfigs by remember { mutableStateOf<List<ModConfigFile>>(emptyList()) }
    var allServerConfigs by remember { mutableStateOf<List<ModConfigFile>>(emptyList()) }
    var showAllConfigsDialog by remember { mutableStateOf(false) }

    if (onBack != null) {
        BackHandler { onBack() }
    }

    val filesDir = context.filesDir
    val libraryDir = remember(filesDir) { ServerRuntimePaths.sharedModsLibraryDir(filesDir) }
    val modRepo = remember(selectedServer?.id, libraryDir) {
        if (selectedServer != null) {
            ModRepository(ServerRuntimePaths.modsDir(filesDir, selectedServer.id), libraryDir)
        } else {
            ModRepository(libraryDir, libraryDir)
        }
    }

    val importModsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            val (imported, failed) = withContext(Dispatchers.IO) {
                importModUris(context, uris, modRepo)
            }
            feedbackBanner = when {
                failed.isEmpty() -> "Added ${imported.size} mod(s) to Shared Library: ${imported.take(3).joinToString()}" to false
                imported.isEmpty() -> "Import failed: ${failed.first()}" to true
                else -> "Added ${imported.size} mod(s), ${failed.size} failed (${failed.first()})" to true
            }
            runCatching { ServerDocumentsProvider.notifyAll(context) }
            refreshTick++
            onModsChanged()
        }
    }

    val importLocalPluginLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val name = queryDocDisplayName(context, uri) ?: "plugin.tmod"
                    if (name.endsWith(".tmod", ignoreCase = true)) {
                        val meta = context.contentResolver.openInputStream(uri)?.use { stream ->
                            modRepo.importModStream(stream, name)
                        } ?: error("Unable to open selected file")
                        ServerModMemoryStore(libraryDir).recordWorkshopModInstalled(
                            modId = meta.name,
                            workshopId = "",
                            title = meta.cleanTitle,
                            version = meta.version,
                            isPlugin = true,
                        )
                        "Added plugin ${meta.cleanTitle} to Shared Library"
                    } else {
                        val server = selectedServer
                            ?: error("Create a server first (+) to import non-.tmod plugin files")
                        val pluginsDir = ServerRuntimePaths.pluginsDir(filesDir, server.id).apply { mkdirs() }
                        val safeName = name.replace(Regex("""[\\/:*?"<>|]"""), "_")
                        val dest = File(pluginsDir, safeName)
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            FileOutputStream(dest).use { out -> input.copyTo(out) }
                        } ?: error("Unable to open selected file")
                        "Imported plugin '${dest.name}' to ${server.name}/SaveData/Plugins/"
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

    // Pre-warm Steam Workshop bridge silently ONLY when the user actually opens the Mods tab
    // (never during off-screen tab pre-warming while sitting on Home).
    LaunchedEffect(isTabActive, linuxReady) {
        WorkshopImageLoader.init(context.cacheDir)
        if (isTabActive && linuxReady) {
            WorkshopBridgeClient.warmUpAsync(context)
        }
    }

    // Single-pass loader: runs one-time migration once per process before reading cached metadata.
    LaunchedEffect(selectedServer?.id, refreshTick) {
        val loaded = withContext(Dispatchers.IO) {
            ServerRuntimePaths.migrateExistingServerModsToLibraryOnce(filesDir)
            selectedServer?.let { ServerRuntimePaths.ensureSubdirectories(filesDir, it.id) }
            val loadedMods = modRepo.listMods()
            val loadedPacks = if (selectedServer != null) modRepo.listModPacks() else emptyList()
            val loadedSrvMem = if (selectedServer != null) modRepo.memoryStore.load() else ServerModMemoryState()
            val loadedLibMem = ServerModMemoryStore(libraryDir).load()
            LoadedModsState(loadedMods, loadedPacks, loadedSrvMem, loadedLibMem)
        }
        mods = loaded.mods
        packs = loaded.packs
        serverMemory = loaded.serverMemory
        libraryMemory = loaded.libraryMemory
    }

    fun handleToggle(mod: InstalledModItem, enable: Boolean) {
        if (selectedServer == null) {
            feedbackBanner = "Create a tModLoader server (+) first to toggle mods ON or OFF." to true
            return
        }
        scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                modRepo.setModEnabled(mod.id, enable)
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
                if (enable && outcome.missingDependencies.isNotEmpty()) {
                    missingDepsForBanner = outcome.missingDependencies.keys.toList()
                    pendingEnableModIdAfterDeps = mod.id
                }
            }
            runCatching { ServerDocumentsProvider.notifyAll(context) }
            refreshTick++
            onModsChanged()
        }
    }

    fun downloadMissingDeps(depIds: List<String>, autoEnableTargetModId: String? = null) {
        if (isDownloadingDeps || depIds.isEmpty()) return
        if (!linuxReady) {
            feedbackBanner = "Install the required Linux components first to download dependencies from Steam Workshop." to true
            return
        }
        scope.launch {
            isDownloadingDeps = true
            depDownloadProgress = "Resolving ${depIds.size} dependency(s)…"
            val summary = withContext(Dispatchers.IO) {
                WorkshopDependencyInstaller.downloadDependencies(
                    context = context,
                    dependencyNames = depIds,
                    serverId = selectedServer?.id,
                    enableForServer = selectedServer != null,
                    onProgress = { msg -> depDownloadProgress = msg },
                )
            }
            if (summary.allSucceeded && autoEnableTargetModId != null && selectedServer != null) {
                withContext(Dispatchers.IO) {
                    modRepo.setModEnabled(autoEnableTargetModId, enable = true)
                }
            }
            isDownloadingDeps = false
            depDownloadProgress = null
            missingDepsForBanner = emptyList()
            pendingEnableModIdAfterDeps = null
            feedbackBanner = summary.summaryMessage() to !summary.allSucceeded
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
    val hasDifferentLastRun = selectedServer != null &&
        serverMemory.lastRunAtMillis > 0L &&
        serverMemory.lastRunModIds.sorted() != currentEnabledSorted

    Box(
        modifier = modifier
            .fillMaxSize()
            .then(if (onBack != null) Modifier.statusBarsPadding().navigationBarsPadding() else Modifier),
        contentAlignment = Alignment.TopCenter,
    ) {
        if (onBack != null) {
            GridBackground(modifier = Modifier.matchParentSize())
        }
        Column(
            modifier = Modifier
                .widthIn(max = UiTokens.MaxContentWidth)
                .fillMaxSize()
                .padding(horizontal = UiTokens.ScreenPadding, vertical = 10.dp),
        ) {
            // Row 1: Compact title + server dropdown pill + Import + Overflow actions menu
            val enabledCount = mods.count { it.enabled }
            val hasWorkshopMods = mods.any { !it.workshopId.isNullOrBlank() }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onBack != null) {
                    IconButton(onClick = onBack, modifier = Modifier.size(38.dp)) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.back),
                        )
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                }
                Text(
                    text = stringResource(R.string.mods_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(modifier = Modifier.width(10.dp))

                if (servers.isNotEmpty() && selectedServer != null) {
                    Box(modifier = Modifier.weight(1f)) {
                        Surface(
                            onClick = { if (servers.size > 1) showServerMenu = true },
                            shape = RoundedCornerShape(50),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "${selectedServer.name} · $enabledCount/${mods.size}",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                if (servers.size > 1) {
                                    Icon(
                                        imageVector = Icons.Filled.ArrowDropDown,
                                        contentDescription = "Switch server",
                                        modifier = Modifier.size(18.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                        DropdownMenu(
                            expanded = showServerMenu,
                            onDismissRequest = { showServerMenu = false },
                        ) {
                            servers.forEach { server ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = server.name,
                                            fontWeight = if (server.id == selectedServer.id) FontWeight.Bold else FontWeight.Normal,
                                            color = if (server.id == selectedServer.id) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                        )
                                    },
                                    onClick = {
                                        showServerMenu = false
                                        onSelectServer(server)
                                        feedbackBanner = null
                                    },
                                )
                            }
                        }
                    }
                } else {
                    Spacer(modifier = Modifier.weight(1f))
                }

                IconButton(
                    onClick = { importModsLauncher.launch(arrayOf("*/*")) },
                    modifier = Modifier.size(38.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.UploadFile,
                        contentDescription = stringResource(R.string.mods_import),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }

                Box {
                    IconButton(
                        onClick = { showActionsMenu = true },
                        modifier = Modifier.size(38.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.MoreVert,
                            contentDescription = "More mod actions",
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    DropdownMenu(
                        expanded = showActionsMenu,
                        onDismissRequest = { showActionsMenu = false },
                    ) {
                        if (linuxReady && hasWorkshopMods) {
                            DropdownMenuItem(
                                text = { Text(if (isCheckingUpdates) "Checking updates…" else "Check Workshop Updates") },
                                leadingIcon = { Icon(Icons.Outlined.SystemUpdateAlt, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                enabled = !isCheckingUpdates && !isApplyingUpdates,
                                onClick = {
                                    showActionsMenu = false
                                    isCheckingUpdates = true
                                    scope.launch {
                                        val res = withContext(Dispatchers.IO) {
                                            runCatching {
                                                WorkshopUpdateChecker.checkLibraryUpdates(context, mods, libraryMemory)
                                            }
                                        }
                                        isCheckingUpdates = false
                                        res.onSuccess { found ->
                                            availableUpdates = found
                                            feedbackBanner = if (found.isEmpty()) {
                                                "All Steam Workshop mods are up to date." to false
                                            } else {
                                                "${found.size} mod update(s) available on Steam Workshop." to false
                                            }
                                        }.onFailure { err ->
                                            feedbackBanner = "Update check failed: ${err.message}" to true
                                        }
                                    }
                                },
                            )
                        }
                        if (selectedServer != null) {
                            DropdownMenuItem(
                                text = { Text("${stringResource(R.string.mods_packs)} (${packs.size})") },
                                leadingIcon = { Icon(Icons.Outlined.Inventory2, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                onClick = {
                                    showActionsMenu = false
                                    showPacksDialog = true
                                },
                            )
                            if (servers.size > 1) {
                                DropdownMenuItem(
                                    text = { Text("Copy active mods to server") },
                                    leadingIcon = { Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                    onClick = {
                                        showActionsMenu = false
                                        showCopySelectionDialog = true
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.mods_enable_safe)) },
                                leadingIcon = { Icon(Icons.Outlined.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                enabled = mods.isNotEmpty(),
                                onClick = {
                                    showActionsMenu = false
                                    scope.launch {
                                        val outcome = withContext(Dispatchers.IO) { modRepo.enableAllServerSafe() }
                                        feedbackBanner = (outcome.errorMessage ?: "Enabled ${outcome.autoChangedIds.size} server-safe mod(s) for ${selectedServer.name}.") to (outcome.errorMessage != null)
                                        runCatching { ServerDocumentsProvider.notifyAll(context) }
                                        refreshTick++
                                        onModsChanged()
                                    }
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.mods_disable_all)) },
                                leadingIcon = { Icon(Icons.Outlined.ClearAll, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                enabled = mods.any { it.enabled },
                                onClick = {
                                    showActionsMenu = false
                                    scope.launch {
                                        withContext(Dispatchers.IO) { modRepo.disableAll() }
                                        feedbackBanner = "Disabled all mods for ${selectedServer.name}." to false
                                        runCatching { ServerDocumentsProvider.notifyAll(context) }
                                        refreshTick++
                                        onModsChanged()
                                    }
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Open mods folder") },
                                leadingIcon = { Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                onClick = {
                                    showActionsMenu = false
                                    onOpenFiles(selectedServer)
                                },
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Row 2: Clean 3-way segmented bar (Installed · Steam Mods · Steam Plugins)
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    ModsSubTab.entries.forEach { tab ->
                        val selected = subTab == tab
                        Surface(
                            onClick = { subTab = tab },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(11.dp),
                            color = if (selected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0f)
                            },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 7.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (tab != ModsSubTab.INSTALLED) {
                                    Icon(
                                        imageVector = Icons.Outlined.CloudDownload,
                                        contentDescription = null,
                                        modifier = Modifier.size(13.dp),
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
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            when (subTab) {
                ModsSubTab.STEAM_MODS -> {
                    SteamWorkshopPanel(
                        mode = WorkshopBrowseMode.MODS,
                        server = selectedServer,
                        serverMemory = serverMemory,
                        libraryMemory = libraryMemory,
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
                        libraryMemory = libraryMemory,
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
                    if (selectedServer == null) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        ) {
                            Text(
                                text = "Shared Mod Library (${mods.size} mod(s)). Create a tModLoader server to pick which mods it activates.",
                                modifier = Modifier.padding(12.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    if (hasDifferentLastRun && selectedServer != null) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.History,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Last run: ${serverMemory.lastRunModIds.size} mod(s)",
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(
                                    onClick = {
                                        scope.launch {
                                            val out = withContext(Dispatchers.IO) { modRepo.restoreLastRunMods() }
                                            feedbackBanner = (out.errorMessage
                                                ?: "Restored ${selectedServer.name}'s last run (${out.autoChangedIds.size} mod(s)).") to (out.errorMessage != null)
                                            runCatching { ServerDocumentsProvider.notifyAll(context) }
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

                    if (isApplyingUpdates && updateProgressText != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                        ) {
                            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                                Text(
                                    text = updateProgressText.orEmpty(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }
                        }
                    } else if (availableUpdates.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.SystemUpdateAlt,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${availableUpdates.size} mod update(s) available",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Text(
                                        text = availableUpdates.take(3).joinToString(", ") {
                                            "${it.displayName} (${it.installedVersion} → ${it.latestVersion})"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                TextButton(
                                    onClick = {
                                        if (isApplyingUpdates) return@TextButton
                                        val batch = availableUpdates
                                        isApplyingUpdates = true
                                        updateProgressText = "Updating ${batch.size} mod(s)…"
                                        scope.launch {
                                            val (okCount, failed) = withContext(Dispatchers.IO) {
                                                WorkshopUpdateChecker.applyUpdates(
                                                    context = context,
                                                    updates = batch,
                                                    activeServerId = selectedServer?.id,
                                                    onProgress = { msg -> updateProgressText = msg },
                                                )
                                            }
                                            isApplyingUpdates = false
                                            updateProgressText = null
                                            availableUpdates = emptyList()
                                            feedbackBanner = if (failed.isEmpty()) {
                                                "Updated $okCount mod(s) in Shared Library." to false
                                            } else {
                                                "Updated $okCount, ${failed.size} failed (${failed.first()})" to true
                                            }
                                            runCatching { ServerDocumentsProvider.notifyAll(context) }
                                            refreshTick++
                                            onModsChanged()
                                        }
                                    },
                                ) {
                                    Text("Update All", fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }

                    if (isDownloadingDeps && depDownloadProgress != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                        ) {
                            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                                Text(
                                    text = depDownloadProgress.orEmpty(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }
                        }
                    } else feedbackBanner?.let { (message, isErr) ->
                        Spacer(modifier = Modifier.height(8.dp))
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            color = if (isErr) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer,
                        ) {
                            Column(modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = message,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (isErr) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.weight(1f),
                                    )
                                    IconButton(
                                        onClick = { feedbackBanner = null },
                                        modifier = Modifier.size(28.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Close,
                                            contentDescription = "Dismiss",
                                            modifier = Modifier.size(15.dp),
                                            tint = if (isErr) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer,
                                        )
                                    }
                                }
                                if (isErr && linuxReady && missingDepsForBanner.isNotEmpty()) {
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Button(
                                        onClick = {
                                            downloadMissingDeps(missingDepsForBanner, pendingEnableModIdAfterDeps)
                                        },
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    ) {
                                        Icon(Icons.Outlined.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            if (missingDepsForBanner.size == 1) {
                                                "Download ${missingDepsForBanner.first()}"
                                            } else {
                                                "Download All Missing (${missingDepsForBanner.size})"
                                            },
                                        )
                                    }
                                }
                            }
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
                                    text = "Download mods from Steam Mods / Steam Plugins or import local .tmod files. Every server shares your library and picks its own active mods.",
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
                            items(visibleMods, key = { it.id }) { mod ->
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
        LaunchedEffect(inspectingMod.id, selectedServer?.id, refreshTick) {
            if (selectedServer != null) {
                val cfgDir = ServerRuntimePaths.modConfigsDir(filesDir, selectedServer.id)
                val (forMod, allCfgs) = withContext(Dispatchers.IO) {
                    ModConfigLocator.findConfigsForMod(cfgDir, inspectingMod.id) to
                        ModConfigLocator.listAllConfigs(cfgDir)
                }
                inspectedModConfigs = forMod
                allServerConfigs = allCfgs
            } else {
                inspectedModConfigs = emptyList()
                allServerConfigs = emptyList()
            }
        }
        ModDetailBottomSheet(
            mod = inspectingMod,
            hasActiveServer = selectedServer != null,
            modConfigs = inspectedModConfigs,
            allServerConfigsCount = allServerConfigs.size,
            onOpenConfig = if (selectedServer != null && onOpenModConfig != null) {
                { cfg ->
                    inspectingModId = null
                    onOpenModConfig(selectedServer, cfg.relativePath)
                }
            } else {
                null
            },
            onBrowseAllConfigs = if (selectedServer != null && onOpenModConfig != null) {
                {
                    inspectingModId = null
                    showAllConfigsDialog = true
                }
            } else {
                null
            },
            onDismiss = { inspectingModId = null },
            onToggle = { enabled -> handleToggle(inspectingMod, enabled) },
            canDownloadDependencies = linuxReady,
            isDownloadingDependencies = isDownloadingDeps,
            onDownloadDependencies = { depIds ->
                inspectingModId = null
                downloadMissingDeps(depIds, autoEnableTargetModId = inspectingMod.id)
            },
            onDelete = {
                scope.launch {
                    withContext(Dispatchers.IO) { modRepo.deleteMod(inspectingMod) }
                    feedbackBanner = "Deleted ${inspectingMod.displayName} from Shared Library." to false
                    runCatching { ServerDocumentsProvider.notifyAll(context) }
                    refreshTick++
                    onModsChanged()
                }
            },
        )
    }

    if (showAllConfigsDialog && selectedServer != null && onOpenModConfig != null) {
        AlertDialog(
            onDismissRequest = { showAllConfigsDialog = false },
            containerColor = UiTokens.sheetContainerColor(),
            title = { Text("${selectedServer.name} Mod Configs") },
            text = {
                if (allServerConfigs.isEmpty()) {
                    Text(
                        text = "No config files exist in SaveData/ModConfigs yet. Start the server once with mods enabled.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(260.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(allServerConfigs, key = { it.fileName }) { cfg ->
                            Surface(
                                onClick = {
                                    showAllConfigsDialog = false
                                    onOpenModConfig(selectedServer, cfg.relativePath)
                                },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(UiTokens.InnerRadius),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            ) {
                                Text(
                                    text = cfg.fileName,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showAllConfigsDialog = false }) {
                    Text("Close")
                }
            },
        )
    }

    if (showPacksDialog && selectedServer != null) {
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
                    runCatching { ServerDocumentsProvider.notifyAll(context) }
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

    if (showCopySelectionDialog && selectedServer != null) {
        val otherServers = servers.filter { it.id != selectedServer.id }
        AlertDialog(
            onDismissRequest = { showCopySelectionDialog = false },
            title = { Text("Copy Active Mods to ${selectedServer.name}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "All servers share the same downloaded mod library. Pick a server to copy its active ON/OFF selection into '${selectedServer.name}'.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    otherServers.forEach { source ->
                        OutlinedButton(
                            onClick = {
                                showCopySelectionDialog = false
                                scope.launch {
                                    val enabledCount = withContext(Dispatchers.IO) {
                                        val srcRepo = ModRepository(ServerRuntimePaths.modsDir(filesDir, source.id), libraryDir)
                                        modRepo.copyModsFrom(srcRepo, copyEnabledState = true)
                                        modRepo.readEnabledIds().size
                                    }
                                    feedbackBanner = "Copied active mod list ($enabledCount mod(s)) from '${source.name}' into '${selectedServer.name}'." to false
                                    runCatching { ServerDocumentsProvider.notifyAll(context) }
                                    refreshTick++
                                    onModsChanged()
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Copy active selection from ${source.name}")
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showCopySelectionDialog = false }) {
                    Text("Close")
                }
            },
        )
    }
}

private data class LoadedModsState(
    val mods: List<InstalledModItem>,
    val packs: List<ModPack>,
    val serverMemory: ServerModMemoryState,
    val libraryMemory: ServerModMemoryState,
)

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
