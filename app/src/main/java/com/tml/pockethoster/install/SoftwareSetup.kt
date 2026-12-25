package com.tml.pockethoster.install

import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.linux.DpkgDatabase
import com.tml.pockethoster.linux.ProotAvailability

/** One thing a server software needs, as the Create wizard's install status shows it. */
data class SoftwareSetupItem(
    val title: String,
    val status: LinuxSetupStatus,
    /** 0..1, read from the item's running job (0 while queued or waiting); 1 once installed. */
    val fraction: Double,
    /** The running job's phase, e.g. "Downloading"; null when nothing runs for this item. */
    val phase: String?,
    /** Why it failed, paused or is unavailable. */
    val problem: String?,
) {
    val installed: Boolean get() = status == LinuxSetupStatus.INSTALLED
}

/** Everything one server software needs, with the overall progress across the items. */
data class SoftwareSetupProgress(val software: ServerSoftware, val items: List<SoftwareSetupItem>) {
    val allInstalled: Boolean get() = items.all { it.installed }

    /** The first item that failed, was interrupted or cannot be installed here. */
    val broken: SoftwareSetupItem?
        get() = items.firstOrNull { it.status == LinuxSetupStatus.FAILED }
            ?: items.firstOrNull { it.status == LinuxSetupStatus.PAUSED }
            ?: items.firstOrNull { it.status == LinuxSetupStatus.UNAVAILABLE }

    /** The item whose job runs now (the first one, when several run side by side). */
    val running: SoftwareSetupItem? get() = items.firstOrNull { it.status == LinuxSetupStatus.IN_PROGRESS }

    /** The next item still to start (queued, or waiting for Debian 13). */
    val next: SoftwareSetupItem? get() = items.firstOrNull { !it.installed && it.status != LinuxSetupStatus.IN_PROGRESS }

    /** Equal-weight average of the items' real job progress. */
    val fraction: Double get() = PhasedProgress.combine(items.map { it.fraction })
    val percent: Int get() = PhasedProgress.percent(fraction)

    /** True when Retry can change something: an item failed or was interrupted. */
    val retryable: Boolean
        get() = items.any { it.status == LinuxSetupStatus.FAILED || it.status == LinuxSetupStatus.PAUSED }
}

/**
 * What a server software needs installed on the Linux (PRoot) engine, and what to queue for it.
 * tModLoader: Debian 13 + the .NET 8 runtime + the .NET 8 Debian packages + the tModLoader server.
 * Vanilla Terraria: Debian 13 + the Mono Debian packages + the Terraria server files.
 * The Create wizard starts these in the background as soon as a software is picked; status is read
 * from the same manifests, jobs and dpkg database the Installations screen uses.
 */
object SoftwareSetup {
    /** The Linux part (distribution, runtime, Debian packages) [software] needs. */
    fun linuxState(
        software: ServerSoftware,
        installed: List<InstalledComponent>,
        jobs: List<InstallJob>,
        distroPackages: Map<ComponentId, DpkgDatabase>,
        records: List<DependencyRecord>,
        packageInstall: ProotAvailability,
        catalog: List<CatalogEntry>?,
    ): LinuxSetupState = LinuxSetup.state(
        installed = installed,
        jobs = jobs,
        distroPackages = distroPackages,
        records = records,
        packageInstall = packageInstall,
        catalog = catalog,
        includeMono = software == ServerSoftware.TERRARIA,
        includeFrp = false,
        includeRuntime = software == ServerSoftware.TMODLOADER,
        includeDotnetDependencies = software == ServerSoftware.TMODLOADER,
    )

    /** The server files to install: the newest stable release the catalog offers for this device. */
    fun serverArtifact(software: ServerSoftware, catalog: List<CatalogEntry>?): RemoteArtifact? =
        catalog?.firstOrNull { it.component == software.component }?.artifacts
            ?.filter { it.notInstallableReason == null }
            ?.let { list -> list.filter { !it.prerelease }.ifEmpty { list } }
            ?.maxWithOrNull { a, b -> VersionOrder.compare(a.version, b.version) }

    /** The server files' install state (tModLoader server or Terraria Dedicated Server). */
    fun serverState(software: ServerSoftware, installed: List<InstalledComponent>, jobs: List<InstallJob>): RequirementState =
        CreateServerRequirements.state(software.component, installed, jobs)

    /** The version of the server files being installed now, when a job for them is running. */
    fun installingVersion(software: ServerSoftware, jobs: List<InstallJob>): String? =
        jobs.filter { it.isArchive && it.component == software.component && it.phase.active }
            .maxByOrNull { it.createdAtMillis }
            ?.version

    /**
     * What to queue now. Steps already running, waiting or installed are never queued again (the
     * installation manager also refuses a second job for a component that has one running).
     * [retry] (the wizard's Retry) also restarts failed steps and resumes interrupted ones; without
     * it a failure waits for Retry instead of looping. Independent downloads (Debian 13, the .NET 8
     * runtime, the server files) are queued together and run side by side; the Debian packages
     * follow once Debian 13 is installed, one apt job at a time.
     */
    fun actions(
        software: ServerSoftware,
        linux: LinuxSetupState,
        server: RequirementState,
        jobs: List<InstallJob>,
        catalog: List<CatalogEntry>?,
        retry: Boolean,
    ): List<LinuxSetupAction> {
        val actions = LinuxSetup.nextActions(linux, catalog, retry).toMutableList()
        val latest = jobs.filter { it.isArchive && it.component == software.component }.maxByOrNull { it.updatedAtMillis }
        when (server.status) {
            RequirementStatus.NOT_INSTALLED -> if (retry || latest?.phase != JobPhase.CANCELLED) {
                serverArtifact(software, catalog)?.let { actions += LinuxSetupAction.Install(it) }
            }
            RequirementStatus.FAILED -> if (retry) serverArtifact(software, catalog)?.let { actions += LinuxSetupAction.Install(it) }
            RequirementStatus.PAUSED -> if (retry) latest?.let { actions += LinuxSetupAction.Resume(it.id) }
            else -> Unit
        }
        return actions
    }

