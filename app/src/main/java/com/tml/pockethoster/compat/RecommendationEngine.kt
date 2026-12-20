package com.tml.pockethoster.compat

import com.tml.pockethoster.domain.LinuxEnvironment
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.install.CatalogEntry
import com.tml.pockethoster.install.ComponentId
import com.tml.pockethoster.install.DotnetSource
import com.tml.pockethoster.install.InstallJob
import com.tml.pockethoster.install.InstallationsOverview
import com.tml.pockethoster.install.InstalledComponent
import com.tml.pockethoster.install.RemoteArtifact
import com.tml.pockethoster.install.VersionOrder
import com.tml.pockethoster.install.component
import com.tml.pockethoster.linux.DependencySetId
import com.tml.pockethoster.linux.DependencySets
import com.tml.pockethoster.linux.DpkgDatabase
import com.tml.pockethoster.linux.GuestArch

/** The CPU facts the engine needs, from Build.SUPPORTED_ABIS and ActivityManager.MemoryInfo. */
data class DeviceProfile(
    val supportedAbis: List<String>,
    /** ActivityManager.MemoryInfo.totalMem, or null when it could not be read. */
    val totalRamBytes: Long?,
    val appAbi: String? = null,
) {
    /** Architecture names as used in the data ("arm64", "x86_64", ...), in ABI order. */
    val archs: List<String> get() = supportedAbis.map(::archOfAbi).distinct()
    val targetArch: GuestArch? get() = GuestArch.forAndroid(supportedAbis, appAbi)
    val isSupportedArm: Boolean get() = targetArch != null
    val isArm64: Boolean get() = targetArch == GuestArch.ARM64
    val primaryArch: String? get() = appAbi?.let(::archOfAbi) ?: archs.firstOrNull()

    companion object {
        fun archOfAbi(abi: String): String = when (abi) {
            "arm64-v8a" -> "arm64"
            "armeabi-v7a", "armeabi" -> "arm32"
            "x86_64" -> "x86_64"
            "x86" -> "x86"
            else -> abi
        }
    }
}

data class RecommendationInput(
    val software: ServerSoftware,
    /** The version the user picked by hand, or null. Manual choice always wins in the wizard. */
    val selectedVersion: String?,
    val selectedLinux: LinuxEnvironment?,
    val device: DeviceProfile,
    /** Install records (manifests); the only source of "installed". */
    val installed: List<InstalledComponent>,
    val jobs: List<InstallJob> = emptyList(),
    /** Upstream versions, or null while they have not been loaded. */
    val catalog: List<CatalogEntry>?,
    /** Today as yyyy-MM-dd, for end-of-support checks. */
    val today: String,
    /** The dpkg database of each installed distribution; decides "installed" for packages. */
    val distroPackages: Map<ComponentId, DpkgDatabase> = emptyMap(),
    /** False when this build or device cannot run apt in a distribution (no PRoot, not arm64). */
    val packageInstallAvailable: Boolean = true,
    /** Why [packageInstallAvailable] is false. */
    val packageInstallUnavailableReason: String? = null,
)

enum class ComponentState(val label: String) {
    INSTALLED("Installed"),
    INSTALLING("Installing"),
    MISSING("Not installed"),
    /** Needed, but the app has no way to install it yet. */
    CANNOT_INSTALL("Can't be installed by the app yet"),
    /** Upstream publishes nothing this app may install on this device. */
    NOT_AVAILABLE("Not available on ARM64"),
}

enum class RequiredKind { SERVER_SOFTWARE, LINUX_ENVIRONMENT, RUNTIME, SYSTEM_PACKAGE }

/** One thing the recommended configuration needs, with its real install state. */
data class RequiredComponent(
    val kind: RequiredKind,
    val name: String,
    val component: ComponentId?,
    val state: ComponentState,
    /** The installed version that satisfies the need (reused, never downloaded again). */
    val installedVersion: String?,
    /** The version to install when missing. */
    val recommendedVersion: String?,
    /** What the Install button hands to InstallationManager; null when nothing can be installed. */
    val artifact: RemoteArtifact?,
    val note: String?,
    /** For distribution packages: the set apt installs inside [component] (the distribution). */
    val dependencySet: DependencySetId? = null,
    /** For distribution packages: the packages the dpkg database does not list as installed. */
    val missingPackages: List<String> = emptyList(),
    /** For distribution packages: the distribution is installed and apt can run in it now. */
    val packagesInstallableNow: Boolean = false,
) {
    val canInstall: Boolean
        get() = state == ComponentState.MISSING && (
            (artifact != null && artifact.notInstallableReason == null) || (dependencySet != null && packagesInstallableNow)
            )
}

