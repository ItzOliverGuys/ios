package com.tml.pockethoster.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tml.pockethoster.install.MonotonicProgress
import com.tml.pockethoster.install.PhasedProgress

/**
 * One download or install: name and percent on one line, a single-line ellipsized status
 * (bytes, phase or the current file), and a bar. Fixed height, and the bar never goes back
 * while the row lives (key the row by its download so a new download starts at zero).
 * [progress] null shows an indeterminate bar.
 */
@Composable
fun DownloadProgressRow(
    title: String,
    status: String,
    progress: Float?,
    modifier: Modifier = Modifier,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
) {
    val tracker = remember { MonotonicProgress() }
    val target = progress?.let { tracker.update(it.toDouble()).toFloat() }
    val shown by animateFloatAsState(targetValue = target ?: 0f, animationSpec = tween(250), label = "download-progress")
    Column(modifier = modifier.fillMaxWidth().height(52.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = if (target != null) "${PhasedProgress.percent(shown.toDouble())}%" else "",
                style = MaterialTheme.typography.labelMedium,
                color = contentColor,
                textAlign = TextAlign.End,
                maxLines = 1,
                modifier = Modifier.width(44.dp),
            )
        }
        Text(
            text = status,
            style = MaterialTheme.typography.bodySmall,
            color = contentColor.copy(alpha = 0.8f),
            maxLines = 1,
            minLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(4.dp))
        if (target != null) {
            LinearProgressIndicator(progress = { shown }, modifier = Modifier.fillMaxWidth())
        } else {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
    }
}
