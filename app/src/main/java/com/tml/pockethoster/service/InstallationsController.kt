package com.tml.pockethoster.service

import android.content.Context
import android.os.Build
import android.system.Os
import com.tml.pockethoster.install.Catalog
import com.tml.pockethoster.install.CatalogEntry
import com.tml.pockethoster.install.CompatibilityChecker
import com.tml.pockethoster.install.ComponentCategory
import com.tml.pockethoster.install.ComponentId
import com.tml.pockethoster.install.DependencyRecord
import com.tml.pockethoster.install.DeviceInfo
import com.tml.pockethoster.install.EnqueueResult
import com.tml.pockethoster.install.FileSystemOps
import com.tml.pockethoster.install.InstallJob
import com.tml.pockethoster.install.InstallLayout
import com.tml.pockethoster.install.InstallationManager
import com.tml.pockethoster.install.InstalledComponent
import com.tml.pockethoster.install.JobPhase
import com.tml.pockethoster.install.UpdateThrottle
import com.tml.pockethoster.install.RemoteArtifact
import com.tml.pockethoster.install.RemoveResult
import com.tml.pockethoster.install.UrlConnectionHttpClient
import com.tml.pockethoster.linux.DependencySetId
import com.tml.pockethoster.linux.DependencySets
import com.tml.pockethoster.linux.DpkgDatabase
import com.tml.pockethoster.linux.GuestArch
import com.tml.pockethoster.linux.ProotAvailability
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
    /** The dpkg database of each installed distribution (read on the Android side). */
    val distroPackages: Map<ComponentId, DpkgDatabase> = emptyMap(),
    val dependencyRecords: List<DependencyRecord> = emptyList(),
    /** Whether apt can run in a distribution in this build on this device. */
    val packageInstall: ProotAvailability = ProotAvailability.Unavailable("Not checked yet"),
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
    private const val UI_UPDATE_INTERVAL_MILLIS = 200L

    @Volatile
    private var managerInstance: InstallationManager? = null
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "installations-io").apply { isDaemon = true } }
    private val _state = MutableStateFlow(InstallationsSnapshot())
    private val _catalog = MutableStateFlow(CatalogState())

    @Volatile
    private var appContext: Context? = null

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
                dependencyExecutor = ProotDependencyExecutor(context.applicationContext),
            )
            appContext = context.applicationContext
            // First use in this process: nothing can be running yet, so mid-flight jobs from a
            // previous process are marked paused and leftovers are cleaned.
            runCatching { manager.recover() }
            manager.addListener { job -> onJobUpdate(job) }
            managerInstance = manager
            refreshNow(manager)
            return manager
        }
    }

    /** Progress reaches the UI at most about 5 times a second per job; phase changes always. */
    private val uiThrottle = UpdateThrottle(UI_UPDATE_INTERVAL_MILLIS)
    private val lastPhases = HashMap<String, JobPhase>()

    private fun onJobUpdate(job: InstallJob) {
        val post = synchronized(uiThrottle) {
            val phaseChanged = lastPhases.put(job.id, job.phase) != job.phase
            if (!job.phase.active) {
                lastPhases.remove(job.id)
                uiThrottle.forget(job.id)
                true
            } else {
                uiThrottle.allow(job.id, System.nanoTime() / 1_000_000, force = phaseChanged)
            }
        }
        if (!post) return
        _state.update { s -> s.copy(jobs = replaceJob(s.jobs, job)) }
    }

    /** Replaces [job] where it is, so lists keep their order (rows never jump); appends a new one. */
    private fun replaceJob(jobs: List<InstallJob>, job: InstallJob): List<InstallJob> {
        val index = jobs.indexOfFirst { it.id == job.id }
        if (index < 0) return jobs + job
        if (jobs[index].updatedAtMillis > job.updatedAtMillis) return jobs
        return jobs.toMutableList().also { it[index] = job }
    }

    fun deviceInfo(context: Context): DeviceInfo =
        DeviceInfo(Build.SUPPORTED_ABIS.toList(), context.applicationContext.filesDir.usableSpace, LinuxTools.appAbi(context))

    /** Re-reads jobs and manifests from disk. */
    fun refresh(context: Context) {
        val manager = manager(context)
        io.execute { refreshNow(manager) }
    }

    private fun refreshNow(manager: InstallationManager) {
        runCatching {
            val installed = manager.installed()
            val packages = installed.filter { it.component.category == ComponentCategory.LINUX_DISTRIBUTION }
                .associate { it.component to DpkgDatabase.read(manager.layout.installDir(it.component, it.version)) }
            // Progress between saves lives only in memory: keep a newer in-memory copy over
            // the one read from disk, so a refresh never sets a bar back.
            val current = _state.value.jobs.associateBy { it.id }
            InstallationsSnapshot(
                jobs = manager.jobs().map { disk ->
                    current[disk.id]?.takeIf { it.updatedAtMillis > disk.updatedAtMillis } ?: disk
                },
                installed = installed,
                loaded = true,
                distroPackages = packages,
                dependencyRecords = manager.dependencyRecords.loadAll(),
                packageInstall = appContext?.let { LinuxTools.packageInstallAvailability(it) }
                    ?: ProotAvailability.Unavailable("Not checked yet"),
            )
        }.onSuccess { _state.value = it }
    }

    fun loadCatalog(force: Boolean = false) {
        val current = _catalog.value
        if (current.loading) return
        if (!force && current.entries != null) return
        val arch = appContext?.let { LinuxTools.targetArch(it) } ?: GuestArch.ARM64
        _catalog.value = current.copy(loading = true)
        io.execute {
            val entries = Catalog.fetchAll(UrlConnectionHttpClient(), Catalog.sourcesFor(arch))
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

    /**
     * Queues an apt install of the set's packages the distribution does not have yet. Runs in
     * InstallService like every other install, with the same notifications.
     */
    fun installDependencies(context: Context, distro: ComponentId, setId: DependencySetId, onResult: (EnqueueResult) -> Unit) {
        val manager = manager(context)
        io.execute {
            val set = DependencySets.get(distro, setId)
            val result = if (set == null) {
                EnqueueResult.NotInstallable("${setId.title} are not defined for ${distro.displayName}")
            } else {
                val db = DpkgDatabase.read(manager.layout.installDir(distro, ""))
                val availability = LinuxTools.availability(context, distro)
                if (availability is ProotAvailability.Unavailable) {
                    EnqueueResult.NotInstallable(availability.reason)
                } else {
                    manager.enqueueDependencies(distro, setId, DependencySets.missing(set, db))
                }
            }
            refreshNow(manager)
            if (result is EnqueueResult.Enqueued) InstallService.start(context)
            onResult(result)
        }
    }

    /** The apt/dpkg output of a dependency job, for its details. */
    fun jobLog(context: Context, jobId: String, onResult: (String) -> Unit) {
        val manager = manager(context)
        io.execute { onResult(manager.jobLog(jobId)) }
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
            val wasRunning = manager.isRunning(jobId)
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
