package com.tml.pockethoster.ui.screens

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
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ClearAll
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tml.pockethoster.R
import com.tml.pockethoster.data.InstalledModItem
import com.tml.pockethoster.data.ModPack
import com.tml.pockethoster.data.ModRepository
import com.tml.pockethoster.data.ServerModMemoryState
import com.tml.pockethoster.data.ServerRuntimePaths
import com.tml.pockethoster.provider.ServerDocumentsProvider
import com.tml.pockethoster.domain.ModSide
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.runtime.DeviceAbiInfo
import com.tml.pockethoster.ui.components.GridBackground
import com.tml.pockethoster.ui.components.ModDetailBottomSheet
import com.tml.pockethoster.ui.components.ModFilter
import com.tml.pockethoster.ui.components.ModItemCard
import com.tml.pockethoster.ui.components.ModPacksDialog
import com.tml.pockethoster.ui.components.ModSearchAndFilterBar
import com.tml.pockethoster.ui.components.ModSummaryBanner
import com.tml.pockethoster.ui.components.filterMods
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Pre-run mod selection page shown right before launching a tModLoader dedicated server.
 * Writes directly to `SaveData/Mods/enabled.json` before starting `ServerHostService`.
 */
@Composable
fun PreLaunchModsScreen(
    server: ServerConfig,
    abiInfo: DeviceAbiInfo,
    onModsChanged: () -> Unit,
    onConfirmLaunch: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val filesDir = context.filesDir
    val modRepo = remember(server.id) { ModRepository(ServerRuntimePaths.modsDir(filesDir, server.id)) }

    var mods by remember { mutableStateOf<List<InstalledModItem>>(emptyList()) }
    var packs by remember { mutableStateOf<List<ModPack>>(emptyList()) }
    var serverMemory by remember { mutableStateOf(ServerModMemoryState()) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var activeFilter by rememberSaveable { mutableStateOf(ModFilter.ALL) }
    var feedbackBanner by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var inspectingModId by remember { mutableStateOf<String?>(null) }
    var showPacksDialog by remember { mutableStateOf(false) }
    var showLaunchWarningDialog by remember { mutableStateOf(false) }

    BackHandler { onCancel() }

    val importModsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            val (imported, failed) = withContext(Dispatchers.IO) {
                importModUris(context, uris, modRepo)
            }
            feedbackBanner = when {
                failed.isEmpty() -> "Imported ${imported.size} mod(s)" to false
                imported.isEmpty() -> "Import failed: ${failed.first()}" to true
                else -> "Imported ${imported.size}, failed ${failed.size}" to true
            }
            runCatching { ServerDocumentsProvider.notifyAll(context) }
            refreshTick++
            onModsChanged()
        }
    }

    LaunchedEffect(server.id, refreshTick) {
        val (loadedMods, loadedPacks, loadedMemory) = withContext(Dispatchers.IO) {
            ServerRuntimePaths.ensureSubdirectories(filesDir, server.id)
            Triple(modRepo.listMods(), modRepo.listModPacks(), modRepo.memoryStore.load())
        }
        mods = loadedMods
        packs = loadedPacks
        serverMemory = loadedMemory
    }

    fun handleToggle(mod: InstalledModItem, enable: Boolean) {
        scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                modRepo.setModEnabled(mod.id, enable)
            }
            if (outcome.succeeded) {
                feedbackBanner = if (outcome.autoChangedIds.isNotEmpty()) {
                    val verb = if (enable) "Auto-enabled deps" else "Auto-disabled dependents"
                    "$verb: ${outcome.autoChangedIds.joinToString(", ")}" to false
                } else {
                    null
                }
            } else {
                feedbackBanner = (outcome.errorMessage ?: "Cannot toggle ${mod.displayName}") to true
            }
            runCatching { ServerDocumentsProvider.notifyAll(context) }
            refreshTick++
            onModsChanged()
        }
    }

    val enabledMods = remember(mods) { mods.filter { it.enabled } }
    val clientOnlyEnabledCount = remember(enabledMods) { enabledMods.count { it.side == ModSide.CLIENT } }
    val missingDepEnabledCount = remember(enabledMods) { enabledMods.count { it.missingRequiredDeps.isNotEmpty() } }
    val visibleMods = remember(mods, searchQuery, activeFilter) {
        filterMods(mods, searchQuery, activeFilter)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding(),
        contentAlignment = Alignment.TopCenter,
    ) {
        GridBackground(modifier = Modifier.matchParentSize())
        Column(
            modifier = Modifier
                .widthIn(max = 680.dp)
                .fillMaxSize(),
        ) {
            // Top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onCancel) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.back),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.prelaunch_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "${server.name} · ${server.world.worldName} · Port ${server.world.port}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 20.dp),
            ) {
                ModSummaryBanner(
                    mods = mods,
                    onDisableClientOnly = {
                        scope.launch {
                            val count = withContext(Dispatchers.IO) { modRepo.disableClientOnlyMods() }
                            feedbackBanner = "Disabled $count client-only mod(s)." to false
                            refreshTick++
                            onModsChanged()
                        }
                    },
                )

                if ((abiInfo.is32BitOnly || abiInfo.activeRuntimeAbi == "armeabi-v7a") && enabledMods.size > 5) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.6f),
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.WarningAmber,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "32-bit ARMv7 has tight RAM limits. Running ${enabledMods.size} mods may OOM during world load.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Quick actions row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (serverMemory.lastRunAtMillis > 0L &&
                        serverMemory.lastRunModIds.sorted() != enabledMods.map { it.id }.sorted()
                    ) {
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    val out = withContext(Dispatchers.IO) { modRepo.restoreLastRunMods() }
                                    feedbackBanner = (out.errorMessage
                                        ?: "Restored last run (${out.autoChangedIds.size} mod(s)).") to (out.errorMessage != null)
                                    refreshTick++
                                    onModsChanged()
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Icon(Icons.Outlined.History, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Last Run (${serverMemory.lastRunModIds.size})")
                        }
                    }
                    OutlinedButton(
                        onClick = { importModsLauncher.launch(arrayOf("*/*")) },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Icon(Icons.Outlined.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.mods_import))
                    }
                    OutlinedButton(
                        onClick = { showPacksDialog = true },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Icon(Icons.Outlined.Inventory2, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("${stringResource(R.string.mods_packs)} (${packs.size})")
                    }
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                val out = withContext(Dispatchers.IO) { modRepo.enableAllServerSafe() }
                                feedbackBanner = (out.errorMessage ?: "Enabled ${out.autoChangedIds.size} server-safe mod(s).") to (out.errorMessage != null)
                                refreshTick++
                                onModsChanged()
                            }
                        },
                        enabled = mods.isNotEmpty(),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Icon(Icons.Outlined.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.mods_enable_safe))
                    }
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                withContext(Dispatchers.IO) { modRepo.disableAll() }
                                feedbackBanner = "Disabled all mods (vanilla tModLoader)." to false
                                refreshTick++
                                onModsChanged()
                            }
                        },
                        enabled = enabledMods.isNotEmpty(),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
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
                        shape = RoundedCornerShape(22.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Extension,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(44.dp),
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = "No .tmod files installed",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "You can import .tmod files right here or launch vanilla tModLoader with 0 mods.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(bottom = 16.dp),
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

            // Sticky bottom launch dock
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shadowElevation = 12.dp,
            ) {
                Column {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(
                            onClick = onCancel,
                            modifier = Modifier.weight(0.38f),
                        ) {
                            Text(stringResource(R.string.prelaunch_cancel))
                        }
                        Button(
                            onClick = {
                                if (clientOnlyEnabledCount > 0 || missingDepEnabledCount > 0) {
                                    showLaunchWarningDialog = true
                                } else {
                                    onConfirmLaunch()
                                }
                            },
                            modifier = Modifier.weight(0.62f),
                        ) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                if (enabledMods.isEmpty()) {
                                    stringResource(R.string.prelaunch_launch_vanilla)
                                } else {
                                    stringResource(R.string.prelaunch_launch_mods, enabledMods.size)
                                },
                                fontWeight = FontWeight.Bold,
                            )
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
            onDelete = null,
        )
    }

    if (showPacksDialog) {
        ModPacksDialog(
            packs = packs,
            enabledCount = enabledMods.size,
            onSavePack = { packName ->
                scope.launch {
                    val saved = withContext(Dispatchers.IO) { modRepo.saveModPack(packName) }
                    feedbackBanner = "Saved Mod Pack '${saved.name}'." to false
                    refreshTick++
                }
            },
            onApplyPack = { pack ->
                scope.launch {
                    val out = withContext(Dispatchers.IO) { modRepo.applyModPack(pack) }
                    feedbackBanner = (out.errorMessage ?: "Applied '${pack.name}'.") to (out.errorMessage != null)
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

    if (showLaunchWarningDialog) {
        AlertDialog(
            onDismissRequest = { showLaunchWarningDialog = false },
            icon = { Icon(Icons.Outlined.WarningAmber, contentDescription = null) },
            title = { Text("Mod Compatibility Warning") },
            text = {
                val reasons = buildList {
                    if (clientOnlyEnabledCount > 0) {
                        add("• $clientOnlyEnabledCount client-only mod(s) are enabled.")
                    }
                    if (missingDepEnabledCount > 0) {
                        add("• $missingDepEnabledCount enabled mod(s) have missing/outdated required dependencies.")
                    }
                }.joinToString("\n")
                Text("$reasons\n\nDo you want to launch anyway?")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showLaunchWarningDialog = false
                        onConfirmLaunch()
                    },
                ) {
                    Text("Launch Anyway")
                }
            },
            dismissButton = {
                Row {
                    if (clientOnlyEnabledCount > 0) {
                        TextButton(
                            onClick = {
                                showLaunchWarningDialog = false
                                scope.launch {
                                    withContext(Dispatchers.IO) { modRepo.disableClientOnlyMods() }
                                    refreshTick++
                                    onModsChanged()
                                }
                            },
                        ) {
                            Text("Disable Client-Only")
                        }
                    }
                    TextButton(onClick = { showLaunchWarningDialog = false }) {
                        Text("Back")
                    }
                }
            },
        )
    }
}