/** One way to run the chosen version (e.g. bundled x86-64 Mono vs. a distribution Mono). */
data class RuntimeOption(
    val entry: CompatEntry,
    val status: CompatStatus,
    val installableInApp: Boolean,
)

data class ArchitectureCheck(
    val deviceArch: String?,
    val supportedArchs: List<String>,
    val status: CompatStatus,
    val text: String,
)

data class Recommendation(
    val software: ServerSoftware,
    val selectedVersion: String?,
    val recommendedVersion: String?,
    val recommendedVersionInstalled: Boolean,
    /** Status of the version the components are listed for (the selected one, else the recommended one). */
    val effectiveVersion: String?,
    val selectedStatus: CompatStatus?,
    val runtimeType: RuntimeType?,
    /** e.g. "8.0" (the latest 8.0.x is installed when missing) or the Mono package line. */
    val runtimeVersion: String?,
    val runtimeDetail: String?,
    val runtimeOptions: List<RuntimeOption>,
    val distro: LinuxEnvironment,
    val distroStatus: CompatStatus,
    val architecture: ArchitectureCheck,
    val components: List<RequiredComponent>,
    val dependencies: List<String>,
    /** Status of the recommended configuration as a whole. */
    val status: CompatStatus,
    /** False when a required component can't be installed by the app. */
    val canSetUpInApp: Boolean,
    val warnings: List<String>,
    val why: List<String>,
    val sources: List<String>,
    val researchedOn: String,
    val minMemoryMb: Int?,
    val memoryNote: String?,
)

/**
 * Pure recommendation logic: takes the wizard selection, the device, install records and the
 * upstream catalog, and says which version, runtime and Linux environment to use and why. It
 * never claims more than [CompatibilityData] holds, and never installs anything.
 */
class RecommendationEngine(private val data: CompatibilityData) {

    private data class Candidate(val version: String, val artifact: RemoteArtifact?, val installed: Boolean) {
        val prerelease: Boolean get() = artifact?.prerelease == true
    }

    private data class Assessment(
        val version: String,
        val options: List<RuntimeOption>,
        val best: RuntimeOption?,
        val status: CompatStatus,
        val runtimeChannel: String?,
        val reason: String,
    )

