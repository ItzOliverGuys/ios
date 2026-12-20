package com.tml.pockethoster.install

import com.tml.pockethoster.linux.GuestArch

/** What the installer needs to know about the phone and app ABI. */
data class DeviceInfo(
    val supportedAbis: List<String>,
    val freeBytes: Long,
    val appAbi: String? = null,
) {
    val targetArch: GuestArch? get() = GuestArch.forAndroid(supportedAbis, appAbi)
    val isSupportedArm: Boolean get() = targetArch != null
    val isArm64: Boolean get() = targetArch == GuestArch.ARM64
}

object CompatibilityChecker {
    const val TMODLOADER_UNVERIFIED =
        "Not verified on Android ARM. tModLoader is a .NET program; releases from 2025.09.2.19 on also ship Linux-arm64 " +
            "native libraries (FNA, SDL2), older ones only x86-64, and Steamworks (libsteam_api) is x86-64 only. Installing " +
            "stores the server files and checks what the device needs."

    const val TERRARIA_UNVERIFIED =
        "Runs TerrariaServer.exe from the official Linux package with the distribution's Mono (installed with apt when a " +
            "Terraria server exists) and -nogns, because the package's native libraries are x86-64. Only those managed files " +
            "(about 5–8 MB) are downloaded from terraria.org. Not yet verified on a phone."

    /** Bytes an install needs free: the download plus its unpacked size (estimated). */
    fun requiredBytes(artifact: RemoteArtifact): Long? =
        artifact.sizeBytes?.let { (it + it * artifact.component.expansionFactor).toLong() }

    fun evaluate(artifact: RemoteArtifact, device: DeviceInfo): Compatibility {
        artifact.notInstallableReason?.let { return Compatibility.Incompatible(it) }
        if (artifact.format == null) return Compatibility.Incompatible("Upstream package format is not supported")
        val target = device.targetArch
        if (target == null) {
            val abiNote = device.appAbi?.let { "$it on ${device.supportedAbis.joinToString().ifEmpty { "unknown" }}" }
                ?: device.supportedAbis.joinToString().ifEmpty { "no ABIs" }
            return Compatibility.Incompatible(
                "This device/app runs as $abiNote, not arm64-v8a or armeabi-v7a. " +
                    "These are Linux ARM builds.",
            )
        }
        val arch = artifact.architecture
        if (artifact.component != ComponentId.TMODLOADER_SERVER &&
            artifact.component != ComponentId.TERRARIA_SERVER &&
            arch != target.dpkgArch
        ) {
            return Compatibility.Incompatible("Upstream build is $arch, not ${target.dpkgArch}")
        }
        val required = requiredBytes(artifact)
        if (required != null && device.freeBytes < required) {
            return Compatibility.Incompatible(
                "Needs about ${Bytes.format(required)} free (download and unpacked files); ${Bytes.format(device.freeBytes)} is available",
            )
        }
        if (artifact.component == ComponentId.TMODLOADER_SERVER) return Compatibility.Unverified(TMODLOADER_UNVERIFIED)
        if (artifact.component == ComponentId.TERRARIA_SERVER) return Compatibility.Unverified(TERRARIA_UNVERIFIED)
        return Compatibility.Compatible
    }
}

enum class LineStatus(val label: String) {
    INSTALLED("Installed"),
    NOT_INSTALLED("Not installed"),
    UPDATE_AVAILABLE("Update available"),
    IN_PROGRESS("Installing"),
    PAUSED("Paused"),
    FAILED("Install failed"),
    NOT_COMPATIBLE("Not compatible with this device"),
    UNKNOWN("Checking versions…"),
}

enum class LineAction { INSTALL, UPDATE, PAUSE, RESUME, CANCEL, RETRY }

/**
 * One card on the Installations screen: a product line (a distribution, a .NET channel,
 * Terraria, tModLoader) with what is installed, what upstream offers and what can be done.
 */
data class InstallationLine(
    val key: String,
    val component: ComponentId,
    val title: String,
    val installed: List<InstalledComponent>,
    /** Newest installable version upstream offers, if any. */
    val latest: RemoteArtifact?,
    /** Every version upstream lists for this line, newest first (installable or not). */
    val versions: List<RemoteArtifact>,
    val compatibility: Compatibility?,
    val job: InstallJob?,
    val status: LineStatus,
    val statusText: String,
    val actions: Set<LineAction>,
    /** Removal is offered per installed version, and only while no job touches the line. */
    val canRemove: Boolean,
    val notes: List<String>,
    val catalogError: String?,
) {
    val displayVersion: String? get() = installed.firstOrNull()?.version ?: latest?.version ?: versions.firstOrNull()?.version
    val architecture: String get() = installed.firstOrNull()?.architecture ?: latest?.architecture ?: versions.firstOrNull()?.architecture ?: "arm64"
}

