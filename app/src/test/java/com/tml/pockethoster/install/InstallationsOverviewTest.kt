package com.tml.pockethoster.install

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InstallationsOverviewTest {
    private val sha = Checksum(ChecksumAlgorithm.SHA256, "b".repeat(64))

    private fun artifact(c: ComponentId, v: String, channel: String? = null, size: Long = 30_000_000, prerelease: Boolean = false, eol: Boolean = false) =
        RemoteArtifact(
            component = c, version = v, architecture = if (c == ComponentId.TMODLOADER_SERVER) "any (.NET)" else "arm64",
            url = "https://example.invalid/$v", sizeBytes = size, checksum = sha,
            format = if (c == ComponentId.TMODLOADER_SERVER) ArchiveFormat.ZIP else ArchiveFormat.TAR_GZ,
            sourceName = "s", sourcePage = "p", channel = channel, prerelease = prerelease,
            supportPhase = if (eol) "eol" else "active", eolDate = "2026-11-10",
        )

    private fun installed(c: ComponentId, v: String, requiredDotnet: String? = null, channel: String? = null) = InstalledComponent(
        component = c, version = v, architecture = "arm64", relativePath = InstallLayout(java.io.File("/x")).relativeInstallPath(c, v),
        sizeBytes = 100, installedAtMillis = 1, sourceUrl = "u", checksum = sha, checksumVerified = true,
        requiredDotnet = requiredDotnet, channel = channel,
    )

    private val catalog = listOf(
        CatalogEntry(ComponentId.DEBIAN_13, listOf(artifact(ComponentId.DEBIAN_13, "13.9+20261201"))),
        CatalogEntry(ComponentId.UBUNTU_24_04, emptyList(), error = "HTTP 503 from cdimage.ubuntu.com"),
        CatalogEntry(ComponentId.DOTNET_RUNTIME, listOf(artifact(ComponentId.DOTNET_RUNTIME, "8.0.34", "8.0", eol = true))),
        CatalogEntry(ComponentId.TERRARIA_SERVER, TerrariaSource.merge(emptyList())),
        CatalogEntry(
            ComponentId.TMODLOADER_SERVER,
            listOf(artifact(ComponentId.TMODLOADER_SERVER, "2026.11.2.1", prerelease = true), artifact(ComponentId.TMODLOADER_SERVER, "2026.10.3.1")),
        ),
    )

    private fun lines(
        installed: List<InstalledComponent> = emptyList(),
        jobs: List<InstallJob> = emptyList(),
        device: DeviceInfo = ARM64_DEVICE,
        cat: List<CatalogEntry>? = catalog,
    ) = InstallationsOverview.build(cat, installed, jobs, device).flatMap { it.lines }.associateBy { it.key }

    @Test
    fun sectionsAreInSpecOrder() {
        val sections = InstallationsOverview.build(catalog, emptyList(), emptyList(), ARM64_DEVICE)
        assertEquals(ComponentCategory.entries.toList(), sections.map { it.category })
        assertEquals(listOf("debian-13", "ubuntu-24.04"), sections[0].lines.map { it.key })
        assertEquals(listOf("dotnet-8.0"), sections[1].lines.map { it.key })
    }

    @Test
    fun dotnet10InstalledEarlierStaysVisibleAndRemovableButIsNotOffered() {
        val all = lines(installed = listOf(installed(ComponentId.DOTNET_RUNTIME, "10.0.16", channel = "10.0")))
        val dotnet10 = all["dotnet-10.0"]!!
        assertEquals(LineStatus.INSTALLED, dotnet10.status)
        assertTrue(dotnet10.canRemove)
        assertEquals(null, dotnet10.latest)
        assertTrue(dotnet10.actions.isEmpty())
        assertEquals(LineStatus.NOT_INSTALLED, all["dotnet-8.0"]!!.status)
    }

    @Test
    fun notInstalledOffersInstall() {
        val debian = lines()["debian-13"]!!
        assertEquals(LineStatus.NOT_INSTALLED, debian.status)
        assertEquals(setOf(LineAction.INSTALL), debian.actions)
        assertEquals(Compatibility.Compatible, debian.compatibility)
    }

    @Test
    fun installedAndUpToDate() {
        val debian = lines(installed = listOf(installed(ComponentId.DEBIAN_13, "13.9+20261201")))["debian-13"]!!
        assertEquals(LineStatus.INSTALLED, debian.status)
        assertTrue(debian.actions.isEmpty())
        assertTrue(debian.canRemove)
    }

    @Test
    fun newerUpstreamVersionIsAnUpdate() {
        val debian = lines(installed = listOf(installed(ComponentId.DEBIAN_13, "13.8+20261123")))["debian-13"]!!
        assertEquals(LineStatus.UPDATE_AVAILABLE, debian.status)
        assertEquals("Update available: 13.9+20261201", debian.statusText)
        assertEquals(setOf(LineAction.UPDATE), debian.actions)
    }

    @Test
    fun terrariaIsInstallableAndUnverified() {
        val terraria = lines()["terraria"]!!
        assertEquals(LineStatus.NOT_INSTALLED, terraria.status)
        assertEquals(setOf(LineAction.INSTALL), terraria.actions)
        assertEquals("1.4.6.2", terraria.displayVersion)
        assertEquals("1.4.6.2", terraria.latest!!.version)
        assertTrue(terraria.compatibility is Compatibility.Unverified)
        assertEquals(TerrariaServerPackage.KNOWN_VERSIONS, terraria.versions.map { it.version })
    }

    @Test
    fun tmodloaderDefaultsToStableAndIsUnverified() {
        val tml = lines()["tmodloader"]!!
        assertEquals("2026.10.3.1", tml.latest!!.version)
        assertTrue(tml.compatibility is Compatibility.Unverified)
        assertEquals(setOf(LineAction.INSTALL), tml.actions)
        assertEquals(2, tml.versions.size)
    }

    @Test
    fun tmodloaderShowsRequiredDotnetAndWhetherItIsInstalled() {
        val without = lines(installed = listOf(installed(ComponentId.TMODLOADER_SERVER, "2026.10.3.1", requiredDotnet = "8.0.0")))
        assertTrue(without["tmodloader"]!!.notes.any { it.contains("requires .NET 8.0.0") && it.contains("no matching .NET 8.0 runtime") })
        val with = lines(
            installed = listOf(
                installed(ComponentId.TMODLOADER_SERVER, "2026.10.3.1", requiredDotnet = "8.0.0"),
                installed(ComponentId.DOTNET_RUNTIME, "8.0.34", channel = "8.0"),
            ),
        )
        assertTrue(with["tmodloader"]!!.notes.any { it.contains(".NET 8.0.34 is installed") })
        assertTrue(with["dotnet-8.0"]!!.notes.any { it.contains("Required by an installed tModLoader") })
    }

    @Test
    fun endOfLifeDotnetIsLabelled() {
        val dotnet8 = lines()["dotnet-8.0"]!!
        assertTrue(dotnet8.notes.first().contains("end of support"))
        assertEquals(setOf(LineAction.INSTALL), dotnet8.actions)
    }

    @Test
    fun nonArmDeviceCannotInstallAnything() {
        val x86 = DeviceInfo(listOf("x86_64"), Long.MAX_VALUE)
        val all = lines(device = x86).values
        assertTrue(all.all { it.actions.isEmpty() })
        assertEquals("Not compatible with this device", all.first { it.key == "debian-13" }.statusText)
    }

    @Test
    fun lowStorageBlocksInstall() {
        val small = DeviceInfo(listOf("arm64-v8a"), 10_000_000)
        val debian = lines(device = small)["debian-13"]!!
        assertEquals(LineStatus.NOT_COMPATIBLE, debian.status)
        assertEquals("Cannot install", debian.statusText)
        assertTrue((debian.compatibility as Compatibility.Incompatible).reason.startsWith("Needs about"))
    }

    @Test
    fun activeJobShowsProgressAndBlocksRemoval() {
        val job = InstallJob(
            id = "j", notificationId = 1, component = ComponentId.DEBIAN_13, version = "13.9+20261201", architecture = "arm64",
            url = "u", format = ArchiveFormat.TAR_GZ, checksum = sha, expectedSize = 100, phase = JobPhase.DOWNLOADING,
            downloadedBytes = 25, totalBytes = 100, rangeSupported = true, createdAtMillis = 0, updatedAtMillis = 0,
        )
        val debian = lines(installed = listOf(installed(ComponentId.DEBIAN_13, "13.8")), jobs = listOf(job))["debian-13"]!!
        assertEquals(LineStatus.IN_PROGRESS, debian.status)
        assertEquals("Downloading · 25%", debian.statusText)
        assertEquals(setOf(LineAction.PAUSE, LineAction.CANCEL), debian.actions)
        assertFalse(debian.canRemove)
        val failed = lines(jobs = listOf(job.copy(phase = JobPhase.FAILED, error = "Download failed: HTTP 500")))["debian-13"]!!
        assertEquals(LineStatus.FAILED, failed.status)
        assertEquals(setOf(LineAction.RETRY), failed.actions)
        assertTrue(failed.notes.contains("Download failed: HTTP 500"))
    }

    @Test
    fun arm32DeviceAcceptsArmhfAndRejectsArm64() {
        val arm32 = DeviceInfo(listOf("arm64-v8a", "armeabi-v7a"), Long.MAX_VALUE, appAbi = "armeabi-v7a")
        val armhfDebian = CatalogEntry(ComponentId.DEBIAN_13, listOf(artifact(ComponentId.DEBIAN_13, "13.8").copy(architecture = "armhf")))
        val arm64Dotnet = CatalogEntry(ComponentId.DOTNET_RUNTIME, listOf(artifact(ComponentId.DOTNET_RUNTIME, "8.0.34").copy(architecture = "arm64", channel = "8.0")))
        val sections = InstallationsOverview.build(listOf(armhfDebian, arm64Dotnet), emptyList(), emptyList(), arm32)
        val lines = sections.flatMap { it.lines }.associateBy { it.key }
        assertEquals(LineStatus.NOT_INSTALLED, lines["debian-13"]!!.status)
        assertEquals(setOf(LineAction.INSTALL), lines["debian-13"]!!.actions)
        assertEquals(LineStatus.NOT_COMPATIBLE, lines["dotnet-8.0"]!!.status)
    }

    @Test
    fun frpClientAppearsInNetworkingSectionAndPrefersStable() {
        val frpCatalog = catalog + CatalogEntry(
            ComponentId.FRP_CLIENT,
            listOf(
                artifact(ComponentId.FRP_CLIENT, "0.73.0-beta.1", prerelease = true),
                artifact(ComponentId.FRP_CLIENT, "0.72.1", prerelease = false),
            ),
        )
        val sections = InstallationsOverview.build(frpCatalog, emptyList(), emptyList(), ARM64_DEVICE)
        val netSection = sections.first { it.category == ComponentCategory.NETWORKING }
        assertEquals(listOf("frpc"), netSection.lines.map { it.key })
        val frpLine = netSection.lines.single()
        assertEquals("0.72.1", frpLine.latest!!.version)
        assertEquals(LineStatus.NOT_INSTALLED, frpLine.status)
        assertEquals(setOf(LineAction.INSTALL), frpLine.actions)
    }

    @Test
    fun catalogErrorsAreShownNotHidden() {
        val ubuntu = lines()["ubuntu-24.04"]!!
        assertTrue(ubuntu.notes.contains("Could not load versions: HTTP 503 from cdimage.ubuntu.com"))
        assertTrue(ubuntu.actions.isEmpty())
        assertEquals(LineStatus.UNKNOWN, lines(cat = null)["ubuntu-24.04"]!!.status)
    }
}
