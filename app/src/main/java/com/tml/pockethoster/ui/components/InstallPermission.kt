package com.tml.pockethoster.ui.components

import android.Manifest
import android.content.Context
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.tml.pockethoster.install.NotificationPermissionPolicy
import com.tml.pockethoster.service.InstallNotifications

/**
 * Starts installs the same way everywhere (Installations, the Create wizard): on Android 13+ the
 * notification permission is requested once per app run, before the first install, and the
 * install starts whatever the answer. A denied permission only hides the notifications; the
 * install still runs in InstallService and stays visible in Profile → Installations.
 */
class InstallStarter internal constructor(
    private val context: Context,
    private val request: (() -> Unit) -> Unit,
) {
    val notificationsAllowed: Boolean get() = InstallNotifications.canPost(context)

    fun start(action: () -> Unit) {
        if (NotificationPermissionPolicy.shouldRequest(Build.VERSION.SDK_INT, notificationsAllowed, NotificationPermissionPolicy.askedThisRun)) {
            NotificationPermissionPolicy.askedThisRun = true
            request(action)
        } else {
            action()
        }
    }
}

@Composable
fun rememberInstallStarter(onPermissionResult: (Boolean) -> Unit = {}): InstallStarter {
    val context = LocalContext.current.applicationContext
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        onPermissionResult(granted)
        pending?.invoke()
        pending = null
    }
    return remember(context, launcher) {
        InstallStarter(context) { action ->
            pending = action
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}
