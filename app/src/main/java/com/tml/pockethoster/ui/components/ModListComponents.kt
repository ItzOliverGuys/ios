package com.tml.pockethoster.ui.components

import android.graphics.BitmapFactory
import android.util.LruCache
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.tml.pockethoster.R
import com.tml.pockethoster.data.DependencyState
import com.tml.pockethoster.data.InstalledModItem
import com.tml.pockethoster.data.ModConfigFile
import com.tml.pockethoster.data.ModPack
import com.tml.pockethoster.domain.ModSide
import com.tml.pockethoster.domain.TmodReader
import com.tml.pockethoster.ui.theme.UiTokens
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class ModFilter {
    ALL,
    ENABLED,
    SERVER_SAFE,
    CLIENT_ONLY,
    ISSUES,
}

private val AmberWarningBg = Color(0xFF3A2B0A)
private val AmberWarningFg = Color(0xFFFACC15)
private val SlateInfoBg = Color(0xFF172536)
private val SlateInfoFg = Color(0xFF7DD3FC)

fun filterMods(
    mods: List<InstalledModItem>,
    query: String,
    filter: ModFilter,
): List<InstalledModItem> {
    val q = query.trim().lowercase(Locale.US)
    return mods.filter { item ->
        val matchesQuery = q.isEmpty() ||
            item.displayName.lowercase(Locale.US).contains(q) ||
            item.id.lowercase(Locale.US).contains(q) ||
            item.metadata?.author?.lowercase(Locale.US)?.contains(q) == true

        val matchesFilter = when (filter) {
            ModFilter.ALL -> true
            ModFilter.ENABLED -> item.enabled
            ModFilter.SERVER_SAFE -> item.parseError == null && item.side.isServerRelevant
            ModFilter.CLIENT_ONLY -> item.side == ModSide.CLIENT
            ModFilter.ISSUES -> item.hasIssues
        }

        matchesQuery && matchesFilter
    }
}

/**
 * Bounded in-memory cache for `.tmod` icons (including negative hits for mods without icons)
 * so scrolling, filtering, and switching servers never re-open `.tmod` archives.
 */
object ModIconCache {
    private const val MAX_CACHE_BYTES = 6 * 1024 * 1024
    private const val MAX_NEGATIVE_ENTRIES = 512

    private val icons = object : LruCache<String, ImageBitmap>(MAX_CACHE_BYTES) {
        override fun sizeOf(key: String, value: ImageBitmap): Int =
            (value.width * value.height * 4).coerceAtLeast(1)
    }

    private val missingIcons = java.util.Collections.synchronizedSet(LinkedHashSet<String>())

    fun keyFor(file: File): String = "${file.absolutePath}:${file.length()}:${file.lastModified()}"

    fun peek(key: String): ImageBitmap? = icons.get(key)

    fun isKnownMissing(key: String): Boolean = key in missingIcons

    fun put(key: String, bitmap: ImageBitmap) {
        missingIcons.remove(key)
        icons.put(key, bitmap)
    }

    fun markMissing(key: String) {
        if (missingIcons.size >= MAX_NEGATIVE_ENTRIES) {
            missingIcons.clear()
        }
        missingIcons.add(key)
    }

    fun clear() {
        icons.evictAll()
        missingIcons.clear()
    }
}

