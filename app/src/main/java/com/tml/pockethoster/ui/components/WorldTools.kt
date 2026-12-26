package com.tml.pockethoster.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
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
import com.tml.pockethoster.ui.theme.AppThemeStyle
import com.tml.pockethoster.ui.theme.LocalAppAppearance

/** Retained tabs keep their scroll and editor state, but never own Back or run animations while hidden. */
internal val LocalTabVisible = compositionLocalOf { true }

@Composable
internal fun ToolBadge(@DrawableRes icon: Int, small: Boolean = false) {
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
internal fun ToolHeading(title: String, @DrawableRes icon: Int, modifier: Modifier = Modifier, detail: String? = null) {
    val pixel = LocalAppAppearance.current.style == AppThemeStyle.PIXEL
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        ToolBadge(icon, small = true)
        Column(Modifier.weight(1f, fill = false)) {
            Text(title, Modifier.semantics { heading() }, maxLines = 2, overflow = TextOverflow.Ellipsis,
                style = if (pixel) MaterialTheme.typography.titleLarge.copy(fontFamily = PixelTitle, fontSize = 26.sp, lineHeight = 25.sp)
                else MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold))
            if (!detail.isNullOrEmpty()) Text(detail, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A small window into the world rather than a wallpaper behind the controls. */
@Composable
internal fun WorldBanner(title: String, detail: String, cover: WorldCover, modifier: Modifier = Modifier) {
    val pixel = LocalAppAppearance.current.style == AppThemeStyle.PIXEL
    val colors = MaterialTheme.colorScheme
    val base = colors.surfaceContainerHigh.copy(alpha = 1f)
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = base,
        border = BorderStroke(1.dp, colors.outlineVariant)) {
        Box(contentAlignment = Alignment.CenterStart) {
            Box(Modifier.matchParentSize(), contentAlignment = Alignment.CenterEnd) {
                CoverArt(cover, Modifier.fillMaxHeight().fillMaxWidth(.59f).clip(RoundedCornerShape(12.dp)), play = LocalTabVisible.current)
                Box(Modifier.matchParentSize().background(Brush.horizontalGradient(0f to base, .43f to base, .79f to Color.Transparent)))
            }
            Column(Modifier.fillMaxWidth(.68f).padding(start = 16.dp, end = 8.dp, top = 15.dp, bottom = 15.dp)) {
                Text(title, Modifier.semantics { heading() }, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    style = if (pixel) MaterialTheme.typography.titleLarge.copy(fontFamily = PixelTitle, fontSize = 32.sp, lineHeight = 31.sp)
                    else MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold))
                Spacer(Modifier.height(3.dp))
                Text(detail, style = MaterialTheme.typography.labelMedium, color = colors.primary,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
