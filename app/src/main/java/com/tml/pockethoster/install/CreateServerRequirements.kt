package com.tml.pockethoster.install

import com.tml.pockethoster.domain.LinuxEnvironment
import com.tml.pockethoster.domain.ServerSoftware

/** The install a server software choice needs. */
val ServerSoftware.component: ComponentId
    get() = when (this) {
        ServerSoftware.TERRARIA -> ComponentId.TERRARIA_SERVER
        ServerSoftware.TMODLOADER -> ComponentId.TMODLOADER_SERVER
    }

/** The install a Linux environment choice needs. */
val LinuxEnvironment.component: ComponentId
    get() = when (this) {
        LinuxEnvironment.DEBIAN_13 -> ComponentId.DEBIAN_13
        LinuxEnvironment.UBUNTU_24_04 -> ComponentId.UBUNTU_24_04
    }

enum class RequirementStatus(val label: String) {
    INSTALLED("Installed"),
    NOT_INSTALLED("Not installed"),
    INSTALLING("Installing"),
    UPDATING("Updating"),
    PAUSED("Install paused"),
    FAILED("Install failed"),
    NOT_AVAILABLE_ARM64("Not available on ARM64"),
}

/**
 * Whether one option on the first Create step (a server software or a Linux environment) is
 * installed, read from the install manifests and jobs. Only a completed install counts: a
 * queued, running, paused or failed job does not, and neither does a component whose files an
 * active update is about to replace.
 */
data class RequirementState(
    val component: ComponentId,
    /** What the user reads, e.g. "Debian 13 (trixie)" or ".NET Runtime 8.0". */
    val displayName: String,
    val status: RequirementStatus,
    /** Installed versions, newest first. Empty unless [status] is INSTALLED or UPDATING. */
    val installedVersions: List<String>,
    /** Download progress (0..100) of the running job, when known. */
    val progressPercent: Int? = null,
) {
    val ready: Boolean get() = status == RequirementStatus.INSTALLED

    /** The short status line shown on the option's card. */
    val statusText: String
        get() = when (status) {
            RequirementStatus.INSTALLED -> "Installed · ${installedVersions.first()}"
            RequirementStatus.INSTALLING, RequirementStatus.UPDATING ->
                status.label + (progressPercent?.let { " · $it%" } ?: "")
            else -> status.label
        }

    /** True when going to Installations can change this option's state. */
    val installable: Boolean get() = !ready && status != RequirementStatus.NOT_AVAILABLE_ARM64
}

/** The result of the first Create step's install check. */
data class CreateServerGate(
    val software: RequirementState,
    val linux: RequirementState,
    val runtime: RequirementState,
) {
    val canContinue: Boolean get() = software.ready && linux.ready && runtime.ready

    /** One short line saying why Continue is disabled, or null when it is enabled. */
    val blockedReason: String?
        get() {
            if (canContinue) return null
            val missing = listOf(software, linux, runtime)
                .filter { !it.ready && it.status != RequirementStatus.NOT_AVAILABLE_ARM64 }
                .map { it.displayName }
            if (software.status == RequirementStatus.NOT_AVAILABLE_ARM64) {
                val also = if (missing.isEmpty()) "" else " Also install ${joinNames(missing)}."
                return "${software.displayName} has no ARM64 build. Choose another server software.$also"
            }
            return "Install ${joinNames(missing)} in Profile → Installations to continue."
        }

    private fun joinNames(names: List<String>): String = when (names.size) {
        0 -> ""
        1 -> names[0]
        else -> names.dropLast(1).joinToString(", ") + " and " + names.last()
    }
}

object CreateServerRequirements {
    /** Terraria's official server is x86-64 only (see [TerrariaSource.REASON]). */
    private val NO_ARM64_BUILD = setOf(ComponentId.TERRARIA_SERVER)

    /** The only .NET channel offered; tModLoader targets .NET 8. */
    val RUNTIME_CHANNEL: String = DotnetSource.CHANNEL
    val RUNTIME_NAME: String = "${ComponentId.DOTNET_RUNTIME.displayName} $RUNTIME_CHANNEL"

