package com.tml.pockethoster.install

import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.linux.DpkgDatabase
import com.tml.pockethoster.linux.ProotAvailability
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SoftwareSetupTest {
    private val sha = Checksum(ChecksumAlgorithm.SHA256, "c".repeat(64))

    private fun installed(c: ComponentId, v: String, channel: String? = null) = InstalledComponent(
        component = c, version = v, architecture = "arm64",
        relativePath = InstallLayout(File("/x")).relativeInstallPath(c, v),
        sizeBytes = 1, installedAtMillis = 1, sourceUrl = "u", checksum = sha, checksumVerified = true, channel = channel,
    )

    private fun job(c: ComponentId, v: String, phase: JobPhase, error: String? = null) = InstallJob(
        id = "$c-$v-$phase", notificationId = 1, component = c, version = v, architecture = "arm64", url = "u",
        format = ArchiveFormat.TAR_GZ, checksum = sha, expectedSize = 100, phase = phase,
        downloadedBytes = 50, totalBytes = 100, createdAtMillis = 0, updatedAtMillis = 1, error = error,
    )

    private fun artifact(c: ComponentId, v: String, channel: String? = null, prerelease: Boolean = false) = RemoteArtifact(
        component = c, version = v, architecture = "arm64", url = "https://example/$c/$v", sizeBytes = 100,
        checksum = sha, format = ArchiveFormat.TAR_GZ, sourceName = "s", sourcePage = "p", channel = channel, prerelease = prerelease,
    )

    private val catalog = listOf(
        CatalogEntry(ComponentId.DEBIAN_13, listOf(artifact(ComponentId.DEBIAN_13, "13.9+20261201"))),
        CatalogEntry(ComponentId.DOTNET_RUNTIME, listOf(artifact(ComponentId.DOTNET_RUNTIME, "8.0.34", "8.0"))),
        CatalogEntry(
            ComponentId.TMODLOADER_SERVER,
            listOf(artifact(ComponentId.TMODLOADER_SERVER, "v2026.10.3.0"), artifact(ComponentId.TMODLOADER_SERVER, "v2026.11.1.0", prerelease = true)),
        ),
        CatalogEntry(ComponentId.TERRARIA_SERVER, listOf(artifact(ComponentId.TERRARIA_SERVER, "1.4.4.9"))),
    )

    private fun linux(software: ServerSoftware, installed: List<InstalledComponent> = emptyList(), jobs: List<InstallJob> = emptyList()) =
        SoftwareSetup.linuxState(
            software, installed, jobs, mapOf(ComponentId.DEBIAN_13 to DpkgDatabase.EMPTY), emptyList(), ProotAvailability.Available, catalog,
        )

    @Test
    fun eachSoftwareNeedsOnlyItsOwnRuntime() {
        val tml = linux(ServerSoftware.TMODLOADER).steps.map { it.id }
        assertEquals(listOf(LinuxSetupStepId.DISTRO, LinuxSetupStepId.RUNTIME, LinuxSetupStepId.DEPENDENCIES), tml)
        val terraria = linux(ServerSoftware.TERRARIA).steps.map { it.id }
        assertEquals(listOf(LinuxSetupStepId.DISTRO, LinuxSetupStepId.MONO), terraria)
    }

    @Test
    fun pickingTModLoaderQueuesDebianRuntimeAndServerTogether() {
        val software = ServerSoftware.TMODLOADER
        val actions = SoftwareSetup.actions(
            software, linux(software), SoftwareSetup.serverState(software, emptyList(), emptyList()), emptyList(), catalog, retry = false,
        )
        val components = actions.filterIsInstance<LinuxSetupAction.Install>().map { it.artifact.component to it.artifact.version }
        assertEquals(
            listOf(
                ComponentId.DEBIAN_13 to "13.9+20261201",
                ComponentId.DOTNET_RUNTIME to "8.0.34",
                ComponentId.TMODLOADER_SERVER to "v2026.10.3.0",
            ),
            components,
        )
        // The Debian packages wait for Debian 13.
        assertFalse(actions.any { it == LinuxSetupAction.InstallDependencies })
    }

    @Test
    fun terrariaGetsMonoOnceDebianIsInstalled() {
        val software = ServerSoftware.TERRARIA
        val installedList = listOf(installed(ComponentId.DEBIAN_13, "13.9+20261201"))
        val actions = SoftwareSetup.actions(
            software, linux(software, installedList), SoftwareSetup.serverState(software, installedList, emptyList()), emptyList(), catalog, retry = false,
        )
        assertTrue(actions.contains(LinuxSetupAction.InstallMono))
        assertFalse(actions.any { it == LinuxSetupAction.InstallDependencies })
        assertEquals(
            listOf(ComponentId.TERRARIA_SERVER),
            actions.filterIsInstance<LinuxSetupAction.Install>().map { it.artifact.component },
        )
    }

    @Test
    fun runningStepsAreNeverQueuedTwiceAndFailuresWaitForRetry() {
        val software = ServerSoftware.TMODLOADER
        val jobs = listOf(
            job(ComponentId.DEBIAN_13, "13.9+20261201", JobPhase.DOWNLOADING),
            job(ComponentId.DOTNET_RUNTIME, "8.0.34", JobPhase.DOWNLOADING),
            job(ComponentId.TMODLOADER_SERVER, "v2026.10.3.0", JobPhase.FAILED, error = "boom"),
        )
        val server = SoftwareSetup.serverState(software, emptyList(), jobs)
        assertTrue(SoftwareSetup.actions(software, linux(software, jobs = jobs), server, jobs, catalog, retry = false).isEmpty())
        val retried = SoftwareSetup.actions(software, linux(software, jobs = jobs), server, jobs, catalog, retry = true)
        assertEquals(
            listOf(ComponentId.TMODLOADER_SERVER),
            retried.filterIsInstance<LinuxSetupAction.Install>().map { it.artifact.component },
        )
        val progress = SoftwareSetup.progress(software, linux(software, jobs = jobs), server, jobs)
        assertEquals("boom", progress.broken?.problem)
        assertTrue(progress.retryable)
        assertFalse(progress.allInstalled)
    }

    @Test
    fun cancelDoesNotRequeueOnProgressButExplicitRetryStillWorks() {
        val software = ServerSoftware.TMODLOADER
        val jobs = listOf(
            job(ComponentId.DEBIAN_13, "13.9+20261201", JobPhase.CANCELLED),
            job(ComponentId.DOTNET_RUNTIME, "8.0.34", JobPhase.DOWNLOADING),
            job(ComponentId.TMODLOADER_SERVER, "v2026.10.3.0", JobPhase.CANCELLED),
        )
        val server = SoftwareSetup.serverState(software, emptyList(), jobs)
        val linux = linux(software, jobs = jobs)
        assertTrue(SoftwareSetup.actions(software, linux, server, jobs, catalog, retry = false).isEmpty())
        assertTrue(SoftwareSetup.progress(software, linux, server, jobs).retryable)
        assertEquals(2, SoftwareSetup.actions(software, linux, server, jobs, catalog, retry = true).size)
    }

    @Test
    fun progressComesFromRealJobsOnly() {
        val software = ServerSoftware.TERRARIA
        val server = SoftwareSetup.serverState(software, emptyList(), emptyList())
        val idle = SoftwareSetup.progress(software, linux(software), server, emptyList())
        assertEquals(0, idle.percent)
        assertNull(idle.running)
        val jobs = listOf(job(ComponentId.DEBIAN_13, "13.9+20261201", JobPhase.DOWNLOADING))
        val running = SoftwareSetup.progress(software, linux(software, jobs = jobs), server, jobs)
        assertTrue(running.percent > 0)
        assertEquals(LinuxSetupStepId.DISTRO.shortTitle, running.running?.title)
    }

    @Test
    fun installingVersionIsTheRunningServerJobs() {
        val jobs = listOf(job(ComponentId.TMODLOADER_SERVER, "v2026.10.3.0", JobPhase.DOWNLOADING))
        assertEquals("v2026.10.3.0", SoftwareSetup.installingVersion(ServerSoftware.TMODLOADER, jobs))
        assertNull(SoftwareSetup.installingVersion(ServerSoftware.TERRARIA, jobs))
    }
}
