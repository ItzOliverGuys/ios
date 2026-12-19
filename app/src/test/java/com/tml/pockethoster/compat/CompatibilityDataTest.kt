package com.tml.pockethoster.compat

import com.tml.pockethoster.domain.LinuxEnvironment
import com.tml.pockethoster.install.ComponentId
import com.tml.pockethoster.install.VersionOrder
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Validates the shipped compatibility data, so no entry can claim more than its sources. */
class CompatibilityDataTest {
    private val data = TestData.compat
    private val date = Regex("""\d{4}-\d{2}-\d{2}""")

    @Test
    fun noEntryIsVerified() {
        // Nothing has been tested on a target device yet.
        assertTrue(data.entries.none { it.status == CompatStatus.VERIFIED })
        assertTrue(data.entries.flatMap { it.distros.values }.none { it == CompatStatus.VERIFIED })
        assertTrue(data.distros.none { it.dotnet8Status == CompatStatus.VERIFIED })
    }

    @Test
    fun everyEntryHasSourcesAndResearchDate() {
        assertTrue(data.researchedOn.matches(date))
        data.entries.forEach { e ->
            assertTrue("${e.id} has no source", e.sources.isNotEmpty())
            e.sources.forEach { assertTrue("${e.id}: $it", it.startsWith("https://")) }
            assertTrue("${e.id} date", e.lastVerified.matches(date))
            assertTrue("${e.id} researched after the data date", e.lastVerified <= data.researchedOn)
            assertTrue("${e.id} has no reason", e.reason.isNotBlank())
        }
        (data.distros.map { it.sources to it.lastVerified } + data.runtimes.map { it.sources to it.lastVerified }).forEach { (sources, verified) ->
            assertTrue(sources.isNotEmpty())
            sources.forEach { assertTrue(it, it.startsWith("https://")) }
            assertTrue(verified.matches(date))
        }
        data.versionMatching.values.forEach { vm -> vm.sources.forEach { assertTrue(it.startsWith("https://")) } }
    }

    @Test
    fun dateMeaningSaysResearchedNotTested() {
        assertTrue(data.dateMeaning.contains("researched"))
        assertTrue(data.dateMeaning.contains("no entry is Verified"))
    }

    @Test
    fun entriesAreWellFormed() {
        val componentIds = ComponentId.entries.map { it.id }.toSet()
        val distroIds = LinuxEnvironment.entries.map { it.storageKey }.toSet()
        data.entries.forEach { e ->
            assertTrue(e.softwareId in componentIds)
            assertTrue("${e.id} range", VersionOrder.compare(e.versionMin, e.versionMax) <= 0)
            assertTrue("${e.id} checked", e.checkedVersions.isNotEmpty() && e.checkedVersions.all { e.covers(it) })
            assertEquals("${e.id} distros", distroIds, e.distros.keys)
            assertTrue(e.supportedArchs.isNotEmpty())
            // No minimum memory has been verified for anything.
            assertNull(e.minMemoryMb)
        }
        assertEquals(data.entries.size, data.entries.map { it.id }.toSet().size)
        assertEquals(distroIds, data.distros.map { it.distroId }.toSet())
    }

    @Test
    fun rangesDoNotOverlapForTheSameRuntime() {
        data.entries.groupBy { it.softwareId to it.runtimeType }.values.forEach { group ->
            for (a in group) for (b in group) {
                if (a === b) continue
                val overlap = VersionOrder.compare(a.versionMin, b.versionMax) <= 0 && VersionOrder.compare(b.versionMin, a.versionMax) <= 0
                assertFalse("${a.id} overlaps ${b.id}", overlap)
            }
        }
    }

    @Test
    fun onlyDotnet8IsOfferedAsInstallableDotnet() {
        val installable = data.runtimes.filter { it.runtimeType == RuntimeType.DOTNET && it.installableInApp }.map { it.runtimeVersion }
        assertEquals(listOf("8.0"), installable)
        assertTrue(data.runtimes.none { it.runtimeVersion.startsWith("10") })
        // Mono is a distribution package, installed with apt inside the Linux environment.
        assertTrue(data.runtimes.first { it.runtimeType == RuntimeType.MONO }.installableInApp)
    }

    @Test
    fun parserRejectsUnknownStatus() {
        val broken = File(TestData.PATH).readText().replaceFirst("\"status\": \"Unverified\"", "\"status\": \"Works great\"")
        assertNotEquals(File(TestData.PATH).readText(), broken)
        val failed = runCatching { CompatibilityDataParser.parse(broken) }.isFailure
        assertTrue(failed)
    }
}
