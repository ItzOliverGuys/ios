package com.tml.pockethoster.service

import android.content.Context
import android.os.Build
import android.system.Os
import com.tml.pockethoster.install.Catalog
import com.tml.pockethoster.install.CatalogEntry
import com.tml.pockethoster.install.CompatibilityChecker
import com.tml.pockethoster.install.DeviceInfo
import com.tml.pockethoster.install.EnqueueResult
import com.tml.pockethoster.install.FileSystemOps
import com.tml.pockethoster.install.InstallJob
import com.tml.pockethoster.install.InstallLayout
import com.tml.pockethoster.install.InstallationManager
import com.tml.pockethoster.install.InstalledComponent
import com.tml.pockethoster.install.RemoteArtifact
import com.tml.pockethoster.install.RemoveResult
import com.tml.pockethoster.install.UrlConnectionHttpClient
import java.io.File
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** android.system.Os calls; never follow links. */
object AndroidFileSystemOps : FileSystemOps {
    override fun symlink(target: String, link: File) = Os.symlink(target, link.path)

    override fun hardlink(existing: File, link: File) = Os.link(existing.path, link.path)

    override fun chmod(file: File, mode: Int) = Os.chmod(file.path, mode)

    override fun modeOf(file: File): Int = Os.lstat(file.path).st_mode and 0x1FF
}

data class InstallationsSnapshot(
    val jobs: List<InstallJob> = emptyList(),
    val installed: List<InstalledComponent> = emptyList(),
    /** False until jobs and manifests have been read from disk at least once. */
    val loaded: Boolean = false,
)

data class CatalogState(
    val loading: Boolean = false,
    val entries: List<CatalogEntry>? = null,
    val fetchedAtMillis: Long? = null,
)

/**
 * Process-wide entry point shared by the Installations screen, the foreground service and the
 * notification action receiver, so they all act on one [InstallationManager].
 */
object InstallationsController {
    @Volatile
    private var managerInstance: InstallationManager? = null
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "installations-io").apply { isDaemon = true } }
    private val _state = MutableStateFlow(InstallationsSnapshot())
    private val _catalog = MutableStateFlow(CatalogState())

    val state: StateFlow<InstallationsSnapshot> = _state.asStateFlow()
    val catalog: StateFlow<CatalogState> = _catalog.asStateFlow()

    fun manager(context: Context): InstallationManager {
        managerInstance?.let { return it }
        synchronized(this) {
            managerInstance?.let { return it }
            val manager = InstallationManager(
                InstallLayout(context.applicationContext.filesDir),
                UrlConnectionHttpClient(),
                AndroidFileSystemOps,
            )
            // First use in this process: nothing can be running yet, so mid-flight jobs from a
            // previous process are marked paused and leftovers are cleaned.
            runCatching { manager.recover() }
            manager.addListener { job -> _state.update { s -> s.copy(jobs = s.jobs.filterNot { it.id == job.id } + job) } }
            managerInstance = manager
            refreshNow(manager)
            return manager
        }
    }

    fun deviceInfo(context: Context): DeviceInfo =
        DeviceInfo(Build.SUPPORTED_ABIS.toList(), context.applicationContext.filesDir.usableSpace)

    /** Re-reads jobs and manifests from disk. */
    fun refresh(context: Context) {
        val manager = manager(context)
        io.execute { refreshNow(manager) }
    }

    private fun refreshNow(manager: InstallationManager) {
        runCatching { InstallationsSnapshot(manager.jobs(), manager.installed(), loaded = true) }.onSuccess { _state.value = it }
    }

    fun loadCatalog(force: Boolean = false) {
        val current = _catalog.value
        if (current.loading) return
        if (!force && current.entries != null) return
        _catalog.value = current.copy(loading = true)
        io.execute {
            val entries = Catalog.fetchAll(UrlConnectionHttpClient())
            _catalog.value = CatalogState(loading = false, entries = entries, fetchedAtMillis = System.currentTimeMillis())
        }
    }

    fun install(context: Context, artifact: RemoteArtifact, onResult: (EnqueueResult) -> Unit) {
        val manager = manager(context)
        val device = deviceInfo(context)
        io.execute {
            val result = manager.enqueue(artifact, CompatibilityChecker.evaluate(artifact, device))
            refreshNow(manager)
            if (result is EnqueueResult.Enqueued) InstallService.start(context)
            onResult(result)
        }
    }

    fun resume(context: Context, jobId: String) {
        val manager = manager(context)
        io.execute {
            if (manager.resume(jobId) != null) InstallService.start(context)
            refreshNow(manager)
        }
    }

    fun pause(context: Context, jobId: String) {
        val manager = manager(context)
        io.execute {
            manager.pause(jobId)
            refreshNow(manager)
        }
    }

    fun cancel(context: Context, jobId: String) {
        val manager = manager(context)
        io.execute {
            val wasRunning = manager.runningJobId == jobId
            manager.cancel(jobId)
            if (!wasRunning) manager.job(jobId)?.let { InstallNotifications.show(context, it) }
            refreshNow(manager)
        }
    }

    fun dismiss(context: Context, jobId: String) {
        val manager = manager(context)
        io.execute {
            manager.dismiss(jobId)
            refreshNow(manager)
        }
    }

    fun remove(context: Context, installKey: String, onResult: (RemoveResult) -> Unit) {
        val manager = manager(context)
        io.execute {
            val result = manager.remove(installKey)
            refreshNow(manager)
            onResult(result)
        }
    }
}
