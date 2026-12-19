package com.tml.pockethoster.install

import java.io.File
import java.util.Properties

enum class JobPhase(val label: String, val active: Boolean, val finished: Boolean) {
    QUEUED("Queued", true, false),
    /** Dependency jobs: preparing the Linux environment for apt. */
    PREPARING("Preparing", true, false),
    /** Dependency jobs: apt-get update. */
    UPDATING_INDEXES("Updating indexes", true, false),
    DOWNLOADING("Downloading", true, false),
    VERIFYING("Verifying", true, false),
    EXTRACTING("Extracting", true, false),
    INSTALLING("Installing", true, false),
    PAUSED("Paused", false, false),
    COMPLETED("Installed", false, true),
    FAILED("Failed", false, true),
    CANCELLED("Cancelled", false, true),
}

/** What a job installs: a downloaded archive, or distribution packages via apt. */
enum class JobKind { ARCHIVE, DEPENDENCY }

/**
 * Persisted state of one install. Saved after every phase change and periodically while
 * downloading, so a restarted app finds it and can resume the `.part` file.
 */
data class InstallJob(
    val id: String,
    val notificationId: Int,
    val component: ComponentId,
    val version: String,
    val architecture: String,
    val url: String,
    /** Null for dependency jobs, which download through apt inside the distribution. */
    val format: ArchiveFormat?,
    val checksum: Checksum?,
    val expectedSize: Long?,
    val phase: JobPhase,
    val downloadedBytes: Long = 0,
    val totalBytes: Long? = expectedSize,
    /** True once the server answered a ranged request with 206, false if it ignored it. */
    val rangeSupported: Boolean? = null,
    val etag: String? = null,
    val bytesPerSecond: Long = 0,
    /** Progress of the current non-download phase, 0..1, or null if unknown. */
    val phaseProgress: Double? = null,
    val error: String? = null,
    /** Why a job is paused: by the user, or interrupted (app closed, time limit, network). */
    val pauseReason: String? = null,
    val channel: String? = null,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
    val kind: JobKind = JobKind.ARCHIVE,
    /** Dependency jobs: the dependency set id (e.g. "dotnet8-deps"); [component] is the distro. */
    val dependencySet: String? = null,
    /** Dependency jobs: the packages that were missing when the job was queued. */
    val packages: List<String> = emptyList(),
    /** The current step in words, e.g. an apt output line; shown under the progress bar. */
    val phaseMessage: String? = null,
) {
    val installKey: String
        get() = if (kind == JobKind.DEPENDENCY) dependencyKey(component, dependencySet.orEmpty()) else installKey(component, version)

    val isArchive: Boolean get() = kind == JobKind.ARCHIVE
    val isDependency: Boolean get() = kind == JobKind.DEPENDENCY

    /** "Debian 13 (trixie) 13.8" or ".NET 8 dependencies (Debian 13 (trixie))". */
    val displayName: String
        get() = if (isDependency) {
            "${dependencyTitle(dependencySet)} (${component.displayName})"
        } else {
            "${component.displayName} $version"
        }

    /** The phase in words; dependency downloads are package downloads. */
    val phaseLabel: String
        get() = if (isDependency && phase == JobPhase.DOWNLOADING) "Downloading packages" else phase.label

    val downloadFraction: Double?
        get() {
            val total = totalBytes ?: return null
            if (total <= 0) return null
            return (downloadedBytes.toDouble() / total).coerceIn(0.0, 1.0)
        }

    fun toProperties(): Properties = Properties().apply {
        setProperty("id", id)
        setProperty("notificationId", notificationId.toString())
        setProperty("component", component.id)
        setProperty("version", version)
        setProperty("architecture", architecture)
        setProperty("url", url)
        format?.let { setProperty("format", it.name) }
        checksum?.let {
            setProperty("checksumAlgorithm", it.algorithm.name)
            setProperty("checksum", it.hex)
        }
        expectedSize?.let { setProperty("expectedSize", it.toString()) }
        setProperty("phase", phase.name)
        setProperty("downloadedBytes", downloadedBytes.toString())
        totalBytes?.let { setProperty("totalBytes", it.toString()) }
        rangeSupported?.let { setProperty("rangeSupported", it.toString()) }
        etag?.let { setProperty("etag", it) }
        error?.let { setProperty("error", it) }
        pauseReason?.let { setProperty("pauseReason", it) }
        channel?.let { setProperty("channel", it) }
        setProperty("createdAt", createdAtMillis.toString())
        setProperty("updatedAt", updatedAtMillis.toString())
        setProperty("kind", kind.name)
        dependencySet?.let { setProperty("dependencySet", it) }
        if (packages.isNotEmpty()) setProperty("packages", packages.joinToString(" "))
        phaseMessage?.let { setProperty("phaseMessage", it) }
    }

    companion object {
        fun fromProperties(p: Properties): InstallJob? = runCatching {
            val algorithm = p.getProperty("checksumAlgorithm")?.let { ChecksumAlgorithm.valueOf(it) }
            InstallJob(
                id = p.getProperty("id")!!,
                notificationId = p.getProperty("notificationId")!!.toInt(),
                component = ComponentId.fromId(p.getProperty("component"))!!,
                version = p.getProperty("version")!!,
                architecture = p.getProperty("architecture") ?: "arm64",
                url = p.getProperty("url")!!,
                format = p.getProperty("format")?.let { ArchiveFormat.valueOf(it) },
                checksum = algorithm?.let { Checksum.parse(it, p.getProperty("checksum")!!) },
                expectedSize = p.getProperty("expectedSize")?.toLong(),
                phase = JobPhase.valueOf(p.getProperty("phase")!!),
                downloadedBytes = p.getProperty("downloadedBytes")?.toLong() ?: 0,
                totalBytes = p.getProperty("totalBytes")?.toLong(),
                rangeSupported = p.getProperty("rangeSupported")?.toBooleanStrictOrNull(),
                etag = p.getProperty("etag"),
                error = p.getProperty("error"),
                pauseReason = p.getProperty("pauseReason"),
                channel = p.getProperty("channel"),
                createdAtMillis = p.getProperty("createdAt")!!.toLong(),
                updatedAtMillis = p.getProperty("updatedAt")!!.toLong(),
                kind = p.getProperty("kind")?.let { JobKind.valueOf(it) } ?: JobKind.ARCHIVE,
                dependencySet = p.getProperty("dependencySet"),
                packages = p.getProperty("packages")?.split(' ')?.filter { it.isNotBlank() }.orEmpty(),
                phaseMessage = p.getProperty("phaseMessage"),
            ).takeIf { it.kind == JobKind.DEPENDENCY || it.format != null }
        }.getOrNull()
    }
}

