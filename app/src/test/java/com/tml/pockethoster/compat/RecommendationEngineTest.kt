package com.tml.pockethoster.compat

import com.tml.pockethoster.domain.LinuxEnvironment
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.install.ArchiveFormat
import com.tml.pockethoster.install.CatalogEntry
import com.tml.pockethoster.install.ComponentId
import com.tml.pockethoster.install.InstalledComponent
import com.tml.pockethoster.install.RemoteArtifact
import com.tml.pockethoster.install.TerrariaSource
import com.tml.pockethoster.linux.DependencySetId
import com.tml.pockethoster.linux.DependencySets
import com.tml.pockethoster.linux.DpkgDatabase
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

object TestData {
    const val PATH = "src/main/assets/compat/compatibility.json"
    val compat: CompatibilityData by lazy { CompatibilityDataParser.parse(File(PATH).readText()) }
}

class RecommendationEngineTest {
    private val engine = RecommendationEngine(TestData.compat)
    private val arm64 = DeviceProfile(listOf("arm64-v8a", "armeabi-v7a", "armeabi"), 8L * 1024 * 1024 * 1024)
    private val x86 = DeviceProfile(listOf("x86_64", "x86"), 4L * 1024 * 1024 * 1024)

    private fun tml(version: String, prerelease: Boolean = false) = RemoteArtifact(
        ComponentId.TMODLOADER_SERVER, version, "any (.NET)", "https://example.invalid/tml/$version.zip", 60_000_000, null,
        ArchiveFormat.ZIP, "GitHub releases (tModLoader/tModLoader)", "https://github.com/tModLoader/tModLoader/releases", prerelease = prerelease,
    )

    private fun terraria(version: String) = TerrariaSource.artifact(version)

    private fun dotnet(version: String) = RemoteArtifact(
        ComponentId.DOTNET_RUNTIME, version, "arm64", "https://example.invalid/dotnet-$version.tar.gz", 30_000_000, null,
        ArchiveFormat.TAR_GZ, "Microsoft .NET release metadata", "https://example.invalid/releases.json",
        supportPhase = "eol", eolDate = "2026-11-10", channel = version.split('.').take(2).joinToString("."),
    )

    private fun distro(component: ComponentId, version: String) = RemoteArtifact(
        component, version, "arm64", "https://example.invalid/${component.id}.tar.gz", 30_000_000, null, ArchiveFormat.TAR_GZ, "test", "https://example.invalid/",
    )

    private fun installed(component: ComponentId, version: String, requiredDotnet: String? = null) = InstalledComponent(
        component, version, "arm64", "x/${component.id}/$version", 1, 0, "https://example.invalid", null, false, requiredDotnet = requiredDotnet,
    )

    private val tmlCatalog = listOf(
        tml("2026.11.2.1", prerelease = true),
        tml("2026.10.3.1"),
        tml("2026.10.3.0"),
        tml("2026.06.3.6"),
        tml("2025.08.3.1"),
        tml("2022.09.48.2", prerelease = true),
    )

    private val fullCatalog = listOf(
        CatalogEntry(ComponentId.DEBIAN_13, listOf(distro(ComponentId.DEBIAN_13, "13.2+20261208"))),
        CatalogEntry(ComponentId.UBUNTU_24_04, listOf(distro(ComponentId.UBUNTU_24_04, "24.04.5"))),
        CatalogEntry(ComponentId.DOTNET_RUNTIME, listOf(dotnet("8.0.34"))),
        CatalogEntry(ComponentId.TERRARIA_SERVER, listOf(terraria("1.4.6.2"), terraria("1.4.6.1"))),
        CatalogEntry(ComponentId.TMODLOADER_SERVER, tmlCatalog),
    )

    private fun input(
        software: ServerSoftware = ServerSoftware.TMODLOADER,
        selected: String? = null,
        linux: LinuxEnvironment? = LinuxEnvironment.DEBIAN_13,
        device: DeviceProfile = arm64,
        installed: List<InstalledComponent> = emptyList(),
        catalog: List<CatalogEntry>? = fullCatalog,
        today: String = "2026-12-19",
    ) = RecommendationInput(software, selected, linux, device, installed, emptyList(), catalog, today)

