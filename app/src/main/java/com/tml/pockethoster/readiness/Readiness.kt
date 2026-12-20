package com.tml.pockethoster.readiness

import com.tml.pockethoster.compat.CompatStatus
import com.tml.pockethoster.domain.LinuxEnvironment
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.install.ComponentId
import com.tml.pockethoster.install.DependencyRecord
import com.tml.pockethoster.install.InstallJob
import com.tml.pockethoster.install.InstallationsOverview
import com.tml.pockethoster.install.InstalledComponent
import com.tml.pockethoster.install.JobPhase
import com.tml.pockethoster.install.VersionOrder
import com.tml.pockethoster.install.component
import com.tml.pockethoster.linux.DependencySet
import com.tml.pockethoster.linux.DependencySetId
import com.tml.pockethoster.linux.DependencySets
import com.tml.pockethoster.linux.DpkgDatabase
import com.tml.pockethoster.linux.GuestArch
import com.tml.pockethoster.linux.NativeCheckReport
import com.tml.pockethoster.linux.NativeLibStatus
import com.tml.pockethoster.linux.ProotAvailability

/**
 * How ready a server profile is to run on this device, from checks done on this device. This is
 * separate from the researched compatibility status ([CompatStatus], compatibility.json), which
 * is shown alongside it and never changed by a check here.
 *
 *  - READY: every required check passed, including a server execution test on this device. No
 *    such test exists yet, so nothing can be Ready in this version of the app.
 *  - UNVERIFIED: every dependency check passed (installed, right architecture, runtime starts),
 *    but the server itself has never been run here, so it is not known to work.
 *  - NEEDS_INSTALLATION: something required is missing and the app can install it.
 *  - NEEDS_ATTENTION: a check failed (install or verification failure, wrong-architecture or
 *    missing native library, runtime that does not start, PRoot missing from this build).
 *  - UNSUPPORTED: cannot work on this device as configured (not ARM64, no ARM64 build, a runtime
 *    the app does not offer).
 */
enum class ReadinessState(val label: String, val rank: Int) {
    UNSUPPORTED("Unsupported", 0),
    NEEDS_ATTENTION("Needs attention", 1),
    NEEDS_INSTALLATION("Needs installation", 2),
    UNVERIFIED("Unverified", 3),
    READY("Ready", 4),
}

enum class CheckStatus(val label: String) {
    PASSED("Passed"),
    MISSING("Missing"),
    FAILED("Failed"),
    UNSUPPORTED("Unsupported"),
    NOT_CHECKED("Not checked yet"),
    /** Passed, with an optional limitation (e.g. Steam unavailable). */
    LIMITED("Passed with limitations"),
}

data class ReadinessCheck(val id: String, val label: String, val status: CheckStatus, val detail: String)

/** The result of a .NET run inside a distribution, saved per distribution and runtime version. */
data class RuntimeCheckRecord(
    val distroId: String,
    val dotnetVersion: String,
    val ok: Boolean,
    /** "Microsoft.NETCore.App 8.0.34", … from dotnet --list-runtimes. */
    val runtimes: List<String>,
    val hostArchitecture: String?,
    /** True when the managed check program ran and reported ICU in use. */
    val icu: Boolean?,
    val processArchitecture: String?,
    val frameworkDescription: String?,
    val gcHeapHardLimit: String?,
    val detail: String,
    val checkedAtMillis: Long,
)

/** Everything one readiness evaluation looks at; gathered by the caller, so this stays pure. */
data class ReadinessInput(
    val profileId: String,
    val software: ServerSoftware,
    val softwareVersion: String?,
    val linux: LinuxEnvironment?,
    /** The .NET runtime version saved in the profile at creation. */
    val profileDotnet: String?,
    val deviceAbis: List<String>,
    val installed: List<InstalledComponent>,
    val jobs: List<InstallJob>,
    /** The profile's distribution dpkg database, or null when it is not installed. */
    val dpkg: DpkgDatabase?,
    val dependencyRecords: List<DependencyRecord>,
    val proot: ProotAvailability,
    val runtimeCheck: RuntimeCheckRecord?,
    /** Native libraries of the installed server software, null when not installed or not checked. */
    val softwareNatives: NativeCheckReport?,
    /** Native libraries of the .NET runtime, null when not installed or not checked. */
    val runtimeNatives: NativeCheckReport?,
    /** From the recommendation engine (compatibility.json), shown alongside, never changed. */
    val compatStatus: CompatStatus,
    val compatReason: String?,
    /** True when the profile enables Public IP hosting (`frpc`). */
    val publicIpEnabled: Boolean = false,
    /** True only after a real server execution test on this device. None exists yet. */
    val serverExecutionVerified: Boolean = false,
    val nowMillis: Long,
    val targetArch: GuestArch = GuestArch.ARM64,
)