/** One properties file per job in `installations/jobs/`, written atomically. */
class JobStore(private val layout: InstallLayout) {
    fun save(job: InstallJob) {
        PropertiesFiles.writeAtomically(file(job.id), job.toProperties())
    }

    fun load(id: String): InstallJob? = PropertiesFiles.read(file(id))?.let { InstallJob.fromProperties(it) }

    fun loadAll(): List<InstallJob> =
        layout.jobsDir.listFiles { f -> f.isFile && f.name.endsWith(".properties") }
            ?.mapNotNull { f -> PropertiesFiles.read(f)?.let { InstallJob.fromProperties(it) } }
            ?.sortedBy { it.createdAtMillis }
            ?: emptyList()

    fun delete(id: String) {
        file(id).delete()
        logFile(id).delete()
    }

    /** Command output of a dependency job (apt/dpkg), shown in its details. */
    fun logFile(id: String) = File(layout.jobsDir, "${InstallLayout.safeSegment(id)}.log")

    private fun file(id: String) = File(layout.jobsDir, "${InstallLayout.safeSegment(id)}.properties")
}

fun dependencyKey(distro: ComponentId, setId: String): String = "deps:${distro.id}@$setId"

/** Title of a dependency set id as stored in jobs (see linux.DependencySetId). */
fun dependencyTitle(setId: String?): String =
    com.tml.pockethoster.linux.DependencySetId.fromId(setId)?.title ?: (setId ?: "Packages")

/** Install manifests: their presence is what "installed" means. */
class ManifestStore(private val layout: InstallLayout) {
    fun save(installed: InstalledComponent) {
        val p = Properties().apply {
            setProperty("component", installed.component.id)
            setProperty("version", installed.version)
            setProperty("architecture", installed.architecture)
            setProperty("relativePath", installed.relativePath)
            setProperty("sizeBytes", installed.sizeBytes.toString())
            setProperty("installedAt", installed.installedAtMillis.toString())
            setProperty("sourceUrl", installed.sourceUrl)
            installed.checksum?.let {
                setProperty("checksumAlgorithm", it.algorithm.name)
                setProperty("checksum", it.hex)
            }
            setProperty("checksumVerified", installed.checksumVerified.toString())
            installed.requiredDotnet?.let { setProperty("requiredDotnet", it) }
            installed.channel?.let { setProperty("channel", it) }
            setProperty("skippedSpecialFiles", installed.skippedSpecialFiles.toString())
            setProperty("hardlinksCopied", installed.hardlinksCopied.toString())
        }
        PropertiesFiles.writeAtomically(layout.manifestFile(installed.installKey), p)
    }

    fun load(installKey: String): InstalledComponent? = PropertiesFiles.read(layout.manifestFile(installKey))?.let(::parse)

    fun loadAll(): List<InstalledComponent> =
        layout.manifestsDir.listFiles { f -> f.isFile && f.name.endsWith(".properties") }
            ?.mapNotNull { PropertiesFiles.read(it)?.let(::parse) }
            ?: emptyList()

    fun delete(installKey: String): Boolean {
        val f = layout.manifestFile(installKey)
        return !f.exists() || f.delete()
    }

    private fun parse(p: Properties): InstalledComponent? = runCatching {
        val algorithm = p.getProperty("checksumAlgorithm")?.let { ChecksumAlgorithm.valueOf(it) }
        InstalledComponent(
            component = ComponentId.fromId(p.getProperty("component"))!!,
            version = p.getProperty("version")!!,
            architecture = p.getProperty("architecture") ?: "arm64",
            relativePath = p.getProperty("relativePath")!!,
            sizeBytes = p.getProperty("sizeBytes")!!.toLong(),
            installedAtMillis = p.getProperty("installedAt")!!.toLong(),
            sourceUrl = p.getProperty("sourceUrl")!!,
            checksum = algorithm?.let { Checksum.parse(it, p.getProperty("checksum")!!) },
            checksumVerified = p.getProperty("checksumVerified").toBoolean(),
            requiredDotnet = p.getProperty("requiredDotnet"),
            channel = p.getProperty("channel"),
            skippedSpecialFiles = p.getProperty("skippedSpecialFiles")?.toIntOrNull() ?: 0,
            hardlinksCopied = p.getProperty("hardlinksCopied")?.toIntOrNull() ?: 0,
        )
    }.getOrNull()
}
