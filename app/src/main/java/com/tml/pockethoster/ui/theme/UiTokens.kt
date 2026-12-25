package com.tml.pockethoster.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tml.pockethoster.R
import com.tml.pockethoster.ui.components.PixelIcon

/**
 * Shared visual tokens so every screen uses consistent card radii, padding, section labels,
 * and status pills across appearance themes.
 */
val StatusAmber = Color(0xFFEAB308)
val DangerRed = Color(0xFFE5484D)

object UiTokens {
    val ScreenPadding = 16.dp
    val CardRadius = 18.dp
    val InnerRadius = 12.dp
    val CardPadding = 14.dp
    val SectionGap = 14.dp
    val MaxContentWidth = 680.dp

    /**
     * Near-opaque themed surface for modal bottom sheets and dialogs so dense text remains
     * effortlessly readable even in Frosted Glass and Liquid Glass styles.
     */
    @Composable
    fun sheetContainerColor(): Color {
        val base = MaterialTheme.colorScheme.surfaceContainerHigh
        return if (base.alpha < 0.96f) base.copy(alpha = 0.97f) else base
    }

    /** Crisp backdrop scrim behind modal sheets so underlying cards do not compete visually. */
    fun sheetScrimColor(): Color = Color.Black.copy(alpha = 0.56f)
}

@Composable
fun UiSectionLabel(
    title: String,
    trailing: String? = null,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        val pixel = LocalAppAppearance.current.style == AppThemeStyle.PIXEL
        if (pixel) {
            PixelIcon(R.drawable.pixel_star, Modifier.size(15.dp))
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
fun UiStatusPill(
    text: String,
    accentColor: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = accentColor.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.35f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(accentColor),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = accentColor,
                maxLines = 1,
            )
        }
    }
}