    /**
     * The .NET 8.0 runtime requirement. Only runtimes of the 8.0 channel count; a runtime of
     * another channel (e.g. a 10.0 installed by an earlier version) does not satisfy it.
     */
    fun runtimeState(installed: List<InstalledComponent>, jobs: List<InstallJob>): RequirementState = state(
        ComponentId.DOTNET_RUNTIME,
        installed.filter { it.component == ComponentId.DOTNET_RUNTIME && InstallationsOverview.channelOf(it) == RUNTIME_CHANNEL },
        jobs.filter {
            it.isArchive && it.component == ComponentId.DOTNET_RUNTIME &&
                (it.channel ?: InstallationsOverview.channelOfVersion(it.version)) == RUNTIME_CHANNEL
        },
        RUNTIME_NAME,
    )

    fun state(
        component: ComponentId,
        installed: List<InstalledComponent>,
        jobs: List<InstallJob>,
        displayName: String = component.displayName,
    ): RequirementState {
        val versions = installed.filter { it.component == component }
            .map { it.version }
            .distinct()
            .sortedWith { a, b -> VersionOrder.compare(b, a) }
        val componentJobs = jobs.filter { it.component == component && it.isArchive }
        val active = componentJobs.filter { it.phase.active }.maxByOrNull { it.createdAtMillis }
        val percent = active?.takeIf { it.phase == JobPhase.DOWNLOADING }?.downloadFraction?.let { (it * 100).toInt() }

        if (versions.isNotEmpty()) {
            // A single-version component is replaced in place by an update, so it is not usable
            // while one runs. Versioned components install side by side; a job for another
            // version leaves the installed ones untouched.
            return if (active != null && !component.versioned) {
                RequirementState(component, displayName, RequirementStatus.UPDATING, versions, percent)
            } else {
                RequirementState(component, displayName, RequirementStatus.INSTALLED, versions)
            }
        }
        if (component in NO_ARM64_BUILD) return RequirementState(component, displayName, RequirementStatus.NOT_AVAILABLE_ARM64, emptyList())
        if (active != null) return RequirementState(component, displayName, RequirementStatus.INSTALLING, emptyList(), percent)
        val latest = componentJobs.maxByOrNull { it.updatedAtMillis }
        val status = when (latest?.phase) {
            JobPhase.PAUSED -> RequirementStatus.PAUSED
            JobPhase.FAILED -> RequirementStatus.FAILED
            else -> RequirementStatus.NOT_INSTALLED
        }
        return RequirementState(component, displayName, status, emptyList())
    }

    fun gate(
        software: ServerSoftware,
        linux: LinuxEnvironment,
        installed: List<InstalledComponent>,
        jobs: List<InstallJob>,
    ): CreateServerGate = CreateServerGate(
        software = state(software.component, installed, jobs),
        linux = state(linux.component, installed, jobs),
        runtime = runtimeState(installed, jobs),
    )

    /**
     * The environment to preselect once the install state is known: Debian 13 (the default)
     * when it is installed or when neither is, otherwise the one that is installed.
     */
    fun defaultLinux(installed: List<InstalledComponent>, jobs: List<InstallJob>): LinuxEnvironment {
        if (state(LinuxEnvironment.DEFAULT.component, installed, jobs).ready) return LinuxEnvironment.DEFAULT
        return LinuxEnvironment.entries.firstOrNull { state(it.component, installed, jobs).ready } ?: LinuxEnvironment.DEFAULT
    }

    /** The software to preselect: the current choice unless only the other one is installed. */
    fun defaultSoftware(current: ServerSoftware, installed: List<InstalledComponent>, jobs: List<InstallJob>): ServerSoftware {
        if (state(current.component, installed, jobs).ready) return current
        return ServerSoftware.entries.firstOrNull { state(it.component, installed, jobs).ready } ?: current
    }
}
