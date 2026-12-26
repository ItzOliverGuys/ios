package com.tml.pockethoster.ui.navigation

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tml.pockethoster.R
import com.tml.pockethoster.ui.components.PixelIcon
import com.tml.pockethoster.ui.components.worldMotion

@Composable
internal fun WorldNavigation(selectedTab: MainTab, onCreate: () -> Unit, onSelect: (MainTab) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        Box(Modifier.matchParentSize().padding(top = 9.dp).background(colors.surfaceContainerHigh)) {
            HorizontalDivider(color = colors.outlineVariant)
        }
        Row(Modifier.widthIn(max = 560.dp).fillMaxWidth().navigationBarsPadding().padding(horizontal = 4.dp)) {
            MainTab.entries.forEach { tab ->
                if (tab == MainTab.Files) {
                    Column(
                        Modifier.weight(1f).clickable(role = Role.Button, onClick = onCreate),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Surface(
                            Modifier.size(53.dp, 51.dp), shape = RoundedCornerShape(16.dp),
                            color = colors.primary, shadowElevation = 4.dp,
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(Icons.Filled.Add, null, Modifier.size(34.dp), tint = colors.onPrimary)
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        NavLabel(R.string.nav_create, colors.onSurface)
                    }
                }
                val selected = selectedTab == tab
                val icon = when (tab) {
                    MainTab.Home -> R.drawable.pixel_servers
                    MainTab.Mods -> R.drawable.pixel_mods
                    MainTab.Files -> R.drawable.pixel_files
                    MainTab.Settings -> R.drawable.pixel_settings
                }
                val progress by animateFloatAsState(
                    if (selected) 1f else 0f, tween(if (worldMotion()) 210 else 0), label = "Selected tab",
                )
                Column(
                    Modifier.weight(1f).selectable(selected, role = Role.Tab) { onSelect(tab) }.padding(top = 9.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(Modifier.fillMaxWidth(.54f * progress).height(3.dp).background(colors.primary, RoundedCornerShape(6.dp)))
                    Spacer(Modifier.height(11.dp))
                    PixelIcon(icon, Modifier.size(26.dp).graphicsLayer {
                        alpha = .76f + .24f * progress
                        scaleX = 1f + .09f * progress
                        scaleY = scaleX
                        translationY = -2.dp.toPx() * progress
                    })
                    Spacer(Modifier.height(8.dp))
                    val label = when (tab) {
                        MainTab.Home -> R.string.nav_servers
                        MainTab.Mods -> R.string.nav_mods
                        MainTab.Files -> R.string.nav_files
                        MainTab.Settings -> R.string.nav_settings
                    }
                    NavLabel(label, if (selected) colors.primary else colors.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun NavLabel(res: Int, tint: Color) {
    Text(
        stringResource(res), Modifier.padding(bottom = 9.dp), color = tint, fontSize = 12.sp, lineHeight = 16.sp,
        fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
}
