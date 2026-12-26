package com.tml.pockethoster.ui.pixel

import com.tml.pockethoster.ui.components.*
import com.tml.pockethoster.ui.navigation.*

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tml.pockethoster.ui.res.*
import com.tml.pockethoster.ui.theme.AppThemeStyle
import com.tml.pockethoster.ui.theme.LocalAppAppearance
import org.jetbrains.compose.resources.DrawableResource

/** False under a screen drawn over the tab (or a hidden tab): covers there don't animate. */
internal val LocalTabVisible = compositionLocalOf { true }

@Composable
internal fun ToolBadge(icon: DrawableResource, small: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(if (small) 9.dp else 12.dp),
        color = colors.primary.copy(alpha = .10f),
        border = BorderStroke(1.dp, colors.primary.copy(alpha = .21f)),
    ) {
        PixelIcon(icon, Modifier.padding(if (small) 5.dp else 7.dp).size(if (small) 22.dp else 28.dp))
    }
}

/** Pixel type is reserved for short headings; names, diagnostics and edited files keep native fonts. */
@Composable
internal fun ToolHeading(title: String, icon: DrawableResource, modifier: Modifier = Modifier, detail: String? = null) {
    val pixel = LocalAppAppearance.current.style == AppThemeStyle.PIXEL
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        ToolBadge(icon, small = true)
        Column(Modifier.weight(1f, fill = false)) {
            Text(
                title,
                Modifier.semantics { heading() },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurface,
                style = if (pixel) {
                    MaterialTheme.typography.titleLarge.copy(fontFamily = pixelTitle(), fontSize = 26.sp, lineHeight = 25.sp)
                } else {
                    MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                },
            )
            if (!detail.isNullOrEmpty()) {
                Text(
                    detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** A small window into the world rather than a wallpaper behind the controls. */
@Composable
internal fun WorldBanner(title: String, detail: String, cover: WorldCover, modifier: Modifier = Modifier) {
    val pixel = LocalAppAppearance.current.style == AppThemeStyle.PIXEL
    val colors = MaterialTheme.colorScheme
    val base = colors.surfaceContainerHigh.copy(alpha = 1f)
    Surface(
        modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = base,
        border = BorderStroke(1.dp, colors.outlineVariant),
    ) {
        Box(contentAlignment = Alignment.CenterStart) {
            Box(Modifier.matchParentSize(), contentAlignment = Alignment.CenterEnd) {
                CoverArt(cover, Modifier.fillMaxHeight().fillMaxWidth(.59f).clip(RoundedCornerShape(12.dp)), play = LocalTabVisible.current)
                Box(Modifier.matchParentSize().background(Brush.horizontalGradient(0f to base, .43f to base, .79f to Color.Transparent)))
            }
            Column(Modifier.fillMaxWidth(.68f).padding(start = 16.dp, end = 8.dp, top = 15.dp, bottom = 15.dp)) {
                Text(
                    title,
                    Modifier.semantics { heading() },
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    color = colors.onSurface,
                    style = if (pixel) {
                        MaterialTheme.typography.titleLarge.copy(fontFamily = pixelTitle(), fontSize = 32.sp, lineHeight = 31.sp)
                    } else {
                        MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
                    },
                )
                Spacer(Modifier.height(3.dp))
                Text(detail, style = MaterialTheme.typography.labelMedium, color = colors.primary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** A section label; in the Pixel Worlds style with a pixel star and the accent colour (Android's UiSectionLabel). */
@Composable
internal fun PixelSectionLabel(title: String, modifier: Modifier = Modifier) {
    val pixel = LocalAppAppearance.current.style == AppThemeStyle.PIXEL
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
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
    }
}
