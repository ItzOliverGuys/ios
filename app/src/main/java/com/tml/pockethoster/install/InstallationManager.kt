package com.tml.pockethoster.install

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import com.tml.pockethoster.linux.CancelSignal
import com.tml.pockethoster.linux.DependencyCancelledException
import com.tml.pockethoster.linux.DependencyInstallException
import com.tml.pockethoster.linux.DependencyInstallResult
import com.tml.pockethoster.linux.DependencyInterruptedException
import com.tml.pockethoster.linux.DependencyPhase
import com.tml.pockethoster.linux.DependencyProgress
import com.tml.pockethoster.linux.DependencySetId
import com.tml.pockethoster.linux.DependencySets
import org.json.JSONObject

sealed class EnqueueResult {
    data class Enqueued(val job: InstallJob) : EnqueueResult()
    data class AlreadyRunning(val job: InstallJob) : EnqueueResult()
    data class AlreadyInstalled(val installed: InstalledComponent) : EnqueueResult()
    data class NotInstallable(val reason: String) : EnqueueResult()
}

/**
 * Runs the apt part of a dependency job inside the job's distribution. The app's implementation
 * uses PRoot ([com.tml.pockethoster.linux.AptDependencyInstaller]); tests use a fake, so no unit
 * test ever runs a real package manager.
 */
interface DependencyExecutor {
    fun execute(
        job: InstallJob,
        /** Cancel requested by the user; honoured only until dpkg starts changing files. */
        cancel: CancelSignal,
        /** Must stop now (Android's time limit); dpkg is repaired on the next run. */
        abort: CancelSignal,
        onProgress: (DependencyProgress) -> Unit,
        log: (String) -> Unit,
    ): DependencyInstallResult
}

sealed class RemoveResult {
    data object Removed : RemoveResult()
    data object NotInstalled : RemoveResult()
    data class Busy(val job: InstallJob) : RemoveResult()
    data class Failed(val reason: String) : RemoveResult()
}

/**
 * Owns install jobs and installed components. Jobs run one phase after another on the caller's
 * thread ([run]); the foreground service calls it from a worker thread. State is persisted after
 * every phase change so [recover] can pick a job up after the app was killed.
 *
 * A component counts as installed only when its manifest exists, and the manifest is written
 * atomically as the very last step after download, verification, extraction and the move into
 * place. Removal deletes only folders [InstallLayout.requireRemovable] accepts, which never
 * includes profiles/ or servers/.
 */
