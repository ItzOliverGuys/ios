package com.tml.pockethoster.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.tml.pockethoster.R
import com.tml.pockethoster.service.ServerRunState
import kotlinx.coroutines.delay

/** Which run controls a server shows for its state. Pure, so it is unit-tested. */
data class RunControls(
    val showStart: Boolean,
    val showStopRestart: Boolean,
    val restartEnabled: Boolean,
    val stopEnabled: Boolean,
    val showForceStop: Boolean,
    /** A spinner with "Server starting up" / "Stopping…". */
    val showProgress: Boolean,
) {
    companion object {
        /** [isThisServer]: the running server is this one. Other servers always show Start. */
        fun of(state: ServerRunState, isThisServer: Boolean): RunControls {
            val s = if (isThisServer) state else ServerRunState.STOPPED
            return when (s) {
                ServerRunState.STOPPED, ServerRunState.ERROR -> RunControls(true, false, false, false, false, false)
                ServerRunState.STARTING -> RunControls(false, true, false, true, true, true)
                ServerRunState.RUNNING -> RunControls(false, true, true, true, false, false)
                ServerRunState.STOPPING -> RunControls(false, false, false, false, true, true)
            }
        }
    }
}

/** Danger red used for Force stop, kept readable on the dark theme. */
private val DangerRed = Color(0xFFE5484D)
private val DangerRedDark = Color(0xFF7A1F22)

/** Small red outlined "Force stop" pill. */
@Composable
fun ForceStopPill(onClick: () -> Unit, modifier: Modifier = Modifier) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.height(32.dp),
        shape = RoundedCornerShape(50),
        border = BorderStroke(1.dp, DangerRed),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = DangerRed),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 0.dp),
    ) {
        Text(stringResource(R.string.force_stop), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
    }
}

/** Spinner with the state's line, e.g. "Server starting up". */
@Composable
fun RunProgressLine(state: ServerRunState, modifier: Modifier = Modifier) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(8.dp))
        Text(
            text = stringResource(if (state == ServerRunState.STOPPING) R.string.server_stopping_line else R.string.server_starting_line),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Force stop confirmation: warning icon, title, close X and a full-width dark-red button that
 * counts down "Force stop in 3s" → 2s → 1s with a filling bar, and only then can be tapped.
 */
@Composable
fun ForceStopDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    var remaining by remember { mutableIntStateOf(COUNTDOWN_SECONDS) }
    var started by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        started = true
        while (remaining > 0) {
            delay(1_000)
            remaining--
        }
    }
    val fill by animateFloatAsState(
        targetValue = if (started) 1f else 0f,
        animationSpec = tween(durationMillis = COUNTDOWN_SECONDS * 1_000, easing = LinearEasing),
        label = "force-stop-countdown",
    )
    val ready = remaining == 0
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = DangerRed, modifier = Modifier.size(26.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = stringResource(R.string.force_stop_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.cancel))
                    }
                }
                Text(
                    text = stringResource(R.string.force_stop_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(DangerRedDark),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(fill)
                            .background(DangerRed.copy(alpha = 0.55f)),
                    )
                    Button(
                        onClick = onConfirm,
                        enabled = ready,
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (ready) DangerRed else Color.Transparent,
                            contentColor = Color.White,
                            disabledContainerColor = Color.Transparent,
                            disabledContentColor = Color.White.copy(alpha = 0.85f),
                        ),
                    ) {
                        Text(
                            text = if (ready) stringResource(R.string.force_stop) else stringResource(R.string.force_stop_in, remaining),
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Start, or Stop + Restart, or Force stop with progress, by state; used by Console and Server
 * details. Force stop opens [ForceStopDialog] first.
 */
@Composable
fun ServerRunButtons(
    state: ServerRunState,
    isThisServer: Boolean,
    startEnabled: Boolean,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onRestart: () -> Unit,
    onForceStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val controls = RunControls.of(state, isThisServer)
    var confirmForce by remember { mutableStateOf(false) }
    // The server finished stopping on its own: the confirmation no longer applies.
    LaunchedEffect(controls.showForceStop) { if (!controls.showForceStop) confirmForce = false }
    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (controls.showStart) {
            Button(onClick = onStart, enabled = startEnabled) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.action_start))
            }
        }
        if (controls.showStopRestart) {
            Button(
                onClick = onStop,
                enabled = controls.stopEnabled,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            ) {
                Icon(Icons.Filled.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.action_stop))
            }
            OutlinedButton(
                onClick = onRestart,
                enabled = controls.restartEnabled,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            ) {
                Icon(Icons.Filled.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.action_restart))
            }
        }
        if (controls.showForceStop) {
            ForceStopPill(onClick = { confirmForce = true })
        }
        if (controls.showProgress && !controls.showStopRestart) {
            RunProgressLine(state)
        }
    }
    if (confirmForce) {
        ForceStopDialog(
            onConfirm = {
                confirmForce = false
                onForceStop()
            },
            onDismiss = { confirmForce = false },
        )
    }
}

private const val COUNTDOWN_SECONDS = 3
