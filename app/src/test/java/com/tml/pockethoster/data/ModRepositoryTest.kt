package com.tml.pockethoster.data

import com.tml.pockethoster.domain.ModSide
import com.tml.pockethoster.domain.TerrariaTextCleaner
import com.tml.pockethoster.domain.TmodReader
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ModRepositoryTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun parsesBinaryTmodMetadataAndStripsTerrariaRichText() {
        val modsDir = tempFolder.newFolder("Mods")
        val file = writeSyntheticTmod(
            dir = modsDir,
            name = "CalamityMod",
            version = "2.0.4.5",
            displayName = "[c/FF4444:Calamity] [b]Mod[/b]",
            author = "Fabsol",
            description = "[c/00FF00:Big content mod]",
            side = ModSide.BOTH,
            deps = listOf("Luminance@1.0.0"),
        )

        val meta = TmodReader.read(file, verifyHash = true)
        assertEquals("CalamityMod", meta.name)
        assertEquals("2.0.4.5", meta.version)
        assertEquals("Calamity Mod", meta.cleanTitle)
        assertEquals("Fabsol", meta.author)
        assertEquals("Big content mod", meta.cleanDescription)
        assertEquals(ModSide.BOTH, meta.side)
        assertEquals(listOf("Luminance@1.0.0"), meta.dependencies)
        assertEquals("Clean Text", TerrariaTextCleaner.stripTags("[c/123456:Clean Text]"))
    }

    @Test
    fun enablingModAutoEnablesRequiredDependenciesAndDisablingCascades() {
        val modsDir = tempFolder.newFolder("ModsDeps")
        writeSyntheticTmod(modsDir, name = "Luminance", version = "1.0.14", displayName = "Luminance", side = ModSide.BOTH)
        writeSyntheticTmod(
            modsDir,
            name = "NoxusBoss",
            version = "1.2.31",
            displayName = "Wrath of the Gods",
            side = ModSide.BOTH,
            deps = listOf("Luminance@1.0.10"),
        )
        writeSyntheticTmod(modsDir, name = "NoenFix", version = "1.0.0", displayName = "Noen Fix", side = ModSide.CLIENT)

        val repo = ModRepository(modsDir)

        // Enabling NoxusBoss should auto-enable Luminance
        val enableOutcome = repo.setModEnabled("NoxusBoss", enable = true)
        assertTrue(enableOutcome.succeeded)
        assertEquals(listOf("Luminance"), enableOutcome.autoChangedIds)
        assertEquals(listOf("Luminance", "NoxusBoss"), repo.readEnabledIds())

        // Disabling Luminance should cascade-disable NoxusBoss
        val disableOutcome = repo.setModEnabled("Luminance", enable = false)
        assertTrue(disableOutcome.succeeded)
        assertEquals(listOf("NoxusBoss"), disableOutcome.autoChangedIds)
        assertTrue(repo.readEnabledIds().isEmpty())

        // Enable all server-safe should exclude Client-only NoenFix
        val safeOutcome = repo.enableAllServerSafe()
        assertTrue(safeOutcome.succeeded)
        assertEquals(listOf("Luminance", "NoxusBoss"), repo.readEnabledIds())
    }

    @Test
    fun rejectsEnablingModWithMissingOrOutdatedDependency() {
        val modsDir = tempFolder.newFolder("ModsMissing")
        writeSyntheticTmod(modsDir, name = "Luminance", version = "0.9.0", displayName = "Luminance", side = ModSide.BOTH)
        writeSyntheticTmod(
            modsDir,
            name = "NoxusBoss",
            version = "1.2.31",
            displayName = "Wrath of the Gods",
            side = ModSide.BOTH,
            deps = listOf("Luminance@1.0.0", "SubworldLibrary"),
        )

        val repo = ModRepository(modsDir)
        val outcome = repo.setModEnabled("NoxusBoss", enable = true)
        assertFalse(outcome.succeeded)
        assertTrue(outcome.missingDependencies.containsKey("Luminance"))
        assertTrue(outcome.missingDependencies.containsKey("SubworldLibrary"))
        assertTrue(repo.readEnabledIds().isEmpty())
    }

    @Test
    fun savesAndAppliesModPacksCleanly() {
        val modsDir = tempFolder.newFolder("ModsPacks")
        writeSyntheticTmod(modsDir, name = "MagicStorage", version = "0.6.0", displayName = "Magic Storage", side = ModSide.BOTH)
        writeSyntheticTmod(modsDir, name = "BossChecklist", version = "2.2.0", displayName = "Boss Checklist", side = ModSide.BOTH)

        val repo = ModRepository(modsDir)
        repo.setModEnabled("MagicStorage", true)
        val pack = repo.saveModPack("QoL Pack")
        assertEquals(listOf("MagicStorage"), pack.modIds)

        repo.disableAll()
        assertTrue(repo.readEnabledIds().isEmpty())

        val applied = repo.applyModPack(pack)
        assertTrue(applied.succeeded)
        assertEquals(listOf("MagicStorage"), repo.readEnabledIds())
    }


    @Test
    fun eachServerMaintainsIsolatedModMemoryAndSupportsCopyAndRestore() {
        val serverAMods = tempFolder.newFolder("ServerA_Mods")
        val serverBMods = tempFolder.newFolder("ServerB_Mods")

        writeSyntheticTmod(serverAMods, name = "CalamityMod", version = "2.0.4", displayName = "Calamity Mod", side = ModSide.BOTH)
        writeSyntheticTmod(serverAMods, name = "HEROsMod", version = "0.4.1", displayName = "HERO's Mod", side = ModSide.NO_SYNC)

        val repoA = ModRepository(serverAMods)
        val repoB = ModRepository(serverBMods)

        repoA.memoryStore.recordWorkshopModInstalled("CalamityMod", "2824688072", "Calamity Mod", "2.0.4", isPlugin = false)
        repoA.memoryStore.recordWorkshopModInstalled("HEROsMod", "2564645933", "HERO's Mod", "0.4.1", isPlugin = true)
        repoA.setModEnabled("CalamityMod", true)
        repoA.setModEnabled("HEROsMod", true)
        repoA.memoryStore.recordLastRun(repoA.readEnabledIds())

        // Server B starts completely isolated from Server A
        assertTrue(repoB.listMods().isEmpty())
        assertTrue(repoB.memoryStore.load().lastRunModIds.isEmpty())
        assertFalse(repoB.memoryStore.load().isWorkshopItemInstalled(1281930, "2824688072"))

        // Changing Server A's enabled list and restoring last run recovers its own memory
        repoA.disableAll()
        assertTrue(repoA.readEnabledIds().isEmpty())
        val restored = repoA.restoreLastRunMods()
        assertTrue(restored.succeeded)
        assertEquals(listOf("CalamityMod", "HEROsMod"), repoA.readEnabledIds())

        // Copying mods from Server A to Server B clones files & Workshop records without linking state
        val copiedCount = repoB.copyModsFrom(repoA, copyEnabledState = true)
        assertEquals(2, copiedCount)
        assertTrue(repoB.memoryStore.load().isWorkshopItemInstalled(1281930, "2824688072"))
        assertTrue(repoB.memoryStore.load().isPlugin("HEROsMod"))
        assertEquals(listOf("CalamityMod", "HEROsMod"), repoB.readEnabledIds())

        // Disabling on Server B does NOT affect Server A
        repoB.setModEnabled("CalamityMod", false)
        assertEquals(listOf("HEROsMod"), repoB.readEnabledIds())
        assertEquals(listOf("CalamityMod", "HEROsMod"), repoA.readEnabledIds())
    }


    @Test
    fun sharedModLibraryIsVisibleAcrossServersWithIndependentActiveSelection() {
        val sharedLibrary = tempFolder.newFolder("SharedModsLibrary")
        val serverAMods = tempFolder.newFolder("SharedServerA_Mods")
        val serverBMods = tempFolder.newFolder("SharedServerB_Mods")

        writeSyntheticTmod(sharedLibrary, name = "PerformanceFixes", version = "1.8.1", displayName = "Performance Fixes", side = ModSide.BOTH)
        writeSyntheticTmod(sharedLibrary, name = "CalamityMod", version = "2.0.4", displayName = "Calamity Mod", side = ModSide.BOTH)

        val repoA = ModRepository(serverAMods, sharedLibrary)
        val repoB = ModRepository(serverBMods, sharedLibrary)

        // Both servers see all library mods without re-downloading, and start with 0 enabled
        assertEquals(listOf("CalamityMod", "PerformanceFixes"), repoA.listMods().map { it.id }.sorted())
        assertEquals(listOf("CalamityMod", "PerformanceFixes"), repoB.listMods().map { it.id }.sorted())
        assertTrue(repoA.readEnabledIds().isEmpty())
        assertTrue(repoB.readEnabledIds().isEmpty())

        // Enabling PerformanceFixes on Server A activates & materializes it ONLY in Server A
        assertTrue(repoA.setModEnabled("PerformanceFixes", true).succeeded)
        assertEquals(listOf("PerformanceFixes"), repoA.readEnabledIds())
        assertTrue(File(serverAMods, "PerformanceFixes.tmod").isFile)
        assertFalse(File(serverAMods, "CalamityMod.tmod").isFile)

        // Server B still sees both mods in its list, with BOTH disabled and neither materialized
        assertTrue(repoB.readEnabledIds().isEmpty())
        assertTrue(repoB.listMods().none { it.enabled })
        assertFalse(File(serverBMods, "PerformanceFixes.tmod").isFile)

        // Enabling CalamityMod on Server B does NOT affect Server A
        assertTrue(repoB.setModEnabled("CalamityMod", true).succeeded)
        assertEquals(listOf("CalamityMod"), repoB.readEnabledIds())
        assertTrue(File(serverBMods, "CalamityMod.tmod").isFile)
        assertEquals(listOf("PerformanceFixes"), repoA.readEnabledIds())

        // Disabling on Server A removes Server A's local copy while keeping the mod in the shared library
        assertTrue(repoA.setModEnabled("PerformanceFixes", false).succeeded)
        assertFalse(File(serverAMods, "PerformanceFixes.tmod").isFile)
        assertTrue(File(sharedLibrary, "PerformanceFixes.tmod").isFile)
        assertEquals(2, repoA.listMods().size)
    }


    @Test
    fun tmodReaderCacheReturnsFreshDataAndInvalidatesOnFileChange() {
        val dir = tempFolder.newFolder("CachedTmodDir")
        val file = writeSyntheticTmod(dir, name = "FastMod", version = "1.0.0", displayName = "Fast Mod", side = ModSide.BOTH)
        TmodReader.clearCache()

        val first = TmodReader.readCached(file)
        val second = TmodReader.readCached(file)
        assertEquals("1.0.0", first.version)
        assertEquals(first, second)

        // Rewriting the file with a new version and bumped timestamp invalidates the cache entry
        val updated = writeSyntheticTmod(dir, name = "FastMod", version = "2.1.0", displayName = "Fast Mod", side = ModSide.BOTH)
        updated.setLastModified(file.lastModified() + 5_000L)
        val third = TmodReader.readCached(updated)
        assertEquals("2.1.0", third.version)
    }

    private fun writeSyntheticTmod(
        dir: File,
        name: String,
        version: String,
        displayName: String,
        author: String = "Tester",
        description: String = "",
        side: ModSide = ModSide.BOTH,
        deps: List<String> = emptyList(),
    ): File {
        val infoBytes = ByteArrayOutputStream().apply {
            write7BitString("displayName")
            write7BitString(displayName)
            write7BitString("author")
            write7BitString(author)
            if (description.isNotEmpty()) {
                write7BitString("description")
                write7BitString(description)
            }
            write7BitString("side")
            write(side.code)
            if (deps.isNotEmpty()) {
                write7BitString("modReferences")
                deps.forEach { write7BitString(it) }
                write7BitString("")
            }
            write7BitString("")
        }.toByteArray()

        val payload = ByteArrayOutputStream().apply {
            write7BitString(name)
            write7BitString(version)
            writeIntLE(1) // 1 file entry: Info
            write7BitString("Info")
            writeIntLE(infoBytes.size)
            writeIntLE(infoBytes.size) // stored uncompressed
            write(infoBytes)
        }.toByteArray()

        val sha1 = MessageDigest.getInstance("SHA-1").digest(payload)

        val full = ByteArrayOutputStream().apply {
            write("TMOD".toByteArray(Charsets.US_ASCII))
            write7BitString("2026.10.3.1")
            write(sha1)
            write(ByteArray(256)) // dummy signature
            writeIntLE(payload.size)
            write(payload)
        }.toByteArray()

        val outFile = File(dir, "$name.tmod")
        outFile.writeBytes(full)
        return outFile
    }

    private fun ByteArrayOutputStream.writeIntLE(v: Int) {
        write(v and 0xFF)
        write((v ushr 8) and 0xFF)
        write((v ushr 16) and 0xFF)
        write((v ushr 24) and 0xFF)
    }

    private fun ByteArrayOutputStream.write7BitString(value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        var n = bytes.size
        while (n >= 0x80) {
            write((n and 0x7F) or 0x80)
            n = n ushr 7
        }
        write(n)
        write(bytes)
    }
}