@Composable
fun ModIconThumbnail(
    modFile: File,
    fallbackTitle: String,
    size: Dp = 48.dp,
    modifier: Modifier = Modifier,
) {
    val cacheKey = remember(modFile.absolutePath, modFile.lastModified()) {
        ModIconCache.keyFor(modFile)
    }
    val cachedBitmap = remember(cacheKey) { ModIconCache.peek(cacheKey) }
    val bitmap by produceState<ImageBitmap?>(
        initialValue = cachedBitmap,
        key1 = cacheKey,
    ) {
        if (cachedBitmap != null || ModIconCache.isKnownMissing(cacheKey)) {
            value = cachedBitmap
            return@produceState
        }
        val decoded = withContext(Dispatchers.IO) {
            runCatching {
                val bytes = TmodReader.readIconBytes(modFile) ?: return@runCatching null
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 128) sample *= 2
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.asImageBitmap()
            }.getOrNull()
        }
        if (decoded != null) {
            ModIconCache.put(cacheKey, decoded)
        } else {
            ModIconCache.markMissing(cacheKey)
        }
        value = decoded
    }

    val shape = RoundedCornerShape(14.dp)
    Surface(
        modifier = modifier.size(size),
        shape = shape,
        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.13f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap!!,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .clip(shape),
            )
        } else {
            val monogram = fallbackTitle
                .split(Regex("\\s+"))
                .filter { it.isNotBlank() }
                .take(2)
                .joinToString("") { it.first().uppercaseChar().toString() }
                .ifBlank { "M" }
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = monogram,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ModItemCard(
    mod: InstalledModItem,
    onToggle: (Boolean) -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isCorrupt = mod.parseError != null
    // Missing, too old, or (for an enabled mod) disabled required dependencies.
    val missingDepNames = (mod.missingRequiredDeps.map { it.modId } + mod.startBlockingDeps.map { it.dependency })
        .distinctBy { it.lowercase() }
    val hasMissingDeps = missingDepNames.isNotEmpty()
    val isClientOnlyEnabled = mod.enabled && mod.side == ModSide.CLIENT

    val borderColor = when {
        isCorrupt || (mod.enabled && hasMissingDeps) -> MaterialTheme.colorScheme.error.copy(alpha = 0.65f)
        isClientOnlyEnabled -> AmberWarningFg.copy(alpha = 0.65f)
        mod.enabled -> MaterialTheme.colorScheme.primary.copy(alpha = 0.58f)
        else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
    }

    val containerColor = if (mod.enabled) {
        MaterialTheme.colorScheme.surfaceContainerHigh
    } else {
        MaterialTheme.colorScheme.surfaceContainer
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(UiTokens.CardRadius))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(UiTokens.CardRadius),
        color = containerColor,
        border = BorderStroke(if (mod.enabled) 1.5.dp else 1.dp, borderColor),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ModIconThumbnail(
                modFile = mod.file,
                fallbackTitle = mod.displayName,
                size = 44.dp,
            )

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = mod.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                val meta = mod.metadata
                val subtitle = if (meta != null) {
                    buildList {
                        if (meta.version.isNotBlank()) add("v${meta.version}")
                        if (meta.author.isNotBlank()) add(meta.author)
                        add(formatModBytes(mod.sizeBytes))
                    }.joinToString(" · ")
                } else {
                    "Unreadable .tmod · ${formatModBytes(mod.sizeBytes)}"
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                Spacer(modifier = Modifier.height(6.dp))

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    ModSidePill(side = mod.side)

                    if (mod.isPlugin) {
                        StatusBadgePill(
                            text = "Plugin",
                            container = Color(0xFF281B47),
                            content = Color(0xFFD8B4FE),
                        )
                    }

                    if (mod.metadata?.isLegacyLoaderVersion == true) {
                        StatusBadgePill(
                            text = "Legacy tML (${mod.metadata.loaderVersion})",
                            container = AmberWarningBg,
                            content = AmberWarningFg,
                        )
                    }
                    if (!mod.workshopId.isNullOrBlank()) {
                        StatusBadgePill(
                            text = "Steam",
                            container = Color(0xFF17283A),
                            content = Color(0xFF66C0F4),
                        )
                    }

                    if (isCorrupt) {
                        StatusBadgePill(
                            text = "Corrupt",
                            container = MaterialTheme.colorScheme.errorContainer,
                            content = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    } else if (hasMissingDeps) {
                        StatusBadgePill(
                            text = "⚠ Missing ${missingDepNames.size} dep(s)",
                            container = MaterialTheme.colorScheme.errorContainer,
                            content = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    } else if (mod.enabledDependents.isNotEmpty()) {
                        StatusBadgePill(
                            text = "Used by ${mod.enabledDependents.size}",
                            container = SlateInfoBg,
                            content = SlateInfoFg,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            Switch(
                checked = mod.enabled,
                onCheckedChange = onToggle,
                enabled = !isCorrupt,
            )
        }
    }
}

@Composable
fun ModSidePill(side: ModSide) {
    val (label, bg, fg) = when (side) {
        ModSide.BOTH -> Triple(
            "Both",
            MaterialTheme.colorScheme.surfaceVariant,
            MaterialTheme.colorScheme.onSurfaceVariant,
        )
        ModSide.SERVER -> Triple(
            "Server",
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.onPrimaryContainer,
        )
        ModSide.CLIENT -> Triple(
            "Client-only",
            AmberWarningBg,
            AmberWarningFg,
        )
        ModSide.NO_SYNC -> Triple(
            "NoSync",
            SlateInfoBg,
            SlateInfoFg,
        )
    }
    StatusBadgePill(text = label, container = bg, content = fg)
}

@Composable
fun StatusBadgePill(
    text: String,
    container: Color,
    content: Color,
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = container,
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = content,
            maxLines = 1,
        )
    }
}

@Composable
fun ModSummaryBanner(
    mods: List<InstalledModItem>,
    onDisableClientOnly: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val totalCount = mods.size
    val enabledMods = mods.filter { it.enabled }
    val enabledBytes = enabledMods.sumOf { it.sizeBytes }
    val clientOnlyEnabled = enabledMods.count { it.side == ModSide.CLIENT }
    val missingDepEnabled = enabledMods.count { it.missingRequiredDeps.isNotEmpty() || it.startBlockingDeps.isNotEmpty() }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(
                1.dp,
                if (enabledMods.isNotEmpty()) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                } else {
                    MaterialTheme.colorScheme.outlineVariant
                },
            ),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    modifier = Modifier.size(40.dp),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Outlined.Extension,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${enabledMods.size} of $totalCount mods enabled",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = if (enabledMods.isEmpty()) {
                            "Server will launch vanilla tModLoader (no mods)"
                        } else {
                            "Active payload: ${formatModBytes(enabledBytes)} · saved to enabled.json"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (clientOnlyEnabled > 0) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = AmberWarningBg,
                border = BorderStroke(1.dp, AmberWarningFg.copy(alpha = 0.45f)),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.WarningAmber,
                        contentDescription = null,
                        tint = AmberWarningFg,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = "$clientOnlyEnabled client-only mod(s) enabled. Dedicated servers ignore or fail on client mods.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFFEF08A),
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onDisableClientOnly) {
                        Text(
                            text = "Fix",
                            color = AmberWarningFg,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }

        if (missingDepEnabled > 0) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.errorContainer,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ErrorOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = "$missingDepEnabled enabled mod(s) have missing or outdated dependencies. Tap a mod to inspect.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
            }
        }
    }
}