    fun recommend(input: RecommendationInput): Recommendation {
        val componentId = input.software.component
        val softwareId = componentId.id
        val catalogEntry = input.catalog?.firstOrNull { it.component == componentId }
        val candidates = candidates(componentId, catalogEntry, input.installed)
        val assessments = candidates.associate { it.version to assess(softwareId, it.version, input) }

        val (recommended, versionWhy) = pickVersion(input.software, candidates, assessments)
        val effectiveVersion = input.selectedVersion ?: recommended?.version
        val effective = effectiveVersion?.let { assessments[it] ?: assess(softwareId, it, input) }
        val recommendedAssessment = recommended?.let { assessments[it.version] }

        val distro = recommendDistro(input.installed)
        val best = effective?.best
        val distroStatus = best?.entry?.distros?.get(distro.storageKey) ?: CompatStatus.UNKNOWN
        val arch = architecture(input.device, best)

        val warnings = mutableListOf<String>()
        val why = mutableListOf<String>()
        val sources = linkedSetOf<String>()

        // --- Versions
        why += versionWhy
        data.versionMatching[softwareId]?.let { sources += it.sources }
        if (input.catalog == null) {
            warnings += "Upstream versions are not loaded yet, so only installed versions were considered."
        } else if (catalogEntry?.error != null) {
            warnings += "Could not load upstream versions (${catalogEntry.error}); only installed versions were considered."
        }
        if (input.selectedVersion != null && recommended != null && input.selectedVersion != recommended.version) {
            val selectedStatus = effective?.status ?: CompatStatus.UNKNOWN
            warnings += "Selected version ${input.selectedVersion} is ${selectedStatus.label}; the recommended version is ${recommended.version} " +
                "(${recommendedAssessment?.status?.label ?: CompatStatus.UNKNOWN.label})."
        }
        if (effective != null) {
            if (effective.best == null) {
                warnings += "No researched compatibility data covers ${input.software.displayName} ${effective.version}, so its status is Unknown."
            } else if (effective.status == CompatStatus.UNSUPPORTED) {
                warnings += "${input.software.displayName} ${effective.version}: ${effective.reason}"
            }
            if (candidates.firstOrNull { it.version == effective.version }?.prerelease == true) {
                warnings += "${effective.version} is a preview (pre-release) build; players must run exactly the same version to join."
            }
        }

        // --- Runtime
        val runtimeType = best?.entry?.runtimeType
        val runtimeChannel = effective?.runtimeChannel
        best?.let { option ->
            why += "Runtime: ${option.entry.runtimeType.label} ${runtimeChannel ?: option.entry.runtimeVersion} — ${option.entry.runtimeDetail.removeSuffix(".")}."
            why += option.entry.reason
            sources += option.entry.sources
            effective?.options.orEmpty().filter { it !== option }.forEach { other ->
                why += "Not recommended: ${other.entry.runtimeType.label} ${other.entry.runtimeVersion} (${other.status.label}) — ${other.entry.reason}"
                sources += other.entry.sources
            }
            option.entry.nativeDependencies
                .filter { dep -> input.device.primaryArch != null && input.device.primaryArch !in dep.archs }
                .forEach { dep -> warnings += "${dep.name} ships for ${dep.archs.joinToString()} only. ${dep.note}" }
        }
        if (runtimeType == RuntimeType.DOTNET && runtimeChannel != null) {
            data.runtime(RuntimeType.DOTNET, runtimeChannel)?.let { info ->
                sources += info.sources
                if (info.eolDate != null && info.eolDate <= input.today) {
                    warnings += ".NET $runtimeChannel reached end of support on ${info.eolDate} (Microsoft release metadata); it gets no more security fixes."
                }
            }
        }

        // --- Distro
        val distroProfile = data.distro(distro.storageKey)
        why += distroReason(distro, input.installed, distroProfile, runtimeType)
        distroProfile?.let { sources += it.sources }

        // --- Architecture
        why += arch.text

        // --- Components (install records only decide installed / missing)
        val components = components(input, effectiveVersion, best, runtimeChannel, distro, distroProfile, catalogEntry)
        components.filter { it.state == ComponentState.CANNOT_INSTALL || it.state == ComponentState.NOT_AVAILABLE }.forEach {
            warnings += "${it.name}: ${it.state.label}." + (it.note?.let { n -> " $n" } ?: "")
        }

        val dependencies = buildList {
            best?.entry?.nativeDependencies?.forEach { add("${it.name} — ${it.archs.joinToString()}") }
            if (runtimeType == RuntimeType.DOTNET && distroProfile != null) {
                add("${distroProfile.displayName} base system has: ${distroProfile.presentPackages.joinToString()}")
            }
        }

        val minMemory = best?.entry?.minMemoryMb
        val memoryNote = if (minMemory == null) {
            "No verified minimum memory for this configuration." +
                (input.device.totalRamBytes?.let { " This device reports ${formatGb(it)} of RAM." } ?: "")
        } else {
            null
        }

        val status = if (best == null || effective == null) {
            CompatStatus.UNKNOWN
        } else {
            CompatStatus.worst(listOf(effective.status, arch.status))
        }
        why += "Nothing here has been tested on this device: statuses come from upstream files and documentation researched on ${data.researchedOn}."

        return Recommendation(
            software = input.software,
            selectedVersion = input.selectedVersion,
            recommendedVersion = recommended?.version,
            recommendedVersionInstalled = recommended?.installed == true,
            effectiveVersion = effectiveVersion,
            selectedStatus = effective?.status,
            runtimeType = runtimeType,
            runtimeVersion = when (runtimeType) {
                RuntimeType.DOTNET -> runtimeChannel
                RuntimeType.MONO -> distroProfile?.monoPackage ?: best?.entry?.runtimeVersion
                else -> best?.entry?.runtimeVersion
            },
            runtimeDetail = best?.entry?.runtimeDetail,
            runtimeOptions = effective?.options.orEmpty(),
            distro = distro,
            distroStatus = distroStatus,
            architecture = arch,
            components = components,
            dependencies = dependencies,
            status = status,
            canSetUpInApp = components.none { it.state == ComponentState.CANNOT_INSTALL || it.state == ComponentState.NOT_AVAILABLE },
            warnings = warnings.distinct(),
            why = why.distinct(),
            sources = sources.toList(),
            researchedOn = data.researchedOn,
            minMemoryMb = minMemory,
            memoryNote = memoryNote,
        )
    }

