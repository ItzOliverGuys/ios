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
        linux: LinuxEnvironment = LinuxEnvironment.DEBIAN_13,
        installed: List<InstalledComponent> = everything,
        jobs: List<InstallJob> = emptyList(),
    ) = CreateServerRequirements.gate(software, linux, installed, jobs)

    @Test
    fun allThreeInstalledLetsTheUserContinue() {
        val g = gate()
        assertTrue(g.canContinue)
        assertNull(g.blockedReason)
        assertEquals(listOf("2026.10.3.1"), g.software.installedVersions)
        assertEquals("Installed · 8.0.34", g.runtime.statusText)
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
    fun distroNotInstalledBlocks() {
        val g = gate(linux = LinuxEnvironment.UBUNTU_24_04)
        assertFalse(g.canContinue)
        assertEquals(RequirementStatus.NOT_INSTALLED, g.linux.status)
        assertEquals("Install Ubuntu 24.04 LTS in Profile → Installations to continue.", g.blockedReason)
        assertTrue(gate(linux = LinuxEnvironment.UBUNTU_24_04, installed = everything + ubuntu).canContinue)
    }

    @Test
    fun dotnet8NotInstalledBlocks() {
        val g = gate(installed = listOf(tml, debian))
        assertFalse(g.canContinue)
        assertEquals(RequirementStatus.NOT_INSTALLED, g.runtime.status)
        assertEquals("Install .NET Runtime 8.0 in Profile → Installations to continue.", g.blockedReason)
    }

    @Test
    fun dotnet10DoesNotSatisfyTheDotnet8Requirement() {
        val g = gate(installed = listOf(tml, debian, installed(ComponentId.DOTNET_RUNTIME, "10.0.16", channel = "10.0")))
        assertFalse(g.canContinue)
        assertEquals(RequirementStatus.NOT_INSTALLED, g.runtime.status)
        // A .NET 10 job is not a .NET 8 install in progress either.
        val withJob = gate(
            installed = listOf(tml, debian),
            jobs = listOf(job(ComponentId.DOTNET_RUNTIME, "10.0.16", JobPhase.DOWNLOADING, channel = "10.0")),
        )
        assertEquals(RequirementStatus.NOT_INSTALLED, withJob.runtime.status)
    }

    @Test
    fun everythingMissingNamesAllThree() {
        val g = gate(installed = emptyList())
        assertEquals(
            "Install tModLoader Dedicated Server, Debian 13 (trixie) and .NET Runtime 8.0 in Profile → Installations to continue.",
            g.blockedReason,
        )
    }

    @Test
    fun inProgressPausedAndFailedDoNotCountAsInstalled() {
        val running = gate(
            installed = listOf(tml, dotnet8),
            jobs = listOf(job(ComponentId.DEBIAN_13, "13.9+20261201", JobPhase.DOWNLOADING, downloaded = 40, total = 100)),
        )
        assertFalse(running.canContinue)
        assertEquals(RequirementStatus.INSTALLING, running.linux.status)
        assertEquals("Installing · 40%", running.linux.statusText)
        for (phase in listOf(JobPhase.QUEUED, JobPhase.VERIFYING, JobPhase.EXTRACTING, JobPhase.INSTALLING)) {
            val g = gate(installed = listOf(debian, dotnet8), jobs = listOf(job(ComponentId.TMODLOADER_SERVER, "2026.10.3.1", phase)))
            assertEquals(phase.name, RequirementStatus.INSTALLING, g.software.status)
            assertFalse(phase.name, g.canContinue)
        }
        val paused = gate(installed = listOf(tml, debian), jobs = listOf(job(ComponentId.DOTNET_RUNTIME, "8.0.34", JobPhase.PAUSED, channel = "8.0")))
        assertEquals(RequirementStatus.PAUSED, paused.runtime.status)
        assertFalse(paused.canContinue)
        val failed = gate(installed = listOf(tml, dotnet8), jobs = listOf(job(ComponentId.DEBIAN_13, "13.9", JobPhase.FAILED)))
        assertEquals(RequirementStatus.FAILED, failed.linux.status)
        assertFalse(failed.canContinue)
    }

    @Test
    fun distroBeingUpdatedInPlaceIsNotUsable() {
        val g = gate(jobs = listOf(job(ComponentId.DEBIAN_13, "13.10+20270101", JobPhase.EXTRACTING)))
        assertEquals(RequirementStatus.UPDATING, g.linux.status)
        assertFalse(g.canContinue)
    }

    @Test
    fun versionedInstallStaysUsableWhileAnotherVersionDownloads() {
        val g = gate(jobs = listOf(job(ComponentId.TMODLOADER_SERVER, "2026.11.1.1", JobPhase.DOWNLOADING)))
        assertEquals(RequirementStatus.INSTALLED, g.software.status)
        assertTrue(g.canContinue)
    }

    @Test
    fun terrariaIsNotAvailableOnArm64() {
        val g = gate(software = ServerSoftware.TERRARIA)
        assertFalse(g.canContinue)
        assertEquals(RequirementStatus.NOT_AVAILABLE_ARM64, g.software.status)
        assertEquals("Not available on ARM64", g.software.statusText)
        assertFalse(g.software.installable)
        assertEquals("Terraria Dedicated Server has no ARM64 build. Choose another server software.", g.blockedReason)
        val alsoMissing = gate(software = ServerSoftware.TERRARIA, installed = listOf(debian))
        assertEquals(
            "Terraria Dedicated Server has no ARM64 build. Choose another server software. Also install .NET Runtime 8.0.",
            alsoMissing.blockedReason,
        )
    }

    @Test
    fun installedVersionsAreNewestFirst() {
        val g = gate(installed = everything + installed(ComponentId.TMODLOADER_SERVER, "2026.11.2.1"))
        assertEquals(listOf("2026.11.2.1", "2026.10.3.1"), g.software.installedVersions)
    }

    @Test
    fun defaults() {
        assertEquals(LinuxEnvironment.DEBIAN_13, CreateServerRequirements.defaultLinux(emptyList(), emptyList()))
        assertEquals(LinuxEnvironment.DEBIAN_13, CreateServerRequirements.defaultLinux(listOf(debian, ubuntu), emptyList()))
        assertEquals(LinuxEnvironment.UBUNTU_24_04, CreateServerRequirements.defaultLinux(listOf(ubuntu), emptyList()))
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
