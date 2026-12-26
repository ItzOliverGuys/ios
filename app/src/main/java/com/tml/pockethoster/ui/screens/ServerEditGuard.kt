package com.tml.pockethoster.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

/** Use the same policy for the system gesture, toolbar and Cancel. Keep the handler registered
 * during writes so a parent handler can't close the entire server. */
@Composable
internal fun guardedServerExit(dirty: Boolean, saving: Boolean, onExit: () -> Unit): () -> Unit {
    var confirm by rememberSaveable { mutableStateOf(false) }
    val leave: () -> Unit = {
        if (!saving) {
            if (dirty) confirm = true else onExit()
        }
    }
    BackHandler(onBack = leave)
    if (confirm && !saving) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Discard changes?") },
        text = { Text("Your changes to this server have not been saved.") },
        confirmButton = { TextButton(onClick = { confirm = false; onExit() }) { Text("Discard") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Keep editing") } },
    )
    return leave
}