    private fun candidates(component: ComponentId, catalog: CatalogEntry?, installed: List<InstalledComponent>): List<Candidate> {
        val installedVersions = installed.filter { it.component == component }.map { it.version }.toSet()
        val fromCatalog = catalog?.artifacts.orEmpty().map { Candidate(it.version, it, it.version in installedVersions) }
        val onlyInstalled = installedVersions.filter { v -> fromCatalog.none { it.version == v } }.map { Candidate(it, null, true) }
        return (fromCatalog + onlyInstalled).sortedWith { a, b -> VersionOrder.compare(b.version, a.version) }
    }

    private fun assess(softwareId: String, version: String, input: RecommendationInput): Assessment {
        val entries = data.entriesFor(softwareId, version)
        // The installed tModLoader's own runtimeconfig beats the researched value.
        val installedNeed = input.installed.firstOrNull {
            it.component.id == softwareId && it.version == version
        }?.requiredDotnet
        val options = entries.map { entry ->
            var status = entry.status
            if (entry.runtimeType == RuntimeType.DOTNET) {
                val channel = installedNeed?.let(InstallationsOverview::channelOfVersion) ?: entry.runtimeVersion
                if (channel != DotnetSource.CHANNEL) status = CompatStatus.UNSUPPORTED
            }
            if (!input.device.archs.any { it in entry.supportedArchs }) status = CompatStatus.UNSUPPORTED
            RuntimeOption(entry, status, runtimeInstallable(entry))
        }
        val best = options.sortedWith(
            compareByDescending<RuntimeOption> { it.status.rank }.thenByDescending { it.installableInApp },
        ).firstOrNull()
        val channel = when {
            best?.entry?.runtimeType != RuntimeType.DOTNET -> null
            installedNeed != null -> InstallationsOverview.channelOfVersion(installedNeed)
            else -> best.entry.runtimeVersion
        }
        val reason = when {
            best == null -> "No researched data covers this version."
            best.entry.runtimeType == RuntimeType.DOTNET && channel != DotnetSource.CHANNEL ->
                "It needs .NET $channel; this app offers .NET ${DotnetSource.CHANNEL} only. ${best.entry.reason}"
            else -> best.entry.reason
        }
        return Assessment(version, options, best, best?.status ?: CompatStatus.UNKNOWN, channel, reason)
    }

    private fun runtimeInstallable(entry: CompatEntry): Boolean = when (entry.runtimeType) {
        RuntimeType.DOTNET -> entry.runtimeVersion == DotnetSource.CHANNEL
        RuntimeType.MONO -> data.runtimes.firstOrNull { it.runtimeType == RuntimeType.MONO }?.installableInApp == true
        RuntimeType.MONO_BUNDLED -> false
    }

