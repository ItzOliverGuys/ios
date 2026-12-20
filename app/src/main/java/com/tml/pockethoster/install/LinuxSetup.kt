package com.tml.pockethoster.install

import com.tml.pockethoster.domain.FreeFrpRelay
import com.tml.pockethoster.linux.FrpcVersion
import com.tml.pockethoster.domain.LinuxEnvironment
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.linux.DependencySetId
import com.tml.pockethoster.linux.DependencySets
import com.tml.pockethoster.linux.DpkgDatabase
import com.tml.pockethoster.linux.ProotAvailability

/**
 * The things the Linux (PRoot) engine needs before any server can run: the first three always,
 * [MONO] only while a vanilla Terraria server exists.
 */
enum class LinuxSetupStepId(val title: String) {
    DISTRO("Debian 13 (trixie) root filesystem"),
    RUNTIME(".NET 8 runtime"),
    DEPENDENCIES(".NET 8 dependencies for Debian 13"),
    MONO("Mono runtime for Terraria (Debian 13 packages)"),
    FRP_CLIENT("frp tunnel client (frpc)"),
}

enum class LinuxSetupStatus { INSTALLED, NOT_INSTALLED, IN_PROGRESS, PAUSED, FAILED, UNAVAILABLE, WAITING }

data class LinuxSetupStep(
    val id: LinuxSetupStepId,
    val status: LinuxSetupStatus,
    /** One short line for the dialog, e.g. "Downloading · 42%" or "Install failed". */
    val statusText: String,
    /** 0..1 progress of the running job, when known. */
    val progress: Double?,
    /** The failure, pause or unavailability reason, when there is one. */
    val problem: String?,
    /** The job of this step, newest first, when there is one. */
    val job: InstallJob?,
    /** Download size from upstream metadata; null when not published (apt packages). */
    val downloadBytes: Long?,
) {
    val installed: Boolean get() = status == LinuxSetupStatus.INSTALLED
}

enum class LinuxStartGate {
    START,
    /** Required Linux components are missing: the install dialog shows. */
    INSTALL_COMPONENTS,
    /** No tModLoader server package: point to Installations (never auto-downloaded). */
    INSTALL_TMODLOADER,
}

/** What the dialog does next for the user. */
sealed class LinuxSetupAction {
    data class Install(val artifact: RemoteArtifact) : LinuxSetupAction()
    data object InstallDependencies : LinuxSetupAction()
    /** The Mono packages for vanilla Terraria, inside [LinuxSetup.DISTRO]. */
    data object InstallMono : LinuxSetupAction()
    data class Resume(val jobId: String) : LinuxSetupAction()
}

data class LinuxSetupState(val steps: List<LinuxSetupStep>, val catalogError: String? = null) {
    fun step(id: LinuxSetupStepId): LinuxSetupStep = steps.first { it.id == id }

    /** The dialog closes only when every step is detected installed. */
    val allInstalled: Boolean get() = steps.all { it.installed }
    val anyInProgress: Boolean get() = steps.any { it.status == LinuxSetupStatus.IN_PROGRESS }
    val anyFailed: Boolean get() = steps.any { it.status == LinuxSetupStatus.FAILED || it.status == LinuxSetupStatus.PAUSED }

    /** Sum of the known download sizes of the steps still to install. */
    val knownDownloadBytes: Long
        get() = steps.filter { !it.installed }.sumOf { it.downloadBytes ?: 0L }

    /** True when some step still to install has no published size (apt packages always). */
    val hasUnknownSize: Boolean get() = steps.any { !it.installed && it.downloadBytes == null }
}

/**
 * Pure rules for the launch-time "Install required components" dialog of the Linux engine:
 * Debian 13 (the default distribution), the .NET 8 linux-arm64 runtime, and the .NET 8 apt
 * dependency set for Debian 13. Status is read from the same manifests, jobs and dpkg database
 * the Installations screen uses, so both always agree.
 */
object LinuxSetup {
    val DISTRO: ComponentId = ComponentId.DEBIAN_13
    val DEPENDENCY_SET: DependencySetId = DependencySetId.DOTNET8
    val MONO_SET: DependencySetId = DependencySetId.MONO

    /** Whether the dialog shows: while anything is missing, and never while a server runs. */
    fun shouldShowDialog(loaded: Boolean, allInstalled: Boolean, serverActive: Boolean): Boolean =
        loaded && !allInstalled && !serverActive

    fun distroArtifact(catalog: List<CatalogEntry>?): RemoteArtifact? =
        catalog?.firstOrNull { it.component == DISTRO }?.artifacts
            ?.filter { it.notInstallableReason == null }
            ?.maxWithOrNull { a, b -> VersionOrder.compare(a.version, b.version) }

