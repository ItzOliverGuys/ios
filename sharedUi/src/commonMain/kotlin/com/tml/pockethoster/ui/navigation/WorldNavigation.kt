package com.tml.pockethoster.ui.navigation

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tml.pockethoster.ui.components.PixelIcon
import com.tml.pockethoster.ui.components.worldMotion
import com.tml.pockethoster.ui.res.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * The Pixel Worlds bottom bar: Servers · Mods · (+ Create) · Files · Settings with pixel icons,
 * docked to the bottom edge. Other styles keep [FloatingBottomNav].
 */
@Composable
fun WorldNavigation(selectedTab: MainTab, onCreate: () -> Unit, onSelect: (MainTab) -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val motion = worldMotion()
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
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
                            Modifier.size(53.dp, 51.dp),
                            shape = RoundedCornerShape(16.dp),
                            color = colors.primary,
                            shadowElevation = 4.dp,
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(Icons.Filled.Add, null, Modifier.size(34.dp), tint = colors.onPrimary)
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        NavLabel(Res.string.nav_create, colors.onSurface)
                    }
                }
                val selected = selectedTab == tab
                val progress by animateFloatAsState(
                    if (selected) 1f else 0f,
                    tween(if (motion) 210 else 0),
                    label = "Selected tab",
                )
                Column(
                    Modifier.weight(1f).selectable(selected, role = Role.Tab) { onSelect(tab) }.padding(top = 9.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(Modifier.fillMaxWidth(.54f * progress).height(3.dp).background(colors.primary, RoundedCornerShape(6.dp)))
                    Spacer(Modifier.height(11.dp))
                    PixelIcon(
                        tab.pixelIcon(),
                        Modifier.size(26.dp).graphicsLayer {
                            alpha = .76f + .24f * progress
                            scaleX = 1f + .09f * progress
                            scaleY = scaleX
                            translationY = -2.dp.toPx() * progress
                        },
                    )
                    Spacer(Modifier.height(8.dp))
                    NavLabel(tab.label, if (selected) colors.primary else colors.onSurfaceVariant)
                }
            }
        }
    }
}

internal fun MainTab.pixelIcon(): DrawableResource = when (this) {
    MainTab.Home -> Res.drawable.pixel_servers
    MainTab.Mods -> Res.drawable.pixel_mods
    MainTab.Files -> Res.drawable.pixel_files
    MainTab.Settings -> Res.drawable.pixel_settings
}

@Composable
private fun NavLabel(res: StringResource, tint: Color) {
    Text(
        stringResource(res),
        Modifier.padding(bottom = 9.dp),
        color = tint,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}
