package com.tml.pockethoster.ui.app

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tml.pockethoster.domain.DependencyReport
import com.tml.pockethoster.domain.MissingReason
import com.tml.pockethoster.domain.ModDependencyResolver
import com.tml.pockethoster.ui.navigation.MainTab
import com.tml.pockethoster.ui.res.*
import com.tml.pockethoster.ui.theme.AppThemeStyle
import com.tml.pockethoster.ui.theme.LocalAppAppearance
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.Font
import org.jetbrains.compose.resources.imageResource

enum class WorldCoverId(
    val key: String,
    val title: String,
    val fallbackTop: Color,
    val fallbackBottom: Color,
) {
    GROVE("grove", "Moonlit Grove", Color(0xFF282B5E), Color(0xFF15253E)),
    CINDER("cinder", "Ember Hollow", Color(0xFF5A221B), Color(0xFF231118)),
    FROST("frost", "Frostpeak", Color(0xFF24436C), Color(0xFF132238)),
    HARBOR("harbor", "Starlight Harbor", Color(0xFF1E325C), Color(0xFF111C36)),
    DUNES("dunes", "Sunfire Dunes", Color(0xFF7B4423), Color(0xFF2D191E)),
    SHRINE("shrine", "Jade Shrine", Color(0xFF1C4E4A), Color(0xFF10252C)),
    SPORES("spores", "Glowcap Cavern", Color(0xFF272665), Color(0xFF11193A)),
    REEF("reef", "Prism Reef", Color(0xFF16536C), Color(0xFF0E233A)),
    SKY("sky", "Sky Gardens", Color(0xFF2F558B), Color(0xFF182A4D)),
    MILL("mill", "Breezy Meadow", Color(0xFF335B46), Color(0xFF172C2A)),
    ECLIPSE("eclipse", "Eclipse Spires", Color(0xFF421E4D), Color(0xFF161029)),
    BLOSSOM("blossom", "Cherry Lagoon", Color(0xFF5D2A59), Color(0xFF1C1938));

    companion object {
        fun fromKey(value: String?): WorldCoverId =
            entries.firstOrNull { it.key == value } ?: GROVE
    }
}

interface WorldCoverStore {
    val revision: Int
    fun getCoverKey(serverId: String): String
    fun setCoverKey(serverId: String, coverKey: String?)
}

val LocalWorldCoverRenderer = staticCompositionLocalOf<(@Composable (coverKey: String, play: Boolean, modifier: Modifier) -> Unit)?> { null }
val LocalWorldCoverStore = staticCompositionLocalOf<WorldCoverStore?> { null }

@Composable
fun pixelTitleFontFamily(): FontFamily = FontFamily(Font(Res.font.jersey_ten))

@Composable
fun PixelIcon(resource: DrawableResource, modifier: Modifier = Modifier) {
    Image(
        bitmap = imageResource(resource),
        contentDescription = null,
        filterQuality = FilterQuality.None,
        modifier = modifier,
    )
}

@Composable
internal fun FloatingPixelIsland(sizeDp: Int, animate: Boolean) {
    val lift = if (animate) {
        val transition = rememberInfiniteTransition(label = "Floating island")
        val value by transition.animateFloat(
            initialValue = -1.8f,
            targetValue = 1.8f,
            animationSpec = infiniteRepeatable(tween(1600), RepeatMode.Reverse),
            label = "Island lift",
        )
        value
    } else 0f
    PixelIcon(
        resource = Res.drawable.pixel_isle,
        modifier = Modifier.size(sizeDp.dp).graphicsLayer {
            translationY = (lift * sizeDp / 44f).dp.toPx()
        },
    )
}