@Composable
fun ModSearchAndFilterBar(
    query: String,
    onQueryChange: (String) -> Unit,
    selectedFilter: ModFilter,
    onSelectFilter: (ModFilter) -> Unit,
    mods: List<InstalledModItem>,
    modifier: Modifier = Modifier,
) {
    val enabledCount = mods.count { it.enabled }
    val serverSafeCount = mods.count { it.parseError == null && it.side.isServerRelevant }
    val clientOnlyCount = mods.count { it.side == ModSide.CLIENT }
    val issuesCount = mods.count { it.hasIssues }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            leadingIcon = {
                Icon(Icons.Outlined.Search, contentDescription = null)
            },
            trailingIcon = if (query.isNotEmpty()) {
                {
                    IconButton(onClick = { onQueryChange("") }) {
                        Icon(Icons.Outlined.Close, contentDescription = "Clear search")
                    }
                }
            } else {
                null
            },
            placeholder = {
                Text(
                    text = stringResource(R.string.mods_search_placeholder),
                    style = MaterialTheme.typography.bodySmall,
                )
            },
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(
                selected = selectedFilter == ModFilter.ALL,
                onClick = { onSelectFilter(ModFilter.ALL) },
                label = { Text("All (${mods.size})") },
            )
            FilterChip(
                selected = selectedFilter == ModFilter.ENABLED,
                onClick = { onSelectFilter(ModFilter.ENABLED) },
                label = { Text("Enabled ($enabledCount)") },
            )
            FilterChip(
                selected = selectedFilter == ModFilter.SERVER_SAFE,
                onClick = { onSelectFilter(ModFilter.SERVER_SAFE) },
                label = { Text("Server-Safe ($serverSafeCount)") },
            )
            if (clientOnlyCount > 0) {
                FilterChip(
                    selected = selectedFilter == ModFilter.CLIENT_ONLY,
                    onClick = { onSelectFilter(ModFilter.CLIENT_ONLY) },
                    label = { Text("Client-Only ($clientOnlyCount)") },
                )
            }
            if (issuesCount > 0) {
                FilterChip(
                    selected = selectedFilter == ModFilter.ISSUES,
                    onClick = { onSelectFilter(ModFilter.ISSUES) },
                    label = { Text("Issues ($issuesCount)") },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModDetailBottomSheet(
    mod: InstalledModItem,
    onDismiss: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onDelete: (() -> Unit)? = null,
    canDownloadDependencies: Boolean = false,
    isDownloadingDependencies: Boolean = false,
    onDownloadDependencies: ((List<String>) -> Unit)? = null,
    hasActiveServer: Boolean = false,
    modConfigs: List<ModConfigFile> = emptyList(),
    allServerConfigsCount: Int = 0,
    onOpenConfig: ((ModConfigFile) -> Unit)? = null,
    onBrowseAllConfigs: (() -> Unit)? = null,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var confirmDelete by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = UiTokens.sheetContainerColor(),
        scrimColor = UiTokens.sheetScrimColor(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ModIconThumbnail(
                    modFile = mod.file,
                    fallbackTitle = mod.displayName,
                    size = 56.dp,
                )
                Spacer(modifier = Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = mod.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = mod.id,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    ModSidePill(side = mod.side)

                    if (mod.isPlugin) {
                        StatusBadgePill(
                            text = "Plugin",
                            container = Color(0xFF281B47),
                            content = Color(0xFFD8B4FE),
                        )
                    }
                    if (!mod.workshopId.isNullOrBlank()) {
                        StatusBadgePill(
                            text = "Steam",
                            container = Color(0xFF17283A),
                            content = Color(0xFF66C0F4),
                        )
                    }
                }
            }

            if (mod.parseError != null) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                ) {
                    Text(
                        text = "Failed to read .tmod metadata: ${mod.parseError}",
                        modifier = Modifier.padding(12.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
            }

            val meta = mod.metadata
            if (meta != null) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        DetailRow("Version", meta.version.ifBlank { "Unknown" })
                        DetailRow("Author", meta.author.ifBlank { "Unknown" })
                        DetailRow("tModLoader Build", meta.loaderVersion.ifBlank { "Unknown" })
                        DetailRow("File Size", formatModBytes(mod.sizeBytes))
                        DetailRow("Archive", mod.fileName)
                    }
                }

                if (meta.cleanDescription.isNotBlank()) {
                    Text(
                        text = "Description",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = meta.cleanDescription,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (mod.dependencies.isNotEmpty()) {
                Text(
                    text = "Dependencies",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    mod.dependencies.forEach { dep ->
                        val (badgeText, bg, fg) = when (dep.state) {
                            DependencyState.ENABLED -> Triple(
                                "Enabled",
                                MaterialTheme.colorScheme.primaryContainer,
                                MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                            DependencyState.INSTALLED_DISABLED -> Triple(
                                "Installed (Off)",
                                MaterialTheme.colorScheme.surfaceVariant,
                                MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            DependencyState.OUTDATED -> Triple(
                                "Outdated",
                                AmberWarningBg,
                                AmberWarningFg,
                            )
                            DependencyState.MISSING -> Triple(
                                "Missing",
                                MaterialTheme.colorScheme.errorContainer,
                                MaterialTheme.colorScheme.onErrorContainer,
                            )
                        }
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = dep.displayTitle + if (dep.optional) " (Optional)" else "",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Medium,
                                    )
                                    val verNote = buildList {
                                        if (dep.requiredVersion.isNotBlank()) add("Need >= ${dep.requiredVersion}")
                                        if (dep.installedVersion != null) add("Have ${dep.installedVersion}")
                                    }.joinToString(" · ")
                                    if (verNote.isNotEmpty()) {
                                        Text(
                                            text = verNote,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                if (canDownloadDependencies &&
                                    onDownloadDependencies != null &&
                                    (dep.state == DependencyState.MISSING || dep.state == DependencyState.OUTDATED)
                                ) {
                                    TextButton(
                                        onClick = { onDownloadDependencies(listOf(dep.modId)) },
                                        enabled = !isDownloadingDependencies,
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                    ) {
                                        Text("Download", fontWeight = FontWeight.Bold)
                                    }
                                } else {
                                    StatusBadgePill(text = badgeText, container = bg, content = fg)
                                }
                            }
                        }
                    }

                    val missingReqIds = mod.missingRequiredDeps.map { it.modId }.distinct()
                    if (canDownloadDependencies && onDownloadDependencies != null && missingReqIds.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Button(
                            onClick = { onDownloadDependencies(missingReqIds) },
                            enabled = !isDownloadingDependencies,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                if (missingReqIds.size == 1) {
                                    "Download Missing Dependency (${missingReqIds.first()})"
                                } else {
                                    "Download All ${missingReqIds.size} Missing Dependencies"
                                },
                            )
                        }
                    }
                }
            }

            if (mod.enabledDependents.isNotEmpty()) {
                Text(
                    text = "Required by enabled mods: ${mod.enabledDependents.joinToString(", ")}",
                    style = MaterialTheme.typography.bodySmall,
                    color = SlateInfoFg,
                )
            }

            if (hasActiveServer && onOpenConfig != null) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(UiTokens.InnerRadius),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Tune,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = if (modConfigs.isNotEmpty()) {
                                    "Mod Config (${modConfigs.size})"
                                } else {
                                    "Mod Config"
                                },
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f),
                            )
                            if (allServerConfigsCount > modConfigs.size && onBrowseAllConfigs != null) {
                                TextButton(
                                    onClick = onBrowseAllConfigs,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                ) {
                                    Text("All ($allServerConfigsCount)", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }

                        if (modConfigs.isEmpty()) {
                            Text(
                                text = "No SaveData/ModConfigs/${mod.id}_*.json file yet. Start the server once with this mod enabled to generate its default config.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else if (modConfigs.size == 1) {
                            val single = modConfigs.first()
                            OutlinedButton(
                                onClick = { onOpenConfig(single) },
                                shape = RoundedCornerShape(UiTokens.InnerRadius),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Outlined.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Edit ${single.displayName}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                modConfigs.forEach { cfg ->
                                    Surface(
                                        onClick = { onOpenConfig(cfg) },
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(10.dp),
                                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = cfg.displayName,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                Text(
                                                    text = formatModBytes(cfg.sizeBytes),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                                contentDescription = "Edit config",
                                                modifier = Modifier.size(18.dp),
                                                tint = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    onClick = { onToggle(!mod.enabled) },
                    enabled = mod.parseError == null,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(if (mod.enabled) "Disable Mod" else "Enable Mod")
                }
                if (onDelete != null) {
                    OutlinedButton(
                        onClick = { confirmDelete = true },
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.error,
                        ),
                    ) {
                        Icon(Icons.Outlined.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Delete")
                    }
                }
            }
        }
    }

    if (confirmDelete && onDelete != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            containerColor = UiTokens.sheetContainerColor(),
            title = { Text("Delete ${mod.displayName}?") },
            text = { Text("This permanently removes ${mod.fileName} from this server's Mods folder.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDelete = false
                        onDelete()
                        onDismiss()
                    },
                ) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) {
                    Text("Cancel")
                }
            },
        )
    }
}

@Composable
fun ModPacksDialog(
    packs: List<ModPack>,
    enabledCount: Int,
    onSavePack: (String) -> Unit,
    onApplyPack: (ModPack) -> Unit,
    onDeletePack: (ModPack) -> Unit,
    onDismiss: () -> Unit,
) {
    var newPackName by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Outlined.Inventory2, contentDescription = null) },
        title = { Text("Mod Packs") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "Save your current enabled mod selection ($enabledCount mod(s)) as a reusable preset.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = newPackName,
                        onValueChange = { newPackName = it },
                        label = { Text("Preset name") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = {
                            if (newPackName.isNotBlank()) {
                                onSavePack(newPackName.trim())
                                newPackName = ""
                            }
                        },
                        enabled = newPackName.isNotBlank(),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        Text("Save")
                    }
                }

                if (packs.isNotEmpty()) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    packs.forEach { pack ->
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = pack.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = "${pack.modIds.size} mod(s)",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                TextButton(onClick = { onApplyPack(pack) }) {
                                    Text("Apply")
                                }
                                IconButton(onClick = { onDeletePack(pack) }) {
                                    Icon(
                                        imageVector = Icons.Outlined.DeleteOutline,
                                        contentDescription = "Delete pack",
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        },
    )
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

fun formatModBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    else -> "$bytes B"
}
