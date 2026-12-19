package com.tml.pockethoster.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModDependencyResolverTest {
    private fun mod(
        name: String,
        version: String = "1.0",
        enabled: Boolean = true,
        deps: List<String> = emptyList(),
        weak: List<String> = emptyList(),
    ) = InstalledModInfo(name, version, enabled, name, deps, weak)

    @Test
    fun allPresentEnabledAndNewEnoughIsOk() {
        val report = ModDependencyResolver.check(
            listOf(mod("Calamity", deps = listOf("Luminance@1.0.10")), mod("Luminance", "1.0.14")),
        )
        assertFalse(report.hasMissing)
    }

    @Test
    fun reportsNotInstalledDisabledAndTooOld() {
        val report = ModDependencyResolver.check(
            listOf(
                mod("Noxus", deps = listOf("Luminance@1.0.10", "SubworldLibrary", "Lib@2.0")),
                mod("luminance", "1.0.14", enabled = false),
                mod("Lib", "1.9"),
            ),
        )
        val byDep = report.missing.associateBy { it.dependency }
        assertEquals(3, report.missing.size)
        assertEquals(MissingReason.DISABLED, byDep.getValue("luminance").reason)
        assertEquals(MissingReason.NOT_INSTALLED, byDep.getValue("SubworldLibrary").reason)
        assertEquals(MissingReason.TOO_OLD, byDep.getValue("Lib").reason)
        assertEquals("1.9", byDep.getValue("Lib").installedVersion)
        assertEquals(listOf("luminance"), report.enableable)
        assertEquals(listOf("SubworldLibrary", "Lib"), report.toFind)
        assertTrue(report.forMod("noxus").size == 3)
    }

    @Test
    fun disabledModsAreNotCheckedAndWeakReferencesOnlyInform() {
        val report = ModDependencyResolver.check(
            listOf(
                mod("Off", enabled = false, deps = listOf("Nowhere")),
                mod("On", weak = listOf("MagicStorage")),
            ),
        )
        assertFalse(report.hasMissing)
        assertEquals(listOf(OptionalDependencyNote("On", "MagicStorage")), report.optional)
    }

    @Test
    fun cyclesAndSelfReferencesAreHarmless() {
        val ok = ModDependencyResolver.check(
            listOf(mod("A", deps = listOf("B")), mod("B", deps = listOf("A", "B"))),
        )
        assertFalse(ok.hasMissing)
        val broken = ModDependencyResolver.check(
            listOf(mod("A", deps = listOf("B")), mod("B", enabled = false, deps = listOf("A"))),
        )
        assertEquals(1, broken.missing.size)
        assertEquals(MissingReason.DISABLED, broken.missing.single().reason)
    }

    @Test
    fun newestDuplicateFileWins() {
        val report = ModDependencyResolver.check(
            listOf(
                mod("A", deps = listOf("Lib@2.0")),
                mod("Lib", "1.0"),
                mod("Lib", "2.1", enabled = false),
            ),
        )
        assertFalse(report.hasMissing)
    }

    @Test
    fun versionComparisonPadsMissingParts() {
        assertTrue(ModDependencyResolver.versionAtLeast("1.0", "1.0.0"))
        assertTrue(ModDependencyResolver.versionAtLeast("1.10", "1.9"))
        assertFalse(ModDependencyResolver.versionAtLeast("1.0.9", "1.0.10"))
    }

    @Test
    fun consoleWarningNamesEachProblem() {
        val report = ModDependencyResolver.check(listOf(mod("A", deps = listOf("B@1.2"))))
        val line = ModDependencyResolver.consoleWarning(report, "[Pocket Hoster]")
        assertTrue(line.startsWith("[Pocket Hoster] Starting anyway with missing mod dependencies: "))
        assertTrue(line.contains("A → B 1.2+ (not installed)"))
    }
}
