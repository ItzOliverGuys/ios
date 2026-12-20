package com.tml.pockethoster.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.rememberScrollState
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
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.tml.pockethoster.ui.res.*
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

/**
 * The compact Start · Stop · Restart · Force stop row of the Console and Server details: all four
 * are always shown, enabled by state. Pure, so it is unit-tested. (Home cards use [RunControls].)
 */
data class RunRowControls(
    /** Only when stopped or errored. */
    val startEnabled: Boolean,
    /** Only while running. */
    val restartEnabled: Boolean,
    /** While starting, running or stopping; opens the 3-second confirmation first. */
    val forceStopEnabled: Boolean,
    /** A spinner with "Server starting up" / "Stopping…" under the row. */
    val showProgress: Boolean,
    /** Graceful stop (saves the world, then exits): only while running. */
    val stopEnabled: Boolean = false,
) {
    companion object {
        /** [isThisServer]: the running server is this one. Another server's state never applies. */
        fun of(state: ServerRunState, isThisServer: Boolean): RunRowControls {
            val s = if (isThisServer) state else ServerRunState.STOPPED
            return when (s) {
                ServerRunState.STOPPED, ServerRunState.ERROR -> RunRowControls(true, false, false, false)
                ServerRunState.STARTING -> RunRowControls(false, false, true, true)
                ServerRunState.RUNNING -> RunRowControls(false, true, true, false, stopEnabled = true)
                ServerRunState.STOPPING -> RunRowControls(false, false, true, true)
            }
        }
    }
}

/** Danger red used for Force stop, kept readable on the dark theme. */
private val DangerRed = Color(0xFFE5484D)
private val DangerRedDark = Color(0xFF7A1F22)

/** Small red outlined "Force stop" pill. */
@Composable
fun ForceStopPill(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(32.dp),
        shape = RoundedCornerShape(50),
        border = BorderStroke(1.dp, if (enabled) DangerRed else DangerRed.copy(alpha = 0.38f)),
        colors = ButtonDefaults.outlinedButtonColors(
            contentColor = DangerRed,
            disabledContentColor = DangerRed.copy(alpha = 0.38f),
        ),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 0.dp),
    ) {
        Text(stringResource(Res.string.force_stop), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
    }
}

/** Spinner with the state's line, e.g. "Server starting up". */
@Composable
fun RunProgressLine(state: ServerRunState, modifier: Modifier = Modifier) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(8.dp))
        Text(
            text = stringResource(if (state == ServerRunState.STOPPING) Res.string.server_stopping_line else Res.string.server_starting_line),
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
                        text = stringResource(Res.string.force_stop_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Outlined.Close, contentDescription = stringResource(Res.string.cancel))
                    }
                }
                Text(
                    text = stringResource(Res.string.force_stop_body),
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
                            text = if (ready) stringResource(Res.string.force_stop) else stringResource(Res.string.force_stop_in, remaining),
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Compact Start · Stop · Restart · Force stop row, used by Console and Server details. All four
 * show at once and are enabled by [RunRowControls]; Force stop opens [ForceStopDialog] first.
 * [startEnabled] additionally blocks Start (e.g. another server is running).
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
    /** False where the platform cannot kill the server (iOS: it runs inside the app's process). */
    forceStopAvailable: Boolean = true,
) {
    val controls = RunRowControls.of(state, isThisServer)
    var confirmForce by remember { mutableStateOf(false) }
    // The server finished stopping on its own: the confirmation no longer applies.
    LaunchedEffect(controls.forceStopEnabled) { if (!controls.forceStopEnabled) confirmForce = false }
    val compact = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(
                onClick = onStart,
                enabled = controls.startEnabled && startEnabled,
                modifier = Modifier.height(36.dp),
                contentPadding = compact,
            ) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(Res.string.action_start), style = MaterialTheme.typography.labelLarge)
            }
            OutlinedButton(
                onClick = onStop,
                enabled = controls.stopEnabled,
                modifier = Modifier.height(36.dp),
                contentPadding = compact,
            ) {
                Icon(Icons.Filled.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(Res.string.action_stop), style = MaterialTheme.typography.labelLarge)
            }
            OutlinedButton(
                onClick = onRestart,
                enabled = controls.restartEnabled,
                modifier = Modifier.height(36.dp),
                contentPadding = compact,
            ) {
                Icon(Icons.Filled.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(Res.string.action_restart), style = MaterialTheme.typography.labelLarge)
            }
            ForceStopPill(
                onClick = { confirmForce = true },
                enabled = controls.forceStopEnabled && forceStopAvailable,
                modifier = Modifier.height(36.dp),
            )
        }
        if (controls.showProgress) {
            RunProgressLine(if (isThisServer) state else ServerRunState.STOPPED)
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