data class InstallationSection(val category: ComponentCategory, val lines: List<InstallationLine>)

object InstallationsOverview {
    fun build(
        catalog: List<CatalogEntry>?,
        installed: List<InstalledComponent>,
        jobs: List<InstallJob>,
        device: DeviceInfo,
    ): List<InstallationSection> {
        // Dependency jobs (apt inside a distribution) have their own lines (DependencyOverview).
        val jobs = jobs.filter { it.isArchive }
        fun entry(c: ComponentId) = catalog?.firstOrNull { it.component == c }
        val lines = mutableListOf<InstallationLine>()

        for (c in listOf(ComponentId.DEBIAN_13, ComponentId.UBUNTU_24_04)) {
            val e = entry(c)
            lines += line(c.id, c, c.displayName, e?.artifacts.orEmpty(), installed.filter { it.component == c }, jobs.filter { it.component == c }, device, catalog == null, e?.error)
        }

        val dotnetEntry = entry(ComponentId.DOTNET_RUNTIME)
        val dotnetInstalled = installed.filter { it.component == ComponentId.DOTNET_RUNTIME }
        // Only the offered channel (8.0) gets a line by default. A runtime of another channel
        // installed by an earlier version (e.g. 10.0) still gets its own line, so it stays
        // visible and can be removed by the user; it is never deleted automatically.
        val channels = (DotnetSource.CHANNELS + dotnetInstalled.map { channelOf(it) }).distinct().sortedWith(VersionOrder)
        for (ch in channels) {
            val artifacts = dotnetEntry?.artifacts.orEmpty().filter { it.channel == ch }
            val inChannel = dotnetInstalled.filter { channelOf(it) == ch }
            val chJobs = jobs.filter { it.component == ComponentId.DOTNET_RUNTIME && (it.channel ?: channelOfVersion(it.version)) == ch }
            val notes = mutableListOf<String>()
            artifacts.firstOrNull()?.let { a ->
                if (a.isEndOfLife) notes += ".NET $ch reached end of support${a.eolDate?.let { " on ${it.take(10)}" } ?: ""} (Microsoft metadata). It gets no more security fixes."
                else if (a.eolDate != null) notes += "Supported until ${a.eolDate.take(10)} (${a.supportPhase})."
            }
            val tmlNeeds = installed.filter { it.component == ComponentId.TMODLOADER_SERVER }.mapNotNull { it.requiredDotnet }.distinct()
            tmlNeeds.filter { channelOfVersion(it) == ch }.forEach { notes += "Required by an installed tModLoader (Microsoft.NETCore.App $it)." }
            lines += line(
                "dotnet-$ch", ComponentId.DOTNET_RUNTIME, ".NET Runtime $ch", artifacts, inChannel, chJobs, device,
                catalog == null, dotnetEntry?.error, notes,
            )
        }

        val terraria = entry(ComponentId.TERRARIA_SERVER)
        lines += line(
            "terraria", ComponentId.TERRARIA_SERVER, ComponentId.TERRARIA_SERVER.displayName, terraria?.artifacts.orEmpty(),
            installed.filter { it.component == ComponentId.TERRARIA_SERVER }, jobs.filter { it.component == ComponentId.TERRARIA_SERVER },
            device, catalog == null, terraria?.error,
        )

        val tml = entry(ComponentId.TMODLOADER_SERVER)
        val tmlInstalled = installed.filter { it.component == ComponentId.TMODLOADER_SERVER }
        val tmlNotes = mutableListOf<String>()
        val dotnetVersions = dotnetInstalled.map { it.version }
        tmlInstalled.forEach { inst ->
            val need = inst.requiredDotnet
            tmlNotes += if (need == null) {
                "${inst.version}: required .NET version not found in tModLoader.runtimeconfig.json."
            } else {
                val ch = channelOfVersion(need)
                val match = dotnetVersions.filter { channelOfVersion(it) == ch && VersionOrder.compare(it, need) >= 0 }.maxWithOrNull(VersionOrder)
                "${inst.version} requires .NET $need (from tModLoader.runtimeconfig.json): " +
                    (match?.let { ".NET $it is installed." } ?: "no matching .NET $ch runtime is installed.")
            }
        }
        if (tmlInstalled.isEmpty()) tmlNotes += "The required .NET version is read from tModLoader.runtimeconfig.json after download."
        lines += line(
            "tmodloader", ComponentId.TMODLOADER_SERVER, ComponentId.TMODLOADER_SERVER.displayName,
            tml?.artifacts.orEmpty(), tmlInstalled, jobs.filter { it.component == ComponentId.TMODLOADER_SERVER },
            device, catalog == null, tml?.error, tmlNotes,
            preferStable = true,
        )

        val frp = entry(ComponentId.FRP_CLIENT)
        val frpNotes = listOf(
            "Reverse-tunnels TCP connections from a public frps relay to your server behind CGNAT. Works for both Terraria and tModLoader.",
        )
        lines += line(
            ComponentId.FRP_CLIENT.id, ComponentId.FRP_CLIENT, ComponentId.FRP_CLIENT.displayName,
            frp?.artifacts.orEmpty(), installed.filter { it.component == ComponentId.FRP_CLIENT },
            jobs.filter { it.component == ComponentId.FRP_CLIENT },
            device, catalog == null, frp?.error, frpNotes,
            preferStable = true,
        )

        return ComponentCategory.entries.map { cat -> InstallationSection(cat, lines.filter { it.component.category == cat }) }
    }