    /**
     * Terraria: the newest official server, because players must run the same version.
     * tModLoader: the newest stable release whose runtime this app offers and whose status is not
     * Unsupported or Unknown; previews are skipped.
     */
    private fun pickVersion(
        software: ServerSoftware,
        candidates: List<Candidate>,
        assessments: Map<String, Assessment>,
    ): Pair<Candidate?, List<String>> {
        if (candidates.isEmpty()) {
            return null to listOf("No ${software.displayName} versions are known yet (none installed and upstream versions not loaded).")
        }
        return when (software) {
            ServerSoftware.TERRARIA -> {
                val pick = candidates.first()
                pick to listOf(
                    "Version ${pick.version}: the newest official dedicated server listed by terraria.org. " +
                        (data.versionMatching[software.component.id]?.note ?: ""),
                )
            }
            ServerSoftware.TMODLOADER -> {
                val usable = candidates.filter {
                    val a = assessments[it.version]
                    a != null && a.status.rank >= CompatStatus.UNVERIFIED.rank && a.runtimeChannel == DotnetSource.CHANNEL
                }
                val pick = usable.firstOrNull { !it.prerelease } ?: usable.firstOrNull()
                if (pick == null) {
                    return null to listOf(
                        "No known tModLoader version has an ARM64-capable package for .NET ${DotnetSource.CHANNEL} according to the research data.",
                    )
                }
                val reasons = mutableListOf<String>()
                val skippedNewer = candidates.filter { VersionOrder.compare(it.version, pick.version) > 0 }
                val skippedPreviews = skippedNewer.filter { it.prerelease }.map { it.version }
                val skippedOther = skippedNewer.filter { !it.prerelease }.map { it.version }
                reasons += "Version ${pick.version}: the newest ${if (pick.prerelease) "release" else "stable release"} that targets " +
                    ".NET ${DotnetSource.CHANNEL} and ships Linux-arm64 native libraries."
                if (skippedPreviews.isNotEmpty()) reasons += "Skipped newer preview builds: ${skippedPreviews.joinToString()}."
                if (skippedOther.isNotEmpty()) {
                    reasons += "Skipped newer versions that are Unsupported or have no researched ARM64 data: ${skippedOther.joinToString()}."
                }
                data.versionMatching[software.component.id]?.note?.let { reasons += it }
                pick to reasons
            }
        }
    }

    /** Debian 13 (the default) unless only Ubuntu 24.04 is installed, so nothing is downloaded twice. */
    private fun recommendDistro(installed: List<InstalledComponent>): LinuxEnvironment {
        val installedEnvs = LinuxEnvironment.entries.filter { env -> installed.any { it.component == env.component } }
        return when {
            LinuxEnvironment.DEFAULT in installedEnvs || installedEnvs.isEmpty() -> LinuxEnvironment.DEFAULT
            else -> installedEnvs.first()
        }
    }

    private fun distroReason(
        distro: LinuxEnvironment,
        installed: List<InstalledComponent>,
        profile: DistroProfile?,
        runtimeType: RuntimeType?,
    ): String {
        val name = profile?.displayName ?: distro.component.displayName
        val base = if (distro == LinuxEnvironment.DEFAULT) {
            "Linux: $name, the app default."
        } else {
            "Linux: $name, because it is already installed and ${LinuxEnvironment.DEFAULT.component.displayName} is not."
        }
        val detail = when (runtimeType) {
            RuntimeType.DOTNET -> profile?.dotnet8Note?.let { " $it Debian 13 and Ubuntu 24.04 are both on that list; no speed difference is claimed." }
            RuntimeType.MONO -> profile?.monoPackage?.let { " It packages $it." }
            else -> null
        }
        return base + (detail ?: "")
    }

    private fun architecture(device: DeviceProfile, best: RuntimeOption?): ArchitectureCheck {
        val deviceArch = device.primaryArch
        val abis = device.supportedAbis.joinToString().ifEmpty { "no ABIs reported" }
        if (best == null) {
            return ArchitectureCheck(deviceArch, emptyList(), CompatStatus.UNKNOWN, "Architecture: this device is $abis; no researched data for this version.")
        }
        val supported = best.entry.supportedArchs
        val target = device.targetArch
        return when {
            target == null -> ArchitectureCheck(
                deviceArch, supported, CompatStatus.UNSUPPORTED,
                "Architecture: this device/app runs as ${device.appAbi ?: abis}, not arm64-v8a or armeabi-v7a. The app only installs Linux ARM builds.",
            )
            target.compatArch in supported -> ArchitectureCheck(
                deviceArch, supported, best.status,
                "Architecture: this device is $abis; researched architectures for this configuration: ${supported.joinToString()}.",
            )
            else -> ArchitectureCheck(
                deviceArch, supported, CompatStatus.UNSUPPORTED,
                "Architecture: this device is $abis; the package is built for ${supported.joinToString()} only.",
            )
        }
    }

