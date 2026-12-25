package com.tml.pockethoster.ui.app

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tml.pockethoster.ui.res.Res
import com.tml.pockethoster.ui.res.jersey_ten
import com.tml.pockethoster.ui.res.pixel_isle
import com.tml.pockethoster.ui.theme.AppThemeStyle
import com.tml.pockethoster.ui.theme.LocalAppAppearance
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.Font
import org.jetbrains.compose.resources.imageResource

/** Stable world-cover keys shared across Android and Desktop. */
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

/** Platform store for per-server chosen world covers (e.g. `world-covers.properties` on PC). */
interface WorldCoverStore {
    val revision: Int
    fun getCoverKey(serverId: String): String
    fun setCoverKey(serverId: String, coverKey: String?)
}

/** Platform-provided world cover renderer (Desktop streams GIF frames; fallback draws biome gradient). */
val LocalWorldCoverRenderer = staticCompositionLocalOf<(@Composable (coverKey: String, play: Boolean, modifier: Modifier) -> Unit)?> { null }

/** Optional persistent world-cover store injected by the host platform. */
val LocalWorldCoverStore = staticCompositionLocalOf<WorldCoverStore?> { null }

/** Jersey 10 pixel display typeface used for short titles in Pixel Worlds style. */
@Composable
fun pixelTitleFontFamily(): FontFamily = FontFamily(Font(Res.font.jersey_ten))

/** Crisp nearest-neighbor pixel icon that never blurs at fractional DPI scaling. */
@Composable
fun PixelIcon(resource: DrawableResource, modifier: Modifier = Modifier) {
    Image(
        bitmap = imageResource(resource),
        contentDescription = null,
        filterQuality = FilterQuality.None,
        modifier = modifier,
    )
}

/** Floating Terraria-style sky island mark used in the Pixel Worlds header and empty state. */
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
    } else {
        0f
    }
    PixelIcon(
        resource = Res.drawable.pixel_isle,
        modifier = Modifier.size(sizeDp.dp).graphicsLayer {
            translationY = (lift * sizeDp / 44f).dp.toPx()
        },
    )
}

/** Renders the chosen biome cover via the platform GIF renderer or a stylized fallback gradient. */
@Composable
internal fun WorldCoverArt(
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

/** Compact illustrated banner used on Settings / Appearance to preview Pixel Worlds cover art. */
@Composable
internal fun WorldBannerCard(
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

/** Modal grid picker for choosing any of the 12 illustrated biome world covers. */
@Composable
internal fun WorldCoverPickerDialog(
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
