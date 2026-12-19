package com.tml.pockethoster.ui.components

import android.Manifest
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.tml.pockethoster.R
import com.tml.pockethoster.service.BackgroundAccessPolicy
import com.tml.pockethoster.service.BackgroundAccessState
import com.tml.pockethoster.service.InstallNotifications

/** Reads background access from the system, and opens the screens that change it. */
object BackgroundAccess {
    fun read(context: Context): BackgroundAccessState {
        val power = context.getSystemService(PowerManager::class.java)
        return BackgroundAccessState(
            sdkInt = Build.VERSION.SDK_INT,
            notificationsGranted = InstallNotifications.canPost(context),
            batteryExempt = power?.isIgnoringBatteryOptimizations(context.packageName) == true,
            xiaomiFamily = BackgroundAccessPolicy.isXiaomiFamily(Build.MANUFACTURER, Build.BRAND),
        )
    }

    private fun tryStart(context: Context, intent: Intent): Boolean = runCatching {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    }.getOrDefault(false)

    private fun appDetails(context: Context) = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.fromParts("package", context.packageName, null),
    )

    /** Android's "Let app always run in background?" request; falls back to the settings list. */
    @SuppressLint("BatteryLife")
    fun requestBatteryExemption(context: Context) {
        val request = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
        if (!tryStart(context, request) && !tryStart(context, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))) {
            tryStart(context, appDetails(context))
        }
    }

    fun openNotificationSettings(context: Context) {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        if (!tryStart(context, intent)) tryStart(context, appDetails(context))
    }

    /** MIUI / HyperOS Autostart list; the app's details page when it is not there. */
    fun openAutostartSettings(context: Context) {
        val miui = Intent().setComponent(
            ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
        )
        if (!tryStart(context, miui)) tryStart(context, appDetails(context))
    }
}

/** Background access, read off the main thread and refreshed when returning to the foreground. */
@Composable
fun rememberBackgroundAccessState(): BackgroundAccessState {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var state by remember {
        mutableStateOf(
            BackgroundAccessState(
                sdkInt = Build.VERSION.SDK_INT,
                notificationsGranted = true,
                batteryExempt = true,
                xiaomiFamily = BackgroundAccessPolicy.isXiaomiFamily(Build.MANUFACTURER, Build.BRAND),
            ),
        )
    }
    LaunchedEffect(context) {
        state = withContext(Dispatchers.IO) { BackgroundAccess.read(context) }
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                scope.launch {
                    state = withContext(Dispatchers.IO) { BackgroundAccess.read(context) }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    return state
}

/** Launch-time explainer before Android's battery optimization request. */
@Composable
fun BatteryExplainerDialog(onAllow: () -> Unit, onNotNow: () -> Unit) {
    AlertDialog(
        onDismissRequest = onNotNow,
        icon = { Icon(Icons.Outlined.BatteryChargingFull, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        title = { Text(stringResource(R.string.bg_dialog_title)) },
        text = { Text(stringResource(R.string.bg_dialog_body)) },
        confirmButton = { Button(onClick = onAllow) { Text(stringResource(R.string.bg_allow)) } },
        dismissButton = { TextButton(onClick = onNotNow) { Text(stringResource(R.string.bg_not_now)) } },
    )
}

/** Profile → "Background access": battery, notifications and (Xiaomi) Autostart, each with a fix. */
@Composable
fun BackgroundAccessCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val state = rememberBackgroundAccessState()
    val notificationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        // Denied twice, Android no longer shows the dialog: open the app's notification settings.
        if (!granted) BackgroundAccess.openNotificationSettings(context)
    }
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = stringResource(R.string.bg_card_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = stringResource(
                    if (BackgroundAccessPolicy.allGranted(state)) R.string.bg_card_all_set else R.string.bg_card_needs_fix,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            AccessRow(
                ok = state.batteryExempt,
                label = stringResource(R.string.bg_battery_label),
                status = stringResource(if (state.batteryExempt) R.string.bg_battery_ok else R.string.bg_battery_restricted),
                fixLabel = stringResource(R.string.bg_fix),
                onFix = { BackgroundAccess.requestBatteryExemption(context) },
            )
            if (state.sdkInt >= 33) {
                AccessRow(
                    ok = state.notificationsGranted,
                    label = stringResource(R.string.bg_notifications_label),
                    status = stringResource(if (state.notificationsGranted) R.string.bg_notifications_ok else R.string.bg_notifications_off),
                    fixLabel = stringResource(R.string.bg_fix),
                    onFix = { notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
                )
            }
            if (state.xiaomiFamily) {
                Text(
                    text = stringResource(R.string.bg_autostart_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(onClick = { BackgroundAccess.openAutostartSettings(context) }) {
                    Text(stringResource(R.string.bg_autostart_open))
                }
            }
        }
    }
}

@Composable
private fun AccessRow(ok: Boolean, label: String, status: String, fixLabel: String, onFix: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = if (ok) Icons.Outlined.CheckCircle else Icons.Outlined.ErrorOutline,
            contentDescription = null,
            tint = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            modifier = Modifier.size(20.dp),
        )
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (!ok) {
            Button(onClick = onFix) { Text(fixLabel) }
        }
    }
}