    private fun components(
        input: RecommendationInput,
        version: String?,
        best: RuntimeOption?,
        runtimeChannel: String?,
        distro: LinuxEnvironment,
        distroProfile: DistroProfile?,
        catalogEntry: CatalogEntry?,
    ): List<RequiredComponent> {
        val list = mutableListOf<RequiredComponent>()
        val softwareComponent = input.software.component
        val activeJobs = input.jobs.filter { it.phase.active && it.isArchive }

        // Server software
        if (version != null) {
            val installed = input.installed.firstOrNull { it.component == softwareComponent && it.version == version }
            val artifact = catalogEntry?.artifacts?.firstOrNull { it.version == version }
            val installing = activeJobs.any { it.component == softwareComponent && it.version == version }
            val state = when {
                installed != null -> ComponentState.INSTALLED
                installing -> ComponentState.INSTALLING
                artifact?.notInstallableReason != null -> ComponentState.NOT_AVAILABLE
                else -> ComponentState.MISSING
            }
            val note = when {
                state == ComponentState.NOT_AVAILABLE && best?.entry?.runtimeType == RuntimeType.MONO ->
                    "${artifact?.notInstallableReason} Its managed TerrariaServer.exe would need Mono; Mono can be installed in the Linux environment, but the server files themselves cannot be installed on ARM64."
                state == ComponentState.NOT_AVAILABLE -> artifact?.notInstallableReason
                state == ComponentState.MISSING && artifact == null -> "Not found in the upstream version list."
                else -> null
            }
            list += RequiredComponent(
                RequiredKind.SERVER_SOFTWARE, "${softwareComponent.displayName} $version", softwareComponent, state,
                installed?.version, version, artifact?.takeIf { state == ComponentState.MISSING }, note,
            )
        }

        // Linux environment (the one the wizard has selected, else the recommended one)
        val linux = input.selectedLinux ?: distro
        val linuxComponent = linux.component
        val linuxInstalled = input.installed.firstOrNull { it.component == linuxComponent }
        val linuxArtifact = catalogEntry(input, linuxComponent)?.artifacts
            ?.filter { it.notInstallableReason == null }
            ?.maxWithOrNull { a, b -> VersionOrder.compare(a.version, b.version) }
        list += RequiredComponent(
            RequiredKind.LINUX_ENVIRONMENT, linuxComponent.displayName, linuxComponent,
            when {
                linuxInstalled != null -> ComponentState.INSTALLED
                activeJobs.any { it.component == linuxComponent } -> ComponentState.INSTALLING
                else -> ComponentState.MISSING
            },
            linuxInstalled?.version, linuxArtifact?.version, linuxArtifact?.takeIf { linuxInstalled == null },
            if (linuxInstalled == null && linuxArtifact == null) "Upstream versions are not loaded yet." else null,
        )

        // Runtime
        val entry = best?.entry
        when (entry?.runtimeType) {
            RuntimeType.DOTNET -> {
                val channel = runtimeChannel ?: entry?.runtimeVersion ?: DotnetSource.CHANNEL
                val minimum = input.installed.firstOrNull { it.component == softwareComponent && it.version == version }
                    ?.requiredDotnet ?: "$channel.0"
                val targetDpkgArch = input.device.targetArch?.dpkgArch
                // Any installed runtime of the same channel and matching guest arch is reused.
                val satisfying = input.installed
                    .filter {
                        it.component == ComponentId.DOTNET_RUNTIME &&
                            InstallationsOverview.channelOf(it) == channel &&
                            (targetDpkgArch == null || it.architecture == targetDpkgArch)
                    }
                    .filter { VersionOrder.compare(it.version, minimum) >= 0 }
                    .maxWithOrNull { a, b -> VersionOrder.compare(a.version, b.version) }
                val offered = channel == DotnetSource.CHANNEL
                val artifact = if (offered) {
                    catalogEntry(input, ComponentId.DOTNET_RUNTIME)?.artifacts
                        ?.filter { it.channel == channel || InstallationsOverview.channelOfVersion(it.version) == channel }
                        ?.maxWithOrNull { a, b -> VersionOrder.compare(a.version, b.version) }
                } else {
                    null
                }
                val installing = activeJobs.any {
                    it.component == ComponentId.DOTNET_RUNTIME && (it.channel ?: InstallationsOverview.channelOfVersion(it.version)) == channel
                }
                val state = when {
                    satisfying != null -> ComponentState.INSTALLED
                    !offered -> ComponentState.CANNOT_INSTALL
                    installing -> ComponentState.INSTALLING
                    else -> ComponentState.MISSING
                }
                list += RequiredComponent(
                    RequiredKind.RUNTIME, ".NET Runtime $channel", ComponentId.DOTNET_RUNTIME, state,
                    satisfying?.version, artifact?.version ?: if (offered) "$channel.x (latest)" else null,
                    artifact?.takeIf { state == ComponentState.MISSING },
                    when (state) {
                        ComponentState.INSTALLED -> "Needs Microsoft.NETCore.App $minimum or newer in the $channel line; ${satisfying!!.version} is installed and reused."
                        ComponentState.CANNOT_INSTALL -> "This app offers .NET ${DotnetSource.CHANNEL} only."
                        else -> if (artifact == null) "Upstream versions are not loaded yet." else null
                    },
                )
                list += packageComponent(input, linux, DependencySetId.DOTNET8, RequiredKind.SYSTEM_PACKAGE)
            }
            RuntimeType.MONO -> {
                list += packageComponent(input, linux, DependencySetId.MONO, RequiredKind.RUNTIME)
            }
            RuntimeType.MONO_BUNDLED, null -> Unit
        }
        return list
    }