    private fun line(
        key: String,
        component: ComponentId,
        title: String,
        artifacts: List<RemoteArtifact>,
        installedHere: List<InstalledComponent>,
        jobsHere: List<InstallJob>,
        device: DeviceInfo,
        loading: Boolean,
        catalogError: String?,
        notes: List<String> = emptyList(),
        preferStable: Boolean = false,
    ): InstallationLine {
        val versions = artifacts.sortedWith { a, b -> VersionOrder.compare(b.version, a.version) }
        val installable = versions.filter { it.notInstallableReason == null }
        val latest = (if (preferStable) installable.firstOrNull { !it.prerelease } else null) ?: installable.firstOrNull()
        val reference = latest ?: versions.firstOrNull()
        val compatibility = reference?.let { CompatibilityChecker.evaluate(it, device) }
        val installedSorted = installedHere.sortedWith { a, b -> VersionOrder.compare(b.version, a.version) }
        val newestInstalled = installedSorted.firstOrNull()
        val job = jobsHere.filter { !it.phase.finished }.maxByOrNull { it.createdAtMillis }
            ?: jobsHere.filter { it.phase == JobPhase.FAILED }.maxByOrNull { it.updatedAtMillis }
        val updateAvailable = newestInstalled != null && latest != null && VersionOrder.compare(latest.version, newestInstalled.version) > 0
        val canInstall = compatibility?.installable == true && latest != null

        val status = when {
            job != null && job.phase.active -> LineStatus.IN_PROGRESS
            job?.phase == JobPhase.PAUSED -> LineStatus.PAUSED
            newestInstalled != null && updateAvailable && compatibility?.installable == true -> LineStatus.UPDATE_AVAILABLE
            newestInstalled != null -> LineStatus.INSTALLED
            job?.phase == JobPhase.FAILED -> LineStatus.FAILED
            compatibility is Compatibility.Incompatible -> LineStatus.NOT_COMPATIBLE
            loading -> LineStatus.UNKNOWN
            else -> LineStatus.NOT_INSTALLED
        }
        val statusText = when (status) {
            LineStatus.IN_PROGRESS -> job!!.phase.label + (job.downloadFraction?.takeIf { job.phase == JobPhase.DOWNLOADING }?.let { " · ${(it * 100).toInt()}%" } ?: "")
            LineStatus.NOT_COMPATIBLE -> when {
                !device.isSupportedArm -> "Not compatible with this device"
                reference?.notInstallableReason != null -> status.label
                else -> "Cannot install"
            }
            LineStatus.UPDATE_AVAILABLE -> "Update available: ${latest!!.version}"
            else -> status.label
        }
        val actions = mutableSetOf<LineAction>()
        when {
            job != null && job.phase.active -> {
                actions += LineAction.CANCEL
                if (job.phase == JobPhase.DOWNLOADING && job.rangeSupported == true) actions += LineAction.PAUSE
            }
            job?.phase == JobPhase.PAUSED -> actions += setOf(LineAction.RESUME, LineAction.CANCEL)
            else -> {
                if (job?.phase == JobPhase.FAILED && compatibility?.installable == true && newestInstalled == null) actions += LineAction.RETRY
                else if (canInstall && newestInstalled == null) actions += LineAction.INSTALL
                if (canInstall && updateAvailable) actions += LineAction.UPDATE
            }
        }
        val allNotes = notes.toMutableList()
        if (catalogError != null) allNotes += "Could not load versions: $catalogError"
        if (job?.phase == JobPhase.FAILED) job.error?.let { allNotes += it }
        if (job?.phase == JobPhase.PAUSED) job.pauseReason?.let { allNotes += it }
        return InstallationLine(
            key = key,
            component = component,
            title = title,
            installed = installedSorted,
            latest = latest,
            versions = versions,
            compatibility = compatibility,
            job = job,
            status = status,
            statusText = statusText,
            actions = actions,
            canRemove = job == null || !job.phase.active,
            notes = allNotes,
            catalogError = catalogError,
        )
    }

    fun channelOf(installed: InstalledComponent): String = installed.channel ?: channelOfVersion(installed.version)

    fun channelOfVersion(version: String): String = version.split('.').take(2).joinToString(".")
}
