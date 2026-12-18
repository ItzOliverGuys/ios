package com.tml.pockethoster.install

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import org.json.JSONObject

sealed class EnqueueResult {
    data class Enqueued(val job: InstallJob) : EnqueueResult()
    data class AlreadyRunning(val job: InstallJob) : EnqueueResult()
    data class AlreadyInstalled(val installed: InstalledComponent) : EnqueueResult()
    data class NotInstallable(val reason: String) : EnqueueResult()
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
) {
    private val jobs = JobStore(layout)
    private val manifests = ManifestStore(layout)
    private val downloader = downloader ?: Downloader(http, clock)
    private val extractor = ArchiveExtractor(fileSystemOps)
    private val listeners = CopyOnWriteArrayList<(InstallJob) -> Unit>()
    private val stopRequests = ConcurrentHashMap<String, StopRequest>()
    private val lock = Any()

    @Volatile
    var runningJobId: String? = null
        private set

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
        if (artifact.checksum == null && artifact.sizeBytes == null) {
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
        all.filter { it.component == artifact.component && it.phase.finished }.forEach { jobs.delete(it.id) }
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
            createdAtMillis = now,
            updatedAtMillis = now,
        )
        persist(job)
        EnqueueResult.Enqueued(job)
    }

    /** Next job the service should run, oldest first. */
    fun nextQueued(): InstallJob? = jobs.loadAll().firstOrNull { it.phase == JobPhase.QUEUED }

    fun pause(jobId: String) = requestStop(jobId, StopRequest.PAUSE)

    /** Asks the running job to stop (as a pause) because Android's time limit was reached. */
    fun timeout(jobId: String) = requestStop(jobId, StopRequest.TIMEOUT)

    fun cancel(jobId: String) {
        synchronized(lock) {
            if (runningJobId == jobId) {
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
            if (runningJobId == jobId) {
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
            if (job.phase != JobPhase.QUEUED) return job
            if (runningJobId != null) throw IllegalStateException("Another job is running")
            runningJobId = jobId
            stopRequests.remove(jobId)
            job
        }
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
            val extraction = extractor.extract(part, job.format, payload, control) { fraction ->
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
                runningJobId = null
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
            if (!job.phase.active || runningJobId == job.id) return@map job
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
            val orphan = id !in liveIds || (f.name.endsWith(".stage") && id != runningJobId)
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
            else -> "Failed"
        }
        return "$what: ${e.message ?: e.javaClass.simpleName}"
    }

    companion object {
        const val NOTIFICATION_ID_BASE = 4100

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
