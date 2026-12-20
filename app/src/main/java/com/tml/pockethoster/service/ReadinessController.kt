package com.tml.pockethoster.service

import android.content.Context
import android.os.Build
import com.tml.pockethoster.compat.CompatStatus
import com.tml.pockethoster.compat.CompatibilityData
import com.tml.pockethoster.compat.DeviceProfile
import com.tml.pockethoster.compat.RecommendationEngine
import com.tml.pockethoster.compat.RecommendationInput
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.install.ComponentId
import com.tml.pockethoster.install.component
import com.tml.pockethoster.linux.DependencySetId
import com.tml.pockethoster.linux.DependencySets
import com.tml.pockethoster.linux.DotnetNatives
import com.tml.pockethoster.linux.GuestArch
import com.tml.pockethoster.linux.GuestFs
import com.tml.pockethoster.linux.NativeLibraryChecker
import com.tml.pockethoster.linux.ProotAvailability
import com.tml.pockethoster.linux.TModLoaderNatives
import com.tml.pockethoster.readiness.ReadinessEngine
import com.tml.pockethoster.readiness.ReadinessInput
import com.tml.pockethoster.readiness.ReadinessReport
import com.tml.pockethoster.readiness.ReadinessStore
import java.io.File
import java.time.LocalDate

/**
 * Gathers a server profile's readiness inputs on this device (install records, the distribution's
 * dpkg database, native library checks, PRoot, the last .NET run) and evaluates them with the
 * pure [ReadinessEngine]. Results are saved with timestamps in filesDir/readiness, apart from
 * the bundled compatibility data. Call off the main thread.
 */
object ReadinessController {
    fun evaluate(context: Context, server: ServerConfig, snapshot: InstallationsSnapshot, compat: CompatibilityData?): ReadinessReport {
        val app = context.applicationContext
        val store = ReadinessStore(app.filesDir)
        val linux = server.linuxEnvironment
        val distro = linux?.component
        val abis = Build.SUPPORTED_ABIS.toList()
        val appAbi = LinuxTools.appAbi(app)
        val targetArch = LinuxTools.targetArch(app) ?: GuestArch.ARM64
        val distroInstalled = distro?.let { d -> snapshot.installed.firstOrNull { it.component == d } }
        val rootfs = distro?.let { LinuxTools.rootfs(app, it) }
        val guest = if (distroInstalled != null && rootfs != null) GuestFs(rootfs) else null
        val checker = NativeLibraryChecker(guest, targetArch = targetArch)

        val softwareInstall = snapshot.installed.filter { it.component == server.software.component }
            .firstOrNull { it.version == server.version }
        val softwareNatives = if (server.software == ServerSoftware.TMODLOADER && softwareInstall != null && guest != null) {
            val dir = File(app.filesDir, softwareInstall.relativePath)
            runCatching {
                val searchDirs = if (targetArch == GuestArch.ARM64) listOf(File(dir, TModLoaderNatives.ARM64_DIR)) else emptyList()
                checker.check(dir, TModLoaderNatives.filesToCheck(dir, targetArch), searchDirs, TModLoaderNatives.optional)
            }.getOrNull()
        } else {
            null
        }
        val dotnet = LinuxTools.dotnet8(snapshot.installed, targetArch)
        val runtimeNatives = if (server.software == ServerSoftware.TMODLOADER && dotnet != null && guest != null) {
            val dir = File(app.filesDir, dotnet.relativePath)
            runCatching { checker.check(dir, DotnetNatives.filesToCheck(dir), DotnetNatives.searchDirs(dir), DotnetNatives.optional) }.getOrNull()
        } else {
            null
        }
        val runtimeCheck = if (distro != null && dotnet != null) store.loadRuntimeCheck(distro.id, dotnet.version) else null
        val (compatStatus, compatReason) = compatFor(server, snapshot, compat, abis, app)
        val report = ReadinessEngine.evaluate(
            ReadinessInput(
                profileId = server.id,
                software = server.software,
                softwareVersion = server.version,
                linux = linux,
                profileDotnet = server.dotnetRuntime,
                deviceAbis = abis,
                installed = snapshot.installed,
                jobs = snapshot.jobs,
                dpkg = distro?.let { snapshot.distroPackages[it] },
                dependencyRecords = snapshot.dependencyRecords,
                proot = distro?.let { LinuxTools.availability(app, it) } ?: LinuxTools.packageInstallAvailability(app),
                runtimeCheck = runtimeCheck,
                softwareNatives = softwareNatives,
                runtimeNatives = runtimeNatives,
                compatStatus = compatStatus,
                compatReason = compatReason,
                publicIpEnabled = server.publicIp.enabled,
                nowMillis = System.currentTimeMillis(),
                targetArch = targetArch,
            ),
        )
        runCatching { store.saveReport(report) }
        return report
    }

    /**
     * Whether the .NET check can run now: tModLoader profile, distribution and .NET 8 installed,
     * its packages present, and PRoot available.
     */
    fun canCheckRuntime(context: Context, server: ServerConfig, snapshot: InstallationsSnapshot): Boolean {
        val distro = server.linuxEnvironment?.component ?: return false
        if (server.software != ServerSoftware.TMODLOADER) return false
        val targetArch = LinuxTools.targetArch(context)
        if (snapshot.installed.none { it.component == distro } || LinuxTools.dotnet8(snapshot.installed, targetArch) == null) return false
        val set = DependencySets.get(distro, DependencySetId.DOTNET8) ?: return false
        val db = snapshot.distroPackages[distro] ?: return false
        if (DependencySets.missing(set, db).isNotEmpty()) return false
        if (snapshot.jobs.any { it.component == distro && it.phase.active }) return false
        return LinuxTools.availability(context, distro) is ProotAvailability.Available
    }

    /** Runs .NET inside the profile's distribution and saves the result (blocking). */
    fun checkRuntime(context: Context, server: ServerConfig, snapshot: InstallationsSnapshot) {
        val distro: ComponentId = server.linuxEnvironment?.component ?: return
        LinuxTools.checkRuntime(context, distro, snapshot.installed)
    }

    private fun compatFor(
        server: ServerConfig,
        snapshot: InstallationsSnapshot,
        compat: CompatibilityData?,
        abis: List<String>,
        context: Context,
    ): Pair<CompatStatus, String?> {
        val data = compat ?: return CompatStatus.UNKNOWN to null
        return runCatching {
            val r = RecommendationEngine(data).recommend(
                RecommendationInput(
                    software = server.software,
                    selectedVersion = server.version,
                    selectedLinux = server.linuxEnvironment,
                    device = DeviceProfile(abis, LinuxTools.totalRam(context), appAbi = LinuxTools.appAbi(context)),
                    installed = snapshot.installed,
                    jobs = snapshot.jobs,
                    catalog = null,
                    today = LocalDate.now().toString(),
                    distroPackages = snapshot.distroPackages,
                ),
            )
            (r.selectedStatus ?: r.status) to r.warnings.firstOrNull()
        }.getOrDefault(CompatStatus.UNKNOWN to null)
    }
}
