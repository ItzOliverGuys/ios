package com.tml.pockethoster.readiness

import com.tml.pockethoster.compat.CompatStatus
import com.tml.pockethoster.domain.LinuxEnvironment
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.install.ComponentId
import com.tml.pockethoster.install.InstalledComponent
import com.tml.pockethoster.linux.DependencySetId
import com.tml.pockethoster.linux.DependencySets
import com.tml.pockethoster.linux.DpkgDatabase
import com.tml.pockethoster.linux.ElfMachine
import com.tml.pockethoster.linux.GuestArch
import com.tml.pockethoster.linux.NativeCheckReport
import com.tml.pockethoster.linux.NativeLibStatus
import com.tml.pockethoster.linux.NativeLibraryResult
import com.tml.pockethoster.linux.ProotAvailability
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadinessEngineTest {
    private fun installed(component: ComponentId, version: String, requiredDotnet: String? = null) = InstalledComponent(
        component, version, "arm64", "x/${component.id}/$version", 1, 0, "https://example.invalid", null, false, requiredDotnet = requiredDotnet,
    )

    private val debianDeps = DependencySets.get(ComponentId.DEBIAN_13, DependencySetId.DOTNET8)!!.packageNames

    private fun dpkg(names: List<String>, arch: String = "arm64") = DpkgDatabase.parse(
        names.joinToString("\n\n") { "Package: $it\nStatus: install ok installed\nArchitecture: $arch\nVersion: 1.0\n" },
    )

    private val everything = listOf(
        installed(ComponentId.TMODLOADER_SERVER, "2026.10.3.1", requiredDotnet = "8.0.0"),
        installed(ComponentId.DEBIAN_13, "13.2"),
        installed(ComponentId.DOTNET_RUNTIME, "8.0.34"),
    )

    private val goodCheck = RuntimeCheckRecord(
        "debian-13", "8.0.34", true, listOf("Microsoft.NETCore.App 8.0.34"), "arm64", true, "Arm64", ".NET 8.0.34", "0x40000000", "ok", 5,
    )

    private val goodNatives = NativeCheckReport(
        listOf(NativeLibraryResult("Libraries/Native/Linux-arm64/libFNA3D.so.0", ElfMachine.AARCH64, "ELF64", emptyList(), NativeLibStatus.OK, false, null)),
        6,
    )

    private fun input(
        software: ServerSoftware = ServerSoftware.TMODLOADER,
        abis: List<String> = listOf("arm64-v8a", "armeabi-v7a"),
        installed: List<InstalledComponent> = everything,
        dpkg: DpkgDatabase? = dpkg(debianDeps),
        proot: ProotAvailability = ProotAvailability.Available,
        runtimeCheck: RuntimeCheckRecord? = goodCheck,
        natives: NativeCheckReport? = goodNatives,
        compat: CompatStatus = CompatStatus.UNVERIFIED,
        executionVerified: Boolean = false,
    ) = ReadinessInput(
        profileId = "p1",
        software = software,
        softwareVersion = "2026.10.3.1",
        linux = LinuxEnvironment.DEBIAN_13,
        profileDotnet = "8.0",
        deviceAbis = abis,
        installed = installed,
        jobs = emptyList(),
        dpkg = dpkg,
        dependencyRecords = emptyList(),
        proot = proot,
        runtimeCheck = runtimeCheck,
        softwareNatives = natives,
        runtimeNatives = null,
        compatStatus = compat,
        compatReason = null,
        serverExecutionVerified = executionVerified,
        nowMillis = 10,
    )

    private fun ReadinessReport.check(id: String) = checks.first { it.id == id }

    @Test
    fun allChecksPassedIsStillUnverifiedWithoutAServerRun() {
        val r = ReadinessEngine.evaluate(input())
        assertEquals(ReadinessState.UNVERIFIED, r.state)
        assertEquals(ReadinessEngine.NO_EXECUTION_TEST, r.explanation)
        assertTrue(r.checks.all { it.status == CheckStatus.PASSED })
        assertTrue(r.missingPackages.isEmpty())
        assertEquals("arm64-v8a", r.cpuArchitecture)
        assertEquals(6L, r.lastVerifiedAtMillis)
    }

    @Test
    fun readyOnlyAfterARealServerRun() {
        assertEquals(ReadinessState.READY, ReadinessEngine.evaluate(input(executionVerified = true)).state)
    }

    @Test
    fun missingPackagesNeedInstallation() {
        val r = ReadinessEngine.evaluate(input(dpkg = dpkg(debianDeps - "libicu76")))
        assertEquals(ReadinessState.NEEDS_INSTALLATION, r.state)
        assertEquals(listOf("libicu76"), r.missingPackages)
        assertEquals(CheckStatus.MISSING, r.check("packages").status)
        assertTrue(r.blockers.any { it.contains("libicu76") })
    }

    @Test
    fun wrongArchitecturePackagesNeedAttention() {
        val r = ReadinessEngine.evaluate(input(dpkg = dpkg(debianDeps, arch = "amd64")))
        assertEquals(CheckStatus.FAILED, r.check("packages").status)
        assertEquals(ReadinessState.NEEDS_ATTENTION, r.state)
    }

    @Test
    fun nonArm64DeviceIsUnsupported() {
        val r = ReadinessEngine.evaluate(input(abis = listOf("x86_64"), proot = ProotAvailability.Unavailable("not arm64")))
        assertEquals(ReadinessState.UNSUPPORTED, r.state)
        assertEquals(CheckStatus.UNSUPPORTED, r.check("proot").status)
    }

    @Test
    fun unsupportedAbiBuildOnArmPhoneIsUnsupportedNotFailed() {
        val r = ReadinessEngine.evaluate(input(proot = ProotAvailability.Unavailable("PRoot not available on this ABI", unsupportedAbi = true)))
        assertEquals(CheckStatus.UNSUPPORTED, r.check("proot").status)
    }

    @Test
    fun arm32ProfileWithArmhfPackagesEvaluatesToUnverified() {
        val r = ReadinessEngine.evaluate(
            input(
                abis = listOf("armeabi-v7a", "armeabi"),
                installed = listOf(
                    installed(ComponentId.TMODLOADER_SERVER, "2026.06.3.6", requiredDotnet = "8.0.0"),
                    installed(ComponentId.DEBIAN_13, "13.8").copy(architecture = "armhf"),
                    installed(ComponentId.DOTNET_RUNTIME, "8.0.34").copy(architecture = "armhf"),
                ),
                dpkg = dpkg(debianDeps, arch = "armhf"),
                runtimeCheck = goodCheck.copy(hostArchitecture = "arm", processArchitecture = "Arm"),
                natives = NativeCheckReport(emptyList(), System.currentTimeMillis()),
            ).copy(targetArch = GuestArch.ARM32),
        )
        assertEquals(ReadinessState.UNVERIFIED, r.state)
        assertEquals(CheckStatus.PASSED, r.check("device").status)
        assertEquals(CheckStatus.PASSED, r.check("packages").status)
        assertTrue(r.check("packages").detail.contains("armhf/all"))
    }

    @Test
    fun missingProotOnArm64IsAFailure() {
        val r = ReadinessEngine.evaluate(input(proot = ProotAvailability.Unavailable("PRoot not in this build")))
        assertEquals(CheckStatus.FAILED, r.check("proot").status)
        assertEquals(ReadinessState.NEEDS_ATTENTION, r.state)
    }

    @Test
    fun runtimeNotCheckedYetNeedsAttention() {
        val r = ReadinessEngine.evaluate(input(runtimeCheck = null))
        assertEquals(CheckStatus.NOT_CHECKED, r.check("runtime-run").status)
        assertNotEquals(ReadinessState.UNVERIFIED, r.state)
    }

    @Test
    fun icuNotLoadedFails() {
        val r = ReadinessEngine.evaluate(input(runtimeCheck = goodCheck.copy(icu = false)))
        assertEquals(CheckStatus.FAILED, r.check("runtime-run").status)
    }

    @Test
    fun checkWithAnotherDotnetVersionMustRunAgain() {
        val r = ReadinessEngine.evaluate(input(runtimeCheck = goodCheck.copy(runtimes = listOf("Microsoft.NETCore.App 8.0.11"))))
        assertEquals(CheckStatus.NOT_CHECKED, r.check("runtime-run").status)
    }

    @Test
    fun nothingInstalledNeedsInstallation() {
        val r = ReadinessEngine.evaluate(input(installed = emptyList(), dpkg = null, runtimeCheck = null, natives = null))
        assertEquals(ReadinessState.NEEDS_INSTALLATION, r.state)
        assertEquals(CheckStatus.MISSING, r.check("software").status)
        assertEquals(CheckStatus.MISSING, r.check("distro").status)
        assertEquals(CheckStatus.MISSING, r.check("runtime").status)
        assertEquals(debianDeps, r.missingPackages)
    }

    @Test
    fun requiredNativeProblemFailsOptionalOnlyLimits() {
        val bad = NativeCheckReport(
            listOf(NativeLibraryResult("Libraries/Native/Linux/libsteam_api.so", ElfMachine.X86_64, "ELF64", emptyList(), NativeLibStatus.WRONG_ARCH, false, null)),
            6,
        )
        assertEquals(CheckStatus.FAILED, ReadinessEngine.evaluate(input(natives = bad)).check("software-natives").status)
        val optional = NativeCheckReport(goodNatives.libraries + bad.libraries.map { it.copy(optional = true, status = NativeLibStatus.OPTIONAL_LIMITATION, note = "Steam") }, 6)
        val r = ReadinessEngine.evaluate(input(natives = optional))
        assertEquals(CheckStatus.LIMITED, r.check("software-natives").status)
        assertEquals(ReadinessState.UNVERIFIED, r.state)
    }

    @Test
    fun terrariaNeedsItsServerFilesAndMono() {
        val r = ReadinessEngine.evaluate(input(software = ServerSoftware.TERRARIA, runtimeCheck = null, natives = null))
        assertEquals(ReadinessState.NEEDS_INSTALLATION, r.state)
        assertEquals(CheckStatus.MISSING, r.check("software").status)
        assertEquals(DependencySets.get(ComponentId.DEBIAN_13, DependencySetId.MONO)!!.packageNames, r.requiredPackages)
    }

    @Test
    fun terrariaWithServerFilesAndMonoIsUnverified() {
        val mono = DependencySets.get(ComponentId.DEBIAN_13, DependencySetId.MONO)!!.packageNames
        val r = ReadinessEngine.evaluate(
            input(
                software = ServerSoftware.TERRARIA,
                installed = everything + installed(ComponentId.TERRARIA_SERVER, "1.4.6.2"),
                dpkg = dpkg(mono),
                runtimeCheck = null,
                natives = null,
            ),
        )
        assertEquals(CheckStatus.PASSED, r.check("software").status)
        assertEquals(CheckStatus.PASSED, r.check("packages").status)
        assertEquals(ReadinessState.UNVERIFIED, r.state)
        assertTrue(r.detectedRuntime!!.startsWith("mono-runtime 1.0"))
        assertTrue(r.checks.none { it.id == "runtime-run" })
    }

    @Test
    fun unsupportedCompatDataBlocks() {
        assertEquals(ReadinessState.UNSUPPORTED, ReadinessEngine.evaluate(input(compat = CompatStatus.UNSUPPORTED)).state)
    }

    @Test
    fun publicIpEnabledChecksFrpcInstallation() {
        val missingFrp = ReadinessEngine.evaluate(input().copy(publicIpEnabled = true))
        assertEquals(CheckStatus.MISSING, missingFrp.check("frpc").status)
        assertEquals(ReadinessState.NEEDS_INSTALLATION, missingFrp.state)

        val withFrp = ReadinessEngine.evaluate(
            input(installed = everything + installed(ComponentId.FRP_CLIENT, "0.68.1")).copy(publicIpEnabled = true),
        )
        assertEquals(CheckStatus.PASSED, withFrp.check("frpc").status)
        assertEquals(ReadinessState.UNVERIFIED, withFrp.state)
    }
}