    fun runtimeArtifact(catalog: List<CatalogEntry>?): RemoteArtifact? =
        catalog?.firstOrNull { it.component == ComponentId.DOTNET_RUNTIME }?.artifacts
            ?.filter { it.notInstallableReason == null && (it.channel ?: InstallationsOverview.channelOfVersion(it.version)) == CreateServerRequirements.RUNTIME_CHANNEL }
            ?.maxWithOrNull { a, b -> VersionOrder.compare(a.version, b.version) }

    /**
     * The frpc to install: the newest release of freefrp.com's own frps minor version
     * ([FreeFrpRelay.FRPS_VERSION]), since frp asks that frpc is never newer than frps; the newest
     * stable release when the catalog has none of that minor.
     */
    fun frpArtifact(catalog: List<CatalogEntry>?): RemoteArtifact? {
        val list = catalog?.firstOrNull { it.component == ComponentId.FRP_CLIENT }?.artifacts
            ?.filter { it.notInstallableReason == null }
            .orEmpty()
        val byVersion = Comparator<RemoteArtifact> { a, b -> VersionOrder.compare(a.version, b.version) }
        return list.filter { !it.prerelease && FrpcVersion.sameMinor(it.version) }.maxWithOrNull(byVersion)
            ?: list.filter { !it.prerelease }.maxWithOrNull(byVersion)
            ?: list.maxWithOrNull(byVersion)
    }

    fun state(
        installed: List<InstalledComponent>,
        jobs: List<InstallJob>,
        distroPackages: Map<ComponentId, DpkgDatabase>,
        records: List<DependencyRecord>,
        packageInstall: ProotAvailability,
        catalog: List<CatalogEntry>?,
        /** True while a vanilla Terraria server exists: its Mono packages become a step too. */
        includeMono: Boolean = false,
        /** True while any server enables Public IP hosting: frpc becomes a step too. */
        includeFrp: Boolean = false,
        /**
         * The .NET 8 runtime as a step. The first-launch dialog leaves it out: it is installed in
         * Installations when a tModLoader server is picked (Create sends the user there).
         */
        includeRuntime: Boolean = true,
    ): LinuxSetupState {
        val distro = archiveStep(
            LinuxSetupStepId.DISTRO,
            CreateServerRequirements.state(DISTRO, installed, jobs),
            jobs.filter { it.isArchive && it.component == DISTRO },
            distroArtifact(catalog)?.sizeBytes,
        )
        val runtime = if (!includeRuntime) null else archiveStep(
            LinuxSetupStepId.RUNTIME,
            CreateServerRequirements.runtimeState(installed, jobs),
            jobs.filter {
                it.isArchive && it.component == ComponentId.DOTNET_RUNTIME &&
                    (it.channel ?: InstallationsOverview.channelOfVersion(it.version)) == CreateServerRequirements.RUNTIME_CHANNEL
            },
            runtimeArtifact(catalog)?.sizeBytes,
        )
        val deps = dependencyStep(LinuxSetupStepId.DEPENDENCIES, DEPENDENCY_SET, distro.installed, distroPackages[DISTRO], records, jobs, packageInstall)
        val mono = if (includeMono) {
            dependencyStep(LinuxSetupStepId.MONO, MONO_SET, distro.installed, distroPackages[DISTRO], records, jobs, packageInstall)
        } else {
            null
        }
        val frp = if (includeFrp) {
            archiveStep(
                LinuxSetupStepId.FRP_CLIENT,
                CreateServerRequirements.state(ComponentId.FRP_CLIENT, installed, jobs),
                jobs.filter { it.isArchive && it.component == ComponentId.FRP_CLIENT },
                frpArtifact(catalog)?.sizeBytes,
            )
        } else {
            null
        }
        val errorComponents = buildSet {
            add(DISTRO)
            if (includeRuntime) add(ComponentId.DOTNET_RUNTIME)
            if (includeFrp) add(ComponentId.FRP_CLIENT)
        }
        val catalogError = catalog?.filter { it.component in errorComponents }
            ?.mapNotNull { it.error }?.firstOrNull()
        return LinuxSetupState(listOfNotNull(distro, runtime, deps, mono, frp), catalogError)
    }