    /**
     * Distribution packages installed with apt inside [linux]: installed when the distribution's
     * dpkg database lists every package of the set, installing while a dependency job runs, else
     * missing (installable once the distribution is installed and PRoot can run).
     */
    private fun packageComponent(input: RecommendationInput, linux: LinuxEnvironment, setId: DependencySetId, kind: RequiredKind): RequiredComponent {
        val distro = linux.component
        val set = DependencySets.get(distro, setId)!!
        val distroInstalled = input.installed.any { it.component == distro }
        val db = input.distroPackages[distro]
        val missing = if (distroInstalled && db != null) DependencySets.missing(set, db) else set.packageNames
        val installing = input.jobs.any { it.isDependency && it.component == distro && it.dependencySet == setId.id && it.phase.active }
        val state = when {
            distroInstalled && db != null && missing.isEmpty() -> ComponentState.INSTALLED
            installing -> ComponentState.INSTALLING
            else -> ComponentState.MISSING
        }
        val name = when (setId) {
            DependencySetId.DOTNET8 -> "${setId.title} (ICU ${DependencySets.icuMajor(distro)}, OpenSSL, zlib…)"
            DependencySetId.MONO -> "Mono runtime (mono-runtime)"
        }
        val note = when {
            state == ComponentState.INSTALLED -> "All ${set.packageNames.size} packages installed in ${distro.displayName}: ${set.packageNames.joinToString()}."
            !distroInstalled -> "Installed with apt inside ${distro.displayName} once it is installed: ${set.packageNames.joinToString()}."
            !input.packageInstallAvailable -> "Missing: ${missing.joinToString()}. ${input.packageInstallUnavailableReason ?: "Package installs are not available on this device."}"
            else -> "Missing in ${distro.displayName}: ${missing.joinToString()}. Installed with apt inside the Linux environment, never on Android."
        }
        val installedVersion = if (state == ComponentState.INSTALLED) {
            set.packageNames.firstOrNull { it.startsWith("libicu") || it == "mono-runtime" }?.let { db?.get(it) }?.let { "${it.name} ${it.version}" } ?: "installed"
        } else {
            null
        }
        return RequiredComponent(
            kind = kind,
            name = name,
            component = distro,
            state = state,
            installedVersion = installedVersion,
            recommendedVersion = if (state == ComponentState.MISSING) "${missing.size} package${if (missing.size == 1) "" else "s"}" else null,
            artifact = null,
            note = note,
            dependencySet = setId,
            missingPackages = if (state == ComponentState.INSTALLED) emptyList() else missing,
            packagesInstallableNow = distroInstalled && db != null && input.packageInstallAvailable && !installing,
        )
    }

    private fun catalogEntry(input: RecommendationInput, component: ComponentId): CatalogEntry? =
        input.catalog?.firstOrNull { it.component == component }

    private fun formatGb(bytes: Long): String =
        String.format(java.util.Locale.US, "%.1f GB", bytes / (1024.0 * 1024.0 * 1024.0))
}

val ServerSoftware.displayName: String
    get() = when (this) {
        ServerSoftware.TERRARIA -> "Terraria"
        ServerSoftware.TMODLOADER -> "tModLoader"
    }