    private fun Recommendation.component(kind: RequiredKind) = components.first { it.kind == kind }

    @Test
    fun terrariaRecommendsNewestOfficialServerBecauseClientsMustMatch() {
        val r = engine.recommend(input(software = ServerSoftware.TERRARIA))
        assertEquals("1.4.6.2", r.recommendedVersion)
        assertTrue(r.why.any { it.contains("terraria.org") && it.contains("same Terraria version") })
    }

    @Test
    fun terrariaUsesDistributionMonoAndCanBeSetUp() {
        val r = engine.recommend(input(software = ServerSoftware.TERRARIA))
        assertEquals(RuntimeType.MONO, r.runtimeType)
        assertEquals(CompatStatus.UNVERIFIED, r.status)
        assertTrue(r.canSetUpInApp)
        // The managed server files are installable (range download from terraria.org).
        assertEquals(ComponentState.MISSING, r.component(RequiredKind.SERVER_SOFTWARE).state)
        assertNotNull(r.component(RequiredKind.SERVER_SOFTWARE).artifact)
        // Mono is a distribution package (apt in the Linux environment).
        val mono = r.component(RequiredKind.RUNTIME)
        assertEquals("Mono runtime (mono-runtime)", mono.name)
        assertEquals(DependencySetId.MONO, mono.dependencySet)
        assertEquals(ComponentState.MISSING, mono.state)
        assertNull(mono.artifact)
        assertFalse("not installable before the distribution is", mono.canInstall)
        // The shipped x86-64 launcher is listed as an option, and it is Unsupported.
        val bundled = r.runtimeOptions.first { it.entry.runtimeType == RuntimeType.MONO_BUNDLED }
        assertEquals(CompatStatus.UNSUPPORTED, bundled.status)
        assertTrue(r.warnings.any { it.contains("x86_64 only") })
    }

    @Test
    fun tmodloaderRecommendsNewestStableNotNewestOverall() {
        val r = engine.recommend(input())
        assertEquals("2026.10.3.1", r.recommendedVersion)
        assertNotEquals(tmlCatalog.first().version, r.recommendedVersion)
        assertTrue(r.why.any { it.contains("Skipped newer preview builds: 2026.11.2.1") })
        assertEquals(CompatStatus.UNVERIFIED, r.status)
    }

    @Test
    fun tmodloaderSkipsNewerReleaseWithoutResearch() {
        val catalog = fullCatalog.map {
            if (it.component == ComponentId.TMODLOADER_SERVER) it.copy(artifacts = listOf(tml("2027.01.3.0")) + tmlCatalog) else it
        }
        val r = engine.recommend(input(catalog = catalog))
        assertEquals("2026.10.3.1", r.recommendedVersion)
        val picked = engine.recommend(input(catalog = catalog, selected = "2027.01.3.0"))
        assertEquals(CompatStatus.UNKNOWN, picked.selectedStatus)
        assertEquals(CompatStatus.UNKNOWN, picked.status)
    }

    @Test
    fun monoForTerrariaDotnetForTmodloader() {
        assertEquals(RuntimeType.DOTNET, engine.recommend(input()).runtimeType)
        assertEquals("8.0", engine.recommend(input()).runtimeVersion)
        assertEquals(RuntimeType.MONO, engine.recommend(input(software = ServerSoftware.TERRARIA)).runtimeType)
    }

    @Test
    fun releaseWithoutArm64NativesIsUnsupported() {
        val r = engine.recommend(input(selected = "2025.08.3.1"))
        assertEquals(CompatStatus.UNSUPPORTED, r.selectedStatus)
        assertEquals(CompatStatus.UNSUPPORTED, r.status)
        assertEquals(CompatStatus.UNSUPPORTED, r.architecture.status)
        assertTrue(r.warnings.any { it.contains("2025.08.3.1") && it.contains("x86-64") })
    }

