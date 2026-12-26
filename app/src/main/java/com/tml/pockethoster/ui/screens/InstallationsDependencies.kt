package com.tml.pockethoster.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import com.tml.pockethoster.linux.AptDiagnostics
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.tml.pockethoster.R
import com.tml.pockethoster.install.Bytes
import com.tml.pockethoster.install.DependencyLine
import com.tml.pockethoster.install.DependencyStatus
import com.tml.pockethoster.install.EnqueueResult
import com.tml.pockethoster.service.InstallationsController
import java.text.DateFormat
import java.util.Date

@Composable
internal fun DependenciesHeader() {
    Column(modifier = Modifier.padding(top = 8.dp)) {
        Text(
            text = stringResource(R.string.deps_section),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            text = stringResource(R.string.deps_section_subtitle),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** One dependency set inside one distribution: status, phase and progress, and what can be done. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DependencyCard(
    line: DependencyLine,
    onInstall: () -> Unit,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
    onResume: () -> Unit,
    onDetails: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onDetails),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(line.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = listOfNotNull(line.distroName, line.versionText, line.architecture).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                DependencyStatusChip(line)
            }
            if (line.status == DependencyStatus.INSTALLED || line.status == DependencyStatus.VERIFY_FAILED) {
                Text(
                    text = stringResource(R.string.deps_size, line.packages.size, Bytes.format(line.installedSizeBytes)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else if (line.missing.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.deps_missing, line.missing.joinToString()),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            line.job?.takeIf { it.phase.active }?.let { job ->
                val fraction = job.phaseProgress
                if (fraction != null) {
                    LinearProgressIndicator(progress = { fraction.toFloat() }, modifier = Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                Text(
                    text = listOfNotNull(job.phaseLabel, job.phaseMessage).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                )
            }
            line.notes.drop(1).take(2).forEach {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (line.canInstall) Button(onClick = onInstall) { Text(stringResource(R.string.deps_install)) }
                if (line.canRetry) Button(onClick = onRetry) { Text(stringResource(R.string.installations_retry)) }
                if (line.canResume) Button(onClick = onResume) { Text(stringResource(R.string.installations_resume)) }
                if (line.canCancel) OutlinedButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) }
                TextButton(onClick = onDetails) { Text(stringResource(R.string.installations_details)) }
            }
        }
    }
}

@Composable
private fun DependencyStatusChip(line: DependencyLine) {
    val (container, content) = when (line.status) {
        DependencyStatus.INSTALLED -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
        DependencyStatus.IN_PROGRESS -> MaterialTheme.colorScheme.primary to MaterialTheme.colorScheme.onPrimary
        DependencyStatus.FAILED, DependencyStatus.VERIFY_FAILED, DependencyStatus.UNAVAILABLE ->
            MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
        else -> Color.Transparent to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        shape = RoundedCornerShape(50),
        color = container,
        border = if (container == Color.Transparent) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null,
    ) {
        Text(line.statusText, style = MaterialTheme.typography.labelMedium, color = content, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
    }
}

/** Packages with their dpkg versions, verification results, the last job and its apt output. */
@Composable
internal fun DependencyDetailsSheet(
    line: DependencyLine,
    onInstall: () -> Unit,
    onCancel: () -> Unit,
) {
    val context = LocalContext.current.applicationContext
    var log by remember(line.job?.id, line.job?.phase) { mutableStateOf<String?>(null) }
    LaunchedEffect(line.job?.id, line.job?.phase) {
        line.job?.let { job -> InstallationsController.jobLog(context, job.id) { log = AptDiagnostics.sanitize(it) } }
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp)
            .padding(bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(line.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(line.statusText, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        DepKeyValue(stringResource(R.string.deps_target), line.distroName)
        DepKeyValue(stringResource(R.string.installations_detail_arch), line.architecture)
        DepKeyValue(stringResource(R.string.deps_method), stringResource(R.string.deps_method_value))
        if (line.installedSizeBytes > 0) DepKeyValue(stringResource(R.string.installations_detail_size), Bytes.format(line.installedSizeBytes))
        line.record?.let { r ->
            if (r.addedPackages.isNotEmpty()) {
                DepKeyValue(stringResource(R.string.deps_added), stringResource(R.string.deps_added_value, r.addedPackages.size, Bytes.format(r.addedSizeBytes)))
            }
            DepKeyValue(stringResource(R.string.deps_verified_at), DateFormat.getDateTimeInstance().format(Date(r.verifiedAtMillis)))
        }
        // Older jobs persisted the command instead of the actual APT error. Recover it from
        // the existing job's output, before Retry replaces that job.
        if (line.job?.error?.contains("Exit code") == true) {
            remember(log) { AptDiagnostics.summary(log.orEmpty()) }?.let { DepText(it, error = true) }
        }
        line.notes.forEach { DepText(it) }

        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
        Text(stringResource(R.string.deps_packages), style = MaterialTheme.typography.titleSmall)
        line.packages.forEach { p ->
            Row(modifier = Modifier.fillMaxWidth()) {
                Text(p.name, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, modifier = Modifier.width(140.dp))
                Text(
                    text = p.installed?.let { "${it.version} (${it.architecture})" } ?: stringResource(R.string.deps_not_installed),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (p.installed == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
            }
            DepText(p.purpose)
        }

        line.record?.items?.takeIf { it.isNotEmpty() }?.let { items ->
            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
            Text(stringResource(R.string.deps_verification), style = MaterialTheme.typography.titleSmall)
            items.forEach { DepText("${if (it.ok) "✓" else "✗"} ${it.name}: ${it.detail}", error = !it.ok) }
        }

        line.job?.let { job ->
            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
            Text(stringResource(R.string.deps_last_job), style = MaterialTheme.typography.titleSmall)
            DepText(listOfNotNull(job.phaseLabel, job.packages.joinToString(" ").takeIf { it.isNotBlank() }).joinToString(" · "))
            job.error?.let { DepText(it, error = true) }
            val text = log
            if (!text.isNullOrBlank()) {
                Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
                    SelectionContainer {
                        Text(
                            text = text.takeLast(6000),
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(10.dp),
                        )
                    }
                }
            }
        }
        if (line.canCancel) OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.cancel)) }
        if (line.canInstall || line.canRetry) {
            Button(onClick = onInstall, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.deps_install)) }
        }
    }
}

/** Confirms an apt install before anything is downloaded. */
@Composable
internal fun DependencyInstallDialog(line: DependencyLine, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.deps_confirm_title, line.title, line.distroName)) },
        text = { Text(stringResource(R.string.deps_confirm_message, line.missing.ifEmpty { line.set.packageNames }.joinToString(), line.distroName)) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.deps_install)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

internal fun dependencyEnqueueMessage(result: EnqueueResult, line: DependencyLine): String = when (result) {
    is EnqueueResult.Enqueued -> "Installing ${line.title} in ${line.distroName}"
    is EnqueueResult.AlreadyRunning -> "${line.distroName} already has an install in progress"
    is EnqueueResult.AlreadyInstalled -> "${line.title} are already installed"
    is EnqueueResult.NotInstallable -> result.reason
}

@Composable
private fun DepKeyValue(key: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(key, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(120.dp))
        Text(value, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun DepText(text: String, error: Boolean = false) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
}
