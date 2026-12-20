package com.tml.pockethoster.ui.components

import android.graphics.Bitmap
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.tml.pockethoster.data.ServerModMemoryState
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.domain.TerrariaTextCleaner
import com.tml.pockethoster.runtime.WorkshopBridgeClient
import com.tml.pockethoster.runtime.WorkshopContentInstaller
import com.tml.pockethoster.runtime.WorkshopImageLoader
import com.tml.pockethoster.runtime.WorkshopItemSummary
import com.tml.pockethoster.runtime.WorkshopQueryCache
import com.tml.pockethoster.runtime.WorkshopQueryResult
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class WorkshopBrowseMode {
    MODS,
    PLUGINS,
}

enum class PluginSubCategory(
    val label: String,
    val appId: Int,
    val categoryTag: String,
) {
    SERVER_PLUGINS("Server Plugins", WorkshopBridgeClient.APP_TMODLOADER, "Utilities"),
    SERVER_SIDE("Server-Side", WorkshopBridgeClient.APP_TMODLOADER, "Server"),
    LIBRARIES("Libraries", WorkshopBridgeClient.APP_TMODLOADER, "Library"),
    WORLDS("Workshop Worlds", WorkshopBridgeClient.APP_TERRARIA, "@terraria-worlds"),
    RESOURCE_PACKS("Resource Packs", WorkshopBridgeClient.APP_TERRARIA, "@terraria-packs"),
}

private val SteamBlueAccent = Color(0xFF66C0F4)
private val SteamBadgeBg = Color(0xFF17283A)

private val SortOptions = listOf(
    "popular" to "Popular",
    "subscriptions" to "Most Subscribed",
    "updated" to "Updated",
    "highestRated" to "Top Rated",
    "newest" to "Newest",
)