    @Test
    fun arm32DeviceSupportsTerrariaAndTmodloader() {
        val arm32Device = DeviceProfile(listOf("arm64-v8a", "armeabi-v7a"), 4L * 1024 * 1024 * 1024, appAbi = "armeabi-v7a")
        val tmlRes = engine.recommend(input(device = arm32Device))
        assertEquals(CompatStatus.UNVERIFIED, tmlRes.architecture.status)
        assertEquals(CompatStatus.UNVERIFIED, tmlRes.status)
        val terrariaRes = engine.recommend(input(software = ServerSoftware.TERRARIA, device = arm32Device))
        assertEquals(CompatStatus.UNVERIFIED, terrariaRes.architecture.status)
        assertEquals(CompatStatus.UNVERIFIED, terrariaRes.status)
    }

    @Test
    fun nonArm64DeviceIsUnsupported() {
        val r = engine.recommend(input(device = x86))
        assertEquals(CompatStatus.UNSUPPORTED, r.architecture.status)
        assertEquals(CompatStatus.UNSUPPORTED, r.status)
    }

    @Test
    fun missingRuntimeAndDependenciesAreListedWithInstallTargets() {
        val r = engine.recommend(input())
        val runtime = r.component(RequiredKind.RUNTIME)
        assertEquals(ComponentState.MISSING, runtime.state)
        assertEquals("8.0.34", runtime.recommendedVersion)
        assertTrue(runtime.canInstall)
        val linux = r.component(RequiredKind.LINUX_ENVIRONMENT)
        assertEquals(ComponentState.MISSING, linux.state)
        assertTrue(linux.canInstall)
        val software = r.component(RequiredKind.SERVER_SOFTWARE)
        assertEquals("2026.10.3.1", software.recommendedVersion)
        assertTrue(software.canInstall)
        val deps = r.component(RequiredKind.SYSTEM_PACKAGE)
        assertEquals(".NET 8 dependencies (ICU 76, OpenSSL, zlib…)", deps.name)
        assertEquals(ComponentState.MISSING, deps.state)
        assertTrue(deps.missingPackages.contains("libicu76"))
        // apt runs inside the distribution, which is not installed yet.
        assertFalse(deps.canInstall)
        // Every part, packages included, can now be installed by the app (in order).
        assertTrue(r.canSetUpInApp)
    }

    @Test
    fun ubuntuNeedsItsOwnIcuPackage() {
        val r = engine.recommend(input(linux = LinuxEnvironment.UBUNTU_24_04, installed = listOf(installed(ComponentId.UBUNTU_24_04, "24.04.5"))))
        assertEquals(LinuxEnvironment.UBUNTU_24_04, r.distro)
        val deps = r.component(RequiredKind.SYSTEM_PACKAGE)
        assertEquals(".NET 8 dependencies (ICU 74, OpenSSL, zlib…)", deps.name)
        assertTrue(deps.missingPackages.contains("libicu74"))
        // Installed distribution but its dpkg database was not read: not offered.
        assertFalse(deps.canInstall)
    }

    private fun dpkg(vararg names: String) = DpkgDatabase.parse(
        names.joinToString("\n\n") { "Package: $it\nStatus: install ok installed\nArchitecture: arm64\nVersion: 1.0\n" },
    )

    private val debianDeps = DependencySets.get(ComponentId.DEBIAN_13, DependencySetId.DOTNET8)!!.packageNames

    @Test
    fun packagesMissingFromDpkgAreInstallableWhenDistroIsInstalled() {
        val present = debianDeps.filter { it != "libicu76" && it != "zlib1g" }
        val r = engine.recommend(
            input(installed = listOf(installed(ComponentId.DEBIAN_13, "13.2"))).copy(distroPackages = mapOf(ComponentId.DEBIAN_13 to dpkg(*present.toTypedArray()))),
        )
        val deps = r.component(RequiredKind.SYSTEM_PACKAGE)
        assertEquals(ComponentState.MISSING, deps.state)
        assertEquals(listOf("libicu76", "zlib1g"), deps.missingPackages)
        assertTrue(deps.packagesInstallableNow)
        assertTrue(deps.canInstall)
        assertEquals("2 packages", deps.recommendedVersion)
    }

