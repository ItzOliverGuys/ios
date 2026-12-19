package com.tml.pockethoster.ui.components

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.tml.pockethoster.R
import com.tml.pockethoster.install.LinuxSetup
import com.tml.pockethoster.install.LinuxSetupState
import com.tml.pockethoster.install.LinuxSetupStatus
import com.tml.pockethoster.install.LinuxSetupStep

/**
 * "Install required components" for the Linux engine. It has no way to close it: no Later
 * button, no outside tap, and system Back leaves the app instead of skipping the install. It goes
 * away on its own once Debian 13, the .NET 8 runtime and the .NET 8 dependencies are all detected.
 */
@Composable
fun LinuxSetupDialog(
    state: LinuxSetupState,
    catalogLoading: Boolean,
    catalogReady: Boolean,
    onInstall: () -> Unit,
) {
    val activity = LocalContext.current.findActivity()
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
                )
                Spacer(Modifier.height(12.dp))
                state.steps.forEach { step -> StepRow(step) }
                if (catalogLoading) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        stringResource(R.string.linux_setup_checking),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else if (state.catalogError != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        stringResource(R.string.linux_setup_catalog_failed, state.catalogError),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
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

@Composable
private fun StepRow(step: LinuxSetupStep) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            when (step.status) {
                LinuxSetupStatus.INSTALLED -> Icon(
                    Icons.Filled.CheckCircle, contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp),
                )
                LinuxSetupStatus.IN_PROGRESS -> CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                LinuxSetupStatus.FAILED, LinuxSetupStatus.PAUSED, LinuxSetupStatus.UNAVAILABLE -> Icon(
                    Icons.Outlined.ErrorOutline, contentDescription = null,
                    tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(20.dp),
                )
                else -> Icon(
                    Icons.Outlined.Circle, contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(step.id.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                val size = step.downloadBytes?.takeIf { !step.installed }?.let { " · ${LinuxSetup.formatBytes(it)}" }.orEmpty()
                Text(
                    step.statusText + size,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (step.status == LinuxSetupStatus.IN_PROGRESS) {
            Spacer(Modifier.height(6.dp))
            val progress = step.progress
            if (progress != null) {
                LinearProgressIndicator(progress = { progress.toFloat() }, modifier = Modifier.fillMaxWidth().padding(start = 30.dp))
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(start = 30.dp))
            }
            step.job?.phaseMessage?.let {
                Text(
                    it, style = MaterialTheme.typography.labelSmall, maxLines = 1,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 30.dp, top = 2.dp),
                )
            }
        }
        step.problem?.let {
            Row {
                Spacer(Modifier.width(30.dp))
                Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