@Composable
fun PixelSectionLabel(
    title: String,
    trailing: String? = null,
    modifier: Modifier = Modifier,
) {
    val pixel = LocalAppAppearance.current.style == AppThemeStyle.PIXEL
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        if (pixel) {
            PixelIcon(Res.drawable.pixel_star, Modifier.size(15.dp))
            Spacer(Modifier.width(7.dp))
        }
        Text(
            text = title.uppercase(),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.1.sp,
            color = if (pixel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (trailing != null) {
            Surface(
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
            ) {
                Text(
                    text = trailing,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
fun PixelToolHeading(
    title: String,
    icon: DrawableResource,
    detail: String? = null,
    modifier: Modifier = Modifier,
) {
    val pixel = LocalAppAppearance.current.style == AppThemeStyle.PIXEL
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = colors.primary.copy(alpha = 0.11f),
            border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.24f)),
        ) {
            PixelIcon(icon, Modifier.padding(6.dp).size(22.dp))
        }
        Column(Modifier.weight(1f, fill = false)) {
            Text(
                text = title,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                color = colors.onSurface,
                style = if (pixel) {
                    MaterialTheme.typography.titleLarge.copy(
                        fontFamily = pixelTitleFontFamily(),
                        fontSize = 26.sp,
                        lineHeight = 26.sp,
                    )
                } else {
                    MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                },
            )
            if (!detail.isNullOrBlank()) {
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
fun WorldCoverArt(
    cover: WorldCoverId,
    modifier: Modifier = Modifier,
    play: Boolean = true,
) {
    val renderer = LocalWorldCoverRenderer.current
    val allowMotion = play && LocalAppAppearance.current.animatedWorlds
    if (renderer != null) {
        renderer(cover.key, allowMotion, modifier)
    } else {
        Box(
            modifier = modifier.background(
                Brush.verticalGradient(listOf(cover.fallbackTop, cover.fallbackBottom)),
            ),
        )
    }
}

@Composable
fun WorldBannerCard(
    title: String,
    detail: String,
    cover: WorldCoverId,
    modifier: Modifier = Modifier,
) {
    val pixel = LocalAppAppearance.current.style == AppThemeStyle.PIXEL
    val colors = MaterialTheme.colorScheme
    val base = colors.surfaceContainerHigh.copy(alpha = 1f)
    Surface(
        modifier = modifier.fillMaxWidth().height(92.dp),
        shape = RoundedCornerShape(16.dp),
        color = base,
        border = BorderStroke(1.dp, colors.outlineVariant),
    ) {
        Box(contentAlignment = Alignment.CenterStart) {
            Box(Modifier.matchParentSize(), contentAlignment = Alignment.CenterEnd) {
                WorldCoverArt(
                    cover = cover,
                    modifier = Modifier.fillMaxHeight().fillMaxWidth(0.58f).clip(RoundedCornerShape(12.dp)),
                    play = true,
                )
                Box(
                    Modifier.matchParentSize().background(
                        Brush.horizontalGradient(0f to base, 0.42f to base, 0.78f to Color.Transparent),
                    ),
                )
            }
            Column(
                Modifier.fillMaxWidth(0.68f).padding(start = 16.dp, end = 8.dp, top = 14.dp, bottom = 14.dp),
            ) {
                Text(
                    text = title,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = if (pixel) {
                        MaterialTheme.typography.titleLarge.copy(
                            fontFamily = pixelTitleFontFamily(),
                            fontSize = 30.sp,
                            lineHeight = 30.sp,
                        )
                    } else {
                        MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
                    },
                    color = colors.onSurface,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = detail,
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
fun WorldCoverSettingRow(
    cover: WorldCoverId,
    onSelect: (WorldCoverId) -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by remember { mutableStateOf(false) }
    Surface(
        onClick = { open = true },
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            WorldCoverArt(
                cover = cover,
                modifier = Modifier.size(86.dp, 48.dp).clip(RoundedCornerShape(9.dp)),
                play = !open,
            )
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text("World Cover", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(cover.title, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.Outlined.Edit, contentDescription = "Change World Cover", modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (open) {
        WorldCoverPickerDialog(
            selected = cover,
            onSelect = {
                onSelect(it)
                open = false
            },
            onDismiss = { open = false },
        )
    }
}

@Composable
fun WorldCoverPickerDialog(
    selected: WorldCoverId,
    onSelect: (WorldCoverId) -> Unit,
    onDismiss: () -> Unit,
) {
    val pixel = LocalAppAppearance.current.style == AppThemeStyle.PIXEL
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = readableDialogContainerColor(),
        title = {
            Text(
                text = "World Cover",
                style = if (pixel) {
                    MaterialTheme.typography.titleLarge.copy(
                        fontFamily = pixelTitleFontFamily(),
                        fontSize = 28.sp,
                        lineHeight = 28.sp,
                    )
                } else {
                    MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
                },
            )
        },
        text = {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 138.dp),
                modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
                contentPadding = PaddingValues(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(WorldCoverId.entries, key = { it.key }) { cover ->
                    val chosen = cover == selected
                    Surface(
                        onClick = { onSelect(cover) },
                        shape = RoundedCornerShape(13.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(
                            width = if (chosen) 2.dp else 1.dp,
                            color = if (chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                        ),
                    ) {
                        Column {
                            WorldCoverArt(
                                cover = cover,
                                modifier = Modifier.fillMaxWidth().aspectRatio(224f / 120f),
                                play = false,
                            )
                            Text(
                                text = cover.title,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 8.dp),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (chosen) FontWeight.Bold else FontWeight.Medium,
                                color = if (chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}

@Composable
internal fun WorldBottomNav(
    selectedTab: MainTab,
    onCreate: () -> Unit,
    onSelect: (MainTab) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val motion = LocalAppAppearance.current.animatedWorlds
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        Box(Modifier.matchParentSize().padding(top = 9.dp).background(colors.surfaceContainerHigh)) {
            HorizontalDivider(color = colors.outlineVariant)
        }
        Row(
            Modifier.widthIn(max = 560.dp).fillMaxWidth().navigationBarsPadding().padding(horizontal = 4.dp),
        ) {
            MainTab.entries.forEach { tab ->
                if (tab == MainTab.Files) {
                    Column(
                        Modifier.weight(1f).clickable(role = Role.Button, onClick = onCreate),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Surface(
                            Modifier.size(53.dp, 51.dp),
                            shape = RoundedCornerShape(16.dp),
                            color = colors.primary,
                            shadowElevation = 4.dp,
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(Icons.Filled.Add, contentDescription = "Create", modifier = Modifier.size(34.dp), tint = colors.onPrimary)
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "Create",
                            modifier = Modifier.padding(bottom = 9.dp),
                            color = colors.onSurface,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                }
                val selected = selectedTab == tab
                val icon = when (tab) {
                    MainTab.Home -> Res.drawable.pixel_servers
                    MainTab.Mods -> Res.drawable.pixel_mods
                    MainTab.Files -> Res.drawable.pixel_files
                    MainTab.Settings -> Res.drawable.pixel_settings
                }
                val label = when (tab) {
                    MainTab.Home -> "Servers"
                    MainTab.Mods -> "Mods"
                    MainTab.Files -> "Files"
                    MainTab.Settings -> "Settings"
                }
                val progress by animateFloatAsState(
                    targetValue = if (selected) 1f else 0f,
                    animationSpec = tween(if (motion) 210 else 0),
                    label = "Selected tab",
                )
                Column(
                    Modifier.weight(1f).selectable(selected, role = Role.Tab) { onSelect(tab) }.padding(top = 9.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(Modifier.fillMaxWidth(0.54f * progress).height(3.dp).background(colors.primary, RoundedCornerShape(6.dp)))
                    Spacer(Modifier.height(11.dp))
                    PixelIcon(
                        resource = icon,
                        modifier = Modifier.size(26.dp).graphicsLayer {
                            alpha = 0.76f + 0.24f * progress
                            scaleX = 1f + 0.09f * progress
                            scaleY = scaleX
                            translationY = -2.dp.toPx() * progress
                        },
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = label,
                        modifier = Modifier.padding(bottom = 9.dp),
                        color = if (selected) colors.primary else colors.onSurfaceVariant,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
internal fun MissingDependenciesDialog(
    serverName: String,
    report: DependencyReport,
    onEnableDisabled: () -> Unit,
    onOpenMods: () -> Unit,
    onStartAnyway: () -> Unit,
    onDismiss: () -> Unit,
) {
    val enableable = report.enableable
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = readableDialogContainerColor(),
        icon = { Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = Color(0xFFEAB308)) },
        title = { Text("Missing mod dependencies") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "tModLoader may refuse to load some enabled mods on $serverName until these required dependencies are satisfied:",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                report.missing.forEach { dep ->
                    val statusColor = when (dep.reason) {
                        MissingReason.DISABLED -> Color(0xFFEAB308)
                        MissingReason.NOT_INSTALLED, MissingReason.TOO_OLD -> Color(0xFFE5484D)
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, statusColor.copy(alpha = 0.35f)),
                    ) {
                        Text(
                            text = ModDependencyResolver.describe(dep),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
                if (enableable.isNotEmpty()) {
                    Button(
                        onClick = onEnableDisabled,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text("Enable ${enableable.size} disabled ${if (enableable.size == 1) "dependency" else "dependencies"} & Start")
                    }
                }
                if (report.toFind.isNotEmpty()) {
                    OutlinedButton(
                        onClick = onOpenMods,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text("Open Mods & Workshop")
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onStartAnyway) { Text("Start anyway") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Shared live player moderation dialog used from both Home Hero card and Console. */
@Composable
internal fun PlayersModerationDialog(
    serverName: String,
    onlinePlayers: Int,
    maxPlayers: Int,
    playerNames: List<String>,
    onSendCommand: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var broadcastText by remember { mutableStateOf("") }
    var feedback by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = readableDialogContainerColor(),
        icon = { Icon(Icons.Outlined.Groups, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        title = { Text("Players · $serverName ($onlinePlayers / $maxPlayers)") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = broadcastText,
                        onValueChange = { broadcastText = it },
                        placeholder = { Text("Broadcast message (say)…") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = {
                            val msg = broadcastText.trim()
                            if (msg.isNotEmpty()) {
                                onSendCommand("say $msg")
                                broadcastText = ""
                                feedback = "Broadcast sent."
                            }
                        },
                        enabled = broadcastText.isNotBlank(),
                    ) { Text("Say") }
                }
                if (feedback != null) {
                    Text(feedback!!, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                }
                if (playerNames.isEmpty()) {
                    Text(
                        text = if (onlinePlayers > 0) "Player names will appear as players join. Run 'playing' to refresh." else "No players are connected right now.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    playerNames.forEach { player ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = player,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                OutlinedButton(
                                    onClick = {
                                        onSendCommand("kick $player")
                                        feedback = "Sent kick $player"
                                    },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                ) { Text("Kick", fontSize = 12.sp) }
                                Button(
                                    onClick = {
                                        onSendCommand("ban $player")
                                        feedback = "Sent ban $player"
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = Color(0xFFE5484D).copy(alpha = 0.18f),
                                        contentColor = Color(0xFFE5484D),
                                    ),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                ) { Text("Ban", fontSize = 12.sp) }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSendCommand("playing"); feedback = "Requested 'playing' list." }) {
                Text("Refresh ('playing')")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}