    @Test
    fun packagesAreNotInstallableWithoutProot() {
        val r = engine.recommend(
            input(installed = listOf(installed(ComponentId.DEBIAN_13, "13.2"))).copy(
                distroPackages = mapOf(ComponentId.DEBIAN_13 to DpkgDatabase.EMPTY),
                packageInstallAvailable = false,
                packageInstallUnavailableReason = "PRoot not in this build",
            ),
        )
        val deps = r.component(RequiredKind.SYSTEM_PACKAGE)
        assertFalse(deps.canInstall)
        assertTrue(deps.note!!.contains("PRoot not in this build"))
    }

    @Test
    fun packagesListedByDpkgAreInstalled() {
        val r = engine.recommend(
            input(installed = listOf(installed(ComponentId.DEBIAN_13, "13.2"))).copy(distroPackages = mapOf(ComponentId.DEBIAN_13 to dpkg(*debianDeps.toTypedArray()))),
        )
        val deps = r.component(RequiredKind.SYSTEM_PACKAGE)
        assertEquals(ComponentState.INSTALLED, deps.state)
        assertTrue(deps.missingPackages.isEmpty())
        assertEquals("libicu76 1.0", deps.installedVersion)
        assertFalse(deps.canInstall)
    }

    @Test
    fun installedCompatibleRuntimeIsReusedNotDownloadedAgain() {
        val r = engine.recommend(
            input(
                installed = listOf(
                    installed(ComponentId.DEBIAN_13, "13.2+20261101"),
                    installed(ComponentId.DOTNET_RUNTIME, "8.0.20"),
                    installed(ComponentId.TMODLOADER_SERVER, "2026.10.3.1", requiredDotnet = "8.0.0"),
                ),
            ),
        )
        val runtime = r.component(RequiredKind.RUNTIME)
        assertEquals(ComponentState.INSTALLED, runtime.state)
        assertEquals("8.0.20", runtime.installedVersion)
        assertNull(runtime.artifact)
        assertFalse(runtime.canInstall)
        assertEquals(ComponentState.INSTALLED, r.component(RequiredKind.LINUX_ENVIRONMENT).state)
        assertNull(r.component(RequiredKind.LINUX_ENVIRONMENT).artifact)
        assertEquals(ComponentState.INSTALLED, r.component(RequiredKind.SERVER_SOFTWARE).state)
        assertTrue(r.recommendedVersionInstalled)
    }

    @Test
    fun runtimeOfAnotherChannelDoesNotSatisfyDotnet8() {
        val r = engine.recommend(input(installed = listOf(installed(ComponentId.DOTNET_RUNTIME, "10.0.16"))))
        assertEquals(ComponentState.MISSING, r.component(RequiredKind.RUNTIME).state)
    }

    @Test
    fun legacyNet6ReleaseIsUnsupported() {
        val r = engine.recommend(input(selected = "2022.09.48.2"))
        assertEquals(CompatStatus.UNSUPPORTED, r.selectedStatus)
        assertEquals("6.0", r.runtimeVersion)
        assertEquals(ComponentState.CANNOT_INSTALL, r.component(RequiredKind.RUNTIME).state)
    }

    @Test
    fun installedRuntimeconfigOverridesResearchedTarget() {
        val r = engine.recommend(
            input(selected = "2026.06.3.6", installed = listOf(installed(ComponentId.TMODLOADER_SERVER, "2026.06.3.6", requiredDotnet = "10.0.0"))),
        )
        assertEquals("10.0", r.runtimeVersion)
        assertEquals(CompatStatus.UNSUPPORTED, r.selectedStatus)
        assertEquals(ComponentState.CANNOT_INSTALL, r.component(RequiredKind.RUNTIME).state)
    }

