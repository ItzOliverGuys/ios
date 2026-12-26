package com.tml.pockethoster.ui.components

import com.tml.pockethoster.ui.pixel.*

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.tml.pockethoster.ui.theme.AppThemeStyle
import com.tml.pockethoster.ui.theme.LocalAppAppearance
import org.jetbrains.compose.resources.DrawableResource

/** A tab's title and subtitle; in the Pixel Worlds style with [pixelIcon], a [ToolHeading]. */
@Composable
fun ScreenHeader(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    pixelIcon: DrawableResource? = null,
) {
    if (pixelIcon != null && LocalAppAppearance.current.style == AppThemeStyle.PIXEL) {
        ToolHeading(title, pixelIcon, modifier, detail = subtitle)
        return
    }
    Column(modifier = modifier) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
