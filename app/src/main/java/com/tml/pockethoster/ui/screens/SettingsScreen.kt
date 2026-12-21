package com.tml.pockethoster.ui.screens

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.tml.pockethoster.R
import com.tml.pockethoster.sync.SyncStore
import com.tml.pockethoster.ui.components.BackgroundAccessCard
import com.tml.pockethoster.ui.components.ScreenHeader
import com.tml.pockethoster.ui.rust.RustBackdropBridge
import com.tml.pockethoster.ui.theme.AppAppearanceConfig
import com.tml.pockethoster.ui.theme.AppThemeMode
import com.tml.pockethoster.ui.theme.AppThemeStyle
import com.tml.pockethoster.ui.theme.GlassAccentPreset
import com.tml.pockethoster.ui.theme.UiSectionLabel
import com.tml.pockethoster.ui.theme.UiTokens

@Composable
fun SettingsScreen(
    appearance: AppAppearanceConfig,
    onAppearanceChange: (AppAppearanceConfig) -> Unit,
    onOpenInstallations: () -> Unit,
    onOpenCloudSync: () -> Unit = {},
    syncRefreshTick: Int = 0,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val syncSession = remember(context, syncRefreshTick) { SyncStore(context.filesDir).loadSession() }
    var showNotices by remember { mutableStateOf(false) }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyColumn(
            modifier = Modifier
                .widthIn(max = UiTokens.MaxContentWidth)
                .fillMaxSize(),
            contentPadding = PaddingValues(
                start = UiTokens.ScreenPadding,
                end = UiTokens.ScreenPadding,
                top = 12.dp,
                bottom = 28.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(UiTokens.SectionGap),
        ) {
            item {
                ScreenHeader(
                    title = stringResource(R.string.settings_title),
                    subtitle = stringResource(R.string.settings_subtitle),
                )
            }

            item { UiSectionLabel(title = "System & Runtimes") }

            item {
                SettingsNavCard(
                    icon = Icons.Outlined.Inventory2,
                    title = stringResource(R.string.installations_title),
                    subtitle = stringResource(R.string.installations_entry_description),
                    onClick = onOpenInstallations,
                )
            }

            item {
                SettingsNavCard(
                    icon = Icons.Outlined.CloudSync,
                    title = "Shared Servers (Friend Access)",
                    subtitle = syncSession?.let { "Signed in as @${it.user.username} · Aternos-style friend hosting" }
                        ?: "Let friends start your server & sync worlds/mods automatically",
                    onClick = onOpenCloudSync,
                )
            }

            item { BackgroundAccessCard() }

            item { UiSectionLabel(title = "Appearance") }

            item {
                AppearanceCard(
                    appearance = appearance,
                    onAppearanceChange = onAppearanceChange,
                )
            }

            item { UiSectionLabel(title = "Community & About") }

            item { CommunityAndSupportCard() }

            item {
                SettingsNavCard(
                    icon = Icons.Outlined.Description,
                    title = stringResource(R.string.oss_title),
                    subtitle = stringResource(R.string.oss_entry_description),
                    onClick = { showNotices = true },
                )
            }
        }
        if (showNotices) OpenSourceNoticesDialog(onDismiss = { showNotices = false })
    }
}

@Composable
private fun AppearanceCard(
    appearance: AppAppearanceConfig,
    onAppearanceChange: (AppAppearanceConfig) -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(UiTokens.CardRadius),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Theme & Backdrop",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                ) {
                    Text(
                        text = if (RustBackdropBridge.isAvailable) "Rust GLES3" else "Static",
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = "Visual Style",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AppThemeStyle.entries.forEach { style ->
                    FilterChip(
                        selected = appearance.style == style,
                        onClick = { onAppearanceChange(appearance.copy(style = style)) },
                        label = { Text(style.label) },
                    )
                }
            }
            Text(
                text = appearance.style.description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = "Color Mode",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(modifier = Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppThemeMode.entries.forEach { mode ->
                    FilterChip(
                        selected = appearance.mode == mode,
                        onClick = { onAppearanceChange(appearance.copy(mode = mode)) },
                        label = { Text(mode.label) },
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = "Accent",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GlassAccentPreset.entries.forEach { preset ->
                    val selected = appearance.accent == preset
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .clickable { onAppearanceChange(appearance.copy(accent = preset)) },
                        shape = RoundedCornerShape(50),
                        color = if (selected) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainer
                        },
                        border = BorderStroke(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) preset.darkAccent else MaterialTheme.colorScheme.outlineVariant,
                        ),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(12.dp)
                                    .clip(CircleShape)
                                    .background(preset.darkAccent),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = preset.label,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            )
                        }
                    }
                }
            }

            if (appearance.style.isGlassLike) {
                Spacer(modifier = Modifier.height(12.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Glass Transparency",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "${appearance.glassTransparency}%",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Slider(
                    value = appearance.glassTransparency.toFloat(),
                    onValueChange = {
                        onAppearanceChange(appearance.copy(glassTransparency = it.toInt().coerceIn(20, 85)))
                    },
                    valueRange = 20f..85f,
                )

                if (appearance.style == AppThemeStyle.LIQUID_GLASS) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "Liquid Flow Speed",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = if (appearance.flowSpeed == 0) "Static (0%)" else "${appearance.flowSpeed}%",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Slider(
                        value = appearance.flowSpeed.toFloat(),
                        onValueChange = {
                            onAppearanceChange(appearance.copy(flowSpeed = it.toInt().coerceIn(0, 200)))
                        },
                        valueRange = 0f..200f,
                    )
                }
            }
        }
    }
}

private const val COMMUNITY_DISCORD_URL = "https://discord.gg/96U5MwkqQG"
private const val COMMUNITY_QQ_URL = "https://qm.qq.com/q/260HNI4rsU"
private const val SUPPORT_PATREON_URL = "https://www.patreon.com/cw/tMLPocketLauncher"
private const val SUPPORT_AFDIAN_URL = "https://ifdian.net/a/FireworkSky"

@Composable
private fun CommunityAndSupportCard() {
    val context = LocalContext.current
    fun open(url: String) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
            .onFailure { Toast.makeText(context, url, Toast.LENGTH_LONG).show() }
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(UiTokens.CardRadius),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Outlined.Groups,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column {
                    Text(
                        text = "${stringResource(R.string.community)} & ${stringResource(R.string.support_us_title)}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = stringResource(R.string.support_us_description),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { open(COMMUNITY_DISCORD_URL) }, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.community_discord), maxLines = 1)
                }
                OutlinedButton(onClick = { open(COMMUNITY_QQ_URL) }, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.community_qq), maxLines = 1)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { open(SUPPORT_PATREON_URL) }, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.support_us_patreon), maxLines = 1)
                }
                OutlinedButton(onClick = { open(SUPPORT_AFDIAN_URL) }, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.support_us_afdian), maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun SettingsNavCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(UiTokens.CardRadius),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier.padding(15.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                modifier = Modifier.size(38.dp),
                shape = RoundedCornerShape(UiTokens.InnerRadius),
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
