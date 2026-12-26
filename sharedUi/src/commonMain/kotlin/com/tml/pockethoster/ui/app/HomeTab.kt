@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalTime::class)

package com.tml.pockethoster.ui.app

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.domain.WorldSize
import com.tml.pockethoster.service.ServerRunState
import com.tml.pockethoster.service.ServerRunStatus
import com.tml.pockethoster.service.TunnelState
import com.tml.pockethoster.ui.components.RunControls
import com.tml.pockethoster.ui.components.RunProgressLine
import com.tml.pockethoster.ui.components.ServerInitialsTile
import com.tml.pockethoster.ui.model.ServerCardMenu
import com.tml.pockethoster.ui.model.ServerCardStatus
import com.tml.pockethoster.ui.model.ServerMenuAction
import com.tml.pockethoster.ui.navigation.MainTab
import com.tml.pockethoster.ui.res.*
import com.tml.pockethoster.ui.theme.AppThemeStyle
import com.tml.pockethoster.ui.theme.LocalAppAppearance
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val StatusAmber = Color(0xFFEAB308)
private val DangerRed = Color(0xFFE5484D)

private enum class DesktopWorldSort(val label: String) {
    RECENT("Recent"),
    NAME("Name"),
    TYPE("Type"),
}

private fun orderedDesktopServers(
    servers: List<ServerConfig>,
    pinnedId: String?,
    order: DesktopWorldSort,
): List<ServerConfig> {
    val pinned = servers.firstOrNull { it.id == pinnedId } ?: servers.maxByOrNull { it.createdAt } ?: return emptyList()
    val rest = servers.filterNot { it.id == pinned.id }
    return listOf(pinned) + when (order) {
        DesktopWorldSort.RECENT -> rest.sortedByDescending { it.createdAt }
        DesktopWorldSort.NAME -> rest.sortedBy { it.name.lowercase() }
        DesktopWorldSort.TYPE -> rest.sortedWith(compareBy({ it.software.name }, { it.name.lowercase() }))
    }
}

@Composable
internal fun HomeTab(
    state: AppState,
    runStatus: ServerRunStatus,
    onOpenCloudSync: (() -> Unit)? = null,
) {
    val wide = LocalIsWideLayout.current
    val appearance = LocalAppAppearance.current
    val pixel = appearance.style == AppThemeStyle.PIXEL
    val motion = appearance.animatedWorlds
    val anyActive = runStatus.activeServerId != null && runStatus.state in ACTIVE_RUN_STATES

    var sort by remember { mutableStateOf(DesktopWorldSort.RECENT) }
    var selectedId by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(state.createdNotice?.first, runStatus.activeServerId, runStatus.state) {
        if (anyActive || runStatus.state == ServerRunState.ERROR) {
            selectedId = runStatus.activeServerId
        } else if (state.createdNotice != null) {
            selectedId = state.createdNotice?.first
        }
    }

    val priorityId = if (anyActive) runStatus.activeServerId else selectedId
    val ordered = remember(state.servers.toList(), priorityId, sort) {
        orderedDesktopServers(state.servers.toList(), priorityId, sort)
    }

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier.widthIn(max = if (wide) 1140.dp else 680.dp).fillMaxSize(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (!wide) {
                item(key = "top-bar") {
                    MobileBrandBar(pixel = pixel, motion = motion, onShared = onOpenCloudSync)
                }
            }

            state.createdNotice?.let { (_, name) ->
                item(key = "created-notice") {
                    CreatedNoticeCard(stringResource(Res.string.create_landed_plain, name)) { state.createdNotice = null }
                }
            }

            if (ordered.isEmpty()) {
                item(key = "empty") {
                    NoServersHint(pixel = pixel, motion = motion, onCreate = { state.showCreate = true })
                }
            } else {
                val featured = ordered.first()
                item(key = "featured:${featured.id}") {
                    FeaturedServerHeroCard(
                        server = featured,
                        state = state,
                        runStatus = runStatus,
                        startEnabled = !anyActive,
                        animate = motion,
                        wide = wide,
                        onOpenCloudSync = onOpenCloudSync,
                    )
                }

                val others = ordered.drop(1)
                if (others.isNotEmpty()) {
                    item(key = "other-header") {
                        OtherServersBar(count = others.size, order = sort, onChange = { sort = it })
                    }
                    if (wide) {
                        val pairs = others.chunked(2)
                        items(pairs, key = { p -> "row:" + p.joinToString("-") { it.id } }) { pair ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                pair.forEach { srv ->
                                    Box(modifier = Modifier.weight(1f)) {
                                        CompactServerRowCard(
                                            server = srv,
                                            state = state,
                                            runState = if (runStatus.activeServerId == srv.id) runStatus.state else ServerRunState.STOPPED,
                                            startEnabled = !anyActive,
                                            onSelect = { selectedId = srv.id },
                                        )
                                    }
                                }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    } else {
                        items(others, key = { "other:${it.id}" }) { srv ->
                            CompactServerRowCard(
                                server = srv,
                                state = state,
                                runState = if (runStatus.activeServerId == srv.id) runStatus.state else ServerRunState.STOPPED,
                                startEnabled = !anyActive,
                                onSelect = { selectedId = srv.id },
                            )
                        }
                    }
                }
            }
        }
    }

    state.detailsServerId?.let { id ->
        state.servers.firstOrNull { it.id == id }?.let { server ->
            ServerSettingsScreen(
                server = server,
                state = state,
                runState = if (runStatus.activeServerId == id) runStatus.state else ServerRunState.STOPPED,
                onClose = { state.detailsServerId = null },
            )
        }
    }
}

