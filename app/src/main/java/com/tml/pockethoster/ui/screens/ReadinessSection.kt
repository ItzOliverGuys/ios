package com.tml.pockethoster.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.tml.pockethoster.R
import com.tml.pockethoster.compat.CompatibilityData
import com.tml.pockethoster.compat.CompatibilityRepository
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.readiness.CheckStatus
import com.tml.pockethoster.readiness.ReadinessReport
import com.tml.pockethoster.readiness.ReadinessState
import com.tml.pockethoster.service.InstallationsController
import com.tml.pockethoster.service.ReadinessController
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The profile's readiness on this device (Ready / Needs installation / Needs attention /
 * Unsupported / Unverified) with the researched compatibility status shown next to it, the
 * checks behind it and when they ran. Re-evaluated whenever installs change; "Check now" runs
 * .NET inside the Linux environment again.
 */
@Composable
internal fun ReadinessSection(server: ServerConfig, onOpenInstallations: (() -> Unit)?) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val snapshot by InstallationsController.state.collectAsState()
    val compat by produceState<CompatibilityData?>(null, context) {
        value = withContext(Dispatchers.IO) { runCatching { CompatibilityRepository.load(context) }.getOrNull() }
    }
    var report by remember(server.id) { mutableStateOf<ReadinessReport?>(null) }
    var checking by remember { mutableStateOf(false) }
    var autoChecked by rememberSaveable(server.id) { mutableStateOf(false) }
    var expanded by rememberSaveable(server.id) { mutableStateOf(false) }
    var refresh by remember { mutableStateOf(0) }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { InstallationsController.manager(context) }
        InstallationsController.refresh(context)
    }
    LaunchedEffect(server, snapshot, compat, refresh) {
        if (!snapshot.loaded) return@LaunchedEffect
        report = withContext(Dispatchers.IO) { ReadinessController.evaluate(context, server, snapshot, compat) }
        // The first time everything is installed, run .NET once without waiting for a tap.
        val r = report
        if (!autoChecked && r != null && r.checks.any { it.id == "runtime-run" && it.status == CheckStatus.NOT_CHECKED }) {
            val can = withContext(Dispatchers.IO) { ReadinessController.canCheckRuntime(context, server, snapshot) }
            if (can) {
                autoChecked = true
                checking = true
                withContext(Dispatchers.IO) { runCatching { ReadinessController.checkRuntime(context, server, snapshot) } }
                checking = false
                refresh++
            }
        }
    }

    Surface(
        modifier = Modifier.fillMaxWidth().testTag("readiness"),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.readiness_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                report?.let { ReadinessChip(it.state) }
            }
            val r = report
            if (r == null) {
                Text(stringResource(R.string.readiness_loading), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                return@Column
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.readiness_compat),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                CompatStatusChip(r.compatStatus)
            }
            Text(r.explanation, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            ReadinessRow(stringResource(R.string.readiness_software), r.software)
            ReadinessRow(stringResource(R.string.readiness_distro), r.distro ?: stringResource(R.string.readiness_none))
            ReadinessRow(stringResource(R.string.readiness_cpu), r.cpuArchitecture)
            ReadinessRow(stringResource(R.string.readiness_runtime), listOfNotNull(r.requiredRuntime, r.detectedRuntime?.let { "detected $it" }).joinToString(" · "))
            if (r.requiredPackages.isNotEmpty()) {
                ReadinessRow(
                    stringResource(R.string.readiness_packages),
                    if (r.missingPackages.isEmpty()) {
                        stringResource(R.string.readiness_packages_all, r.requiredPackages.size)
                    } else {
                        stringResource(R.string.readiness_packages_missing, r.missingPackages.joinToString())
                    },
                )
            }
            r.nativeSummary?.let { ReadinessRow(stringResource(R.string.readiness_natives), it) }
            ReadinessRow(
                stringResource(R.string.readiness_last_verified),
                r.lastVerifiedAtMillis?.let { DateFormat.getDateTimeInstance().format(Date(it)) } ?: stringResource(R.string.readiness_never),
            )
            if (r.blockers.isNotEmpty()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                r.blockers.take(if (expanded) r.blockers.size else 3).forEach {
                    Text("• $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                }
            }
            if (expanded) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                r.checks.forEach { c ->
                    Text(
                        text = "${c.label} — ${c.status.label}",
                        style = MaterialTheme.typography.labelMedium,
                        color = when (c.status) {
                            CheckStatus.PASSED, CheckStatus.LIMITED -> MaterialTheme.colorScheme.primary
                            CheckStatus.FAILED, CheckStatus.UNSUPPORTED -> MaterialTheme.colorScheme.error
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                    Text(c.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { expanded = !expanded }) {
                    Text(stringResource(if (expanded) R.string.readiness_hide_checks else R.string.readiness_show_checks))
                }
                OutlinedButton(
                    onClick = {
                        checking = true
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                if (ReadinessController.canCheckRuntime(context, server, snapshot)) {
                                    runCatching { ReadinessController.checkRuntime(context, server, snapshot) }
                                }
                            }
                            checking = false
                            refresh++
                        }
                    },
                    enabled = !checking,
                ) {
                    if (checking) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text(stringResource(R.string.readiness_check_now))
                }
                if (onOpenInstallations != null && (r.state == ReadinessState.NEEDS_INSTALLATION || r.state == ReadinessState.NEEDS_ATTENTION)) {
                    TextButton(onClick = onOpenInstallations) { Text(stringResource(R.string.create_open_installations)) }
                }
            }
        }
    }
}

@Composable
private fun ReadinessRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        Spacer(modifier = Modifier.width(12.dp))
        Text(value, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1.8f))
    }
}

@Composable
internal fun ReadinessChip(state: ReadinessState) {
    val (container, content) = when (state) {
        ReadinessState.READY -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
        ReadinessState.UNVERIFIED -> Color.Transparent to MaterialTheme.colorScheme.tertiary
        ReadinessState.NEEDS_INSTALLATION -> Color.Transparent to MaterialTheme.colorScheme.onSurfaceVariant
        ReadinessState.NEEDS_ATTENTION, ReadinessState.UNSUPPORTED -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
    }
    Surface(
        shape = RoundedCornerShape(50),
        color = container,
        border = if (container == Color.Transparent) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null,
    ) {
        Text(state.label, style = MaterialTheme.typography.labelMedium, color = content, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
    }
}