    /**
     * Why something [software] still needs cannot be queued: the download sources were checked
     * but offer nothing installable for it (unreachable, or no build for this device). Null while
     * the sources are still loading or when everything still to install has a download.
     */
    fun sourceProblem(
        software: ServerSoftware,
        linux: LinuxSetupState,
        server: RequirementState,
        catalog: List<CatalogEntry>?,
    ): String? {
        if (catalog == null) return null
        fun needs(status: LinuxSetupStatus?) = status == LinuxSetupStatus.NOT_INSTALLED || status == LinuxSetupStatus.FAILED
        fun problem(component: ComponentId, name: String): String =
            catalog.firstOrNull { it.component == component }?.error?.let { "$name: $it" }
                ?: "No download of $name was found for this device."
        val distro = linux.steps.firstOrNull { it.id == LinuxSetupStepId.DISTRO }
        if (needs(distro?.status) && LinuxSetup.distroArtifact(catalog) == null) {
            return problem(LinuxSetup.DISTRO, LinuxSetupStepId.DISTRO.shortTitle)
        }
        val runtime = linux.steps.firstOrNull { it.id == LinuxSetupStepId.RUNTIME }
        if (needs(runtime?.status) && LinuxSetup.runtimeArtifact(catalog) == null) {
            return problem(ComponentId.DOTNET_RUNTIME, LinuxSetupStepId.RUNTIME.shortTitle)
        }
        val serverNeeded = server.status == RequirementStatus.NOT_INSTALLED || server.status == RequirementStatus.FAILED
        if (serverNeeded && serverArtifact(software, catalog) == null) {
            return problem(software.component, server.displayName)
        }
        return null
    }

    /** The wizard's status: one item per thing [software] needs, with real job progress. */
    fun progress(
        software: ServerSoftware,
        linux: LinuxSetupState,
        server: RequirementState,
        jobs: List<InstallJob>,
    ): SoftwareSetupProgress {
        val linuxItems = linux.steps.map { step ->
            val active = step.job?.takeIf { it.phase.active }
            SoftwareSetupItem(
                title = step.id.shortTitle,
                status = step.status,
                fraction = when {
                    step.installed -> 1.0
                    step.status == LinuxSetupStatus.IN_PROGRESS && active != null && active.phase != JobPhase.QUEUED -> JobProgress.overall(active)
                    else -> 0.0
                },
                phase = active?.phaseLabel,
                problem = step.problem,
            )
        }
        val serverJobs = jobs.filter { it.isArchive && it.component == software.component }
        val serverActive = serverJobs.filter { it.phase.active }.maxByOrNull { it.createdAtMillis }
        val serverLatest = serverJobs.maxByOrNull { it.updatedAtMillis }
        val serverStatus = when (server.status) {
            RequirementStatus.INSTALLED -> LinuxSetupStatus.INSTALLED
            RequirementStatus.INSTALLING, RequirementStatus.UPDATING -> LinuxSetupStatus.IN_PROGRESS
            RequirementStatus.PAUSED -> LinuxSetupStatus.PAUSED
            RequirementStatus.FAILED -> LinuxSetupStatus.FAILED
            RequirementStatus.NOT_AVAILABLE_ARM64 -> LinuxSetupStatus.UNAVAILABLE
            RequirementStatus.NOT_INSTALLED -> if (serverLatest?.phase == JobPhase.CANCELLED) LinuxSetupStatus.FAILED else LinuxSetupStatus.NOT_INSTALLED
        }
        val serverItem = SoftwareSetupItem(
            title = server.displayName,
            status = serverStatus,
            fraction = when {
                serverStatus == LinuxSetupStatus.INSTALLED -> 1.0
                serverActive != null && serverActive.phase != JobPhase.QUEUED -> JobProgress.overall(serverActive)
                else -> 0.0
            },
            phase = serverActive?.phaseLabel,
            problem = when (serverStatus) {
                LinuxSetupStatus.FAILED -> if (serverLatest?.phase == JobPhase.CANCELLED) "Install cancelled" else serverLatest?.error ?: "Install failed"
                LinuxSetupStatus.PAUSED -> serverLatest?.pauseReason ?: "Install interrupted"
                LinuxSetupStatus.UNAVAILABLE -> "Not available on this device"
                else -> null
            },
        )
        return SoftwareSetupProgress(software, linuxItems + serverItem)
    }

    /**
     * The Start message for a server whose Linux setup is incomplete (there is no launch-time
     * install any more): what is missing, and whether it is still installing.
     */
    fun missingMessage(software: ServerSoftware, linux: LinuxSetupState): Pair<String, String> {
        val pending = linux.steps.filter { !it.installed }
        val names = pending.joinToString(", ") { it.id.shortTitle }.ifEmpty { "Linux components" }
        val busy = pending.any { it.status == LinuxSetupStatus.IN_PROGRESS }
        val what = if (software == ServerSoftware.TMODLOADER) "tModLoader servers" else "Terraria servers"
        return if (busy) {
            "Still installing" to
                "$what need $names, which ${if (pending.size == 1) "is" else "are"} still installing. " +
                "Follow it in Settings → Installations, then press Start again."
        } else {
            "Setup incomplete" to
                "$what need $names installed first. Install ${if (pending.size == 1) "it" else "them"} in " +
                "Settings → Installations, then press Start again."
        }
    }
}
