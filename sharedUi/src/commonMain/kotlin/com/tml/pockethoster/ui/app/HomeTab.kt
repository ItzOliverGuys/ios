@file:OptIn(ExperimentalMaterial3Api::class)

package com.tml.pockethoster.ui.app

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckCircle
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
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
import com.tml.pockethoster.engine.EngineAvailability
import com.tml.pockethoster.service.ServerRunState
import com.tml.pockethoster.service.ServerRunStatus
import com.tml.pockethoster.ui.components.CoverArt
import com.tml.pockethoster.ui.components.CoverPicker
import com.tml.pockethoster.ui.components.ForceStopPill
import com.tml.pockethoster.ui.components.LocalTabVisible
import com.tml.pockethoster.ui.components.PixelIcon
import com.tml.pockethoster.ui.components.RunControls
import com.tml.pockethoster.ui.components.RunProgressLine
import com.tml.pockethoster.ui.components.ServerInitialsTile
import com.tml.pockethoster.ui.components.WorldCover
import com.tml.pockethoster.ui.components.WorldCovers
import com.tml.pockethoster.ui.components.pixelTitle
import com.tml.pockethoster.ui.components.rememberCover
import com.tml.pockethoster.ui.components.worldMotion
import com.tml.pockethoster.ui.model.ServerCardMenu
import com.tml.pockethoster.ui.model.ServerCardStatus
import com.tml.pockethoster.ui.model.ServerMenuAction
import com.tml.pockethoster.ui.navigation.MainTab
import com.tml.pockethoster.ui.res.*
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

private val StatusAmber = Color(0xFFEAB308)
private val DangerRed = Color(0xFFE5484D)
private const val COMMUNITY_DISCORD_URL = "https://discord.gg/96U5MwkqQG"
private const val COMMUNITY_QQ_URL = "https://qm.qq.com/q/260HNI4rsU"

/** How "Other servers" are ordered below the featured one. */
internal enum class WorldSort(val title: StringResource) {
    RECENT(Res.string.sort_recent), NAME(Res.string.sort_title), TYPE(Res.string.sort_type),
}

/** The featured server ([pinnedId], else the newest) first, then the rest in [order]. */
internal fun orderedWorlds(servers: List<ServerConfig>, pinnedId: String?, order: WorldSort): List<ServerConfig> {
    val pinned = servers.firstOrNull { it.id == pinnedId } ?: servers.maxByOrNull { it.createdAt } ?: return emptyList()
    val rest = servers.filterNot { it.id == pinned.id }
    return listOf(pinned) + when (order) {
        WorldSort.RECENT -> rest.sortedByDescending { it.createdAt }
        WorldSort.NAME -> rest.sortedBy { it.name.lowercase() }
        WorldSort.TYPE -> rest.sortedWith(compareBy({ it.software.name }, { it.name.lowercase() }))
    }
}

/**
 * Home, Pixel Worlds dashboard as on Android: the featured server (running, just created or
 * picked) as a cover-header card with metrics and its actions, then "Other servers" as compact
 * cover rows with a sort, or a welcome when there is no server yet.
 */
