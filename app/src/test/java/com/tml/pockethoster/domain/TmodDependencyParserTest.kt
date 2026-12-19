package com.tml.pockethoster.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TmodDependencyParserTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun readsReferencesFromDeflatedInfoEntryWithOtherFiles() {
        val dir = tempFolder.newFolder("Mods")
        // Long enough lists that the Info entry is stored compressed (raw deflate).
        val required = listOf("Luminance@1.0.10", "SubworldLibrary", "CalamityModMusic@2.0.1")
        val weak = listOf("MagicStorage", "BossChecklist@1.7")
        val info = TmodFixture.infoBytes(
            version = "2.0.4.5",
            modReferences = required,
            weakReferences = weak,
            displayName = "Calamity Mod",
            libraryMod = true,
            side = ModSide.BOTH,
        )
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + ByteArray(200) { 7 }
        val file = TmodFixture.write(
            dir,
            name = "CalamityMod",
            version = "2.0.4.5",
            info = info,
            extraEntries = listOf(
                TmodFixture.Entry("CalamityMod.dll", ByteArray(4096) { (it % 13).toByte() }),
                TmodFixture.Entry("icon.png", png),
            ),
        )
        // The fixture really compressed the Info entry.
        assertTrue(TmodFixture.deflateRaw(info).size < info.size)

        val meta = TmodReader.read(file, verifyHash = true)
        assertEquals("CalamityMod", meta.name)
        assertEquals("2.0.4.5", meta.version)
        assertEquals("2026.10.3.1", meta.loaderVersion)
        assertEquals("Calamity Mod", meta.title)
        assertEquals(required, meta.dependencies)
        assertEquals(weak, meta.optionalDependencies)
    }

    @Test
    fun readsUncompressedInfoAndSideAfterLibraryModFlag() {
        val dir = tempFolder.newFolder("Mods2")
        val info = TmodFixture.infoBytes(version = "1.0", libraryMod = true, side = ModSide.SERVER)
        val file = TmodFixture.write(dir, name = "Lib", version = "1.0", info = info, minCompressSize = Int.MAX_VALUE)
        val meta = TmodReader.read(file, verifyHash = true)
        assertEquals(ModSide.SERVER, meta.side)
        assertTrue(meta.dependencies.isEmpty())
    }

    @Test
    fun parsesModReferenceSpecs() {
        assertEquals(ModReference("Luminance", "1.0.10"), ModReference.parse("Luminance@1.0.10"))
        assertEquals(ModReference("SubworldLibrary", null), ModReference.parse("SubworldLibrary"))
        assertEquals(ModReference("A", null), ModReference.parse(" A @ "))
        assertNull(ModReference.parse(""))
        assertNull(ModReference.parse("A@1@2"))
        assertEquals("Luminance@1.0.10", ModReference("Luminance", "1.0.10").toString())
    }
}
