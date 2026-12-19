package com.tml.pockethoster.runtime

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface CoreClrInstallState {
    data object Idle : CoreClrInstallState
    data class Installing(val progress: Float, val message: String) : CoreClrInstallState
    data class Failed(val message: String) : CoreClrInstallState
    data class Installed(val version: String) : CoreClrInstallState
}

/**
 * Runs the pinned Android CoreCLR download for the launch-time "Install required components"
 * dialog. It lives for the whole app process, so rotating the screen or recreating the activity
 * neither cancels the download nor starts a second one.
 */
object CoreClrAutoInstaller {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<CoreClrInstallState>(CoreClrInstallState.Idle)
    val state: StateFlow<CoreClrInstallState> = _state.asStateFlow()
    private var job: Job? = null

    val isInstalling: Boolean get() = _state.value is CoreClrInstallState.Installing

    /** Starts the install for [abi] unless one is already running. */
    @Synchronized
    fun install(context: Context, abi: String) {
        if (job?.isActive == true) return
        val appContext = context.applicationContext
        val manager = CoreClrRuntimeManager(appContext)
        val option = manager.pinnedOption(abi)
        _state.value = CoreClrInstallState.Installing(0f, "Starting download of ${option.label}…")
        job = scope.launch {
            _state.value = runCatching {
                manager.downloadAndInstall(option) { progress, message ->
                    _state.value = CoreClrInstallState.Installing(progress.coerceIn(0f, 1f), message)
                }
            }.fold(
                onSuccess = { CoreClrInstallState.Installed(option.version) },
                onFailure = { error ->
                    CoreClrInstallState.Failed(error.message ?: error.javaClass.simpleName)
                },
            )
        }
    }

    /** Clears a finished or failed result so the dialog starts fresh next time. */
    fun reset() {
        if (!isInstalling) _state.value = CoreClrInstallState.Idle
    }
}
