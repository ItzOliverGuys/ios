package com.tml.pockethoster.install

import com.tml.pockethoster.linux.DependencySet
import com.tml.pockethoster.linux.DependencySets
import com.tml.pockethoster.linux.DpkgDatabase
import com.tml.pockethoster.linux.DpkgPackage
import com.tml.pockethoster.linux.GuestArch
import com.tml.pockethoster.linux.ProotAvailability

enum class DependencyStatus(val label: String) {
    INSTALLED("Installed"),
    VERIFY_FAILED("Needs attention"),
    PARTIAL("Some packages missing"),
    NOT_INSTALLED("Not installed"),
    IN_PROGRESS("Installing"),
    PAUSED("Interrupted"),
    FAILED("Install failed"),
    UNAVAILABLE("Not available"),
}

/** A package of a dependency set as the distribution's dpkg database lists it. */
data class PackageState(val name: String, val purpose: String, val installed: DpkgPackage?)

/**
 * One dependency entry on the Installations screen: a dependency set inside one installed
 * distribution, with each package's installed version and architecture (from dpkg), the job that
 * installs it, the last verification and the measured size.
 */
data class DependencyLine(
    val key: String,
    val set: DependencySet,
    val packages: List<PackageState>,
    val missing: List<String>,
    val record: DependencyRecord?,
    val job: InstallJob?,
    val status: DependencyStatus,
    val statusText: String,
    val canInstall: Boolean,
    val canRetry: Boolean,
    /** Cancel is safe only before dpkg starts changing files. */
    val canCancel: Boolean,
    val canResume: Boolean,
    val notes: List<String>,
    /** The distribution's dpkg architecture these packages must have (arm64 or armhf). */
    val expectedArch: GuestArch = GuestArch.ARM64,
) {
    /** Shown as the line's architecture, e.g. "arm64" or "armhf". */
    val architecture: String get() = expectedArch.dpkgArch

    val title: String get() = set.id.title
    val distroName: String get() = set.distro.displayName

    /** Installed-Size dpkg records for the set's own packages. */
    val installedSizeBytes: Long get() = packages.sumOf { (it.installed?.installedSizeKib ?: 0) * 1024 }

    /** The version line shown on the card, e.g. "libicu76 76.1-4 · arm64". */
    val versionText: String?
        get() = packages.firstOrNull { it.name.startsWith("libicu") || it.name == "mono-runtime" }?.installed?.let { "${it.name} ${it.version}" }
}

object DependencyOverview {
    fun build(
        installed: List<InstalledComponent>,
        distroPackages: Map<ComponentId, DpkgDatabase>,
        records: List<DependencyRecord>,
        jobs: List<InstallJob>,
        packageInstall: ProotAvailability,
        /** True while a vanilla Terraria server exists (or is being created). */
        hasVanillaServer: Boolean = true,
    ): List<DependencyLine> {
        val distros = installed.filter { it.component.category == ComponentCategory.LINUX_DISTRIBUTION }.map { it.component }.distinct()
        return distros.flatMap { distro ->
            val db = distroPackages[distro] ?: DpkgDatabase.EMPTY
            val arch = installed.firstOrNull { it.component == distro }?.architecture?.let(GuestArch::forDpkgArch)
            DependencySets.forDistro(distro)
                .filter { set -> showSet(set, hasVanillaServer, db, jobs) }
                .map { set -> line(set, db, records, jobs, packageInstall, arch) }
        }
    }

    /**
     * Mono is only for vanilla Terraria: its line shows while a Terraria server exists, or when
     * some of its packages are installed or a job for it exists (so it can still be seen and
     * retried). Every other set always shows.
     */
    fun showSet(set: DependencySet, hasVanillaServer: Boolean, db: DpkgDatabase, jobs: List<InstallJob>): Boolean {
        if (set.id != com.tml.pockethoster.linux.DependencySetId.MONO || hasVanillaServer) return true
        if (set.packageNames.any { db.isInstalled(it) }) return true
        return jobs.any { it.isDependency && it.component == set.distro && it.dependencySet == set.id.id }
    }