@Composable
internal fun HomeTab(state: AppState, runStatus: ServerRunStatus) {
    val anyActive = runStatus.activeServerId != null && runStatus.state in ACTIVE_RUN_STATES
    var sort by rememberSaveable { mutableStateOf(WorldSort.RECENT) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    val createdId = state.createdNotice?.first
    // Keep the running (or failed) server in view, and a just-created one.
    LaunchedEffect(createdId, runStatus.activeServerId, runStatus.state) {
        if (anyActive || runStatus.state == ServerRunState.ERROR) {
            runStatus.activeServerId?.let { selectedId = it }
        } else if (createdId != null) {
            selectedId = createdId
        }
    }
    val priority = if (anyActive) runStatus.activeServerId else selectedId
    val ordered = orderedWorlds(state.servers.toList(), priority, sort)
    val visible = state.detailsServerId == null
    val motion = visible && worldMotion()
    val list = rememberLazyListState()
    LaunchedEffect(priority, anyActive) {
        if (priority != null && ordered.isNotEmpty()) {
            if (motion) list.animateScrollToItem(0) else list.scrollToItem(0)
        }
    }
    CompositionLocalProvider(LocalTabVisible provides visible) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                state = list,
                modifier = Modifier.widthIn(max = 680.dp).fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(key = "header") { ServersTopBar(motion) }
                item(key = "engine") { EngineNotice(state) }
                state.createdNotice?.let { (_, name) ->
                    item(key = "created-notice") {
                        CreatedNoticeCard(stringResource(Res.string.create_landed_plain, name)) { state.createdNotice = null }
                    }
                }
                if (ordered.isEmpty()) {
                    item(key = "welcome") { WelcomeHint(motion) { state.showCreate = true } }
                } else {
                    items(ordered, key = { "server:${it.id}" }) { server ->
                        val featured = server.id == ordered.first().id
                        Column {
                            WorldServerCard(
                                server = server,
                                state = state,
                                featured = featured,
                                play = motion,
                                runState = if (runStatus.activeServerId == server.id) runStatus.state else ServerRunState.STOPPED,
                                runStatus = runStatus.takeIf { it.activeServerId == server.id },
                                startEnabled = !anyActive,
                                onSelect = {
                                    if (anyActive) state.detailsServerId = server.id else selectedId = server.id
                                },
                                onStarted = { selectedId = server.id },
                            )
                            if (featured && ordered.size > 1) {
                                OtherServers(ordered.size - 1, sort) { sort = it }
                            }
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
private fun Island(size: Int, motion: Boolean) {
    val lift = if (motion) {
        rememberInfiniteTransition(label = "Floating island").animateFloat(
            -1.8f, 1.8f, infiniteRepeatable(tween(1600), RepeatMode.Reverse), label = "Island lift",
        )
    } else {
        null
    }
    PixelIcon(
        Res.drawable.pixel_isle,
        Modifier.size(size.dp).graphicsLayer {
            translationY = ((lift?.value ?: 0f) * size / 44f).dp.toPx()
        },
    )
}

@Composable
private fun ServersTopBar(motion: Boolean) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Island(42, motion)
        Text(
            buildAnnotatedString {
                val name = stringResource(Res.string.app_name)
                if (name.startsWith("tML ")) {
                    withStyle(SpanStyle(color = MaterialTheme.colorScheme.primary)) { append("tML ") }
                    append(name.removePrefix("tML "))
                } else {
                    append(name)
                }
            },
            Modifier.weight(1f),
            fontFamily = pixelTitle(),
            fontSize = 28.sp,
            lineHeight = 28.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

/** Shown only when the engine can't host here right now, or profiles aren't kept (the engine's own words). */
@Composable
private fun EngineNotice(state: AppState) {
    val availability = remember(state.engine) { state.engine.availability() }
    val unavailable = availability as? EngineAvailability.Unavailable
    if (unavailable == null && state.platform.profilesPersisted) return
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(10.dp).clip(CircleShape).background(
                    if (unavailable == null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                ),
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(Res.string.platform_engine_label),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    letterSpacing = 1.sp,
                )
                Text(
                    text = state.engine.displayName,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (unavailable != null) {
                    Text(unavailable.reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (!state.platform.profilesPersisted) {
                    Text(
                        stringResource(Res.string.platform_profiles_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** Community links: the Discord server and the QQ group (in Profile & Settings). */
@Composable
internal fun CommunityCard() {
    val uriHandler = LocalUriHandler.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Groups, contentDescription = null, modifier = Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = stringResource(Res.string.community),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = { runCatching { uriHandler.openUri(COMMUNITY_DISCORD_URL) } }, modifier = Modifier.weight(1f)) {
                    Text(stringResource(Res.string.community_discord))
                }
                OutlinedButton(onClick = { runCatching { uriHandler.openUri(COMMUNITY_QQ_URL) } }, modifier = Modifier.weight(1f)) {
                    Text(stringResource(Res.string.community_qq))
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
            modifier = Modifier.padding(start = 14.dp, top = 6.dp, bottom = 6.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.weight(1f).padding(vertical = 6.dp),
            )
            IconButton(onClick = onDismiss) {
                Icon(
                    Icons.Outlined.Close,
                    contentDescription = stringResource(Res.string.create_landed_dismiss),
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }
    }
}

@Composable
private fun OtherServers(count: Int, order: WorldSort, change: (WorldSort) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(Res.string.other_servers), fontSize = 19.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.width(9.dp))
        Surface(shape = RoundedCornerShape(7.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
            Text(
                count.toString(),
                Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.weight(1f))
        Box {
            TextButton(onClick = { open = true }, contentPadding = PaddingValues(horizontal = 5.dp)) {
                Icon(Icons.AutoMirrored.Outlined.Sort, null, Modifier.size(18.dp))
                Spacer(Modifier.width(5.dp))
                Text(stringResource(order.title))
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                WorldSort.entries.forEach { value ->
                    DropdownMenuItem(text = { Text(stringResource(value.title)) }, onClick = { open = false; change(value) })
                }
            }
        }
    }
}

@Composable
private fun WelcomeHint(motion: Boolean, onCreate: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Island(150, motion)
            PixelIcon(Res.drawable.pixel_star, Modifier.size(21.dp).align(Alignment.TopStart))
            PixelIcon(Res.drawable.pixel_star, Modifier.size(17.dp).align(Alignment.BottomEnd))
        }
        Text(
            stringResource(Res.string.dashboard_welcome),
            fontFamily = pixelTitle(),
            fontSize = 34.sp,
            lineHeight = 36.sp,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            stringResource(Res.string.dashboard_welcome_hint),
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(onClick = onCreate, shape = RoundedCornerShape(13.dp), modifier = Modifier.height(48.dp)) {
            Icon(Icons.Filled.Add, null)
            Spacer(Modifier.width(6.dp))
            Text(stringResource(Res.string.action_create_first_server))
        }
    }
}

/**
 * A server on Home. [featured]: the cover header with the name in pixel type, status pill and ⋯,
 * metrics (live while running), its address, then Start · Files · Settings, or Console · Restart ·
 * Stop. Otherwise a compact row: cover thumbnail, name, status · software, Start and ⋮.
 */
@Composable
private fun WorldServerCard(
    server: ServerConfig,
    state: AppState,
    featured: Boolean,
    play: Boolean,
    runState: ServerRunState,
    runStatus: ServerRunStatus?,
    startEnabled: Boolean,
    onSelect: () -> Unit,
    onStarted: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val status = ServerCardStatus.of(runState)
    val key = installKey(server)
    val installing = key != null && key in state.installing
    val installed = state.isInstalled(key)
    val statusAccent = when {
        runState == ServerRunState.ERROR -> colors.error
        status == ServerCardStatus.ONLINE -> colors.primary
        status == ServerCardStatus.STARTING || status == ServerCardStatus.STOPPING || installing -> StatusAmber
        else -> colors.onSurfaceVariant
    }
    val statusLabel = when {
        runState == ServerRunState.ERROR -> stringResource(Res.string.status_error)
        else -> stringResource(status.pillLabel())
    }
    val hint: String? = when {
        runState == ServerRunState.ERROR -> runStatus?.statusDetail ?: stringResource(Res.string.status_error)
        status != ServerCardStatus.OFFLINE -> null
        installing -> stringResource(Res.string.platform_installing_plain)
        !installed -> if (key == TML_KEY) needsInstallText(TML_KEY) else stringResource(Res.string.platform_needs_install, server.version.orEmpty())
        else -> null
    }
    val controls = RunControls.of(runState, isThisServer = true)
    var showMenu by remember { mutableStateOf(false) }
    var chooseCover by remember { mutableStateOf(false) }
    val cover = rememberCover(server.id)
    val animate = play && !showMenu && !chooseCover
    val startAllowed = startEnabled && !installing && controls.showStart
    // Not installed yet: the Console shows the install first.
    val start = {
        if (installed) {
            onStarted()
            state.start(server)
        } else {
            state.consoleServerId = server.id
        }
    }
    val openFiles = {
        state.filesPath = emptyList()
        state.filesServerId = server.id
        state.selectedTab = MainTab.Files
    }
    val openSettings = { state.detailsServerId = server.id }
    val openConsole = { state.consoleServerId = server.id }

    if (chooseCover) {
        CoverPicker(cover, onDismiss = { chooseCover = false }) {
            WorldCovers.save(server.id, it)
            chooseCover = false
        }
    }
    if (showMenu) {
        ServerMenuDialog(
            server = server,
            runState = runState,
            onCover = { showMenu = false; chooseCover = true },
            onFiles = { showMenu = false; openFiles() },
            onSettings = { showMenu = false; openSettings() },
            onConsole = { showMenu = false; openConsole() },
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

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(if (featured) 22.dp else 16.dp),
        color = colors.surfaceContainerHigh,
        border = BorderStroke(1.dp, colors.outlineVariant),
        shadowElevation = 3.dp,
    ) {
        Column(if (animate) Modifier.animateContentSize(tween(240)) else Modifier) {
            if (featured) {
                WorldHeader(
                    server = server,
                    cover = cover,
                    status = statusLabel,
                    accent = statusAccent,
                    play = animate,
                    live = status == ServerCardStatus.ONLINE,
                    onCover = { chooseCover = true },
                    onMenu = { showMenu = true },
                )
                ServerMetrics(server, state, runStatus?.takeIf { runState == ServerRunState.RUNNING })
            } else {
                Row(
                    Modifier.fillMaxWidth().padding(start = 11.dp, top = 10.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(Modifier.weight(1f).clickable(onClick = onSelect), verticalAlignment = Alignment.CenterVertically) {
                        CoverArt(cover, Modifier.size(62.dp).clip(RoundedCornerShape(11.dp)), animate)
                        Column(Modifier.weight(1f).padding(horizontal = 10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text(
                                server.name,
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = colors.onSurface,
                            )
                            Text(
                                "$statusLabel · ${softwareShort(server)}",
                                color = colors.onSurfaceVariant,
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Surface(
                        onClick = start,
                        enabled = startAllowed,
                        shape = RoundedCornerShape(13.dp),
                        color = colors.primary.copy(alpha = .12f),
                        border = BorderStroke(1.dp, colors.primary.copy(alpha = .22f)),
                        modifier = Modifier.size(44.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Filled.PlayArrow,
                                "${stringResource(Res.string.action_start)} ${server.name}",
                                tint = colors.primary.copy(alpha = if (startAllowed) 1f else .32f),
                            )
                        }
                    }
                    IconButton(onClick = { showMenu = true }) {
                        Icon(Icons.Outlined.MoreVert, stringResource(Res.string.card_more_actions, server.name), tint = colors.onSurface)
                    }
                }
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                if (hint != null) {
                    Text(
                        hint,
                        color = if (runState == ServerRunState.ERROR) colors.error else colors.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(bottom = 6.dp),
                    )
                }
                val publicEndpoint = server.publicIp.takeIf { it.enabled && state.platform.publicIpSupported }
                    ?.publicEndpoint(server.world.port)
                val lanAddress = if (runState == ServerRunState.RUNNING) {
                    remember(server.world.port, runState) { state.platform.lanEndpoint(server.world.port) }
                } else {
                    null
                }
                if (featured || runState == ServerRunState.RUNNING) {
                    lanAddress?.let { AddressBar(it, public = false) }
                    publicEndpoint?.let { AddressBar(it, public = true) }
                }
                if (controls.showProgress) RunProgressLine(runState)
                if (featured) {
                    FeaturedActions(
                        controls = controls,
                        startAllowed = startAllowed,
                        forceStopSupported = state.platform.forceStopSupported,
                        onStart = start,
                        onFiles = openFiles,
                        onSettings = openSettings,
                        onConsole = openConsole,
                        onRestart = { state.restart(server) },
                        onStop = { state.stop() },
                    )
                } else if (hint != null || lanAddress != null || controls.showProgress) {
                    Spacer(Modifier.height(2.dp))
                }
            }
        }
    }
}

@Composable
private fun FeaturedActions(
    controls: RunControls,
    startAllowed: Boolean,
    forceStopSupported: Boolean,
    onStart: () -> Unit,
    onFiles: () -> Unit,
    onSettings: () -> Unit,
    onConsole: () -> Unit,
    onRestart: () -> Unit,
    onStop: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 15.dp)) {
        val small = maxWidth < 310.dp || LocalDensity.current.fontScale > 1.16f
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (controls.showStart) {
                DashAction(
                    Icons.Filled.PlayArrow, stringResource(Res.string.dashboard_start), Modifier.weight(1f),
                    startAllowed, colors.primary, colors.onPrimary, false, onStart,
                )
                DashAction(Icons.Outlined.FolderOpen, stringResource(Res.string.files_shortcut), Modifier.width(48.dp), iconOnly = true, onClick = onFiles)
                DashAction(Icons.Outlined.Settings, stringResource(Res.string.settings_shortcut), Modifier.width(48.dp), iconOnly = true, onClick = onSettings)
            } else {
                DashAction(
                    Icons.Outlined.Terminal, stringResource(Res.string.action_console), Modifier.weight(1.25f),
                    true, colors.primary, colors.onPrimary, false, onConsole,
                )
                if (controls.showStopRestart) {
                    DashAction(
                        Icons.Filled.RestartAlt, stringResource(Res.string.action_restart),
                        if (small) Modifier.width(49.dp) else Modifier.weight(1.06f),
                        enabled = controls.restartEnabled, iconOnly = small, onClick = onRestart,
                    )
                    DashAction(
                        Icons.Filled.Stop, stringResource(Res.string.action_stop), Modifier.weight(.92f),
                        controls.stopEnabled, colors.error.copy(alpha = .13f), colors.error, false, onStop,
                    )
                }
                if (controls.showForceStop && !controls.showStopRestart) {
                    // Same pill as before; disabled where the platform cannot kill the server.
                    ForceStopPill(onClick = {}, enabled = forceStopSupported, modifier = Modifier.weight(1.2f))
                }
            }
        }
    }
}

@Composable
private fun WorldHeader(
    server: ServerConfig,
    cover: WorldCover,
    status: String,
    accent: Color,
    play: Boolean,
    live: Boolean,
    onCover: () -> Unit,
    onMenu: () -> Unit,
) {
    val subtitle = listOfNotNull(softwareShort(server), server.version.takeIf { server.software != ServerSoftware.TMODLOADER })
        .joinToString(" ")
    val worldCover = stringResource(Res.string.world_cover)
    BoxWithConstraints(Modifier.fillMaxWidth().clickable(onClickLabel = worldCover, onClick = onCover)) {
        Spacer(Modifier.height((maxWidth * (120f / 224f)).coerceAtMost(260.dp)))
        CoverArt(cover, Modifier.matchParentSize(), play)
        Box(
            Modifier.matchParentSize().background(
                Brush.verticalGradient(
                    0f to Color.Transparent, .46f to Color.Transparent, .79f to Color(0xAD10152C), 1f to Color(0xFA141932),
                ),
            ),
        )
        Column(
            Modifier.fillMaxWidth().align(Alignment.BottomStart).padding(start = 16.dp, end = 14.dp, top = 58.dp, bottom = 11.dp),
        ) {
            Text(
                server.name,
                fontFamily = pixelTitle(),
                fontSize = 40.sp,
                lineHeight = 40.sp,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = TextStyle(shadow = Shadow(Color(0xFF0B1027), Offset(0f, 4f), 2f)),
            )
            Text(
                subtitle,
                color = Color(0xFFE1E6FF),
                fontWeight = FontWeight.Medium,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(
            Modifier.fillMaxWidth().padding(start = 13.dp, top = 6.dp, end = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Surface(
                modifier = Modifier.weight(1f, fill = false),
                color = Color(0xE910152C),
                shape = RoundedCornerShape(50),
                border = BorderStroke(1.dp, Color(0x558699BE)),
            ) {
                Row(Modifier.padding(horizontal = 11.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    val pulse = if (live && play) {
                        rememberInfiniteTransition(label = "Hosting").animateFloat(
                            0f, 1f, infiniteRepeatable(tween(1800)), label = "Online halo",
                        )
                    } else {
                        null
                    }
                    Box(
                        Modifier.size(8.dp).drawBehind {
                            pulse?.value?.let { t ->
                                drawCircle(accent.copy(alpha = .42f * (1f - t)), size.width * (.6f + .65f * t))
                            }
                            drawCircle(accent)
                        },
                    )
                    Spacer(Modifier.width(7.dp))
                    Text(
                        status,
                        color = Color.White,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            IconButton(onClick = onMenu) {
                Box(Modifier.size(36.dp).background(Color(0xCF121632), RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.MoreHoriz, stringResource(Res.string.card_more_actions, server.name), tint = Color.White)
                }
            }
        }
    }
}

/**
 * Players · RAM · Uptime while the server runs ([run] non-null), else Players · RAM limit · World.
 * iOS reports no process memory, so RAM shows "—" there; players are counted from the console's
 * join and leave lines.
 */
@Composable
private fun ServerMetrics(server: ServerConfig, state: AppState, run: ServerRunStatus?) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
        if (run != null) {
            var tick by remember { mutableIntStateOf(0) }
            LaunchedEffect(state.runningSince) {
                while (state.runningSince != null) {
                    delay(15_000L)
                    tick++
                }
            }
            val since = state.runningSince
            val uptime = remember(since, tick) { since?.let { formatUptime(it.elapsedNow().inWholeMilliseconds) } ?: "—" }
            Metric(Res.drawable.pixel_players, Res.string.dashboard_players, "${run.onlinePlayers} / ${server.world.maxPlayers}")
            MetricDivider()
            Metric(Res.drawable.pixel_ram, Res.string.dashboard_memory, if (run.rssBytes > 0) memoryLabel((run.rssBytes / (1024 * 1024)).toInt()) else "—")
            MetricDivider()
            Metric(Res.drawable.pixel_time, Res.string.dashboard_uptime, uptime)
        } else {
            Metric(Res.drawable.pixel_players, Res.string.dashboard_players, server.world.maxPlayers.toString())
            MetricDivider()
            Metric(
                Res.drawable.pixel_ram,
                Res.string.dashboard_limits,
                server.memoryLimitMb?.takeIf { state.platform.memoryAllocationSupported }?.let { memoryLabel(it) }
                    ?: stringResource(Res.string.dashboard_auto),
            )
            MetricDivider()
            val size = when (server.world.worldSize) {
                WorldSize.SMALL -> Res.string.world_size_small
                WorldSize.MEDIUM -> Res.string.world_size_medium
                WorldSize.LARGE -> Res.string.world_size_large
            }
            Metric(Res.drawable.pixel_leaf, Res.string.dashboard_world, stringResource(size))
        }
    }
}

/** Compact uptime: "42s", "12m", "2h 15m", "1d 4h" (as on Android). */
internal fun formatUptime(elapsedMillis: Long): String {
    val totalSec = (elapsedMillis / 1000L).coerceAtLeast(0L)
    val days = totalSec / 86_400L
    val hours = (totalSec % 86_400L) / 3_600L
    val mins = (totalSec % 3_600L) / 60L
    val secs = totalSec % 60L
    return when {
        days > 0L -> "${days}d ${hours}h"
        hours > 0L -> "${hours}h ${mins}m"
        mins > 0L -> "${mins}m"
        else -> "${secs}s"
    }
}

@Composable
private fun MetricDivider() {
    Box(Modifier.size(1.dp, 34.dp).background(MaterialTheme.colorScheme.outlineVariant))
}

@Composable
private fun RowScope.Metric(icon: DrawableResource, label: StringResource, value: String) {
    Column(
        Modifier.weight(1f).heightIn(min = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            PixelIcon(icon, Modifier.size(18.dp))
            Text(stringResource(label), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, lineHeight = 16.sp)
        }
        Text(
            value,
            fontWeight = FontWeight.Bold,
            fontSize = 17.sp,
            lineHeight = 23.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

/** The address players use; a tap copies it (the shared clipboard, as elsewhere on iOS). */
@Composable
private fun AddressBar(address: String, public: Boolean) {
    val clipboard = LocalClipboardManager.current
    val colors = MaterialTheme.colorScheme
    var copied by remember(address) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1_500L)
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
            Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(if (public) Icons.Outlined.Public else Icons.Outlined.Wifi, null, Modifier.size(19.dp), tint = colors.primary)
            Text(
                address,
                Modifier.weight(1f),
                fontSize = 13.sp,
                lineHeight = 17.sp,
                fontFamily = FontFamily.Monospace,
                color = colors.onSurface,
            )
            Surface(color = colors.surfaceVariant, shape = RoundedCornerShape(5.dp)) {
                Text(
                    stringResource(if (public) Res.string.dashboard_public else Res.string.dashboard_lan),
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            if (copied) {
                Icon(Icons.Outlined.Check, stringResource(Res.string.files_copied), Modifier.size(18.dp), tint = colors.primary)
            } else {
                Icon(Icons.Outlined.ContentCopy, stringResource(Res.string.ss_public_ip_copy), Modifier.size(18.dp), tint = colors.onSurface)
            }
        }
    }
}

@Composable
private fun DashAction(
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
        modifier = modifier.heightIn(min = 48.dp),
        shape = RoundedCornerShape(12.dp),
        color = background.copy(alpha = if (enabled) background.alpha else .18f),
        contentColor = if (enabled) foreground else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .65f),
        border = BorderStroke(1.dp, foreground.copy(alpha = .14f)),
        shadowElevation = 2.dp,
    ) {
        Row(Modifier.padding(horizontal = 3.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            Icon(icon, if (iconOnly) title else null, Modifier.size(if (iconOnly) 21.dp else 17.dp))
            if (!iconOnly) {
                Spacer(Modifier.width(5.dp))
                Text(title, fontWeight = FontWeight.Bold, fontSize = 14.sp, lineHeight = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun softwareShort(server: ServerConfig): String =
    stringResource(if (server.software == ServerSoftware.TMODLOADER) Res.string.card_software_tml else Res.string.card_software_terraria)

@Composable
internal fun cardSubtitle(server: ServerConfig): String = stringResource(
    Res.string.card_subtitle,
    stringResource(if (server.software == ServerSoftware.TMODLOADER) Res.string.card_software_tml else Res.string.card_software_terraria),
    if (server.software == ServerSoftware.TMODLOADER) "" else server.version ?: stringResource(Res.string.version_not_selected),
    server.world.maxPlayers,
).replace("  ", " ")

private fun ServerCardStatus.pillLabel() = when (this) {
    ServerCardStatus.OFFLINE -> Res.string.card_menu_status_offline
    ServerCardStatus.STARTING -> Res.string.status_starting
    ServerCardStatus.ONLINE -> Res.string.status_running
    ServerCardStatus.STOPPING -> Res.string.status_stopping
}

/** The ⋯ / ⋮ menu: the server at the top, then World cover, Files, Settings, Console, Details and Delete (red). */
@Composable
private fun ServerMenuDialog(
    server: ServerConfig,
    runState: ServerRunState,
    onCover: () -> Unit,
    onFiles: () -> Unit,
    onSettings: () -> Unit,
    onConsole: () -> Unit,
    onAction: (ServerMenuAction) -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                Row(modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    ServerInitialsTile(server.name, size = 44)
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            server.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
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
                Spacer(modifier = Modifier.height(8.dp))
                val tint = MaterialTheme.colorScheme.onSurface
                MenuRow(Icons.Outlined.Image, stringResource(Res.string.world_cover), null, tint, true, onCover)
                MenuRow(Icons.Outlined.FolderOpen, stringResource(Res.string.files_shortcut), null, tint, true, onFiles)
                MenuRow(Icons.Outlined.Settings, stringResource(Res.string.settings_shortcut), null, tint, true, onSettings)
                MenuRow(Icons.Outlined.Terminal, stringResource(Res.string.action_console), null, tint, true, onConsole)
                ServerCardMenu.actions().forEach { action ->
                    val enabled = ServerCardMenu.enabled(action, runState)
                    val danger = action == ServerMenuAction.DELETE
                    if (danger) HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    val color = when {
                        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                        danger -> DangerRed
                        else -> MaterialTheme.colorScheme.onSurface
                    }
                    val hint = when {
                        danger && !enabled -> stringResource(Res.string.card_menu_delete_running)
                        !danger -> stringResource(Res.string.card_menu_details_hint)
                        else -> null
                    }
                    MenuRow(
                        icon = if (danger) Icons.Outlined.Delete else Icons.Outlined.Info,
                        title = stringResource(if (danger) Res.string.delete_server else Res.string.card_menu_details),
                        subtitle = hint,
                        tint = color,
                        enabled = enabled,
                        onClick = { onAction(action) },
                    )
                }
            }
        }
    }
}

@Composable
private fun MenuRow(icon: ImageVector, title: String, subtitle: String?, tint: Color, enabled: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick).padding(horizontal = 20.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
        Spacer(modifier = Modifier.width(16.dp))
        Column {
            Text(text = title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = tint)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
