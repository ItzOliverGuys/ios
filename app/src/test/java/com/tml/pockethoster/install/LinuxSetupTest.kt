package com.tml.pockethoster.install

import com.tml.pockethoster.domain.PublicIpConfig
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.domain.WorldDifficulty
import com.tml.pockethoster.domain.WorldSettings
import com.tml.pockethoster.domain.WorldSize
import com.tml.pockethoster.linux.DependencySetId
import com.tml.pockethoster.linux.DependencySets
import com.tml.pockethoster.linux.DpkgDatabase
import com.tml.pockethoster.linux.DpkgPackage
import com.tml.pockethoster.linux.ProotAvailability
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LinuxSetupTest {
    private val sha = Checksum(ChecksumAlgorithm.SHA256, "c".repeat(64))

    private fun installed(c: ComponentId, v: String, channel: String? = null) = InstalledComponent(
        component = c, version = v, architecture = "arm64",
        relativePath = InstallLayout(File("/x")).relativeInstallPath(c, v),
        sizeBytes = 1, installedAtMillis = 1, sourceUrl = "u", checksum = sha, checksumVerified = true, channel = channel,
    )

    private fun job(c: ComponentId, v: String, phase: JobPhase, channel: String? = null, error: String? = null) = InstallJob(
        id = "$c-$v-$phase", notificationId = 1, component = c, version = v, architecture = "arm64", url = "u",
        format = ArchiveFormat.TAR_GZ, checksum = sha, expectedSize = 100, phase = phase,
        downloadedBytes = 50, totalBytes = 100, channel = channel, createdAtMillis = 0, updatedAtMillis = 1, error = error,
    )

    private fun depsJob(phase: JobPhase, error: String? = null) = InstallJob(
        id = "deps-$phase", notificationId = 2, component = ComponentId.DEBIAN_13, version = DependencySetId.DOTNET8.id,
        architecture = "arm64", url = "apt:x", format = null, checksum = null, expectedSize = null, phase = phase,
        createdAtMillis = 0, updatedAtMillis = 1, kind = JobKind.DEPENDENCY, dependencySet = DependencySetId.DOTNET8.id, error = error,
    )

    private fun artifact(c: ComponentId, v: String, size: Long, channel: String? = null) = RemoteArtifact(
        component = c, version = v, architecture = "arm64", url = "https://example/$v", sizeBytes = size,
        checksum = sha, format = ArchiveFormat.TAR_GZ, sourceName = "s", sourcePage = "p", channel = channel,
    )

    private val debian = installed(ComponentId.DEBIAN_13, "13.9+20261201")
    private val dotnet8 = installed(ComponentId.DOTNET_RUNTIME, "8.0.34", channel = "8.0")
    private val catalog = listOf(
        CatalogEntry(ComponentId.DEBIAN_13, listOf(artifact(ComponentId.DEBIAN_13, "13.9+20261201", 30L * 1024 * 1024))),
        CatalogEntry(ComponentId.DOTNET_RUNTIME, listOf(artifact(ComponentId.DOTNET_RUNTIME, "8.0.34", 31L * 1024 * 1024, "8.0"))),
    )

    private val allDeps: DpkgDatabase = DpkgDatabase(
        DependencySets.get(ComponentId.DEBIAN_13, DependencySetId.DOTNET8)!!.packageNames.associateWith {
            DpkgPackage(it, "1", "arm64", "install", "ok", "installed", 10)
        },
    )

    private fun state(
        installed: List<InstalledComponent> = emptyList(),
        jobs: List<InstallJob> = emptyList(),
        db: DpkgDatabase = DpkgDatabase.EMPTY,
        proot: ProotAvailability = ProotAvailability.Available,
        cat: List<CatalogEntry>? = catalog,
    ) = LinuxSetup.state(installed, jobs, mapOf(ComponentId.DEBIAN_13 to db), emptyList(), proot, cat)

    @Test
    fun freshDeviceNeedsAllThree() {
        val s = state()
        assertFalse(s.allInstalled)
        assertEquals(LinuxSetupStatus.NOT_INSTALLED, s.step(LinuxSetupStepId.DISTRO).status)
        assertEquals(LinuxSetupStatus.NOT_INSTALLED, s.step(LinuxSetupStepId.RUNTIME).status)
        assertEquals(LinuxSetupStatus.WAITING, s.step(LinuxSetupStepId.DEPENDENCIES).status)
        assertEquals(61L * 1024 * 1024, s.knownDownloadBytes)
        assertTrue(s.hasUnknownSize)
    }

    @Test
    fun firstPressInstallsDistroAndRuntimeButDependenciesWaitForDebian() {
        val actions = LinuxSetup.nextActions(state(), catalog, retry = true)
        assertEquals(2, actions.size)
        assertEquals(ComponentId.DEBIAN_13, (actions[0] as LinuxSetupAction.Install).artifact.component)
        assertEquals("8.0", (actions[1] as LinuxSetupAction.Install).artifact.channel)
    }

    @Test
    fun dependenciesQueuedOnceDebianIsInstalled() {
        val s = state(installed = listOf(debian, dotnet8))
        assertEquals(LinuxSetupStatus.NOT_INSTALLED, s.step(LinuxSetupStepId.DEPENDENCIES).status)
        assertEquals(listOf(LinuxSetupAction.InstallDependencies), LinuxSetup.nextActions(s, catalog, retry = false))
    }

    @Test
    fun allThreeDetectedClosesTheDialog() {
        val s = state(installed = listOf(debian, dotnet8), db = allDeps)
        assertTrue(s.allInstalled)
        assertFalse(LinuxSetup.shouldShowDialog(loaded = true, allInstalled = s.allInstalled, serverActive = false))
        assertTrue(LinuxSetup.nextActions(s, catalog, retry = true).isEmpty())
    }

    @Test
    fun dotnet10DoesNotCountAsTheRuntime() {
        val s = state(installed = listOf(debian, installed(ComponentId.DOTNET_RUNTIME, "10.0.1", channel = "10.0")), db = allDeps)
        assertFalse(s.allInstalled)
        assertEquals(LinuxSetupStatus.NOT_INSTALLED, s.step(LinuxSetupStepId.RUNTIME).status)
    }

    @Test
    fun failedStepIsRetriedOnlyOnPress() {
        val s = state(installed = listOf(debian), db = allDeps, jobs = listOf(job(ComponentId.DOTNET_RUNTIME, "8.0.34", JobPhase.FAILED, "8.0", "HTTP 500")))
        val runtime = s.step(LinuxSetupStepId.RUNTIME)
        assertEquals(LinuxSetupStatus.FAILED, runtime.status)
        assertEquals("HTTP 500", runtime.problem)
        assertTrue(s.anyFailed)
        assertTrue(LinuxSetup.nextActions(s, catalog, retry = false).isEmpty())
        assertEquals(1, LinuxSetup.nextActions(s, catalog, retry = true).size)
    }

    @Test
    fun pausedJobIsResumedOnPress() {
        val paused = job(ComponentId.DEBIAN_13, "13.9+20261201", JobPhase.PAUSED)
        val s = state(jobs = listOf(paused))
        assertEquals(LinuxSetupStatus.PAUSED, s.step(LinuxSetupStepId.DISTRO).status)
        assertTrue(LinuxSetup.nextActions(s, catalog, retry = true).contains(LinuxSetupAction.Resume(paused.id)))
        assertFalse(LinuxSetup.nextActions(s, catalog, retry = false).any { it is LinuxSetupAction.Resume })
    }

    @Test
    fun runningDownloadReportsProgress() {
        val s = state(jobs = listOf(job(ComponentId.DEBIAN_13, "13.9+20261201", JobPhase.DOWNLOADING)))
        val distro = s.step(LinuxSetupStepId.DISTRO)
        assertEquals(LinuxSetupStatus.IN_PROGRESS, distro.status)
        assertEquals(0.5, distro.progress!!, 0.0001)
        assertTrue(s.anyInProgress)
        assertTrue(LinuxSetup.nextActions(s, catalog, retry = true).none { (it as? LinuxSetupAction.Install)?.artifact?.component == ComponentId.DEBIAN_13 })
    }

    @Test
    fun failedDependencyJobShowsErrorAndRetries() {
        val s = state(installed = listOf(debian, dotnet8), jobs = listOf(depsJob(JobPhase.FAILED, "apt-get failed")))
        val deps = s.step(LinuxSetupStepId.DEPENDENCIES)
        assertEquals(LinuxSetupStatus.FAILED, deps.status)
        assertEquals("apt-get failed", deps.problem)
        assertEquals(listOf(LinuxSetupAction.InstallDependencies), LinuxSetup.nextActions(s, catalog, retry = true))
    }

    @Test
    fun noCatalogMeansNothingToStartAndSizeUnknown() {
        val s = state(cat = null)
        assertEquals(0L, s.knownDownloadBytes)
        assertTrue(LinuxSetup.nextActions(s, null, retry = true).isEmpty())
    }

    @Test
    fun dialogNeverShownWhileServerRunsOrBeforeLoad() {
        assertFalse(LinuxSetup.shouldShowDialog(loaded = true, allInstalled = false, serverActive = true))
        assertFalse(LinuxSetup.shouldShowDialog(loaded = false, allInstalled = false, serverActive = false))
        assertTrue(LinuxSetup.shouldShowDialog(loaded = true, allInstalled = false, serverActive = false))
    }

    @Test
    fun startGate() {
        assertEquals(LinuxStartGate.INSTALL_COMPONENTS, LinuxSetup.startGate(true, allInstalled = false, hasTModLoaderInstalled = true))
        assertEquals(LinuxStartGate.INSTALL_TMODLOADER, LinuxSetup.startGate(true, allInstalled = true, hasTModLoaderInstalled = false))
        assertEquals(LinuxStartGate.START, LinuxSetup.startGate(true, allInstalled = true, hasTModLoaderInstalled = true))
    }

    private fun withPackages(vararg sets: DependencySetId): DpkgDatabase = DpkgDatabase(
        sets.flatMap { DependencySets.get(ComponentId.DEBIAN_13, it)!!.packageNames }.associateWith {
            DpkgPackage(it, "1", "arm64", "install", "ok", "installed", 10)
        },
    )

    private fun monoState(db: DpkgDatabase, jobs: List<InstallJob> = emptyList(), includeMono: Boolean = true) =
        LinuxSetup.state(listOf(debian, dotnet8), jobs, mapOf(ComponentId.DEBIAN_13 to db), emptyList(), ProotAvailability.Available, catalog, includeMono)

    @Test
    fun monoIsAStepOnlyWhileAVanillaServerExists() {
        val without = monoState(withPackages(DependencySetId.DOTNET8), includeMono = false)
        assertTrue(without.allInstalled)
        assertTrue(without.steps.none { it.id == LinuxSetupStepId.MONO })
        val with = monoState(withPackages(DependencySetId.DOTNET8))
        assertFalse(with.allInstalled)
        assertEquals(LinuxSetupStatus.NOT_INSTALLED, with.step(LinuxSetupStepId.MONO).status)
        assertEquals(listOf(LinuxSetupAction.InstallMono), LinuxSetup.nextActions(with, catalog, retry = true))
        assertTrue(monoState(withPackages(DependencySetId.DOTNET8, DependencySetId.MONO)).allInstalled)
    }

    @Test
    fun dotnetPackagesWaitForMonoBecauseAptRunsOneJobPerDistribution() {
        val s = monoState(DpkgDatabase.EMPTY)
        assertEquals(listOf(LinuxSetupAction.InstallMono), LinuxSetup.nextActions(s, catalog, retry = true))
        val running = monoState(DpkgDatabase.EMPTY, jobs = listOf(depsJob(JobPhase.DOWNLOADING)))
        assertTrue(LinuxSetup.nextActions(running, catalog, retry = false).isEmpty())
    }

    @Test
    fun monoWaitsForDebian() {
        val s = LinuxSetup.state(emptyList(), emptyList(), emptyMap(), emptyList(), ProotAvailability.Available, catalog, includeMono = true)
        assertEquals(LinuxSetupStatus.WAITING, s.step(LinuxSetupStepId.MONO).status)
    }

    @Test
    fun firstLaunchDialogShowsOnlyTerrariaAndTModLoaderSetup() {
        val s = LinuxSetup.state(emptyList(), emptyList(), emptyMap(), emptyList(), ProotAvailability.Available, catalog, includeMono = true)
        val groups = s.groups(installRequested = false)
        assertEquals(listOf("Terraria setup", "tModLoader setup"), groups.map { it.id.title })
        assertTrue(groups.all { it.status == LinuxSetupStatus.NOT_INSTALLED })
        // After Install, a row waiting for its next step still reads as in progress (no flicker).
        val requested = s.groups(installRequested = true)
        assertTrue(requested.all { it.status == LinuxSetupStatus.IN_PROGRESS })
        assertEquals("Waiting for Terraria setup", requested[1].statusText)
        val done = LinuxSetup.state(
            listOf(debian, dotnet8), emptyList(),
            mapOf(ComponentId.DEBIAN_13 to withPackages(DependencySetId.DOTNET8, DependencySetId.MONO)),
            emptyList(), ProotAvailability.Available, catalog, includeMono = true,
        )
        assertTrue(done.groups(installRequested = true).all { it.installed && it.progress == 1.0 })
    }

    @Test
    fun jobProgressSpansEveryPhaseWithoutGoingBack() {
        val job = depsJob(JobPhase.PREPARING)
        val phases = listOf(JobPhase.PREPARING, JobPhase.UPDATING_INDEXES, JobPhase.DOWNLOADING, JobPhase.INSTALLING, JobPhase.VERIFYING)
        val ends = phases.flatMap { p -> listOf(0.0, 1.0).map { JobProgress.overall(job.copy(phase = p, phaseProgress = it)) } }
        assertEquals(ends.sorted(), ends)
        assertEquals(1.0, ends.last(), 1e-9)
    }

    @Test
    fun frpClientIsAStepOnlyWhenAPublicIpServerExists() {
        val frpCat = catalog + CatalogEntry(ComponentId.FRP_CLIENT, listOf(artifact(ComponentId.FRP_CLIENT, "0.72.1", 13L * 1024 * 1024)))
        val without = LinuxSetup.state(listOf(debian, dotnet8), emptyList(), mapOf(ComponentId.DEBIAN_13 to allDeps), emptyList(), ProotAvailability.Available, frpCat, includeFrp = false)
        assertTrue(without.allInstalled)
        assertTrue(without.steps.none { it.id == LinuxSetupStepId.FRP_CLIENT })

        val missing = LinuxSetup.state(listOf(debian, dotnet8), emptyList(), mapOf(ComponentId.DEBIAN_13 to allDeps), emptyList(), ProotAvailability.Available, frpCat, includeFrp = true)
        assertFalse(missing.allInstalled)
        assertEquals(LinuxSetupStatus.NOT_INSTALLED, missing.step(LinuxSetupStepId.FRP_CLIENT).status)
        val actions = LinuxSetup.nextActions(missing, frpCat, retry = true)
        assertEquals(1, actions.size)
        assertEquals(ComponentId.FRP_CLIENT, (actions.single() as LinuxSetupAction.Install).artifact.component)

        val ready = LinuxSetup.state(
            listOf(debian, dotnet8, installed(ComponentId.FRP_CLIENT, "0.72.1")),
            emptyList(),
            mapOf(ComponentId.DEBIAN_13 to allDeps),
            emptyList(),
            ProotAvailability.Available,
            frpCat,
            includeFrp = true,
        )
        assertTrue(ready.allInstalled)
    }

    @Test
    fun missingServerRequirementDetectsTerrariaMonoAndFrpc() {
        val world = WorldSettings("W", WorldSize.SMALL, WorldDifficulty.NORMAL, "", 8, 7777)
        val terrariaServer = ServerConfig("s1", "Vanilla", ServerSoftware.TERRARIA, "1.4.6.2", world, 1L)
        val missingBoth = LinuxSetup.missingServerRequirement(terrariaServer, listOf(debian, dotnet8), emptyMap())
        assertTrue(missingBoth!!.second.contains("Terraria Dedicated Server"))
        assertTrue(missingBoth.second.contains("Mono runtime for Terraria"))

        val withTerrariaOnly = LinuxSetup.missingServerRequirement(
            terrariaServer,
            listOf(debian, dotnet8, installed(ComponentId.TERRARIA_SERVER, "1.4.6.2")),
            mapOf(ComponentId.DEBIAN_13 to withPackages(DependencySetId.DOTNET8)),
        )
        assertTrue(withTerrariaOnly!!.second.contains("Mono runtime for Terraria"))
        assertFalse(withTerrariaOnly.second.contains("Terraria Dedicated Server"))

        val terrariaReady = LinuxSetup.missingServerRequirement(
            terrariaServer,
            listOf(debian, dotnet8, installed(ComponentId.TERRARIA_SERVER, "1.4.6.2")),
            mapOf(ComponentId.DEBIAN_13 to withPackages(DependencySetId.DOTNET8, DependencySetId.MONO)),
        )
        assertEquals(null, terrariaReady)

        val publicTml = ServerConfig(
            "s2", "Modded", ServerSoftware.TMODLOADER, "2026.10.3.1", world, 1L,
            publicIp = PublicIpConfig(enabled = true, remotePort = 42713),
        )
        // Without frpc the server still starts and is reachable on the local network.
        val missingFrp = LinuxSetup.missingServerRequirement(publicTml, listOf(debian, dotnet8), emptyMap())
        assertEquals(null, missingFrp)

        val withFrp = LinuxSetup.missingServerRequirement(
            publicTml,
            listOf(debian, dotnet8, installed(ComponentId.FRP_CLIENT, "0.72.1")),
            emptyMap(),
        )
        assertEquals(null, withFrp)
    }

    @Test
    fun frpArtifactPrefersTheRelaysFrpsMinorOverNewerReleases() {
        fun cat(vararg versions: String) = listOf(
            CatalogEntry(ComponentId.FRP_CLIENT, versions.map { artifact(ComponentId.FRP_CLIENT, it, 13_000_000L) }),
        )
        // freefrp.com runs frps 0.68.0: the newest 0.68.x wins over 0.72.1.
        assertEquals("0.68.1", LinuxSetup.frpArtifact(cat("0.72.1", "0.71.1", "0.68.1", "0.68.0", "0.67.0"))?.version)
        // Without any 0.68.x in the catalog, the newest stable release is still offered.
        assertEquals("0.72.1", LinuxSetup.frpArtifact(cat("0.72.1", "0.71.1"))?.version)
        assertEquals(null, LinuxSetup.frpArtifact(emptyList()))
    }
}
