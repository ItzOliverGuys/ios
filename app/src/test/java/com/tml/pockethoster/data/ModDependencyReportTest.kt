package com.tml.pockethoster.data

import com.tml.pockethoster.domain.MissingReason
import com.tml.pockethoster.domain.TmodFixture
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ModDependencyReportTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun tmod(dir: File, name: String, version: String, deps: List<String> = emptyList()) =
        TmodFixture.write(dir, name, version, info = TmodFixture.infoBytes(version, modReferences = deps))

    @Test
    fun reportsFromEnabledJsonAndTmodFilesAndEnableFixesDisabled() {
        val dir = tempFolder.newFolder("Mods")
        tmod(dir, "NoxusBoss", "1.2.31", deps = listOf("Luminance@1.0.10", "SubworldLibrary"))
        tmod(dir, "Luminance", "1.0.14")
        File(dir, "enabled.json").writeText("""["NoxusBoss"]""")
        // A broken file is skipped, not fatal.
        File(dir, "Broken.tmod").writeText("not a tmod")

        val repo = ModRepository(dir)
        val report = repo.dependencyReport()
        assertEquals(2, report.missing.size)
        assertEquals(MissingReason.DISABLED, report.missing.first { it.dependency == "Luminance" }.reason)
        assertEquals(MissingReason.NOT_INSTALLED, report.missing.first { it.dependency == "SubworldLibrary" }.reason)

        // The Mods screen row of the enabled mod carries the same problems (its warning badge).
        val row = repo.listMods().first { it.id == "NoxusBoss" }
        assertEquals(2, row.startBlockingDeps.size)
        assertTrue(row.hasIssues)

        // "Enable" turns the installed dependency on in enabled.json.
        repo.setModEnabled("Luminance", enable = true)
        assertTrue("Luminance" in repo.readEnabledIds())
        val after = repo.dependencyReport()
        assertEquals(listOf("SubworldLibrary"), after.missing.map { it.dependency })
    }

    @Test
    fun noModsOrNothingEnabledIsClean() {
        val dir = tempFolder.newFolder("Empty")
        assertFalse(ModRepository(dir).dependencyReport().hasMissing)
        tmod(dir, "A", "1.0", deps = listOf("B"))
        assertFalse(ModRepository(dir).dependencyReport().hasMissing)
    }
}
