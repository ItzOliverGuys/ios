package com.tml.pockethoster.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
 * Each row offers the fix that fits it: Enable for an installed but disabled dependency, Find on
 * Workshop for one that is missing or too old. Nothing is downloaded without the user's tap.
 */
@Composable
fun MissingDependenciesDialog(
    serverName: String,
    report: DependencyReport,
    isRestart: Boolean,
    busy: Boolean,
    message: String?,
    onEnable: (String) -> Unit,
    onFindOnWorkshop: (String) -> Unit,
    onStartAnyway: () -> Unit,
    onCancel: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!busy) onCancel() },
        icon = { Icon(Icons.Outlined.WarningAmber, contentDescription = null) },
        title = { Text(stringResource(R.string.moddeps_title)) },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = stringResource(R.string.moddeps_body, serverName),
                    style = MaterialTheme.typography.bodyMedium,
                )
                report.missing.forEachIndexed { index, item ->
                    if (index > 0) HorizontalDivider()
                    MissingDependencyRow(
                        item = item,
                        busy = busy,
                        onEnable = { onEnable(item.installedName ?: item.dependency) },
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
    onEnable: () -> Unit,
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
                TextButton(onClick = onFindOnWorkshop, enabled = !busy) {
                    Text(stringResource(R.string.moddeps_find_workshop))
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