    private fun archiveStep(
        id: LinuxSetupStepId,
        requirement: RequirementState,
        jobs: List<InstallJob>,
        downloadBytes: Long?,
    ): LinuxSetupStep {
        val latest = jobs.maxByOrNull { it.updatedAtMillis }
        val active = jobs.filter { it.phase.active }.maxByOrNull { it.createdAtMillis }
        val status = when (requirement.status) {
            RequirementStatus.INSTALLED -> LinuxSetupStatus.INSTALLED
            RequirementStatus.INSTALLING, RequirementStatus.UPDATING -> LinuxSetupStatus.IN_PROGRESS
            RequirementStatus.PAUSED -> LinuxSetupStatus.PAUSED
            RequirementStatus.FAILED -> LinuxSetupStatus.FAILED
            RequirementStatus.NOT_AVAILABLE_ARM64 -> LinuxSetupStatus.UNAVAILABLE
            RequirementStatus.NOT_INSTALLED -> LinuxSetupStatus.NOT_INSTALLED
        }
        val progress = active?.let { it.downloadFraction.takeIf { _ -> it.phase == JobPhase.DOWNLOADING } ?: it.phaseProgress }
        val text = when (status) {
            LinuxSetupStatus.IN_PROGRESS -> (active?.phaseLabel ?: "Installing") + (progress?.let { " · ${(it * 100).toInt()}%" } ?: "")
            LinuxSetupStatus.INSTALLED -> requirement.statusText
            else -> requirement.status.label
        }
        val problem = when (status) {
            LinuxSetupStatus.FAILED -> latest?.error ?: "Install failed"
            LinuxSetupStatus.PAUSED -> latest?.pauseReason ?: "Install interrupted"
            else -> null
        }
        return LinuxSetupStep(id, status, text, progress, problem, latest, downloadBytes)
    }

    private fun dependencyStep(
        stepId: LinuxSetupStepId,
        setId: DependencySetId,
        distroInstalled: Boolean,
        db: DpkgDatabase?,
        records: List<DependencyRecord>,
        jobs: List<InstallJob>,
        packageInstall: ProotAvailability,
    ): LinuxSetupStep {
        val set = DependencySets.get(DISTRO, setId)
            ?: return LinuxSetupStep(stepId, LinuxSetupStatus.UNAVAILABLE, "Not available", null, "Dependency set not defined", null, null)
        if (!distroInstalled) {
            return LinuxSetupStep(stepId, LinuxSetupStatus.WAITING, "After Debian 13", null, null, null, null)
        }
        val line = DependencyOverview.line(set, db ?: DpkgDatabase.EMPTY, records, jobs, packageInstall)
        // "Detected installed" means every package of the set is in Debian's dpkg database.
        val status = when (line.status) {
            DependencyStatus.IN_PROGRESS -> LinuxSetupStatus.IN_PROGRESS
            DependencyStatus.PAUSED -> LinuxSetupStatus.PAUSED
            DependencyStatus.FAILED -> if (line.missing.isEmpty()) LinuxSetupStatus.INSTALLED else LinuxSetupStatus.FAILED
            DependencyStatus.INSTALLED, DependencyStatus.VERIFY_FAILED -> LinuxSetupStatus.INSTALLED
            DependencyStatus.UNAVAILABLE -> LinuxSetupStatus.UNAVAILABLE
            DependencyStatus.PARTIAL, DependencyStatus.NOT_INSTALLED -> LinuxSetupStatus.NOT_INSTALLED
        }
        val job = line.job
        val progress = job?.takeIf { it.phase.active }?.let { it.downloadFraction.takeIf { _ -> it.phase == JobPhase.DOWNLOADING } ?: it.phaseProgress }
        val problem = when (status) {
            LinuxSetupStatus.FAILED -> job?.error ?: "Install failed"
            LinuxSetupStatus.PAUSED -> job?.pauseReason ?: "Install interrupted"
            LinuxSetupStatus.UNAVAILABLE -> (packageInstall as? ProotAvailability.Unavailable)?.reason
            else -> null
        }
        val text = if (status == LinuxSetupStatus.INSTALLED) DependencyStatus.INSTALLED.label else line.statusText
        return LinuxSetupStep(stepId, status, text, progress, problem, job, null)
    }