@Composable
private fun MobileBrandBar(pixel: Boolean, motion: Boolean, onShared: (() -> Unit)?) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (pixel) {
            FloatingPixelIsland(sizeDp = 42, animate = motion)
            val appName = stringResource(Res.string.app_name)
            Text(
                text = buildAnnotatedString {
                    withStyle(SpanStyle(color = MaterialTheme.colorScheme.primary)) { append("tML ") }
                    append(appName.removePrefix("tML "))
                },
                modifier = Modifier.weight(1f),
                fontFamily = pixelTitleFontFamily(),
                fontSize = 28.sp,
                lineHeight = 28.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurface,
            )
        } else {
            Image(
                painter = painterResource(Res.drawable.ic_brand_logo),
                contentDescription = null,
                modifier = Modifier.size(40.dp),
            )
            Text(
                text = stringResource(Res.string.app_name),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        if (onShared != null) {
            OutlinedButton(
                onClick = onShared,
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 11.dp),
            ) {
                Icon(Icons.Outlined.Groups, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Shared", color = MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

@Composable
private fun OtherServersBar(count: Int, order: DesktopWorldSort, onChange: (DesktopWorldSort) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "Other servers",
            fontSize = 19.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.width(9.dp))
        Surface(shape = RoundedCornerShape(7.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
            Text(
                text = count.toString(),
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.weight(1f))
        Box {
            TextButton(onClick = { open = true }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                Icon(Icons.AutoMirrored.Outlined.Sort, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(5.dp))
                Text(order.label)
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                DesktopWorldSort.entries.forEach { value ->
                    DropdownMenuItem(
                        text = { Text(value.label) },
                        onClick = {
                            open = false
                            onChange(value)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun FeaturedServerHeroCard(
    server: ServerConfig,
    state: AppState,
    runStatus: ServerRunStatus,
    startEnabled: Boolean,
    animate: Boolean,
    wide: Boolean,
    onOpenCloudSync: (() -> Unit)? = null,
) {
    val isThisServer = runStatus.activeServerId == server.id
    val runState = if (isThisServer) runStatus.state else ServerRunState.STOPPED
    val activeRun = if (isThisServer) runStatus else null
    val status = ServerCardStatus.of(runState)
    val key = installKey(server)
    val installing = key != null && key in state.installing
    val installed = state.isInstalled(key)
    val controls = RunControls.of(runState, isThisServer = true)
    val colors = MaterialTheme.colorScheme
    val coverStore = LocalWorldCoverStore.current
    @Suppress("UNUSED_VARIABLE")
    val coverRev = coverStore?.revision ?: 0
    val cover = WorldCoverId.fromKey(coverStore?.getCoverKey(server.id))

    val syncBadge = state.syncBadges[server.id]
    val friendHost = syncBadge?.hostedByOtherUsername?.takeIf { status == ServerCardStatus.OFFLINE }
    val enabledModCount = remember(server.id, state.filesRevision) {
        if (server.software == ServerSoftware.TMODLOADER) state.platform.enabledModCount(server.id) else null
    }
    val statusAccent = when {
        runState == ServerRunState.ERROR -> colors.error
        status == ServerCardStatus.ONLINE || friendHost != null -> colors.primary
        status == ServerCardStatus.STARTING || status == ServerCardStatus.STOPPING || installing -> StatusAmber
        else -> colors.onSurfaceVariant
    }
    val statusLabel = when {
        friendHost != null -> "Hosted by $friendHost"
        runState == ServerRunState.ERROR -> stringResource(Res.string.status_error)
        installing -> stringResource(Res.string.platform_installing_plain)
        else -> stringResource(status.label())
    }
    val readinessHint: String? = when {
        runState == ServerRunState.ERROR -> activeRun?.statusDetail ?: stringResource(Res.string.status_error)
        status != ServerCardStatus.OFFLINE -> null
        installing -> stringResource(Res.string.platform_installing_plain)
        !installed -> if (key == TML_KEY) needsInstallText(TML_KEY) else stringResource(Res.string.platform_needs_install, server.version.orEmpty())
        else -> null
    }

    var showMenu by remember { mutableStateOf(false) }
    var showCoverPicker by remember { mutableStateOf(false) }

    if (showCoverPicker) {
        WorldCoverPickerDialog(
            selected = cover,
            onSelect = { chosen ->
                coverStore?.setCoverKey(server.id, chosen.key)
                showCoverPicker = false
            },
            onDismiss = { showCoverPicker = false },
        )
    }

    if (showMenu) {
        ServerMenuDialog(
            server = server,
            runState = runState,
            canChangeCover = coverStore != null,
            onChangeCover = {
                showMenu = false
                showCoverPicker = true
            },
            onAction = { action ->
                showMenu = false
                when (action) {
                    ServerMenuAction.DETAILS -> state.detailsServerId = server.id
                    ServerMenuAction.DELETE -> state.deleteServerId = server.id
                }
            },
            onDismiss = { showMenu = false },
        )
    }

    val livePublic = activeRun?.publicAddress?.takeIf {
        it.isNotBlank() && runState == ServerRunState.RUNNING && activeRun.tunnelState == TunnelState.CONNECTED
    }
    val configuredPublic = server.publicIp.takeIf { it.enabled }?.publicEndpoint(server.world.port)
    val lanAddress = if (runState == ServerRunState.RUNNING) state.platform.lanEndpoint(server.world.port) else null

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = colors.surfaceContainerHigh,
        border = BorderStroke(1.dp, colors.outlineVariant),
        shadowElevation = 3.dp,
    ) {
        Column(if (animate) Modifier.animateContentSize(tween(220)) else Modifier) {
            // Illustrated Biome Hero Header
            val softwareBase = if (server.software == ServerSoftware.TMODLOADER) {
                "tModLoader"
            } else {
                listOfNotNull("Terraria", server.version).joinToString(" ")
            }
            val softwareLabel = if (enabledModCount != null) {
                "$softwareBase  ·  $enabledModCount ${if (enabledModCount == 1) "mod" else "mods"}"
            } else {
                softwareBase
            }
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = coverStore != null) { showCoverPicker = true },
            ) {
                val maxHeaderHeight = if (wide) 220.dp else 248.dp
                Spacer(Modifier.height((maxWidth * (120f / 224f)).coerceIn(168.dp, maxHeaderHeight)))
                WorldCoverArt(
                    cover = cover,
                    modifier = Modifier.matchParentSize(),
                    play = animate && !showMenu && !showCoverPicker,
                )
                Box(
                    Modifier.matchParentSize().background(
                        Brush.verticalGradient(
                            0f to Color.Transparent,
                            0.44f to Color.Transparent,
                            0.78f to Color(0xAD10152C),
                            1f to Color(0xFA141932),
                        ),
                    ),
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomStart)
                        .padding(start = 18.dp, end = 16.dp, top = 56.dp, bottom = 12.dp),
                ) {
                    Text(
                        text = server.name,
                        fontFamily = pixelTitleFontFamily(),
                        fontSize = 38.sp,
                        lineHeight = 38.sp,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = TextStyle(
                            shadow = Shadow(Color(0xFF0B1027), Offset(0f, 4f), 2f),
                        ),
                    )
                    Text(
                        text = softwareLabel,
                        color = Color(0xFFE1E6FF),
                        fontWeight = FontWeight.Medium,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, top = 8.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Surface(
                        color = Color(0xE910152C),
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, Color(0x558699BE)),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val live = status == ServerCardStatus.ONLINE || friendHost != null
                            val pulse = if (live && animate) {
                                rememberInfiniteTransition(label = "Hosting").animateFloat(
                                    0f,
                                    1f,
                                    infiniteRepeatable(tween(1800)),
                                    label = "Online halo",
                                )
                            } else null
                            Box(
                                Modifier.size(8.dp).drawBehind {
                                    pulse?.value?.let { t ->
                                        drawCircle(statusAccent.copy(alpha = 0.42f * (1f - t)), size.width * (0.6f + 0.65f * t))
                                    }
                                    drawCircle(statusAccent)
                                },
                            )
                            Spacer(Modifier.width(7.dp))
                            Text(
                                text = statusLabel,
                                color = Color.White,
                                fontSize = 12.sp,
                                lineHeight = 18.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                            )
                        }
                    }
                    IconButton(onClick = { showMenu = true }) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .background(Color(0xCF121632), RoundedCornerShape(12.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Outlined.MoreHoriz, contentDescription = "More actions", tint = Color.White)
                        }
                    }
                }
            }

            // 3-Column Pixel Metrics Strip
            HeroMetricsRow(server = server, activeRun = activeRun, runState = runState, onSendCommand = { state.send(it) })

            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (readinessHint != null && friendHost == null) {
                    Text(
                        text = readinessHint,
                        color = if (runState == ServerRunState.ERROR) colors.error else colors.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }

                if (syncBadge != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(enabled = onOpenCloudSync != null) { onOpenCloudSync?.invoke() }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PixelIcon(Res.drawable.pixel_cloud, Modifier.size(16.dp))
                        Spacer(Modifier.width(7.dp))
                        Text(
                            text = "Shared · ${syncBadge.groupName}",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (onOpenCloudSync != null) {
                            Icon(Icons.Outlined.ChevronRight, contentDescription = null, modifier = Modifier.size(16.dp), tint = colors.primary)
                        }
                    }
                }

                val friendAddress = syncBadge?.hostedByOtherAddress?.takeIf { friendHost != null && it.isNotBlank() }
                when {
                    friendAddress != null -> AddressBar(address = friendAddress, isPublic = true)
                    livePublic != null -> AddressBar(address = livePublic, isPublic = true)
                    lanAddress != null -> AddressBar(address = lanAddress, isPublic = false)
                    configuredPublic != null -> AddressBar(address = configuredPublic, isPublic = true)
                }

                if (controls.showProgress) {
                    RunProgressLine(runState)
                }

                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (controls.showStart) {
                        DashActionButton(
                            icon = Icons.Filled.PlayArrow,
                            title = "Start server",
                            modifier = Modifier.weight(1f),
                            enabled = startEnabled && !installing && friendHost == null,
                            background = colors.primary,
                            foreground = colors.onPrimary,
                            onClick = { if (installed) state.start(server) else state.consoleServerId = server.id },
                        )
                        DashActionButton(
                            icon = Icons.Outlined.FolderOpen,
                            title = stringResource(Res.string.files_shortcut),
                            modifier = Modifier.width(50.dp),
                            iconOnly = true,
                            onClick = {
                                state.filesPath = emptyList()
                                state.filesServerId = server.id
                                state.showCloudSync = false
                                state.selectedTab = MainTab.Files
                            },
                        )
                        DashActionButton(
                            icon = Icons.Outlined.Settings,
                            title = stringResource(Res.string.settings_shortcut),
                            modifier = Modifier.width(50.dp),
                            iconOnly = true,
                            onClick = { state.detailsServerId = server.id },
                        )
                    } else {
                        DashActionButton(
                            icon = Icons.Outlined.Terminal,
                            title = stringResource(Res.string.action_console),
                            modifier = Modifier.weight(1.25f),
                            background = colors.primary,
                            foreground = colors.onPrimary,
                            onClick = { state.consoleServerId = server.id },
                        )
                        if (controls.showStopRestart) {
                            DashActionButton(
                                icon = Icons.Filled.RestartAlt,
                                title = stringResource(Res.string.action_restart),
                                modifier = Modifier.weight(1f),
                                enabled = controls.restartEnabled,
                                onClick = { state.restart(server) },
                            )
                            DashActionButton(
                                icon = Icons.Filled.Stop,
                                title = stringResource(Res.string.action_stop),
                                modifier = Modifier.weight(0.95f),
                                enabled = controls.stopEnabled,
                                background = colors.error.copy(alpha = 0.14f),
                                foreground = colors.error,
                                onClick = { state.stop() },
                            )
                        }
                        if (controls.showForceStop && !controls.showStopRestart) {
                            DashActionButton(
                                icon = Icons.Outlined.WarningAmber,
                                title = "Force stop",
                                modifier = Modifier.weight(1.1f),
                                enabled = state.platform.forceStopSupported,
                                background = colors.error.copy(alpha = 0.14f),
                                foreground = colors.error,
                                onClick = { state.forceStop() },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HeroMetricsRow(
    server: ServerConfig,
    activeRun: ServerRunStatus?,
    runState: ServerRunState,
    onSendCommand: (String) -> Unit,
) {
    val live = activeRun != null && runState == ServerRunState.RUNNING
    var showRoster by remember(server.id, runState) { mutableStateOf(false) }
    var nowMs by remember(activeRun?.startedAtMillis) {
        mutableLongStateOf(Clock.System.now().toEpochMilliseconds())
    }
    LaunchedEffect(live, activeRun?.startedAtMillis) {
        if (!live) return@LaunchedEffect
        while (true) {
            nowMs = Clock.System.now().toEpochMilliseconds()
            delay(15_000L)
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (live && activeRun != null) {
            val uptimeSecs = ((nowMs - activeRun.startedAtMillis) / 1000L).coerceAtLeast(0L)
            val uptime = when {
                activeRun.startedAtMillis <= 0L -> "—"
                uptimeSecs < 60 -> "${uptimeSecs}s"
                uptimeSecs < 3600 -> "${uptimeSecs / 60}m ${uptimeSecs % 60}s"
                else -> "${uptimeSecs / 3600}h ${(uptimeSecs % 3600) / 60}m"
            }
            MetricItem(Res.drawable.pixel_players, "Players", "${activeRun.onlinePlayers} / ${server.world.maxPlayers}") {
                showRoster = true
            }
            MetricDivider()
            MetricItem(Res.drawable.pixel_ram, "Memory", if (activeRun.rssBytes > 0L) formatRamShort(activeRun.rssBytes) else "—")
            MetricDivider()
            MetricItem(Res.drawable.pixel_time, "Uptime", uptime)
            if (showRoster) {
                PlayersModerationDialog(
                    serverName = server.name,
                    onlinePlayers = activeRun.onlinePlayers,
                    maxPlayers = server.world.maxPlayers,
                    playerNames = activeRun.onlinePlayerNames,
                    onSendCommand = onSendCommand,
                    onDismiss = { showRoster = false },
                )
            }
        } else {
            val worldLabel = when (server.world.worldSize) {
                WorldSize.SMALL -> "Small"
                WorldSize.MEDIUM -> "Medium"
                WorldSize.LARGE -> "Large"
            }
            MetricItem(Res.drawable.pixel_players, "Players", server.world.maxPlayers.toString())
            MetricDivider()
            MetricItem(Res.drawable.pixel_ram, "RAM limit", server.memoryLimitMb?.let { memoryLabel(it) } ?: "Auto")
            MetricDivider()
            MetricItem(Res.drawable.pixel_leaf, "World", worldLabel)
        }
    }
}

@Composable
private fun MetricDivider() {
    Box(Modifier.size(1.dp, 34.dp).background(MaterialTheme.colorScheme.outlineVariant))
}

@Composable
private fun RowScope.MetricItem(
    icon: DrawableResource,
    label: String,
    value: String,
    onClick: (() -> Unit)? = null,
) {
    Column(
        modifier = Modifier
            .weight(1f)
            .heightIn(min = 46.dp)
            .clip(RoundedCornerShape(10.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            PixelIcon(icon, Modifier.size(17.dp))
            Text(
                text = label,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                lineHeight = 16.sp,
            )
        }
        Spacer(Modifier.height(2.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = value,
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp,
                lineHeight = 22.sp,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (onClick != null) {
                Icon(Icons.Outlined.ChevronRight, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
private fun AddressBar(address: String, isPublic: Boolean) {
    val clipboard = LocalClipboardManager.current
    val colors = MaterialTheme.colorScheme
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1_800L)
            copied = false
        }
    }
    Surface(
        onClick = {
            clipboard.setText(AnnotatedString(address))
            copied = true
        },
        color = colors.surfaceContainer,
        border = BorderStroke(1.dp, colors.outlineVariant),
        shape = RoundedCornerShape(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp).padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = if (isPublic) Icons.Outlined.Public else Icons.Outlined.Wifi,
                contentDescription = null,
                modifier = Modifier.size(19.dp),
                tint = colors.primary,
            )
            Text(
                text = if (copied) "Copied $address" else address,
                modifier = Modifier.weight(1f),
                fontSize = 13.sp,
                lineHeight = 17.sp,
                fontFamily = FontFamily.Monospace,
                color = if (copied) colors.primary else colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Surface(color = colors.surfaceVariant, shape = RoundedCornerShape(6.dp)) {
                Text(
                    text = if (isPublic) "Public IP" else "LAN",
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                    color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy address", modifier = Modifier.size(18.dp), tint = colors.onSurfaceVariant)
        }
    }
}

@Composable
private fun DashActionButton(
    icon: ImageVector,
    title: String,
    modifier: Modifier,
    enabled: Boolean = true,
    background: Color = MaterialTheme.colorScheme.surfaceVariant,
    foreground: Color = MaterialTheme.colorScheme.onSurface,
    iconOnly: Boolean = false,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = 46.dp),
        shape = RoundedCornerShape(12.dp),
        color = background.copy(alpha = if (enabled) background.alpha else 0.18f),
        contentColor = if (enabled) foreground else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
        border = BorderStroke(1.dp, foreground.copy(alpha = 0.14f)),
        shadowElevation = 2.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Icon(icon, contentDescription = if (iconOnly) title else null, modifier = Modifier.size(if (iconOnly) 20.dp else 18.dp))
            if (!iconOnly) {
                Spacer(Modifier.width(6.dp))
                Text(title, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun CompactServerRowCard(
    server: ServerConfig,
    state: AppState,
    runState: ServerRunState,
    startEnabled: Boolean,
    onSelect: () -> Unit,
) {
    val status = ServerCardStatus.of(runState)
    val key = installKey(server)
    val installing = key != null && key in state.installing
    val installed = state.isInstalled(key)
    val controls = RunControls.of(runState, isThisServer = true)
    val colors = MaterialTheme.colorScheme
    val coverStore = LocalWorldCoverStore.current
    @Suppress("UNUSED_VARIABLE")
    val coverRev = coverStore?.revision ?: 0
    val cover = WorldCoverId.fromKey(coverStore?.getCoverKey(server.id))

    var showMenu by remember { mutableStateOf(false) }
    var showCoverPicker by remember { mutableStateOf(false) }

    if (showCoverPicker) {
        WorldCoverPickerDialog(
            selected = cover,
            onSelect = { chosen ->
                coverStore?.setCoverKey(server.id, chosen.key)
                showCoverPicker = false
            },
            onDismiss = { showCoverPicker = false },
        )
    }
    if (showMenu) {
        ServerMenuDialog(
            server = server,
            runState = runState,
            canChangeCover = coverStore != null,
            onChangeCover = {
                showMenu = false
                showCoverPicker = true
            },
            onAction = { action ->
                showMenu = false
                when (action) {
                    ServerMenuAction.DETAILS -> state.detailsServerId = server.id
                    ServerMenuAction.DELETE -> state.deleteServerId = server.id
                }
            },
            onDismiss = { showMenu = false },
        )
    }

    val syncBadge = state.syncBadges[server.id]
    val friendHost = syncBadge?.hostedByOtherUsername?.takeIf { status == ServerCardStatus.OFFLINE }
    val softwareShort = if (server.software == ServerSoftware.TMODLOADER) "tModLoader" else "Terraria"
    val startAllowed = startEnabled && !installing && controls.showStart && friendHost == null

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = colors.surfaceContainerHigh,
        border = BorderStroke(1.dp, colors.outlineVariant),
        shadowElevation = 2.dp,
    ) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 11.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f).clickable(onClick = onSelect),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    WorldCoverArt(
                        cover = cover,
                        modifier = Modifier.size(62.dp).clip(RoundedCornerShape(11.dp)),
                        play = false,
                    )
                    Column(
                        modifier = Modifier.weight(1f).padding(horizontal = 11.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = server.name,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                            color = colors.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${friendHost?.let { "Hosted by $it" } ?: stringResource(status.label())} · $softwareShort" + (syncBadge?.let { " · ${it.groupName}" } ?: ""),
                            color = colors.onSurfaceVariant,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (!installed) {
                            Text(
                                text = if (key == TML_KEY) needsInstallText(TML_KEY) else stringResource(Res.string.platform_needs_install, server.version.orEmpty()),
                                color = colors.onSurfaceVariant,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                Surface(
                    onClick = {
                        onSelect()
                        if (installed) state.start(server) else state.consoleServerId = server.id
                    },
                    enabled = startAllowed,
                    shape = RoundedCornerShape(13.dp),
                    color = colors.primary.copy(alpha = 0.13f),
                    border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.25f)),
                    modifier = Modifier.size(44.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Filled.PlayArrow,
                            contentDescription = "Start ${server.name}",
                            tint = colors.primary.copy(alpha = if (startAllowed) 1f else 0.32f),
                        )
                    }
                }
                IconButton(onClick = { showMenu = true }) {
                    Icon(Icons.Outlined.MoreVert, contentDescription = "More actions", tint = colors.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun CreatedNoticeCard(text: String, onDismiss: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, top = 6.dp, bottom = 6.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.CheckCircle, contentDescription = null, modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(12.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.weight(1f).padding(vertical = 8.dp),
            )
            IconButton(onClick = onDismiss) {
                Icon(Icons.Outlined.Close, contentDescription = stringResource(Res.string.create_landed_dismiss), tint = MaterialTheme.colorScheme.onPrimaryContainer)
            }
        }
    }
}

@Composable
private fun NoServersHint(pixel: Boolean, motion: Boolean, onCreate: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 56.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            FloatingPixelIsland(sizeDp = 136, animate = motion)
            PixelIcon(Res.drawable.pixel_star, Modifier.size(20.dp).align(Alignment.TopStart))
            PixelIcon(Res.drawable.pixel_star, Modifier.size(16.dp).align(Alignment.BottomEnd))
        }
        Text(
            text = stringResource(Res.string.servers_empty_title),
            fontFamily = if (pixel) pixelTitleFontFamily() else null,
            fontSize = if (pixel) 34.sp else 22.sp,
            lineHeight = if (pixel) 36.sp else 28.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
        )
        Text(
            text = stringResource(Res.string.servers_empty_description),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Button(onClick = onCreate, shape = RoundedCornerShape(13.dp), modifier = Modifier.height(46.dp)) {
            Icon(Icons.Filled.Add, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text("Create First Server", fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
internal fun cardSubtitle(server: ServerConfig): String = stringResource(
    Res.string.card_subtitle,
    stringResource(if (server.software == ServerSoftware.TMODLOADER) Res.string.card_software_tml else Res.string.card_software_terraria),
    if (server.software == ServerSoftware.TMODLOADER) "" else server.version ?: stringResource(Res.string.version_not_selected),
    server.world.maxPlayers,
).replace("  ", " ")

private fun ServerCardStatus.label() = when (this) {
    ServerCardStatus.OFFLINE -> Res.string.card_status_offline
    ServerCardStatus.STARTING -> Res.string.card_status_starting
    ServerCardStatus.ONLINE -> Res.string.card_status_online
    ServerCardStatus.STOPPING -> Res.string.card_status_stopping
}

@Composable
private fun ServerMenuDialog(
    server: ServerConfig,
    runState: ServerRunState,
    canChangeCover: Boolean,
    onChangeCover: () -> Unit,
    onAction: (ServerMenuAction) -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = readableDialogContainerColor(),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                Row(modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    ServerInitialsTile(server.name, size = 44)
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(server.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            text = cardSubtitle(server) + " · " + stringResource(
                                if (ServerCardStatus.of(runState) == ServerCardStatus.OFFLINE) Res.string.card_menu_status_offline else Res.string.card_menu_status_online,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                if (canChangeCover) {
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable(onClick = onChangeCover).padding(horizontal = 20.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Outlined.Image, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
                        Spacer(modifier = Modifier.width(16.dp))
                        Column {
                            Text("World Cover", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                            Text("Choose from 12 illustrated biome covers", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                ServerCardMenu.actions().forEach { action ->
                    val enabled = ServerCardMenu.enabled(action, runState)
                    val danger = action == ServerMenuAction.DELETE
                    if (danger) HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    val color = when {
                        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                        danger -> DangerRed
                        else -> MaterialTheme.colorScheme.onSurface
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable(enabled = enabled) { onAction(action) }.padding(horizontal = 20.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(if (danger) Icons.Outlined.Delete else Icons.Outlined.Info, contentDescription = null, tint = color, modifier = Modifier.size(22.dp))
                        Spacer(modifier = Modifier.width(16.dp))
                        Column {
                            Text(
                                text = stringResource(if (danger) Res.string.delete_server else Res.string.card_menu_details),
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium,
                                color = color,
                            )
                            val hint = when {
                                danger && !enabled -> stringResource(Res.string.card_menu_delete_running)
                                !danger -> stringResource(Res.string.card_menu_details_hint)
                                else -> null
                            }
                            if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}
