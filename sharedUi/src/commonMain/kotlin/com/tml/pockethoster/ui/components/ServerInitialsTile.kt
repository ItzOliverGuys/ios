package com.tml.pockethoster.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.tml.pockethoster.ui.model.ServerInitials

/** Lime-tinted two-letter tile for a server. */
@Composable
fun ServerInitialsTile(name: String, size: Int = 44, modifier: Modifier = Modifier) {
    val primary = MaterialTheme.colorScheme.primary
    Surface(
        modifier = modifier.size(size.dp),
        shape = RoundedCornerShape((size / 3.4f).dp),
        color = primary.copy(alpha = 0.16f),
        border = BorderStroke(1.dp, primary.copy(alpha = 0.45f)),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = ServerInitials.of(name),
                style = if (size >= 44) MaterialTheme.typography.titleMedium else MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Black,
                color = primary,
            )
        }
    }
}

