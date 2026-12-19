package com.tml.pockethoster.ui.components

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.tml.pockethoster.R
import com.tml.pockethoster.runtime.CoreClrDownloadOption
import com.tml.pockethoster.runtime.CoreClrInstallState
import com.tml.pockethoster.runtime.CoreClrSetupPolicy

/**
 * The "Install required components" dialog. While the runtime files are not detected it has no
 * way to close it: no Later button, no outside tap, and system Back closes the app instead of the
 * dialog. Once the files are detected it disappears on its own; a reinstall the user asked for
 * (runtime already present) can be closed.
 */
@Composable
fun CoreClrInstallDialog(
    option: CoreClrDownloadOption,
    state: CoreClrInstallState,
    runtimeFilesDetected: Boolean,
    onInstall: () -> Unit,
    onClose: () -> Unit,
) {
    val installing = state is CoreClrInstallState.Installing
    val dismissible = CoreClrSetupPolicy.canDismiss(runtimeFilesDetected, installing)
    val activity = LocalContext.current.findActivity()
    AlertDialog(
        onDismissRequest = { if (dismissible) onClose() },
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
        ),
        title = { Text(stringResource(R.string.coreclr_install_title)) },
        text = {
            // Back can't skip the install: it leaves the app instead (ignored mid-download so
            // the download isn't abandoned half-way).
            BackHandler(enabled = !installing) {
                if (dismissible) onClose() else activity?.finish()
            }
            Column {
                val size = CoreClrSetupPolicy.formatSize(option.downloadSizeBytes)
                Text(
                    text = if (size != null) {
                        stringResource(R.string.coreclr_install_body_sized, option.label, option.rid, size)
                    } else {
                        stringResource(R.string.coreclr_install_body_unknown, option.label, option.rid)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                when (state) {
                    is CoreClrInstallState.Installing -> {
                        Spacer(Modifier.height(16.dp))
                        LinearProgressIndicator(
                            progress = { state.progress },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = state.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    is CoreClrInstallState.Failed -> {
                        Spacer(Modifier.height(16.dp))
                        Text(
                            text = stringResource(R.string.coreclr_install_failed, state.message),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    else -> Unit
                }
            }
        },
        confirmButton = {
            Button(onClick = onInstall, enabled = !installing) {
                Text(
                    stringResource(
                        when {
                            installing -> R.string.coreclr_install_installing
                            state is CoreClrInstallState.Failed -> R.string.coreclr_install_retry
                            else -> R.string.coreclr_install_action
                        },
                    ),
                )
            }
        },
        dismissButton = {
            if (dismissible) {
                TextButton(onClick = onClose) { Text(stringResource(R.string.coreclr_install_close)) }
            }
        },
    )
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
