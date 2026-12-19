package com.tml.pockethoster.linux

import com.tml.pockethoster.install.ComponentId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DependencySetsTest {
    @Test
    fun debianAndUbuntuHaveDotnetAndMonoProfiles() {
        listOf(ComponentId.DEBIAN_13, ComponentId.UBUNTU_24_04).forEach { d ->
            assertNotNull(DependencySets.get(d, DependencySetId.DOTNET8))
            assertNotNull(DependencySets.get(d, DependencySetId.MONO))
            assertEquals(2, DependencySets.forDistro(d).size)
        }
    }

    @Test
    fun icuPackageMatchesDistro() {
        assertTrue("libicu76" in DependencySets.get(ComponentId.DEBIAN_13, DependencySetId.DOTNET8)!!.packageNames)
        assertTrue("libicu74" in DependencySets.get(ComponentId.UBUNTU_24_04, DependencySetId.DOTNET8)!!.packageNames)
        assertEquals(76, DependencySets.icuMajor(ComponentId.DEBIAN_13))
        assertEquals(74, DependencySets.icuMajor(ComponentId.UBUNTU_24_04))
        assertNull(DependencySets.icuMajor(ComponentId.DOTNET_RUNTIME))
    }

    @Test
    fun dotnetProfileCoversWhatDotnetLoads() {
        val names = DependencySets.get(ComponentId.DEBIAN_13, DependencySetId.DOTNET8)!!.packageNames
        listOf("ca-certificates", "libc6", "libgcc-s1", "libssl3t64", "libstdc++6", "tzdata", "zlib1g").forEach { assertTrue(it, it in names) }
        // Nothing beyond .NET 8 and Mono is offered.
        assertEquals(setOf(DependencySetId.DOTNET8, DependencySetId.MONO), DependencySets.ALL.map { it.id }.toSet())
    }

    @Test
    fun monoProfileHasWhatTerrariaServerExeLoads() {
        listOf(ComponentId.DEBIAN_13, ComponentId.UBUNTU_24_04).forEach { d ->
            val names = DependencySets.get(d, DependencySetId.MONO)!!.packageNames
            assertEquals(
                listOf(
                    "mono-runtime", "libmono-system-runtime-serialization4.0-cil", "libmono-system-data4.0-cil",
                    "libmono-system-xml-linq4.0-cil", "libmono-system-drawing4.0-cil", "libmono-system-windows-forms4.0-cil",
                    "libmono-windowsbase4.0-cil",
                ),
                names,
            )
        }
    }

    @Test
    fun missingListsOnlyUninstalled() {
        val set = DependencySets.get(ComponentId.DEBIAN_13, DependencySetId.DOTNET8)!!
        val db = DpkgDatabase.parse("Package: libc6\nStatus: install ok installed\nArchitecture: arm64\n\nPackage: tzdata\nStatus: install ok installed\nArchitecture: all\n")
        assertEquals(set.packageNames - setOf("libc6", "tzdata"), DependencySets.missing(set, db))
        assertEquals(set.packageNames, DependencySets.missing(set, DpkgDatabase.EMPTY))
    }

    @Test
    fun idsRoundTrip() {
        DependencySetId.entries.forEach { assertEquals(it, DependencySetId.fromId(it.id)) }
        assertNull(DependencySetId.fromId("dotnet10-deps"))
        assertNull(DependencySetId.fromId(null))
    }

    @Test
    fun monoVersionParses() {
        val v = MonoVersion.parse("Mono JIT compiler version 6.12.0.199 (Debian 6.12.0.199+dfsg-6)\n\tArchitecture:  arm64\n")!!
        assertEquals("6.12.0.199", v.version)
        assertEquals("arm64", v.architecture)
        assertNull(MonoVersion.parse("bash: mono: command not found"))
    }
}