    fun line(
        set: DependencySet,
        db: DpkgDatabase,
        records: List<DependencyRecord>,
        jobs: List<InstallJob>,
        packageInstall: ProotAvailability,
        /** The distribution's architecture; null reads it from dpkg's own package, else arm64. */
        arch: GuestArch? = null,
    ): DependencyLine {
        val expectedArch = arch ?: inferArch(db)
        val packages = set.packages.map { PackageState(it.name, it.purpose, db.get(it.name)?.takeIf { p -> p.installed }) }
        val missing = packages.filter { it.installed == null }.map { it.name }
        val record = records.firstOrNull { it.distro == set.distro && it.setId == set.id.id }
        val job = jobs.filter { it.isDependency && it.component == set.distro && it.dependencySet == set.id.id }
            .maxByOrNull { it.updatedAtMillis }
        val active = job?.phase?.active == true
        val available = packageInstall is ProotAvailability.Available
        val wrongArch = packages.mapNotNull { it.installed }.filter { it.architecture != expectedArch.dpkgArch && it.architecture != "all" }
        val status = when {
            active -> DependencyStatus.IN_PROGRESS
            job?.phase == JobPhase.PAUSED -> DependencyStatus.PAUSED
            job?.phase == JobPhase.FAILED -> DependencyStatus.FAILED
            missing.isEmpty() && (wrongArch.isNotEmpty() || record?.verified == false) -> DependencyStatus.VERIFY_FAILED
            missing.isEmpty() -> DependencyStatus.INSTALLED
            !available -> DependencyStatus.UNAVAILABLE
            missing.size < packages.size -> DependencyStatus.PARTIAL
            else -> DependencyStatus.NOT_INSTALLED
        }
        val statusText = when (status) {
            DependencyStatus.IN_PROGRESS -> job!!.phaseLabel + (job.phaseProgress?.let { " · ${(it * 100).toInt()}%" } ?: "")
            DependencyStatus.PARTIAL -> "${missing.size} of ${packages.size} missing"
            else -> status.label
        }
        val notes = mutableListOf<String>()
        notes += set.note
        if (!available) (packageInstall as? ProotAvailability.Unavailable)?.let { notes += it.reason }
        if (wrongArch.isNotEmpty()) notes += "Wrong architecture: " + wrongArch.joinToString { "${it.name} (${it.architecture})" }
        record?.items?.filter { !it.ok }?.forEach { notes += "Verification: ${it.name}: ${it.detail}" }
        if (job?.phase == JobPhase.FAILED) job.error?.let { notes += it }
        if (job?.phase == JobPhase.PAUSED) job.pauseReason?.let { notes += it }
        val idle = !active && job?.phase != JobPhase.PAUSED
        return DependencyLine(
            key = set.key,
            set = set,
            packages = packages,
            missing = missing,
            record = record,
            job = job,
            status = status,
            statusText = statusText,
            canInstall = idle && available && missing.isNotEmpty() && job?.phase != JobPhase.FAILED,

            canRetry = idle && available && status in setOf(DependencyStatus.FAILED, DependencyStatus.VERIFY_FAILED),
            canCancel = active && job!!.phase in setOf(JobPhase.QUEUED, JobPhase.PREPARING, JobPhase.UPDATING_INDEXES, JobPhase.DOWNLOADING),
            canResume = job?.phase == JobPhase.PAUSED && available,
            notes = notes,
            expectedArch = expectedArch,
        )
    }

    /** The rootfs's native architecture as dpkg (or libc6) records it; arm64 when unknown. */
    fun inferArch(db: DpkgDatabase): GuestArch =
        listOf("dpkg", "libc6", "base-files").firstNotNullOfOrNull { name ->
            db.get(name)?.architecture?.let(GuestArch::forDpkgArch)
        } ?: GuestArch.ARM64
}
