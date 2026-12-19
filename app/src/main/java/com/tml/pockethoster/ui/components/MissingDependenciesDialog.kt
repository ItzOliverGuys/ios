package com.tml.pockethoster.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.tml.pockethoster.R
import com.tml.pockethoster.domain.DependencyReport
import com.tml.pockethoster.domain.MissingDependency
import com.tml.pockethoster.domain.MissingReason

/**
 * Shown when Start or Restart finds enabled mods whose required dependencies will not be loaded.
 * Supports one-tap downloading of missing/outdated dependencies directly from Steam Workshop,
 * one-tap enabling of already-installed dependencies, or jumping to Workshop search.
 */
@Composable
fun MissingDependenciesDialog(
    serverName: String,
    report: DependencyReport,
    isRestart: Boolean,
    busy: Boolean,
    linuxReady: Boolean,
    progressMessage: String?,
    message: String?,
    onEnable: (String) -> Unit,
    onDownloadDependency: (String) -> Unit,
    onDownloadAllMissing: (List<String>) -> Unit,
    onFindOnWorkshop: (String) -> Unit,
    onStartAnyway: () -> Unit,
    onCancel: () -> Unit,
) {
    val downloadableNames = report.missing
        .filter { it.reason == MissingReason.NOT_INSTALLED || it.reason == MissingReason.TOO_OLD }
        .map { it.dependency }
        .distinct()

    AlertDialog(
        onDismissRequest = { if (!busy) onCancel() },
        icon = { Icon(Icons.Outlined.WarningAmber, contentDescription = null) },
        title = { Text(stringResource(R.string.moddeps_title)) },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 440.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = stringResource(R.string.moddeps_body, serverName),
                    style = MaterialTheme.typography.bodyMedium,
                )

                if (linuxReady && downloadableNames.isNotEmpty()) {
                    Button(
                        onClick = { onDownloadAllMissing(downloadableNames) },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Outlined.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            if (downloadableNames.size == 1) {
                                "Download ${downloadableNames.first()}"
                            } else {
                                "Download All Missing (${downloadableNames.size})"
                            },
                        )
                    }
                }

                if (busy && progressMessage != null) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text(
                            text = progressMessage,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }

                report.missing.forEachIndexed { index, item ->
                    if (index > 0) HorizontalDivider()
                    MissingDependencyRow(
                        item = item,
                        busy = busy,
                        canDirectDownload = linuxReady,
                        onEnable = { onEnable(item.installedName ?: item.dependency) },
                        onDownload = { onDownloadDependency(item.dependency) },
                        onFindOnWorkshop = { onFindOnWorkshop(item.dependency) },
                    )
                }
                if (report.optional.isNotEmpty()) {
                    Text(
                        text = stringResource(
                            R.string.moddeps_optional,
                            report.optional.joinToString { "${it.mod} → ${it.dependency}" },
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                message?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onStartAnyway, enabled = !busy) {
                Text(stringResource(if (isRestart) R.string.moddeps_restart_anyway else R.string.moddeps_start_anyway))
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel, enabled = !busy) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
private fun MissingDependencyRow(
    item: MissingDependency,
    busy: Boolean,
    canDirectDownload: Boolean,
    onEnable: () -> Unit,
    onDownload: () -> Unit,
    onFindOnWorkshop: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = stringResource(R.string.moddeps_row, item.modDisplayName, item.dependency),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = reasonText(item),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            if (item.reason == MissingReason.DISABLED) {
                TextButton(onClick = onEnable, enabled = !busy) { Text(stringResource(R.string.moddeps_enable)) }
            } else {
                if (canDirectDownload) {
                    TextButton(onClick = onDownload, enabled = !busy) {
                        Text("Download", fontWeight = FontWeight.Bold)
                    }
                }
                TextButton(onClick = onFindOnWorkshop, enabled = !busy) {
                    Text("Search")
                }
            }
        }
    }
}

@Composable
private fun reasonText(item: MissingDependency): String = when (item.reason) {
    MissingReason.NOT_INSTALLED -> item.requiredVersion?.let {
        stringResource(R.string.moddeps_reason_not_installed_version, it)
    } ?: stringResource(R.string.moddeps_reason_not_installed)
    MissingReason.DISABLED -> stringResource(R.string.moddeps_reason_disabled)
    MissingReason.TOO_OLD -> stringResource(
        R.string.moddeps_reason_too_old,
        item.installedVersion ?: "?",
        item.requiredVersion ?: "?",
    )
}