@Composable
fun SteamWorkshopPanel(
    mode: WorkshopBrowseMode,
    server: ServerConfig?,
    serverMemory: ServerModMemoryState,
    libraryMemory: ServerModMemoryState = ServerModMemoryState(),
    installedModIdsLower: Set<String>,
    linuxReady: Boolean,
    onImportLocalPlugin: (() -> Unit)? = null,
    onItemInstalled: (String) -> Unit,
    modifier: Modifier = Modifier,
    /** Search text to open with, e.g. a missing dependency's name from the start check. */
    initialSearch: String? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var pluginCategory by rememberSaveable { mutableStateOf(PluginSubCategory.SERVER_PLUGINS) }
    var searchInput by rememberSaveable(mode, initialSearch) { mutableStateOf(initialSearch.orEmpty()) }
    var submittedSearch by rememberSaveable(mode, initialSearch) { mutableStateOf(initialSearch.orEmpty().trim()) }
    var selectedSort by rememberSaveable(mode) { mutableStateOf("popular") }
    var page by rememberSaveable(mode) { mutableIntStateOf(1) }
    var reloadNonce by remember { mutableIntStateOf(0) }

    val activeAppId = if (mode == WorkshopBrowseMode.MODS) {
        WorkshopBridgeClient.APP_TMODLOADER
    } else {
        pluginCategory.appId
    }
    val activeCategory = if (mode == WorkshopBrowseMode.MODS) null else pluginCategory.categoryTag
    val isPluginInstall = mode == WorkshopBrowseMode.PLUGINS && activeAppId == WorkshopBridgeClient.APP_TMODLOADER

    val queryKey = remember(activeAppId, activeCategory, selectedSort, submittedSearch, page) {
        WorkshopQueryCache.queryKey(activeAppId, activeCategory, selectedSort, submittedSearch, page)
    }
    val initialCached = remember(queryKey) { WorkshopQueryCache.peekMemory(queryKey) }

    var isLoading by remember { mutableStateOf(false) }
    var isRefreshingInBackground by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var items by remember(queryKey) { mutableStateOf(initialCached?.result?.items.orEmpty()) }
    var totalResults by remember(queryKey) { mutableStateOf(initialCached?.result?.total ?: 0L) }
    var lastLoadedReloadNonce by remember { mutableIntStateOf(reloadNonce) }

    var downloadingId by remember { mutableStateOf<String?>(null) }
    var downloadProgress by remember { mutableStateOf(0f) }
    var downloadStatus by remember { mutableStateOf<String?>(null) }

    var inspectingItem by remember { mutableStateOf<WorkshopItemSummary?>(null) }
    var inspectingDetailsLoading by remember { mutableStateOf(false) }

    val bridgeBundled = remember(context) { WorkshopBridgeClient.isBridgeBundled(context) }

    LaunchedEffect(queryKey, reloadNonce, linuxReady) {
        WorkshopImageLoader.init(context.cacheDir)
        val forceRefresh = reloadNonce != lastLoadedReloadNonce
        lastLoadedReloadNonce = reloadNonce

        // 1. Check memory + disk cache first for instant display even before Steam answers
        val cached = withContext(Dispatchers.IO) {
            WorkshopQueryCache.get(context.cacheDir, queryKey)
        }
        if (cached != null) {
            items = cached.result.items
            totalResults = cached.result.total
            errorMessage = null
            if (cached.isFresh && !forceRefresh) {
                isLoading = false
                isRefreshingInBackground = false
                return@LaunchedEffect
            }
        }

        if (!linuxReady || !bridgeBundled) {
            isLoading = false
            isRefreshingInBackground = false
            return@LaunchedEffect
        }

        if (cached != null) {
            isRefreshingInBackground = true
            isLoading = false
        } else {
            isLoading = true
            isRefreshingInBackground = false
        }
        errorMessage = null
        val trimmed = submittedSearch.trim()
        val result = withContext(Dispatchers.IO) {
            runCatching {
                if (trimmed.matches(Regex("^[0-9]{6,20}$"))) {
                    val single = WorkshopQueryCache.getDetails(activeAppId, trimmed)
                        .takeIf { !forceRefresh }
                        ?: WorkshopBridgeClient.getDetails(context, activeAppId, trimmed).also {
                            WorkshopQueryCache.putDetails(it)
                        }
                    WorkshopQueryResult(appId = activeAppId, total = 1L, items = listOf(single))
                } else {
                    WorkshopBridgeClient.query(
                        context = context,
                        appId = activeAppId,
                        sort = selectedSort,
                        page = page,
                        pageSize = 20,
                        search = trimmed.ifBlank { null },
                        category = activeCategory,
                        version = if (activeAppId == WorkshopBridgeClient.APP_TMODLOADER) "1.4.4" else null,
                    )
                }
            }
        }
        isLoading = false
        isRefreshingInBackground = false
        result.onSuccess { res ->
            items = res.items
            totalResults = res.total
            withContext(Dispatchers.IO) {
                WorkshopQueryCache.put(context.cacheDir, queryKey, res)
            }
        }.onFailure { err ->
            if (items.isEmpty()) {
                errorMessage = err.message ?: "Failed to query Steam Workshop"
            }
        }
    }

    fun startDownload(item: WorkshopItemSummary, includeDependencies: Boolean) {
        val requiresServer = item.appId == WorkshopBridgeClient.APP_TERRARIA
        if (requiresServer && server == null) {
            downloadStatus = "Create a server first (+) to install Workshop worlds or resource packs."
            return
        }
        if (downloadingId != null) return
        scope.launch {
            downloadingId = item.id
            downloadProgress = 0.04f
            downloadStatus = "Connecting to Steam Workshop..."
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    val installedMessages = mutableListOf<String>()

                    if (includeDependencies && item.appId == WorkshopBridgeClient.APP_TMODLOADER) {
                        val depIds = item.dependencyIds.distinct()
                        for ((idx, depId) in depIds.withIndex()) {
                            if (libraryMemory.isWorkshopItemInstalled(WorkshopBridgeClient.APP_TMODLOADER, depId) || serverMemory.isWorkshopItemInstalled(WorkshopBridgeClient.APP_TMODLOADER, depId)) {
                                continue
                            }
                            downloadStatus = "Downloading dependency ${idx + 1}/${depIds.size} (#$depId)..."
                            val depDl = WorkshopBridgeClient.download(context, WorkshopBridgeClient.APP_TMODLOADER, depId) { msg, pct ->
                                downloadStatus = "[Dep ${idx + 1}/${depIds.size}] $msg"
                                if (pct >= 0) downloadProgress = (pct / 100f).coerceIn(0f, 1f)
                            }
                            val depRes = WorkshopContentInstaller.installForServer(
                                context = context,
                                filesDir = context.filesDir,
                                serverId = server?.id,
                                download = depDl,
                                isPlugin = false,
                                autoEnable = false,
                            )
                            installedMessages.add(depRes.summaryMessage)
                        }
                    }

                    val mainDl = WorkshopBridgeClient.download(context, item.appId, item.id) { msg, pct ->
                        downloadStatus = msg
                        if (pct >= 0) downloadProgress = (pct / 100f).coerceIn(0f, 1f)
                    }
                    val mainRes = WorkshopContentInstaller.installForServer(
                        context = context,
                        filesDir = context.filesDir,
                        serverId = server?.id,
                        download = mainDl,
                        isPlugin = isPluginInstall,
                        autoEnable = false,
                    )
                    installedMessages.add(mainRes.summaryMessage)
                    installedMessages.last()
                }
            }
            downloadingId = null
            downloadProgress = 0f
            outcome.onSuccess { summary ->
                downloadStatus = if (item.appId == WorkshopBridgeClient.APP_TMODLOADER) summary else "$summary → ${server?.name.orEmpty()}"
                onItemInstalled(summary)
            }.onFailure { err ->
                downloadStatus = "Download failed: ${err.message}"
            }
        }
    }

    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Target server memory indicator + Plugin sub-category switcher
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = SteamBadgeBg.copy(alpha = 0.82f),
            border = BorderStroke(1.dp, SteamBlueAccent.copy(alpha = 0.4f)),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Outlined.CloudDownload,
                    contentDescription = null,
                    tint = SteamBlueAccent,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (mode == WorkshopBrowseMode.MODS) {
                            "Steam Workshop · tModLoader 1.4.4"
                        } else {
                            "Steam Plugin & Server Content Store"
                        },
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFEAF4FF),
                    )
                    Text(
                        text = when {
                            activeAppId == WorkshopBridgeClient.APP_TMODLOADER -> "Saves to Shared Mod Library · toggle ON per server"
                            server != null -> "Installs directly into '${server.name}' (anonymous Steam session)"
                            else -> "Browse only · create a server (+) to install worlds or packs"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = SteamBlueAccent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (onImportLocalPlugin != null && mode == WorkshopBrowseMode.PLUGINS) {
                    IconButton(onClick = onImportLocalPlugin) {
                        Icon(
                            imageVector = Icons.Outlined.UploadFile,
                            contentDescription = "Import local plugin",
                            tint = SteamBlueAccent,
                        )
                    }
                }
            }
        }

        if (mode == WorkshopBrowseMode.PLUGINS) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PluginSubCategory.entries.forEach { sub ->
                    FilterChip(
                        selected = pluginCategory == sub,
                        onClick = {
                            pluginCategory = sub
                            page = 1
                        },
                        label = { Text(sub.label) },
                    )
                }
            }
        }

        if (!linuxReady || !bridgeBundled) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = if (!linuxReady) {
                            "Steam Workshop unavailable"
                        } else {
                            "Workshop Bridge Not Bundled"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = if (!linuxReady) {
                            "Steam Workshop runs in the Linux environment. Install the required Linux components (Debian 13, .NET 8 and its dependencies) first; meanwhile add mods from .tmod files."
                        } else {
                            "This APK was built without PocketHoster.Workshop.dll. Build via GitHub Actions or run dotnet publish on workshop-bridge/."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            return@Column
        }

        // Search input (supports keywords OR Workshop numeric ID)
        OutlinedTextField(
            value = searchInput,
            onValueChange = { searchInput = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
            leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
            trailingIcon = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (searchInput.isNotEmpty()) {
                        IconButton(
                            onClick = {
                                searchInput = ""
                                submittedSearch = ""
                                page = 1
                            },
                        ) {
                            Icon(Icons.Outlined.Close, contentDescription = "Clear")
                        }
                    }
                    IconButton(
                        onClick = {
                            submittedSearch = searchInput.trim()
                            page = 1
                            reloadNonce++
                        },
                    ) {
                        Icon(Icons.Outlined.Refresh, contentDescription = "Search")
                    }
                }
            },
            placeholder = {
                Text(
                    text = if (mode == WorkshopBrowseMode.MODS) {
                        "Search Steam mods or paste Workshop ID…"
                    } else {
                        "Search plugins, utilities, worlds or ID…"
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(
                onSearch = {
                    submittedSearch = searchInput.trim()
                    page = 1
                },
            ),
        )

        // Sort strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SortOptions.forEach { (key, label) ->
                FilterChip(
                    selected = selectedSort == key,
                    onClick = {
                        selectedSort = key
                        page = 1
                    },
                    label = { Text(label) },
                )
            }
        }

        // Download progress / status strip
        if (downloadStatus != null) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        text = downloadStatus.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    if (downloadingId != null) {
                        Spacer(modifier = Modifier.height(6.dp))
                        LinearProgressIndicator(
                            progress = { downloadProgress.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }

        if (isRefreshingInBackground) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        // Results area
        when {
            isLoading && items.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(modifier = Modifier.size(32.dp), strokeWidth = 3.dp)
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "Connecting anonymously to Steam Workshop…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            errorMessage != null && items.isEmpty() -> {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Steam Workshop Error",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                        }
                        Text(
                            text = errorMessage.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                        OutlinedButton(onClick = { reloadNonce++ }) {
                            Text("Retry")
                        }
                    }
                }
            }
            items.isEmpty() -> {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    Text(
                        text = "No Steam Workshop items found for this query.",
                        modifier = Modifier.padding(16.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            else -> {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 16.dp),
                ) {
                    items(items, key = { "${it.appId}:${it.id}" }) { item ->
                        val isInstalledInLibrary = libraryMemory.isWorkshopItemInstalled(item.appId, item.id) ||
                            serverMemory.isWorkshopItemInstalled(item.appId, item.id) ||
                            (item.internalName.isNotBlank() &&
                                item.internalName.lowercase(Locale.US) in installedModIdsLower)
                        val itemCanInstall = item.appId == WorkshopBridgeClient.APP_TMODLOADER || server != null
                        WorkshopItemCard(
                            item = item,
                            isInstalledOnServer = isInstalledInLibrary,
                            canInstall = itemCanInstall,
                            isDownloading = downloadingId == item.id,
                            anyDownloading = downloadingId != null,
                            onDownload = { startDownload(item, includeDependencies = true) },
                            onClick = {
                                val cachedFull = WorkshopQueryCache.getDetails(item.appId, item.id)
                                if (cachedFull != null) {
                                    inspectingItem = cachedFull
                                    inspectingDetailsLoading = false
                                } else {
                                    inspectingItem = item
                                    inspectingDetailsLoading = true
                                    scope.launch {
                                        val full = withContext(Dispatchers.IO) {
                                            runCatching { WorkshopBridgeClient.getDetails(context, item.appId, item.id) }.getOrNull()
                                        }
                                        inspectingDetailsLoading = false
                                        if (full != null) {
                                            WorkshopQueryCache.putDetails(full)
                                            if (inspectingItem?.id == item.id) {
                                                inspectingItem = full
                                            }
                                        }
                                    }
                                }
                            },
                        )
                    }

                    // Pagination footer
                    item {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedButton(
                                onClick = { if (page > 1) page -= 1 },
                                enabled = page > 1 && !isLoading,
                            ) {
                                Text("Previous")
                            }
                            Text(
                                text = "Page $page · ${formatCompactCount(totalResults)} total",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            OutlinedButton(
                                onClick = { page += 1 },
                                enabled = items.size >= 15 && !isLoading,
                            ) {
                                Text("Next")
                            }
                        }
                    }
                }
            }
        }
    }

    val activeDetail = inspectingItem
    if (activeDetail != null) {
        val installed = libraryMemory.isWorkshopItemInstalled(activeDetail.appId, activeDetail.id) ||
            serverMemory.isWorkshopItemInstalled(activeDetail.appId, activeDetail.id) ||
            (activeDetail.internalName.isNotBlank() &&
                activeDetail.internalName.lowercase(Locale.US) in installedModIdsLower)
        val detailTargetLabel = if (activeDetail.appId == WorkshopBridgeClient.APP_TMODLOADER) {
            "Shared Library"
        } else {
            server?.name
        }
        WorkshopDetailSheet(
            item = activeDetail,
            targetLabel = detailTargetLabel,
            isInstalled = installed,
            isLoadingDetails = inspectingDetailsLoading,
            isDownloading = downloadingId == activeDetail.id,
            anyDownloading = downloadingId != null,
            onDownload = { includeDeps ->
                inspectingItem = null
                startDownload(activeDetail, includeDependencies = includeDeps)
            },
            onDismiss = { inspectingItem = null },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WorkshopItemCard(
    item: WorkshopItemSummary,
    isInstalledOnServer: Boolean,
    canInstall: Boolean,
    isDownloading: Boolean,
    anyDownloading: Boolean,
    onDownload: () -> Unit,
    onClick: () -> Unit,
) {
    val cleanTitle = remember(item.title) { TerrariaTextCleaner.stripTags(item.title).ifBlank { item.id } }
    val cleanDesc = remember(item.description) { TerrariaTextCleaner.stripTags(item.description) }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(
            1.dp,
            if (isInstalledOnServer) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
            },
        ),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                WorkshopThumbnail(
                    url = item.previewUrl,
                    size = 56.dp,
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = cleanTitle,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val metaLine = buildList {
                        if (item.author.isNotBlank()) add(item.author)
                        if (item.subscriptions > 0) add("${formatCompactCount(item.subscriptions)} subs")
                        if (item.fileSizeBytes > 0) add(formatModBytes(item.fileSizeBytes))
                    }.joinToString(" · ")
                    if (metaLine.isNotEmpty()) {
                        Text(
                            text = metaLine,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (cleanDesc.isNotBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = cleanDesc,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FlowRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (item.appId == WorkshopBridgeClient.APP_TMODLOADER && item.modSide.isNotBlank()) {
                        StatusBadgePill(
                            text = item.modSide,
                            container = if (item.modSide.equals("Client", true)) {
                                Color(0xFF3A2B0A)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant
                            },
                            content = if (item.modSide.equals("Client", true)) {
                                Color(0xFFFACC15)
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                    if (item.votesUp > 0) {
                        StatusBadgePill(
                            text = "▲ ${formatCompactCount(item.votesUp)}",
                            container = SteamBadgeBg,
                            content = SteamBlueAccent,
                        )
                    }
                    if (item.dependencyIds.isNotEmpty()) {
                        StatusBadgePill(
                            text = "${item.dependencyIds.size} dep(s)",
                            container = MaterialTheme.colorScheme.surfaceVariant,
                            content = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                if (isDownloading) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                } else if (isInstalledOnServer) {
                    OutlinedButton(
                        onClick = onDownload,
                        enabled = !anyDownloading,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Icon(Icons.Outlined.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(5.dp))
                        Text("Installed")
                    }
                } else {
                    Button(
                        onClick = onDownload,
                        enabled = canInstall && !anyDownloading,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Icon(Icons.Outlined.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(if (canInstall) "Install" else "Need Server")
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun WorkshopDetailSheet(
    item: WorkshopItemSummary,
    targetLabel: String?,
    isInstalled: Boolean,
    isLoadingDetails: Boolean,
    isDownloading: Boolean,
    anyDownloading: Boolean,
    onDownload: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val cleanTitle = remember(item.title) { TerrariaTextCleaner.stripTags(item.title).ifBlank { item.id } }
    val cleanFull = remember(item.fullDescription, item.description) {
        TerrariaTextCleaner.stripTags(item.fullDescription.ifBlank { item.description })
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (item.bannerUrl.isNotBlank() || item.previewUrl.isNotBlank()) {
                WorkshopBanner(url = item.bannerUrl.ifBlank { item.previewUrl })
            }

            Text(
                text = cleanTitle,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                StatusBadgePill(
                    text = "ID ${item.id}",
                    container = SteamBadgeBg,
                    content = SteamBlueAccent,
                )
                if (item.author.isNotBlank()) {
                    StatusBadgePill(
                        text = "By ${item.author}",
                        container = MaterialTheme.colorScheme.surfaceVariant,
                        content = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (item.subscriptions > 0) {
                    StatusBadgePill(
                        text = "${formatCompactCount(item.subscriptions)} subscribers",
                        container = MaterialTheme.colorScheme.surfaceVariant,
                        content = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (item.votesUp > 0) {
                    StatusBadgePill(
                        text = "${formatCompactCount(item.votesUp)} likes",
                        container = MaterialTheme.colorScheme.surfaceVariant,
                        content = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (isLoadingDetails) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            if (item.dependencyIds.isNotEmpty()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = "Required Workshop Dependencies (${item.dependencyIds.size})",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = item.dependencyIds.joinToString(", ") { "#$it" },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (cleanFull.isNotBlank()) {
                Text(
                    text = "Description",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = cleanFull.take(2500),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            if (item.dependencyIds.isNotEmpty()) {
                Button(
                    onClick = { onDownload(true) },
                    enabled = targetLabel != null && !anyDownloading && !isDownloading,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Outlined.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(if (targetLabel != null) "Install with ${item.dependencyIds.size} Dependency(s) → $targetLabel" else "Create a server (+) to install")
                }
                OutlinedButton(
                    onClick = { onDownload(false) },
                    enabled = targetLabel != null && !anyDownloading && !isDownloading,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (isInstalled) "Reinstall Mod Only" else "Install Mod Only")
                }
            } else {
                Button(
                    onClick = { onDownload(false) },
                    enabled = targetLabel != null && !anyDownloading && !isDownloading,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Outlined.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(when { targetLabel == null -> "Create a server (+) to install"; isInstalled -> "Reinstall to $targetLabel"; else -> "Install to $targetLabel" })
                }
            }
        }
    }
}

@Composable
private fun WorkshopThumbnail(url: String, size: Dp) {
    val context = LocalContext.current
    val initial = remember(url) { WorkshopImageLoader.peekBitmap(url, maxDimensionPx = 192) }
    val bmp by produceState<Bitmap?>(initialValue = initial, key1 = url) {
        if (initial != null) {
            value = initial
            return@produceState
        }
        value = if (url.isBlank()) null else withContext(Dispatchers.IO) {
            WorkshopImageLoader.loadBitmap(url, maxDimensionPx = 192, cacheDir = context.cacheDir)
        }
    }
    val shape = RoundedCornerShape(14.dp)
    Surface(
        modifier = Modifier.size(size),
        shape = shape,
        color = SteamBadgeBg,
        border = BorderStroke(1.dp, SteamBlueAccent.copy(alpha = 0.28f)),
    ) {
        if (bmp != null) {
            Image(
                bitmap = bmp!!.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .clip(shape),
            )
        } else {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Outlined.Extension,
                    contentDescription = null,
                    tint = SteamBlueAccent.copy(alpha = 0.7f),
                    modifier = Modifier.size(24.dp),
                )
            }
        }
    }
}

@Composable
private fun WorkshopBanner(url: String) {
    val context = LocalContext.current
    val initial = remember(url) { WorkshopImageLoader.peekBitmap(url, maxDimensionPx = 640) }
    val bmp by produceState<Bitmap?>(initialValue = initial, key1 = url) {
        if (initial != null) {
            value = initial
            return@produceState
        }
        value = if (url.isBlank()) null else withContext(Dispatchers.IO) {
            WorkshopImageLoader.loadBitmap(url, maxDimensionPx = 640, cacheDir = context.cacheDir)
        }
    }
    if (bmp != null) {
        Image(
            bitmap = bmp!!.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxWidth()
                .height(160.dp)
                .clip(RoundedCornerShape(16.dp)),
        )
    }
}

private fun formatCompactCount(count: Long): String = when {
    count >= 1_000_000L -> String.format(Locale.US, "%.1fM", count / 1_000_000.0)
    count >= 1_000L -> String.format(Locale.US, "%.1fK", count / 1_000.0)
    else -> count.toString()
}