data class ReadinessReport(
    val profileId: String,
    val state: ReadinessState,
    val checks: List<ReadinessCheck>,
    /** Short reasons for the state, most important first. */
    val blockers: List<String>,
    val explanation: String,
    val compatStatus: CompatStatus,
    val software: String,
    val distro: String?,
    val cpuArchitecture: String,
    val requiredRuntime: String?,
    val detectedRuntime: String?,
    val requiredPackages: List<String>,
    val missingPackages: List<String>,
    val nativeSummary: String?,
    /** When the newest device check (dependency verification or runtime run) happened. */
    val lastVerifiedAtMillis: Long?,
    val checkedAtMillis: Long,
)

object ReadinessEngine {
    const val NO_EXECUTION_TEST =
        "Dependencies were checked on this device, but the server itself has never been started here: this app " +
            "has no server launcher yet. It stays Unverified until a real server run on this device succeeds."

    fun evaluate(input: ReadinessInput): ReadinessReport {
        val checks = mutableListOf<ReadinessCheck>()
        val arm64 = "arm64-v8a" in input.deviceAbis
        val arm32 = "armeabi-v7a" in input.deviceAbis
        val supportedArm = arm64 || arm32
        val cpu = input.deviceAbis.firstOrNull() ?: "unknown"
        val linux = input.linux
        val distro = linux?.component
        val softwareComponent = input.software.component

        // Device
        checks += when {
            arm64 -> ReadinessCheck("device", "CPU architecture", CheckStatus.PASSED, "This device runs arm64-v8a (${input.deviceAbis.joinToString()}).")
            arm32 -> ReadinessCheck("device", "CPU architecture", CheckStatus.PASSED, "This device runs armeabi-v7a (${input.deviceAbis.joinToString()}).")
            else -> ReadinessCheck("device", "CPU architecture", CheckStatus.UNSUPPORTED, "This device reports ${input.deviceAbis.joinToString().ifEmpty { "no ABIs" }}; only arm64-v8a and armeabi-v7a are supported.")
        }

        // Server software
        val software = input.installed.filter { it.component == softwareComponent }
            .let { list -> input.softwareVersion?.let { v -> list.firstOrNull { it.version == v } } ?: list.maxWithOrNull { a, b -> VersionOrder.compare(a.version, b.version) } }
        checks += when {
            input.software == ServerSoftware.TERRARIA && software != null -> ReadinessCheck(
                "software", "Terraria ${software.version}", CheckStatus.PASSED,
                "Server files installed (TerrariaServer.exe and FNA.dll from the official Linux package, run with Mono).",
            )
            input.software == ServerSoftware.TERRARIA -> ReadinessCheck(
                "software", "Terraria ${input.softwareVersion ?: ""}".trim(), CheckStatus.MISSING,
                "Server files not installed. Install them in Profile → Installations.",
            )
            software != null -> ReadinessCheck("software", "tModLoader ${software.version}", CheckStatus.PASSED, "Installed (${software.architecture}).")
            else -> ReadinessCheck("software", "tModLoader ${input.softwareVersion ?: ""}".trim(), CheckStatus.MISSING, "Not installed. Install it in Profile → Installations.")
        }

        // Linux environment
        val distroInstalled = distro?.let { d -> input.installed.firstOrNull { it.component == d } }
        checks += when {
            linux == null -> ReadinessCheck("distro", "Linux environment", CheckStatus.MISSING, "This profile has no Linux environment; edit it or create a new profile.")
            distroInstalled == null -> ReadinessCheck("distro", distro!!.displayName, CheckStatus.MISSING, "Not installed.")
            else -> ReadinessCheck("distro", distro!!.displayName, CheckStatus.PASSED, "Installed (${distroInstalled.version}, ${distroInstalled.architecture}).")
        }

        // PRoot
        checks += when (val p = input.proot) {
            ProotAvailability.Available -> ReadinessCheck("proot", "PRoot", CheckStatus.PASSED, "Bundled PRoot (${input.targetArch.dpkgArch}) is present.")
            is ProotAvailability.Unavailable -> ReadinessCheck("proot", "PRoot", if (supportedArm && !p.unsupportedAbi) CheckStatus.FAILED else CheckStatus.UNSUPPORTED, p.reason)
        }

        // Public IP tunnel client (only checked when Public IP hosting is enabled on the profile)
        if (input.publicIpEnabled) {
            val frpcInstalled = input.installed.firstOrNull { it.component == ComponentId.FRP_CLIENT }
            checks += if (frpcInstalled != null) {
                ReadinessCheck(
                    "frpc",
                    "Public IP tunnel (frpc)",
                    CheckStatus.PASSED,
                    "Installed (${frpcInstalled.version}, ${frpcInstalled.architecture}).",
                )
            } else {
                ReadinessCheck(
                    "frpc",
                    "Public IP tunnel (frpc)",
                    CheckStatus.MISSING,
                    "Public IP is enabled, but frpc is not installed. Install it in Profile → Installations.",
                )
            }
        }

        // Runtime and its packages
        var requiredRuntime: String? = null
        var detectedRuntime: String? = null
        var requiredPackages = emptyList<String>()
        var missingPackages = emptyList<String>()
        val setId = if (input.software == ServerSoftware.TERRARIA) DependencySetId.MONO else DependencySetId.DOTNET8
        if (input.software == ServerSoftware.TMODLOADER) {
            val need = software?.requiredDotnet
            val channel = need?.let(InstallationsOverview::channelOfVersion) ?: "8.0"
            requiredRuntime = ".NET ${need ?: "$channel.x"} (Microsoft.NETCore.App)"
            val dotnet = input.installed.filter {
                it.component == ComponentId.DOTNET_RUNTIME &&
                    InstallationsOverview.channelOf(it) == channel &&
                    it.architecture == input.targetArch.dpkgArch
            }
                .filter { need == null || VersionOrder.compare(it.version, need) >= 0 }
                .maxWithOrNull { a, b -> VersionOrder.compare(a.version, b.version) }
            detectedRuntime = dotnet?.let { ".NET ${it.version}" }
            checks += when {
                channel != "8.0" -> ReadinessCheck("runtime", ".NET $channel", CheckStatus.UNSUPPORTED, "This tModLoader needs .NET $channel; the app offers .NET 8 only.")
                dotnet == null -> ReadinessCheck("runtime", ".NET 8 runtime", CheckStatus.MISSING, "No .NET 8 runtime${need?.let { " ≥ $it" } ?: ""} is installed.")
                else -> ReadinessCheck("runtime", ".NET ${dotnet.version}", CheckStatus.PASSED, "Installed and shared by all Linux environments (.NET 8 reached end of support on 2026-11-10).")
            }
        } else {
            requiredRuntime = "Mono (distribution package)"
        }
        val set: DependencySet? = distro?.let { DependencySets.get(it, setId) }
        if (set != null) {
            requiredPackages = set.packageNames
            val db = input.dpkg
            val record = input.dependencyRecords.firstOrNull { it.distro == distro && it.setId == setId.id }
            val job = input.jobs.filter { it.isDependency && it.component == distro && it.dependencySet == setId.id }.maxByOrNull { it.updatedAtMillis }
            missingPackages = if (db != null && distroInstalled != null) DependencySets.missing(set, db) else set.packageNames
            checks += when {
                distroInstalled == null || db == null -> ReadinessCheck("packages", set.id.title, CheckStatus.MISSING, "Installed inside ${distro.displayName} after it is installed: ${set.packageNames.joinToString()}.")
                job != null && job.phase.active -> ReadinessCheck("packages", set.id.title, CheckStatus.MISSING, "Installing (${job.phaseLabel}).")
                missingPackages.isNotEmpty() && job?.phase == JobPhase.FAILED -> ReadinessCheck("packages", set.id.title, CheckStatus.FAILED, "Install failed: ${job.error ?: "see Installations"}. Missing: ${missingPackages.joinToString()}.")
                missingPackages.isNotEmpty() -> ReadinessCheck("packages", set.id.title, CheckStatus.MISSING, "Missing in ${distro.displayName}: ${missingPackages.joinToString()}.")
                record != null && !record.verified -> ReadinessCheck("packages", set.id.title, CheckStatus.FAILED, "Installed, but verification failed: " + record.items.filter { !it.ok }.joinToString("; ") { "${it.name}: ${it.detail}" })
                else -> {
                    val expectedArch = distroInstalled?.architecture ?: input.targetArch.dpkgArch
                    val wrongArch = set.packageNames.mapNotNull { db.get(it) }.filter { it.architecture != expectedArch && it.architecture != "all" }
                    if (wrongArch.isNotEmpty()) {
                        ReadinessCheck("packages", set.id.title, CheckStatus.FAILED, "Wrong architecture: " + wrongArch.joinToString { "${it.name} (${it.architecture})" })
                    } else {
                        ReadinessCheck(
                            "packages", set.id.title, CheckStatus.PASSED,
                            "All installed ($expectedArch/all) per dpkg" + (record?.let { "; verified ${if (it.verified) "OK" else "with failures"}" } ?: "; not verified by the app yet"),
                        )
                    }
                }
            }
            if (input.software == ServerSoftware.TERRARIA) {
                val mono = db?.get("mono-runtime")?.takeIf { it.installed }
                detectedRuntime = mono?.let { "mono-runtime ${it.version} (${it.architecture})" }
            }
        }

        // .NET actually starting inside the distribution
        if (input.software == ServerSoftware.TMODLOADER) {
            val rc = input.runtimeCheck
            checks += when {
                rc == null -> ReadinessCheck("runtime-run", ".NET runs in ${distro?.displayName ?: "Linux"}", CheckStatus.NOT_CHECKED, "Not checked yet. Use Check now after installing the .NET 8 dependencies.")
                !rc.ok -> ReadinessCheck("runtime-run", ".NET runs in ${distro?.displayName ?: "Linux"}", CheckStatus.FAILED, rc.detail)
                rc.icu == false -> ReadinessCheck("runtime-run", ".NET runs in ${distro?.displayName ?: "Linux"}", CheckStatus.FAILED, "ICU is not in use. ${rc.detail}")
                else -> ReadinessCheck(
                    "runtime-run", ".NET runs in ${distro?.displayName ?: "Linux"}", CheckStatus.PASSED,
                    listOfNotNull(rc.frameworkDescription, rc.processArchitecture?.let { "process $it" }, if (rc.icu == true) "ICU loaded" else null, rc.gcHeapHardLimit?.let { "GC heap limit $it" }).joinToString(", "),
                )
            }
            if (rc != null && detectedRuntime != null && rc.runtimes.none { it.endsWith(detectedRuntime.removePrefix(".NET ")) }) {
                // The check ran with another runtime version than the installed one.
                checks.removeAt(checks.lastIndex)
                checks += ReadinessCheck("runtime-run", ".NET runs in ${distro?.displayName ?: "Linux"}", CheckStatus.NOT_CHECKED, "The last check used another .NET version; check again.")
            }
        }

        // Native libraries
        val nativeSummary = nativeSummary(input.softwareNatives, input.runtimeNatives)
        input.softwareNatives?.let { r -> checks += nativeCheck("software-natives", "tModLoader native libraries", r) }
        input.runtimeNatives?.let { r -> checks += nativeCheck("runtime-natives", ".NET native libraries", r) }
        if (input.software == ServerSoftware.TMODLOADER && software != null && input.softwareNatives == null) {
            checks += ReadinessCheck("software-natives", "tModLoader native libraries", CheckStatus.NOT_CHECKED, "Not checked yet.")
        }

        // State
        val blockers = mutableListOf<String>()
        val unsupported = checks.filter { it.status == CheckStatus.UNSUPPORTED }
        val failed = checks.filter { it.status == CheckStatus.FAILED }
        val missing = checks.filter { it.status == CheckStatus.MISSING }
        val notChecked = checks.filter { it.status == CheckStatus.NOT_CHECKED }
        val state = when {
            unsupported.isNotEmpty() || input.compatStatus == CompatStatus.UNSUPPORTED -> ReadinessState.UNSUPPORTED
            failed.isNotEmpty() -> ReadinessState.NEEDS_ATTENTION
            missing.isNotEmpty() -> ReadinessState.NEEDS_INSTALLATION
            notChecked.isNotEmpty() -> ReadinessState.NEEDS_ATTENTION
            input.serverExecutionVerified -> ReadinessState.READY
            else -> ReadinessState.UNVERIFIED
        }
        unsupported.forEach { blockers += "${it.label}: ${it.detail}" }
        if (input.compatStatus == CompatStatus.UNSUPPORTED && unsupported.isEmpty()) {
            blockers += "Compatibility data: Unsupported. ${input.compatReason.orEmpty()}".trim()
        }
        failed.forEach { blockers += "${it.label}: ${it.detail}" }
        missing.forEach { blockers += "${it.label}: ${it.detail}" }
        notChecked.forEach { blockers += "${it.label}: ${it.detail}" }
        val explanation = when (state) {
            ReadinessState.READY -> "Every required check passed, including a server run on this device."
            ReadinessState.UNVERIFIED -> NO_EXECUTION_TEST
            ReadinessState.NEEDS_INSTALLATION -> "Something required is not installed yet; install it from the list below."
            ReadinessState.NEEDS_ATTENTION -> "A check failed or has not run yet; see the details below."
            ReadinessState.UNSUPPORTED -> "This configuration cannot run on this device."
        }
        val lastVerified = listOfNotNull(
            input.runtimeCheck?.checkedAtMillis,
            input.dependencyRecords.filter { it.distro == distro }.maxOfOrNull { it.verifiedAtMillis },
            input.softwareNatives?.checkedAtMillis,
        ).maxOrNull()
        return ReadinessReport(
            profileId = input.profileId,
            state = state,
            checks = checks,
            blockers = blockers,
            explanation = explanation,
            compatStatus = input.compatStatus,
            software = listOfNotNull(if (input.software == ServerSoftware.TERRARIA) "Terraria" else "tModLoader", input.softwareVersion).joinToString(" "),
            distro = distro?.displayName,
            cpuArchitecture = cpu,
            requiredRuntime = requiredRuntime,
            detectedRuntime = detectedRuntime,
            requiredPackages = requiredPackages,
            missingPackages = missingPackages,
            nativeSummary = nativeSummary,
            lastVerifiedAtMillis = lastVerified,
            checkedAtMillis = input.nowMillis,
        )
    }

