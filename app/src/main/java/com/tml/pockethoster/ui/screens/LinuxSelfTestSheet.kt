package com.tml.pockethoster.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.tml.pockethoster.R
import com.tml.pockethoster.install.ComponentId
import com.tml.pockethoster.linux.LinuxSelfTest
import com.tml.pockethoster.linux.SelfTestCheck
import com.tml.pockethoster.linux.SelfTestStatus
import com.tml.pockethoster.service.LinuxSelfTestController
import com.tml.pockethoster.service.SelfTestState
import kotlinx.coroutines.delay

/**
 * Bottom-sheet content of the Linux environment self-test for one installed distribution: asks
 * whether the network check may use data, runs the checks, then lists each result with its
 * elapsed time and offers the full log to copy or share.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LinuxSelfTestSheet(distro: ComponentId) {
    val context = LocalContext.current
    val states by LinuxSelfTestController.states.collectAsState()
    val state = states[distro] ?: SelfTestState.Idle
    var includeNetwork by rememberSaveable(distro) { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = stringResource(R.string.selftest_title, distro.displayName),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
        )
        when (state) {
            SelfTestState.Idle, is SelfTestState.Refused -> {
                Text(
                    text = stringResource(R.string.selftest_intro),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = includeNetwork, onCheckedChange = { includeNetwork = it })
                    Text(
                        text = stringResource(R.string.selftest_network),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                }
                (state as? SelfTestState.Refused)?.let {
                    Text(it.reason, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                }
                Button(onClick = { LinuxSelfTestController.start(context, distro, includeNetwork) }) {
                    Text(stringResource(R.string.selftest_run))
                }
            }
            is SelfTestState.Running -> {
                var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
                LaunchedEffect(state.startedAtMillis) {
                    while (true) {
                        now = System.currentTimeMillis()
                        delay(250)
                    }
                }
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(
                    text = stringResource(
                        R.string.selftest_running,
                        state.current ?: "…",
                        LinuxSelfTest.formatDuration((now - state.startedAtMillis).coerceAtLeast(0)),
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                )
                state.checks.forEach { CheckRow(it) }
                OutlinedButton(onClick = { LinuxSelfTestController.cancel(distro) }) { Text(stringResource(R.string.cancel)) }
            }
            is SelfTestState.Done -> {
                val report = state.report
                val log = remember(report) { report.toLog() }
                Text(
                    text = (if (report.ok) "PASS" else "FAIL") + " · " + report.summary(),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (report.ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                )
                report.checks.forEach { CheckRow(it) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { copyLog(context, log) }) { Text(stringResource(R.string.selftest_copy)) }
                    OutlinedButton(onClick = { shareLog(context, distro, log) }) { Text(stringResource(R.string.selftest_share)) }
                    TextButton(onClick = { LinuxSelfTestController.reset(distro) }) { Text(stringResource(R.string.selftest_again)) }
                }
            }
        }
    }
}

@Composable
private fun CheckRow(check: SelfTestCheck) {
    val (container, content) = when (check.status) {
        SelfTestStatus.PASS -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
        SelfTestStatus.FAIL -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
        SelfTestStatus.SKIP -> Color.Transparent to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Surface(
            shape = RoundedCornerShape(50),
            color = container,
            border = if (container == Color.Transparent) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null,
        ) {
            Text(
                text = check.status.name,
                style = MaterialTheme.typography.labelMedium,
                color = content,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = check.title + " · " + LinuxSelfTest.formatDuration(check.durationMillis),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
            check.command?.let {
                Text(
                    text = "$ $it",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                )
            }
            Text(
                text = check.detail + (check.exitCode?.let { " (exit $it)" } ?: ""),
                style = MaterialTheme.typography.bodySmall,
                color = if (check.status == SelfTestStatus.FAIL) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun copyLog(context: Context, log: String) {
    context.getSystemService(ClipboardManager::class.java)
        ?.setPrimaryClip(ClipData.newPlainText("Linux self-test log", log))
}

private fun shareLog(context: Context, distro: ComponentId, log: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, "tML Pocket Hoster self-test: ${distro.displayName}")
        putExtra(Intent.EXTRA_TEXT, log)
    }
    val chooser = Intent.createChooser(send, null)
    if (context !is android.app.Activity) chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    context.startActivity(chooser)
}
