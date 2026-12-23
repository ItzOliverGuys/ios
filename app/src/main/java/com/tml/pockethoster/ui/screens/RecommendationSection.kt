package com.tml.pockethoster.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.tml.pockethoster.R
import com.tml.pockethoster.compat.CompatStatus
import com.tml.pockethoster.compat.ComponentState
import com.tml.pockethoster.compat.Recommendation
import com.tml.pockethoster.compat.RequiredComponent
import com.tml.pockethoster.compat.RuntimeType
import com.tml.pockethoster.install.Bytes
import com.tml.pockethoster.install.component

/**
 * The Recommendation card of the Create wizard: the recommended version, runtime, Linux
 * environment and architecture check for the current choice, what it needs (installed or not),
 * the status chip, warnings and why. Nothing here installs on its own: Install opens a
 * confirmation, and "Use recommended" only changes the wizard's selection.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RecommendationSection(
    recommendation: Recommendation?,
    installsLoaded: Boolean,
    /** Null when the recommendation is already what the wizard has selected. */
    onUseRecommended: (() -> Unit)?,
    onOpenInstallations: () -> Unit,
) {
    Text(
        text = stringResource(R.string.recommendation_section),
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
    )
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("recommendation"),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        if (recommendation == null || !installsLoaded) {
            Text(
                text = stringResource(R.string.recommendation_loading),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp),
            )
            return@Surface
        }
        val r = recommendation
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Lightbulb, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = stringResource(R.string.recommendation_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                CompatStatusChip(r.status)
            }
            // One line: version, runtime, Linux. The details live in the docs, not on screen.
            Text(
                text = listOfNotNull(
                    r.recommendedVersion?.let {
                        it + if (r.recommendedVersionInstalled) " · " + stringResource(R.string.recommendation_installed) else ""
                    } ?: stringResource(R.string.recommendation_none),
                    when (r.runtimeType) {
                        null -> null
                        RuntimeType.DOTNET -> ".NET ${r.runtimeVersion}"
                        else -> "${r.runtimeType.label} · ${r.runtimeVersion}"
                    },
                    r.distro.component.displayName,
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            r.warnings.forEach { w ->
                Row(verticalAlignment = Alignment.Top) {
                    Icon(
                        Icons.Outlined.WarningAmber,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(16.dp).padding(top = 2.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(w, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onUseRecommended != null) {
                    OutlinedButton(onClick = onUseRecommended) { Text(stringResource(R.string.recommendation_use)) }
                }
                TextButton(onClick = onOpenInstallations) { Text(stringResource(R.string.create_open_installations)) }
            }
        }
    }
}

@Composable
internal fun CompatStatusChip(status: CompatStatus) {
    val (container, content) = when (status) {
        CompatStatus.VERIFIED, CompatStatus.SUPPORTED -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
        CompatStatus.UNSUPPORTED -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
        CompatStatus.UNVERIFIED -> Color.Transparent to MaterialTheme.colorScheme.tertiary
        CompatStatus.UNKNOWN -> Color.Transparent to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        shape = RoundedCornerShape(50),
        color = container,
        border = if (container == Color.Transparent) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null,
    ) {
        Text(
            text = status.label,
            style = MaterialTheme.typography.labelMedium,
            color = content,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}