    @Test
    fun unknownVersionHasNoInventedData() {
        // A preview between the checked ones: no entry covers it.
        val r = engine.recommend(input(selected = "2025.09.2.5"))
        assertEquals(CompatStatus.UNKNOWN, r.selectedStatus)
        assertEquals(CompatStatus.UNKNOWN, r.status)
        assertNull(r.runtimeType)
        assertTrue(r.runtimeOptions.isEmpty())
        assertTrue(r.warnings.any { it.contains("No researched compatibility data") })
    }

    @Test
    fun manualSelectionIsKeptAndComponentsFollowIt() {
        val r = engine.recommend(input(selected = "2026.06.3.6"))
        assertEquals("2026.06.3.6", r.effectiveVersion)
        assertEquals("2026.10.3.1", r.recommendedVersion)
        assertEquals(CompatStatus.UNVERIFIED, r.selectedStatus)
        assertEquals("tModLoader Dedicated Server 2026.06.3.6", r.component(RequiredKind.SERVER_SOFTWARE).name)
        assertTrue(r.warnings.any { it.startsWith("Selected version 2026.06.3.6") })
    }

    @Test
    fun recommendationFollowsSelectionChanges() {
        val a = engine.recommend(input())
        val b = engine.recommend(input(software = ServerSoftware.TERRARIA))
        val c = engine.recommend(input(selected = "2025.08.3.1"))
        assertNotEquals(a.recommendedVersion, b.recommendedVersion)
        assertNotEquals(a.runtimeType, b.runtimeType)
        assertNotEquals(a.status, c.status)
        assertEquals(a.recommendedVersion, c.recommendedVersion)
    }

    @Test
    fun distroDefaultsToDebianAndReusesInstalledUbuntu() {
        assertEquals(LinuxEnvironment.DEBIAN_13, engine.recommend(input()).distro)
        val ubuntuOnly = engine.recommend(input(installed = listOf(installed(ComponentId.UBUNTU_24_04, "24.04.5"))))
        assertEquals(LinuxEnvironment.UBUNTU_24_04, ubuntuOnly.distro)
        assertTrue(ubuntuOnly.why.any { it.contains("already installed") })
        val both = engine.recommend(
            input(installed = listOf(installed(ComponentId.UBUNTU_24_04, "24.04.5"), installed(ComponentId.DEBIAN_13, "13.2"))),
        )
        assertEquals(LinuxEnvironment.DEBIAN_13, both.distro)
        assertTrue(engine.recommend(input()).why.none { it.contains("faster") })
    }

    @Test
    fun dotnet8EndOfSupportIsWarnedFromData() {
        assertTrue(engine.recommend(input(today = "2026-12-19")).warnings.any { it.contains("end of support on 2026-11-10") })
        assertTrue(engine.recommend(input(today = "2026-10-01")).warnings.none { it.contains("end of support") })
    }

    @Test
    fun withoutCatalogOnlyInstalledVersionsAreConsidered() {
        val none = engine.recommend(input(catalog = null))
        assertNull(none.recommendedVersion)
        assertTrue(none.warnings.any { it.contains("not loaded") })
        val withInstalled = engine.recommend(
            input(catalog = null, installed = listOf(installed(ComponentId.TMODLOADER_SERVER, "2026.06.3.6", requiredDotnet = "8.0.0"))),
        )
        assertEquals("2026.06.3.6", withInstalled.recommendedVersion)
        assertNull(withInstalled.component(RequiredKind.RUNTIME).artifact)
    }

    @Test
    fun memoryIsNeverInvented() {
        val r = engine.recommend(input())
        assertNull(r.minMemoryMb)
        assertNotNull(r.memoryNote)
        assertTrue(r.memoryNote!!.contains("8.0 GB"))
    }

    @Test
    fun nothingIsEverVerified() {
        listOf(input(), input(software = ServerSoftware.TERRARIA), input(selected = "2026.06.3.6")).forEach {
            val r = engine.recommend(it)
            assertNotEquals(CompatStatus.VERIFIED, r.status)
            assertTrue(r.sources.isNotEmpty())
        }
    }
}
