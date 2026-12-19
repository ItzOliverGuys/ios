package com.tml.pockethoster.install

import com.tml.pockethoster.domain.LinuxEnvironment
import com.tml.pockethoster.domain.ServerSoftware
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CreateServerRequirementsTest {
    private val sha = Checksum(ChecksumAlgorithm.SHA256, "c".repeat(64))

    private fun installed(c: ComponentId, v: String, channel: String? = null) = InstalledComponent(
        component = c, version = v, architecture = "arm64",
        relativePath = InstallLayout(File("/x")).relativeInstallPath(c, v),
        sizeBytes = 1, installedAtMillis = 1, sourceUrl = "u", checksum = sha, checksumVerified = true, channel = channel,
    )

    private fun job(c: ComponentId, v: String, phase: JobPhase, downloaded: Long = 0, total: Long? = null, updated: Long = 0, channel: String? = null) =
        InstallJob(
            id = "$c-$v-$phase", notificationId = 1, component = c, version = v, architecture = "arm64", url = "u",
            format = ArchiveFormat.TAR_GZ, checksum = sha, expectedSize = total, phase = phase,
            downloadedBytes = downloaded, totalBytes = total, channel = channel, createdAtMillis = 0, updatedAtMillis = updated,
        )

    private val tml = installed(ComponentId.TMODLOADER_SERVER, "2026.10.3.1")
    private val debian = installed(ComponentId.DEBIAN_13, "13.9+20261201")
    private val ubuntu = installed(ComponentId.UBUNTU_24_04, "24.04.5")
    private val dotnet8 = installed(ComponentId.DOTNET_RUNTIME, "8.0.34", channel = "8.0")
    private val everything = listOf(tml, debian, dotnet8)

    private fun gate(
        software: ServerSoftware = ServerSoftware.TMODLOADER,
        installed: List<InstalledComponent> = everything,
        jobs: List<InstallJob> = emptyList(),
    ) = CreateServerRequirements.gate(software, installed, jobs)

    @Test
    fun installedSoftwareLetsTheUserContinue() {
        val g = gate()
        assertTrue(g.canContinue)
        assertNull(g.blockedReason)
        assertEquals(listOf("2026.10.3.1"), g.software.installedVersions)
    }

    @Test
    fun softwareNotInstalledBlocks() {
        val g = gate(installed = listOf(debian, dotnet8))
        assertFalse(g.canContinue)
        assertEquals(RequirementStatus.NOT_INSTALLED, g.software.status)
        assertTrue(g.software.installable)
        assertEquals("Install tModLoader Dedicated Server in Profile → Installations to continue.", g.blockedReason)
    }

    @Test
    fun linuxAndDotnetNoLongerGateCreate() {
        // Debian 13 and .NET 8 come from the launch dialog, so only the server software is checked.
        assertTrue(gate(installed = listOf(tml)).canContinue)
        assertTrue(gate(installed = listOf(tml), jobs = listOf(job(ComponentId.DEBIAN_13, "13.9", JobPhase.FAILED))).canContinue)
        assertNull(gate(installed = listOf(tml)).blockedReason)
    }

    @Test
    fun newServersAlwaysUseDebian13FromTheLaunchDialog() {
        assertEquals(LinuxEnvironment.DEBIAN_13, CreateServerRequirements.NEW_SERVER_LINUX)
        // The same distribution the required-components dialog installs.
        assertEquals(LinuxSetup.DISTRO, CreateServerRequirements.NEW_SERVER_LINUX.component)
    }

    @Test
    fun newServerDotnetIsTheNewestInstalledDotnet8OrNull() {
        assertEquals("8.0.34", CreateServerRequirements.newServerDotnet(everything, emptyList()))
        assertEquals(
            "8.0.35",
            CreateServerRequirements.newServerDotnet(everything + installed(ComponentId.DOTNET_RUNTIME, "8.0.35", channel = "8.0"), emptyList()),
        )
        assertNull(CreateServerRequirements.newServerDotnet(listOf(tml, debian), emptyList()))
        assertNull(CreateServerRequirements.newServerDotnet(listOf(installed(ComponentId.DOTNET_RUNTIME, "10.0.16", channel = "10.0")), emptyList()))
    }

    @Test
    fun inProgressPausedAndFailedDoNotCountAsInstalled() {
        val running = gate(
            installed = listOf(debian, dotnet8),
            jobs = listOf(job(ComponentId.TMODLOADER_SERVER, "2026.10.3.1", JobPhase.DOWNLOADING, downloaded = 40, total = 100)),
        )
        assertFalse(running.canContinue)
        assertEquals(RequirementStatus.INSTALLING, running.software.status)
        assertEquals("Installing · 40%", running.software.statusText)
        for (phase in listOf(JobPhase.QUEUED, JobPhase.VERIFYING, JobPhase.EXTRACTING, JobPhase.INSTALLING)) {
            val g = gate(installed = listOf(debian, dotnet8), jobs = listOf(job(ComponentId.TMODLOADER_SERVER, "2026.10.3.1", phase)))
            assertEquals(phase.name, RequirementStatus.INSTALLING, g.software.status)
            assertFalse(phase.name, g.canContinue)
        }
        val paused = gate(installed = listOf(debian), jobs = listOf(job(ComponentId.TMODLOADER_SERVER, "2026.10.3.1", JobPhase.PAUSED)))
        assertEquals(RequirementStatus.PAUSED, paused.software.status)
        assertFalse(paused.canContinue)
        val failed = gate(installed = listOf(debian), jobs = listOf(job(ComponentId.TMODLOADER_SERVER, "2026.10.3.1", JobPhase.FAILED)))
        assertEquals(RequirementStatus.FAILED, failed.software.status)
        assertFalse(failed.canContinue)
    }

    @Test
    fun runtimeStateStillCountsOnlyDotnet8() {
        // Used by the launch dialog: a .NET 10 runtime or job does not satisfy .NET 8.
        val ten = installed(ComponentId.DOTNET_RUNTIME, "10.0.16", channel = "10.0")
        assertEquals(RequirementStatus.NOT_INSTALLED, CreateServerRequirements.runtimeState(listOf(ten), emptyList()).status)
        assertEquals(
            RequirementStatus.NOT_INSTALLED,
            CreateServerRequirements.runtimeState(emptyList(), listOf(job(ComponentId.DOTNET_RUNTIME, "10.0.16", JobPhase.DOWNLOADING, channel = "10.0"))).status,
        )
        assertEquals("Installed · 8.0.34", CreateServerRequirements.runtimeState(listOf(dotnet8), emptyList()).statusText)
    }

    @Test
    fun versionedInstallStaysUsableWhileAnotherVersionDownloads() {
        val g = gate(jobs = listOf(job(ComponentId.TMODLOADER_SERVER, "2026.11.1.1", JobPhase.DOWNLOADING)))
        assertEquals(RequirementStatus.INSTALLED, g.software.status)
        assertTrue(g.canContinue)
    }

    @Test
    fun terrariaNeedsItsServerFilesInstalled() {
        val g = gate(software = ServerSoftware.TERRARIA)
        assertFalse(g.canContinue)
        assertEquals(RequirementStatus.NOT_INSTALLED, g.software.status)
        assertTrue(g.software.installable)
        assertEquals("Install Terraria Dedicated Server in Profile → Installations to continue.", g.blockedReason)
        val ready = gate(software = ServerSoftware.TERRARIA, installed = everything + installed(ComponentId.TERRARIA_SERVER, "1.4.6.2"))
        assertTrue(ready.canContinue)
        assertEquals(listOf("1.4.6.2"), ready.software.installedVersions)
    }

    @Test
    fun installedVersionsAreNewestFirst() {
        val g = gate(installed = everything + installed(ComponentId.TMODLOADER_SERVER, "2026.11.2.1"))
        assertEquals(listOf("2026.11.2.1", "2026.10.3.1"), g.software.installedVersions)
    }

    @Test
    fun defaults() {
        assertEquals(
            ServerSoftware.TMODLOADER,
            CreateServerRequirements.defaultSoftware(ServerSoftware.TERRARIA, listOf(tml), emptyList()),
        )
        assertEquals(
            ServerSoftware.TERRARIA,
            CreateServerRequirements.defaultSoftware(ServerSoftware.TERRARIA, emptyList(), emptyList()),
        )
    }
}