    /**
     * What to start. [retry] is true for a press of Install or Retry: it starts everything missing,
     * retries failed steps and resumes interrupted (paused) ones. Follow-up calls after a press
     * (retry = false) only start steps that are plainly not installed, which is how the
     * dependency step is queued once Debian 13 finishes; they never loop on a failure.
     */
    fun nextActions(state: LinuxSetupState, catalog: List<CatalogEntry>?, retry: Boolean): List<LinuxSetupAction> {
        val actions = mutableListOf<LinuxSetupAction>()
        fun archive(step: LinuxSetupStep, artifact: RemoteArtifact?) {
            when (step.status) {
                LinuxSetupStatus.NOT_INSTALLED -> artifact?.let { actions += LinuxSetupAction.Install(it) }
                LinuxSetupStatus.FAILED -> if (retry) artifact?.let { actions += LinuxSetupAction.Install(it) }
                LinuxSetupStatus.PAUSED -> if (retry) step.job?.let { actions += LinuxSetupAction.Resume(it.id) }
                else -> Unit
            }
        }
        archive(state.step(LinuxSetupStepId.DISTRO), distroArtifact(catalog))
        state.steps.firstOrNull { it.id == LinuxSetupStepId.RUNTIME }?.let { archive(it, runtimeArtifact(catalog)) }
        state.steps.firstOrNull { it.id == LinuxSetupStepId.FRP_CLIENT }?.let { archive(it, frpArtifact(catalog)) }
        fun packages(step: LinuxSetupStep?, install: LinuxSetupAction) {
            when (step?.status) {
                LinuxSetupStatus.NOT_INSTALLED -> actions += install
                LinuxSetupStatus.FAILED -> if (retry) actions += install
                LinuxSetupStatus.PAUSED -> if (retry) step.job?.let { actions += LinuxSetupAction.Resume(it.id) }
                else -> Unit
            }
        }
        packages(state.step(LinuxSetupStepId.DEPENDENCIES), LinuxSetupAction.InstallDependencies)
        // apt runs one job per distribution at a time; the Mono job is queued once the .NET one is done.
        val depsBusy = state.step(LinuxSetupStepId.DEPENDENCIES).status == LinuxSetupStatus.IN_PROGRESS ||
            actions.any { it == LinuxSetupAction.InstallDependencies }
        if (!depsBusy) packages(state.steps.firstOrNull { it.id == LinuxSetupStepId.MONO }, LinuxSetupAction.InstallMono)
        return actions
    }

    /** What Start does for a server, given what is installed. */
    fun startGate(isTModLoaderServer: Boolean, allInstalled: Boolean, hasTModLoaderInstalled: Boolean): LinuxStartGate = when {
        !allInstalled -> LinuxStartGate.INSTALL_COMPONENTS
        isTModLoaderServer && !hasTModLoaderInstalled -> LinuxStartGate.INSTALL_TMODLOADER
        else -> LinuxStartGate.START
    }

    /**
     * Checks server-specific components installed on demand from Profile → Installations (Mono for
     * vanilla Terraria, Terraria server files, frpc for Public IP) without re-triggering the
     * first-launch popup. Returns a (title, body) message when something is missing, else null.
     */
    fun missingServerRequirement(
        server: ServerConfig,
        installed: List<InstalledComponent>,
        distroPackages: Map<ComponentId, DpkgDatabase>,
    ): Pair<String, String>? {
        val distro = (server.linuxEnvironment ?: LinuxEnvironment.DEFAULT).component
        if (server.software == ServerSoftware.TERRARIA) {
            val hasTerraria = installed.any { it.component == ComponentId.TERRARIA_SERVER }
            val monoSet = DependencySets.get(distro, DependencySetId.MONO)
            val db = distroPackages[distro] ?: DpkgDatabase.EMPTY
            val missingMono = monoSet?.let { DependencySets.missing(it, db) }.orEmpty()
            if (!hasTerraria || missingMono.isNotEmpty()) {
                val parts = buildList {
                    if (!hasTerraria) add("Terraria Dedicated Server")
                    if (missingMono.isNotEmpty()) add("Mono runtime for Terraria")
                }.joinToString(" and ")
                return "Terraria setup incomplete" to
                    "This server needs $parts installed first. Install them in Profile → Installations, then press Start again."
            }
        }
        if (server.software == ServerSoftware.TMODLOADER && !hasDotnet8(installed)) {
            return ".NET 8 isn't installed" to
                "tModLoader servers run on the .NET 8 runtime. Install it in Profile → Installations, then press Start again."
        }
        // Public IP without frpc does not block Start: the server runs locally and shows its LAN address.
        return null
    }

    /** True when a .NET 8 runtime is installed (the catalog only offers this device's architecture). */
    fun hasDotnet8(installed: List<InstalledComponent>): Boolean =
        installed.any { it.component == ComponentId.DOTNET_RUNTIME && InstallationsOverview.channelOf(it) == CreateServerRequirements.RUNTIME_CHANNEL }

    /** "1.2 GB" / "84 MB" for a byte count. */
    fun formatBytes(bytes: Long): String {
        val gb = bytes / (1024.0 * 1024.0 * 1024.0)
        return if (gb >= 1.0) {
            String.format(java.util.Locale.US, "%.1f GB", gb)
        } else {
            String.format(java.util.Locale.US, "%.0f MB", bytes / (1024.0 * 1024.0))
        }
    }
}
