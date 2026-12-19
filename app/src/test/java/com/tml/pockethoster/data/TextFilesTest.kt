package com.tml.pockethoster.data

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Text-file detection, size guard and strict UTF-8 handling for the editor. */
class TextFilesTest {
    @Test
    fun knownTextExtensionsOpenInTheEditor() {
        listOf(
            "serverconfig.txt", "enabled.json", "Terraria.xml", "server.cfg", "app.config", "a.ini",
            "server.log", "README.md", "gradle.properties", "Mod.targets", "a.yml", "b.yaml",
            "c.csv", "Mod.cs", "init.lua", "start.sh", "SERVER.LOG", "Config.JSON",
        ).forEach { assertEquals(it, TextFileKind.Text, TextFiles.kindOf(it)) }
    }

    @Test
    fun binaryFilesDoNotOpen() {
        listOf(
            "tModLoader.dll", "tModLoader.pdb", "libproot.so", "mods.zip", "World.wld", "World.twld",
            "CalamityMod.tmod", "icon.png", "photo.jpg", "archive.tar.gz", "Terraria.exe",
        ).forEach { assertEquals(it, TextFileKind.Binary, TextFiles.kindOf(it)) }
    }

    @Test
    fun extensionlessAndDotFilesAreSniffed() {
        listOf("LICENSE", "Makefile", ".gitignore", "notes.").forEach {
            assertEquals(it, TextFileKind.Sniff, TextFiles.kindOf(it))
        }
    }

    @Test
    fun sizeGuardAllowsUpToTwoMegabytes() {
        assertEquals(2L * 1024 * 1024, TextFiles.MAX_EDITABLE_BYTES)
        assertTrue(TextFiles.fitsEditor(0))
        assertTrue(TextFiles.fitsEditor(TextFiles.MAX_EDITABLE_BYTES))
        assertFalse(TextFiles.fitsEditor(TextFiles.MAX_EDITABLE_BYTES + 1))
        assertTrue(TextFiles.fitsEditor(null))
        assertTrue(TextFiles.canSniff(TextFiles.MAX_SNIFF_BYTES))
        assertFalse(TextFiles.canSniff(TextFiles.MAX_SNIFF_BYTES + 1))
    }

    @Test
    fun validUtf8Decodes() {
        val decoded = TextFiles.decodeUtf8("port=7777\nmotd=Héllo 世界 🌍\n".toByteArray(Charsets.UTF_8))
        assertNotNull(decoded)
        assertEquals("port=7777\nmotd=Héllo 世界 🌍\n", decoded!!.text)
        assertEquals(TextFormat(LineEnding.Lf, hasBom = false), decoded.format)
        assertTrue(TextFiles.isUtf8Text(ByteArray(0)))
    }

    @Test
    fun invalidUtf8AndNulBytesAreRefused() {
        // Latin-1 "é" on its own is not valid UTF-8.
        assertNull(TextFiles.decodeUtf8(byteArrayOf('a'.code.toByte(), 0xE9.toByte(), 'b'.code.toByte())))
        // Truncated multi-byte sequence.
        assertNull(TextFiles.decodeUtf8(byteArrayOf(0xE4.toByte(), 0xB8.toByte())))
        // Overlong encoding of '/'.
        assertNull(TextFiles.decodeUtf8(byteArrayOf(0xC0.toByte(), 0xAF.toByte())))
        // Valid UTF-8 but contains NUL: binary.
        assertNull(TextFiles.decodeUtf8(byteArrayOf('M'.code.toByte(), 'Z'.code.toByte(), 0, 0)))
        // UTF-16 with a BOM.
        assertFalse(TextFiles.isUtf8Text("hi".toByteArray(Charsets.UTF_16)))
    }

    @Test
    fun crlfAndBomAreKeptOnSave() {
        val bytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
            "a=1\r\nb=2\r\n".toByteArray(Charsets.UTF_8)
        val decoded = TextFiles.decodeUtf8(bytes)!!
        assertEquals("a=1\nb=2\n", decoded.text)
        assertEquals(TextFormat(LineEnding.CrLf, hasBom = true), decoded.format)
        assertArrayEquals(bytes, TextFiles.encode(decoded.text, decoded.format))
        val edited = TextFiles.encode(decoded.text + "c=3\n", decoded.format)
        assertArrayEquals(bytes + "c=3\r\n".toByteArray(Charsets.UTF_8), edited)
    }

    @Test
    fun lfFilesStayLf() {
        val decoded = TextFiles.decodeUtf8("x\ny".toByteArray())!!
        assertArrayEquals("x\ny\nz".toByteArray(), TextFiles.encode("x\ny\nz", decoded.format))
    }

    @Test
    fun tempNameStaysAValidFileName() {
        assertEquals(".serverconfig.txt.tmp", TextFiles.tempNameFor("serverconfig.txt"))
        val longName = "a".repeat(252)
        assertEquals(".edit.tmp", TextFiles.tempNameFor(longName))
        assertNull(SharedStorageRepository.fileNameProblem(TextFiles.tempNameFor("serverconfig.txt")))
    }

    @Test
    fun findMatchesIsCaseInsensitiveAndCapped() {
        assertEquals(listOf(0, 7, 14), TextFiles.findMatches("Port=1\nport=2\nPORT=3", "port"))
        assertEquals(emptyList<Int>(), TextFiles.findMatches("abc", ""))
        assertEquals(listOf(0, 2), TextFiles.findMatches("aaaa", "aa"))
        assertEquals(3, TextFiles.findMatches("x".repeat(100), "x", limit = 3).size)
    }
}