class InstallationManager(
    val layout: InstallLayout,
    private val http: HttpClient,
    fileSystemOps: FileSystemOps,
    private val clock: () -> Long = System::currentTimeMillis,
    downloader: Downloader? = null,
    private val dependencyExecutor: DependencyExecutor? = null,
) {
    private val jobs = JobStore(layout)
    private val manifests = ManifestStore(layout)
    val dependencyRecords = DependencyRecordStore(layout)
    private val downloader = downloader ?: Downloader(http, clock)
    private val extractor = ArchiveExtractor(fileSystemOps)
    private val listeners = CopyOnWriteArrayList<(InstallJob) -> Unit>()
    private val stopRequests = ConcurrentHashMap<String, StopRequest>()
    private val lock = Any()

    /** Jobs running now (several at once, see [claimNext]); guarded by [lock]. */
    private val running = LinkedHashSet<String>()

    /** One of the running jobs (the oldest claimed), or null when none runs. */
    val runningJobId: String?
        get() = synchronized(lock) { running.firstOrNull() }

    /** Every job running now. */
    val runningJobIds: Set<String>
        get() = synchronized(lock) { running.toSet() }

    fun isRunning(jobId: String): Boolean = synchronized(lock) { jobId in running }

    /**
     * Claims the oldest queued job that may run beside the ones already running: at most
     * [maxConcurrent] at once, and never two for the same component (for apt jobs the
     * component is the distribution, whose dpkg allows one job at a time). The caller then
     * runs it with [run]. Returns null when nothing may start now.
     */
    fun claimNext(maxConcurrent: Int = ParallelQueue.DEFAULT_MAX_CONCURRENT): InstallJob? = synchronized(lock) {
        val all = jobs.loadAll()
        val runningJobs = all.filter { it.id in running }
        val queued = all.filter { it.phase == JobPhase.QUEUED && it.id !in running }
        val next = ParallelQueue.startable(queued, runningJobs, maxConcurrent, ::conflictKey).firstOrNull()
            ?: return null
        running += next.id
        stopRequests.remove(next.id)
        next
    }

    /** Gives back a job claimed by [claimNext] that will not run after all (it stays queued). */
    fun releaseClaim(jobId: String) {
        synchronized(lock) { running.remove(jobId) }
    }

    /** True when a queued job is waiting that [claimNext] could start once a slot frees. */
    fun hasQueued(): Boolean = synchronized(lock) { jobs.loadAll().any { it.phase == JobPhase.QUEUED && it.id !in running } }

    private fun conflictKey(job: InstallJob): String = job.component.id

    fun addListener(listener: (InstallJob) -> Unit) {
        listeners += listener
    }

    fun removeListener(listener: (InstallJob) -> Unit) {
        listeners -= listener
    }

    fun jobs(): List<InstallJob> = jobs.loadAll()

    fun job(id: String): InstallJob? = jobs.load(id)

    /** Manifests whose folder still exists. */
    fun installed(): List<InstalledComponent> =
        manifests.loadAll().filter { File(layout.filesDir, it.relativePath).isDirectory }

    fun enqueue(artifact: RemoteArtifact, compatibility: Compatibility): EnqueueResult = synchronized(lock) {
        if (compatibility is Compatibility.Incompatible) return EnqueueResult.NotInstallable(compatibility.reason)
        artifact.notInstallableReason?.let { return EnqueueResult.NotInstallable(it) }
        val format = artifact.format ?: return EnqueueResult.NotInstallable("Unknown archive format")
        if (artifact.checksum == null && artifact.sizeBytes == null && format != ArchiveFormat.ZIP_ENTRIES) {
            return EnqueueResult.NotInstallable("Upstream publishes neither a checksum nor a size, so the download cannot be verified")
        }
        val all = jobs.loadAll()
        all.firstOrNull { it.component == artifact.component && !it.phase.finished }?.let {
            return EnqueueResult.AlreadyRunning(it)
        }
        installed().firstOrNull {
            it.component == artifact.component && it.version == artifact.version
        }?.let { return EnqueueResult.AlreadyInstalled(it) }
        // Only the latest finished job per component is kept, to show its outcome.
        all.filter { it.isArchive && it.component == artifact.component && it.phase.finished }.forEach { jobs.delete(it.id) }
        val now = clock()
        val job = InstallJob(
            id = UUID.randomUUID().toString(),
            notificationId = nextNotificationId(all),
            component = artifact.component,
            version = artifact.version,
            architecture = artifact.architecture,
            url = artifact.url,
            format = format,
            checksum = artifact.checksum,
            expectedSize = artifact.sizeBytes,
            phase = JobPhase.QUEUED,
            channel = artifact.channel,
            // Range requests are required for this format, so Pause is always possible.
            rangeSupported = if (format == ArchiveFormat.ZIP_ENTRIES) true else null,
            createdAtMillis = now,
            updatedAtMillis = now,
        )
        persist(job)
        EnqueueResult.Enqueued(job)
    }

    /**
     * Queues an apt install of [missingPackages] (the set's packages the dpkg database does not
     * list) inside [distro]. Refused while the distribution is not installed or another job
     * (an archive install or another dependency job) works on it, so apt never runs twice in one
     * distribution and never while its files are replaced.
     */
    fun enqueueDependencies(distro: ComponentId, setId: DependencySetId, missingPackages: List<String>): EnqueueResult = synchronized(lock) {
        val set = DependencySets.get(distro, setId) ?: return EnqueueResult.NotInstallable("${setId.title} are not defined for ${distro.displayName}")
        if (dependencyExecutor == null) return EnqueueResult.NotInstallable("Installing distribution packages is not available in this build")
        val distroInstall = installed().firstOrNull { it.component == distro }
            ?: return EnqueueResult.NotInstallable("Install ${distro.displayName} first")
        val all = jobs.loadAll()
        all.firstOrNull { it.component == distro && !it.phase.finished }?.let { return EnqueueResult.AlreadyRunning(it) }
        all.filter { it.isDependency && it.installKey == dependencyKey(distro, setId.id) && it.phase.finished }.forEach { jobs.delete(it.id) }
        val now = clock()
        val job = InstallJob(
            id = UUID.randomUUID().toString(),
            notificationId = nextNotificationId(all),
            component = distro,
            version = setId.id,
            architecture = distroInstall.architecture,
            url = "apt:${set.packageNames.joinToString(",")}",
            format = null,
            checksum = null,
            expectedSize = null,
            phase = JobPhase.QUEUED,
            createdAtMillis = now,
            updatedAtMillis = now,
            kind = JobKind.DEPENDENCY,
            dependencySet = setId.id,
            packages = missingPackages.ifEmpty { set.packageNames },
        )
        persist(job)
        EnqueueResult.Enqueued(job)
    }

    /** The last lines of a dependency job's apt/dpkg output. */
    fun jobLog(jobId: String, maxChars: Int = 16_000): String {
        val f = jobs.logFile(jobId)
        if (!f.isFile) return ""
        val text = runCatching { f.readText() }.getOrDefault("")
        return if (text.length > maxChars) "…\n" + text.takeLast(maxChars) else text
    }

    /** Next job the service should run, oldest first. */
    fun nextQueued(): InstallJob? = synchronized(lock) { jobs.loadAll().firstOrNull { it.phase == JobPhase.QUEUED && it.id !in running } }

    fun pause(jobId: String) = requestStop(jobId, StopRequest.PAUSE)

    /**
     * Marks every queued job paused with [reason] (Android refused the install service), so
     * none waits as "Queued" forever; Resume queues it again.
     */
    fun pauseQueued(reason: String) {
        synchronized(lock) {
            jobs.loadAll().filter { it.phase == JobPhase.QUEUED && it.id !in running }.forEach { job ->
                persist(job.copy(phase = JobPhase.PAUSED, pauseReason = reason, bytesPerSecond = 0, updatedAtMillis = clock()))
            }
        }
    }

    /** Asks the running job to stop (as a pause) because Android's time limit was reached. */
    fun timeout(jobId: String) = requestStop(jobId, StopRequest.TIMEOUT)

    fun cancel(jobId: String) {
        synchronized(lock) {
            if (jobId in running) {
                stopRequests[jobId] = StopRequest.CANCEL
                return
            }
            val job = jobs.load(jobId) ?: return
            if (job.phase.finished) return
            cleanTemporary(job.id, keepPart = false)
            persist(job.copy(phase = JobPhase.CANCELLED, bytesPerSecond = 0, updatedAtMillis = clock()))
        }
    }

    /** Puts a paused or failed job back in the queue; its .part file is resumed if possible. */
    fun resume(jobId: String): InstallJob? = synchronized(lock) {
        val job = jobs.load(jobId) ?: return null
        if (job.phase != JobPhase.PAUSED && job.phase != JobPhase.FAILED) return null
        if (jobs.loadAll().any { it.id != job.id && it.component == job.component && !it.phase.finished }) return null
        val queued = job.copy(phase = JobPhase.QUEUED, error = null, pauseReason = null, updatedAtMillis = clock())
        persist(queued)
        queued
    }

    /** Clears a finished job (its outcome was shown). */
    fun dismiss(jobId: String) {
        val job = jobs.load(jobId) ?: return
        if (job.phase.finished) jobs.delete(jobId)
    }

    private fun requestStop(jobId: String, request: StopRequest) {
        synchronized(lock) {
            if (jobId in running) {
                stopRequests[jobId] = request
                return
            }
            val job = jobs.load(jobId) ?: return
            if (job.phase == JobPhase.QUEUED) {
                persist(job.copy(phase = JobPhase.PAUSED, pauseReason = pauseReason(request), updatedAtMillis = clock()))
            }
        }
    }

    /**
     * Runs a queued job through download → verify → extract → install. Returns the final state.
     * Never throws for job failures; they end in [JobPhase.FAILED] with a message.
     */
    fun run(jobId: String): InstallJob {
        val start = synchronized(lock) {
            val job = jobs.load(jobId) ?: throw IOException("Unknown job")
            if (job.phase != JobPhase.QUEUED) {
                running.remove(jobId)
                return job
            }
            // Claimed already by claimNext(), or run directly (tests): claim it here then.
            if (jobId !in running) {
                val busy = jobs.loadAll().filter { it.id in running }
                if (busy.any { conflictKey(it) == conflictKey(job) }) {
                    throw IllegalStateException("Another job for ${job.component.displayName} is running")
                }
                running += jobId
                stopRequests.remove(jobId)
            }
            job
        }
        if (start.isDependency) return runDependency(start)
        if (start.format == ArchiveFormat.ZIP_ENTRIES) return runZipEntries(start)
        var job = start
        val control = JobControl { stopRequests[jobId] }
        try {
            job = update(job.copy(phase = JobPhase.DOWNLOADING, error = null, pauseReason = null), persist = true)
            val part = layout.partFile(job.id)
            var lastPersist = 0L
            val result = downloader.download(
                url = job.url,
                part = part,
                expectedSize = job.expectedSize,
                initial = DownloadState(job.totalBytes, job.etag, job.rangeSupported),
                control = control,
            ) { p ->
                val now = clock()
                val persistNow = now - lastPersist >= 1_000
                if (persistNow) lastPersist = now
                job = update(
                    job.copy(
                        downloadedBytes = p.downloadedBytes,
                        totalBytes = p.totalBytes ?: job.totalBytes,
                        bytesPerSecond = p.bytesPerSecond,
                        rangeSupported = p.rangeSupported,
                        etag = p.etag,
                    ),
                    persist = persistNow,
                )
            }
            job = update(job.copy(downloadedBytes = result.downloadedBytes, totalBytes = result.totalBytes, bytesPerSecond = 0), persist = true)

            job = update(job.copy(phase = JobPhase.VERIFYING, phaseProgress = 0.0), persist = true)
            verify(job, part, control)

            job = update(job.copy(phase = JobPhase.EXTRACTING, phaseProgress = 0.0), persist = true)
            val staging = layout.stagingDir(job.id)
            FileTreeOps.deleteRecursively(staging)
            val payload = File(staging, "payload")
            var lastExtractReport = -1.0
            val extraction = extractor.extract(part, requireNotNull(job.format) { "Archive job has no format" }, payload, control) { fraction ->
                if (fraction - lastExtractReport >= 0.01) {
                    lastExtractReport = fraction
                    job = update(job.copy(phaseProgress = fraction), persist = false)
                }
            }

            job = update(job.copy(phase = JobPhase.INSTALLING, phaseProgress = null), persist = true)
            control.throwIfStopped()
            installPayload(job, payload, extraction)
            cleanTemporary(job.id, keepPart = false)
            job = update(job.copy(phase = JobPhase.COMPLETED, phaseProgress = null, bytesPerSecond = 0), persist = true)
        } catch (e: JobStoppedException) {
            job = when (e.request) {
                StopRequest.CANCEL -> {
                    cleanTemporary(job.id, keepPart = false)
                    update(job.copy(phase = JobPhase.CANCELLED, bytesPerSecond = 0, phaseProgress = null), persist = true)
                }
                else -> {
                    cleanTemporary(job.id, keepPart = true)
                    update(
                        job.copy(
                            phase = JobPhase.PAUSED,
                            pauseReason = pauseReason(e.request),
                            downloadedBytes = partLength(job.id),
                            bytesPerSecond = 0,
                            phaseProgress = null,
                        ),
                        persist = true,
                    )
                }
            }
        } catch (e: Exception) {
            // A failed download keeps its partial file so a retry resumes it; anything that
            // failed after the download (bad checksum, bad archive) starts clean next time.
            val keepPart = job.phase == JobPhase.DOWNLOADING && e !is SizeMismatchException
            cleanTemporary(job.id, keepPart = keepPart)
            job = update(
                job.copy(
                    phase = JobPhase.FAILED,
                    error = describe(e, job.phase),
                    downloadedBytes = if (keepPart) partLength(job.id) else 0,
                    bytesPerSecond = 0,
                    phaseProgress = null,
                ),
                persist = true,
            )
        } finally {
            synchronized(lock) {
                running.remove(jobId)
                stopRequests.remove(jobId)
            }
        }
        return job
    }

    /**
     * Installs the selected files of a zip fetched by HTTP range (Terraria's server package):
     * DOWNLOADING counts the compressed bytes really received out of the selected entries' total,
     * each file is CRC-32 checked as it is written (VERIFYING is that check, done inline), then the
     * folder is moved into place like any other install. A paused or failed job starts the few
     * megabytes over on resume.
     */
    private fun runZipEntries(start: InstallJob): InstallJob {
        val jobId = start.id
        var job = start
        val control = JobControl { stopRequests[jobId] }
        try {
            job = update(job.copy(phase = JobPhase.DOWNLOADING, error = null, pauseReason = null, downloadedBytes = 0, phaseProgress = null), persist = true)
            val staging = layout.stagingDir(job.id)
            FileTreeOps.deleteRecursively(staging)
            val payload = File(staging, "payload")
            val meter = SpeedMeter()
            var lastPersist = 0L
            val source = HttpRangeSource(http, job.url)
            val files = TerrariaServerPackage.fetch(source, job.version, payload, control) { p ->
                val now = clock()
                val persistNow = now - lastPersist >= 1_000
                if (persistNow) lastPersist = now
                job = update(
                    job.copy(
                        downloadedBytes = p.bytesDone,
                        totalBytes = p.bytesTotal,
                        bytesPerSecond = meter.record(now, p.bytesDone),
                        phaseMessage = p.file,
                    ),
                    persist = persistNow,
                )
            }
            job = update(job.copy(phase = JobPhase.VERIFYING, bytesPerSecond = 0, phaseProgress = 1.0, phaseMessage = "CRC-32 checked: ${files.joinToString()}"), persist = true)
            control.throwIfStopped()
            job = update(job.copy(phase = JobPhase.INSTALLING, phaseProgress = null, phaseMessage = null), persist = true)
            installPayload(job, payload, ExtractionResult(files.size, 0, 0, 0, 0, 0, FileTreeOps.sizeOf(payload)))
            cleanTemporary(job.id, keepPart = false)
            job = update(job.copy(phase = JobPhase.COMPLETED, phaseProgress = null, phaseMessage = null, bytesPerSecond = 0), persist = true)
        } catch (e: JobStoppedException) {
            cleanTemporary(job.id, keepPart = false)
            job = if (e.request == StopRequest.CANCEL) {
                update(job.copy(phase = JobPhase.CANCELLED, bytesPerSecond = 0, phaseProgress = null, phaseMessage = null), persist = true)
            } else {
                update(
                    job.copy(phase = JobPhase.PAUSED, pauseReason = pauseReason(e.request), downloadedBytes = 0, bytesPerSecond = 0, phaseProgress = null, phaseMessage = null),
                    persist = true,
                )
            }
        } catch (e: Exception) {
            cleanTemporary(job.id, keepPart = false)
            job = update(
                job.copy(phase = JobPhase.FAILED, error = describe(e, job.phase), downloadedBytes = 0, bytesPerSecond = 0, phaseProgress = null, phaseMessage = null),
                persist = true,
            )
        } finally {
            synchronized(lock) {
                running.remove(jobId)
                stopRequests.remove(jobId)
            }
        }
        return job
    }

    private fun runDependency(start: InstallJob): InstallJob {
        val jobId = start.id
        var job = start
        val logFile = jobs.logFile(jobId)
        logFile.parentFile?.mkdirs()
        val logWriter = JobLogWriter(logFile)
        try {
            val executor = dependencyExecutor ?: throw DependencyInstallException("Installing distribution packages is not available in this build")
            job = update(job.copy(phase = JobPhase.PREPARING, error = null, pauseReason = null, phaseProgress = null, phaseMessage = null), persist = true)
            logWriter.line("== ${job.displayName}: ${job.packages.joinToString(" ")}")
            var lastPersist = 0L
            val result = executor.execute(
                job = job,
                cancel = CancelSignal { stopRequests[jobId] == StopRequest.CANCEL },
                abort = CancelSignal { stopRequests[jobId] == StopRequest.TIMEOUT || stopRequests[jobId] == StopRequest.PAUSE },
                onProgress = { p ->
                    val phase = when (p.phase) {
                        DependencyPhase.PREPARING -> JobPhase.PREPARING
                        DependencyPhase.UPDATING_INDEXES -> JobPhase.UPDATING_INDEXES
                        DependencyPhase.DOWNLOADING -> JobPhase.DOWNLOADING
                        DependencyPhase.REPAIRING, DependencyPhase.INSTALLING -> JobPhase.INSTALLING
                        DependencyPhase.VERIFYING -> JobPhase.VERIFYING
                    }
                    val now = clock()
                    val persistNow = phase != job.phase || now - lastPersist >= 1_000
                    if (persistNow) lastPersist = now
                    job = update(
                        job.copy(phase = phase, phaseProgress = p.fraction, phaseMessage = p.message ?: if (p.phase == DependencyPhase.REPAIRING) p.phase.label else job.phaseMessage.takeIf { phase == job.phase }),
                        persist = persistNow,
                    )
                },
                log = { logWriter.line(it) },
            )
            val record = DependencyRecord.from(job.component, job.dependencySet.orEmpty(), DependencySets.get(job.component, DependencySetId.fromId(job.dependencySet)!!)?.packageNames ?: job.packages, result)
            dependencyRecords.save(record)
            logWriter.line("== Verified: " + result.verification.items.joinToString("; ") { "${if (it.ok) "OK" else "FAIL"} ${it.name}: ${it.detail}" })
            job = update(job.copy(phase = JobPhase.COMPLETED, phaseProgress = null, phaseMessage = null), persist = true)
        } catch (e: DependencyCancelledException) {
            logWriter.line("== Cancelled before any package was changed")
            job = update(job.copy(phase = JobPhase.CANCELLED, phaseProgress = null, phaseMessage = null), persist = true)
        } catch (e: DependencyInterruptedException) {
            logWriter.line("== Interrupted: ${e.message}")
            job = update(
                job.copy(
                    phase = JobPhase.PAUSED,
                    pauseReason = "Interrupted (${e.message}). Resume repairs any half-installed package with dpkg --configure -a.",
                    phaseProgress = null,
                    phaseMessage = null,
                ),
                persist = true,
            )
        } catch (e: Exception) {
            val output = (e as? DependencyInstallException)?.output.orEmpty()
            if (output.isNotBlank()) logWriter.line(output)
            logWriter.line("== Failed: ${e.message ?: e.javaClass.simpleName}")
            job = update(
                job.copy(phase = JobPhase.FAILED, error = describe(e, job.phase), phaseProgress = null, phaseMessage = null),
                persist = true,
            )
        } finally {
            logWriter.close()
            synchronized(lock) {
                running.remove(jobId)
                stopRequests.remove(jobId)
            }
        }
        return job
    }

    private fun verify(job: InstallJob, part: File, control: JobControl) {
        val checksum = job.checksum
        if (checksum != null) {
            var last = -1.0
            Checksums.verify(part, checksum, control) { f ->
                if (f - last >= 0.02) {
                    last = f
                    update(job.copy(phaseProgress = f), persist = false)
                }
            }
        } else {
            val expected = job.expectedSize ?: throw IOException("Nothing to verify the download against")
            if (part.length() != expected) throw ChecksumMismatchException("Size mismatch: expected $expected bytes, got ${part.length()}")
        }
    }

    private fun installPayload(job: InstallJob, payload: File, extraction: ExtractionResult) {
        val target = layout.installDir(job.component, job.version)
        val replaced = layout.replacedDir(job.component, job.version, job.id)
        target.parentFile?.mkdirs()
        val requiredDotnet = if (job.component == ComponentId.TMODLOADER_SERVER) readRequiredDotnet(payload) else null
        val size = FileTreeOps.sizeOf(payload)
        FileTreeOps.deleteRecursively(replaced)
        if (target.exists()) {
            layout.requireRemovable(target)
            Files.move(target.toPath(), replaced.toPath(), StandardCopyOption.ATOMIC_MOVE)
        }
        try {
            Files.move(payload.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } catch (e: IOException) {
            if (replaced.exists() && !target.exists()) Files.move(replaced.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
            throw e
        }
        // For a single-version component this overwrites the previous version's manifest.
        manifests.save(
            InstalledComponent(
                component = job.component,
                version = job.version,
                architecture = job.architecture,
                relativePath = layout.relativeInstallPath(job.component, job.version),
                sizeBytes = size,
                installedAtMillis = clock(),
                sourceUrl = job.url,
                checksum = job.checksum,
                checksumVerified = job.checksum != null,
                requiredDotnet = requiredDotnet,
                channel = job.channel,
                skippedSpecialFiles = extraction.skippedSpecial,
                hardlinksCopied = extraction.hardlinksCopied,
            ),
        )
        FileTreeOps.deleteRecursively(replaced)
        if (job.component.category == ComponentCategory.LINUX_DISTRIBUTION) dependencyRecords.deleteForDistro(job.component)
    }

    /** Reads the framework version tModLoader declares, e.g. "8.0.0", or null if absent. */
    private fun readRequiredDotnet(payload: File): String? {
        val config = File(payload, "tModLoader.runtimeconfig.json")
        if (!config.isFile) return null
        return runCatching { parseRuntimeConfig(config.readText()) }.getOrNull()
    }

    fun remove(installKey: String): RemoveResult = synchronized(lock) {
        val installed = manifests.load(installKey) ?: return RemoveResult.NotInstalled
        jobs.loadAll().firstOrNull { it.component == installed.component && it.phase.active && (!installed.component.versioned || it.version == installed.version) }
            ?.let { return RemoveResult.Busy(it) }
        val dir = File(layout.filesDir, installed.relativePath)
        val safe = try {
            layout.requireRemovable(dir)
        } catch (e: IOException) {
            return RemoveResult.Failed(e.message ?: "Refused")
        }
        if (layout.installDir(installed.component, installed.version).canonicalFile != safe) {
            return RemoveResult.Failed("Manifest path does not match the install folder")
        }
        if (!manifests.delete(installKey)) return RemoveResult.Failed("Could not update the install record")
        if (installed.component.category == ComponentCategory.LINUX_DISTRIBUTION) dependencyRecords.deleteForDistro(installed.component)
        if (!FileTreeOps.deleteRecursively(safe)) return RemoveResult.Failed("Some files could not be deleted")
        RemoveResult.Removed
    }

    /**
     * Called once at app start before any job runs. Jobs that were mid-flight are marked paused
     * (their .part files stay, so resuming continues the download), extraction staging is
     * removed, an interrupted replace is rolled back to the previous install, and orphaned
     * temporary files with no job are deleted.
     */
    fun recover(): List<InstallJob> = synchronized(lock) {
        val all = jobs.loadAll()
        val recovered = all.map { job ->
            if (!job.phase.active || job.id in running) return@map job
            if (job.isDependency) {
                // apt/dpkg died with the app; the next run repairs with dpkg --configure -a.
                return@map persist(
                    job.copy(
                        phase = JobPhase.PAUSED,
                        pauseReason = "Interrupted when the app was closed. Resume repairs any half-installed package with dpkg --configure -a.",
                        phaseProgress = null,
                        phaseMessage = null,
                        updatedAtMillis = clock(),
                    ),
                )
            }
            val replaced = layout.replacedDir(job.component, job.version, job.id)
            if (replaced.exists()) {
                val target = layout.installDir(job.component, job.version)
                if (manifests.load(job.installKey)?.version != job.version) {
                    // The new version never got its manifest: put the previous install back.
                    if (target.exists()) FileTreeOps.deleteRecursively(target)
                    Files.move(replaced.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
                } else {
                    FileTreeOps.deleteRecursively(replaced)
                }
            }
            val manifest = manifests.load(job.installKey)
            if (job.phase == JobPhase.INSTALLING && manifest != null && manifest.version == job.version) {
                cleanTemporary(job.id, keepPart = false)
                return@map persist(job.copy(phase = JobPhase.COMPLETED, bytesPerSecond = 0, updatedAtMillis = clock()))
            }
            cleanTemporary(job.id, keepPart = true)
            persist(
                job.copy(
                    phase = JobPhase.PAUSED,
                    pauseReason = "Interrupted when the app was closed",
                    downloadedBytes = partLength(job.id),
                    bytesPerSecond = 0,
                    phaseProgress = null,
                    updatedAtMillis = clock(),
                ),
            )
        }
        val liveIds = recovered.filter { !it.phase.finished }.map { InstallLayout.safeSegment(it.id) }.toSet()
        layout.temporaryDir.listFiles()?.forEach { f ->
            val id = f.name.substringBefore(".part").substringBefore(".stage")
            val orphan = id !in liveIds || (f.name.endsWith(".stage") && id !in running)
            if (orphan) FileTreeOps.deleteRecursively(f)
        }
        recovered
    }

    fun partLength(jobId: String): Long = layout.partFile(jobId).let { if (it.isFile) it.length() else 0 }

    private fun cleanTemporary(jobId: String, keepPart: Boolean) {
        FileTreeOps.deleteRecursively(layout.stagingDir(jobId))
        if (!keepPart) layout.partFile(jobId).delete()
    }

    private fun update(job: InstallJob, persist: Boolean): InstallJob {
        val updated = job.copy(updatedAtMillis = clock())
        if (persist) jobs.save(updated)
        listeners.forEach { runCatching { it(updated) } }
        return updated
    }

    private fun persist(job: InstallJob): InstallJob = update(job, persist = true)

    private fun nextNotificationId(all: List<InstallJob>): Int =
        (all.maxOfOrNull { it.notificationId } ?: NOTIFICATION_ID_BASE) + 1

    private fun pauseReason(request: StopRequest): String = when (request) {
        StopRequest.TIMEOUT -> "Android's daily time limit for background downloads was reached"
        else -> "Paused"
    }

    private fun describe(e: Exception, phase: JobPhase): String {
        val what = when (phase) {
            JobPhase.DOWNLOADING -> "Download failed"
            JobPhase.VERIFYING -> "Verification failed"
            JobPhase.EXTRACTING -> "Extraction failed"
            JobPhase.INSTALLING -> "Install failed"
            JobPhase.PREPARING -> "Preparing the Linux environment failed"
            JobPhase.UPDATING_INDEXES -> "Updating package indexes failed"
            else -> "Failed"
        }
        return "$what: ${e.message ?: e.javaClass.simpleName}"
    }

    /** Appends lines to a job's log file, keeping it under [MAX_LOG_BYTES]. */
    private class JobLogWriter(private val file: File) {
        private val writer = runCatching { java.io.BufferedWriter(java.io.FileWriter(file, true)) }.getOrNull()
        private var written = if (file.isFile) file.length() else 0L

        @Synchronized
        fun line(text: String) {
            val w = writer ?: return
            if (written > MAX_LOG_BYTES) return
            runCatching {
                w.write(text)
                w.write("\n")
                written += text.length + 1
                if (written > MAX_LOG_BYTES) w.write("[log truncated]\n")
                w.flush()
            }
        }

        fun close() {
            runCatching { writer?.close() }
        }
    }

    companion object {
        const val NOTIFICATION_ID_BASE = 4100
        const val MAX_LOG_BYTES = 1024L * 1024

        fun parseRuntimeConfig(json: String): String? {
            val options = JSONObject(json).optJSONObject("runtimeOptions") ?: return null
            options.optJSONObject("framework")?.let { fw ->
                if (fw.optString("name") == "Microsoft.NETCore.App") return fw.optString("version").ifBlank { null }
            }
            val frameworks = options.optJSONArray("frameworks") ?: return null
            for (i in 0 until frameworks.length()) {
                val fw = frameworks.getJSONObject(i)
                if (fw.optString("name") == "Microsoft.NETCore.App") return fw.optString("version").ifBlank { null }
            }
            return null
        }
    }
}
