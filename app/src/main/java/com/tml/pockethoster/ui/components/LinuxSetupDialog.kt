package com.tml.pockethoster.ui.components

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.tml.pockethoster.R
import com.tml.pockethoster.install.LinuxSetup
import com.tml.pockethoster.install.LinuxSetupState
import com.tml.pockethoster.install.LinuxSetupStatus
import com.tml.pockethoster.install.LinuxSetupGroup
import com.tml.pockethoster.install.MonotonicProgress
import com.tml.pockethoster.install.PhasedProgress

/**
 * "Install required components" for the Linux engine. It lists two rows only, Terraria setup
 * and tModLoader setup, each grouping the existing install steps (see [LinuxSetupGroupId]).
 * It has no way to close it: no Later button, no outside tap, and system Back leaves the app
 * instead of skipping the install. It goes away on its own once every step is detected.
 *
 * Steady layout: every row has a fixed height (single-line, ellipsized status and detail lines
 * with their space always reserved), its bar only moves forward across all phases, and its
 * spinner stays the same composable for as long as the row is installing.
 */
@Composable
fun LinuxSetupDialog(
    state: LinuxSetupState,
    catalogLoading: Boolean,
    catalogReady: Boolean,
    /** True once Install was pressed: rows between two steps keep showing as installing. */
    installRequested: Boolean = false,
    onInstall: () -> Unit,
) {
    val activity = LocalContext.current.findActivity()
    val groups = state.groups(installRequested)
    val busy = state.anyInProgress
    AlertDialog(
        onDismissRequest = { /* not dismissible until everything is installed */ },
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
        title = { Text(stringResource(R.string.linux_setup_title)) },
        text = {
            // Back exits the app; the downloads keep running in InstallService.
            BackHandler { activity?.finish() }
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.linux_setup_body), style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(8.dp))
                Text(
                    text = sizeLine(state),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    minLines = 2,
                )
                Spacer(Modifier.height(12.dp))
                groups.forEach { group -> key(group.id) { GroupRow(group) } }
                // One reserved line for the catalog state, so the dialog keeps its height.
                Spacer(Modifier.height(8.dp))
                Text(
                    text = when {
                        catalogLoading -> stringResource(R.string.linux_setup_checking)
                        state.catalogError != null -> stringResource(R.string.linux_setup_catalog_failed, state.catalogError)
                        else -> ""
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (!catalogLoading && state.catalogError != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    minLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        confirmButton = {
            Button(onClick = onInstall, enabled = !busy && !catalogLoading) {
                Text(
                    stringResource(
                        when {
                            busy -> R.string.linux_setup_installing
                            state.anyFailed || (!catalogReady && state.catalogError != null) -> R.string.linux_setup_retry
                            else -> R.string.linux_setup_install
                        },
                    ),
                )
            }
        },
    )
}

@Composable
private fun sizeLine(state: LinuxSetupState): String {
    val known = state.knownDownloadBytes
    return when {
        known > 0 && state.hasUnknownSize ->
            stringResource(R.string.linux_setup_size_known_plus_apt, LinuxSetup.formatBytes(known))
        known > 0 -> stringResource(R.string.linux_setup_size_known, LinuxSetup.formatBytes(known))
        else -> stringResource(R.string.linux_setup_size_unknown)
    }
}

private val RowHeight = 76.dp
private val IconSlot = 20.dp
private val TextIndent = 30.dp

@Composable
private fun GroupRow(group: LinuxSetupGroup) {
    // Highest progress of this attempt: a phase change or a stale snapshot never sets the bar back.
    val tracker = remember(group.id) { MonotonicProgress() }
    val target = when (group.status) {
        LinuxSetupStatus.IN_PROGRESS, LinuxSetupStatus.INSTALLED -> tracker.update(group.progress)
        else -> {
            tracker.reset(group.progress)
            group.progress
        }
    }
    val shown by animateFloatAsState(targetValue = target.toFloat(), animationSpec = tween(250), label = "setup-progress")
    val active = group.status == LinuxSetupStatus.IN_PROGRESS
    Column(modifier = Modifier.fillMaxWidth().height(RowHeight).padding(vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(modifier = Modifier.size(IconSlot), contentAlignment = Alignment.Center) {
                StatusIcon(group.status)
            }
            Text(
                group.id.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = if (active || group.installed) "${PhasedProgress.percent(shown.toDouble())}%" else "",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.End,
                maxLines = 1,
                modifier = Modifier.width(44.dp),
            )
        }
        val size = group.downloadBytes?.takeIf { !group.installed }?.let { " · ${LinuxSetup.formatBytes(it)}" }.orEmpty()
        Text(
            group.statusText + size,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = TextIndent),
        )
        Spacer(Modifier.height(4.dp))
        LinearProgressIndicator(
            progress = { shown },
            modifier = Modifier.fillMaxWidth().padding(start = TextIndent),
            color = if (group.problem != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
        )
        // The apt line / URL, or the failure: always one reserved line, so the row never resizes.
        Text(
            text = group.problem ?: group.detail.orEmpty(),
            style = MaterialTheme.typography.labelSmall,
            color = if (group.problem != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            minLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = TextIndent, top = 2.dp),
        )
    }
}

@Composable
private fun StatusIcon(status: LinuxSetupStatus) {
    when (status) {
        LinuxSetupStatus.INSTALLED -> Icon(
            Icons.Filled.CheckCircle, contentDescription = null,
            tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(IconSlot),
        )
        LinuxSetupStatus.IN_PROGRESS -> CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
        LinuxSetupStatus.FAILED, LinuxSetupStatus.PAUSED, LinuxSetupStatus.UNAVAILABLE -> Icon(
            Icons.Outlined.ErrorOutline, contentDescription = null,
            tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(IconSlot),
        )
        else -> Icon(
            Icons.Outlined.Circle, contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(IconSlot),
        )
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