    private fun nativeCheck(id: String, label: String, r: NativeCheckReport): ReadinessCheck {
        val required = r.requiredProblems
        val limited = r.optionalLimitations
        return when {
            required.isNotEmpty() -> ReadinessCheck(
                id, label, CheckStatus.FAILED,
                required.joinToString("; ") { lib ->
                    val deps = lib.needed.filter { it.lookup != com.tml.pockethoster.linux.DependencyLookup.FOUND }
                    "${lib.path.substringAfterLast('/')}: ${lib.status.label}" +
                        (if (deps.isNotEmpty()) " (" + deps.joinToString { "${it.name} ${it.lookup.label}" } + ")" else "") +
                        (if (lib.status == NativeLibStatus.WRONG_ARCH && lib.machine != null) " — ${lib.machine.label}" else "")
                },
            )
            limited.isNotEmpty() -> ReadinessCheck(
                id, label, CheckStatus.LIMITED,
                "${r.libraries.size - limited.size} of ${r.libraries.size} usable. Optional: " +
                    limited.joinToString("; ") { "${it.path.substringAfterLast('/')} (${it.note ?: it.status.label})" },
            )
            else -> ReadinessCheck(id, label, CheckStatus.PASSED, "${r.libraries.size} libraries, all AArch64 with their dependencies found.")
        }
    }

    private fun nativeSummary(software: NativeCheckReport?, runtime: NativeCheckReport?): String? {
        if (software == null && runtime == null) return null
        fun s(name: String, r: NativeCheckReport) =
            "$name: ${r.libraries.count { it.status == NativeLibStatus.OK }} compatible, ${r.requiredProblems.size} problems, ${r.optionalLimitations.size} optional limitations"
        return listOfNotNull(software?.let { s("tModLoader", it) }, runtime?.let { s(".NET", it) }).joinToString("; ")
    }
}
