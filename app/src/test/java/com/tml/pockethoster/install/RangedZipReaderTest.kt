package com.tml.pockethoster.install

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The ranged zip reader and Terraria's file selection, against zips built here (no network:
 * the HTTP cases use the loopback [TestServer]).
 */
class RangedZipReaderTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val random = java.util.Random(42)
    private fun noise(size: Int) = ByteArray(size).also { random.nextBytes(it) }

    // Incompressible data, so the zip is as big as what it holds and range savings are visible.
    private val exe = noise(700_000)
    private val fna = noise(120_000)
    private val fnaConfig = "<configuration><dllmap dll=\"SDL2\" target=\"libSDL2-2.0.so.0\"/></configuration>".toByteArray()
    private val openNat = noise(20_000)
    private val bundledSystemDll = noise(400_000)

    /** A zip laid out like terraria.org's: <digits>/Linux/, Mac/, Windows/ with folder entries. */
    private fun terrariaZip(digits: String = "1462", storedExe: Boolean = false, withOpenNat: Boolean = true, withFna: Boolean = true): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            fun dir(name: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.closeEntry()
            }
            fun file(name: String, bytes: ByteArray, stored: Boolean = false) {
                val e = ZipEntry(name)
                if (stored) {
                    e.method = ZipEntry.STORED
                    e.size = bytes.size.toLong()
                    e.compressedSize = bytes.size.toLong()
                    e.crc = CRC32().apply { update(bytes) }.value
                }
                zip.putNextEntry(e)
                zip.write(bytes)
                zip.closeEntry()
            }
            dir("$digits/")
            dir("$digits/Linux/")
            file("$digits/Linux/changelog.txt", ByteArray(5_000) { 'a'.code.toByte() })
            if (withFna) file("$digits/Linux/FNA.dll", fna)
            file("$digits/Linux/FNA.dll.config", fnaConfig)
            if (withOpenNat) file("$digits/Linux/OpenNAT.dll", openNat)
            file("$digits/Linux/System.dll", bundledSystemDll)
            file("$digits/Linux/TerrariaServer.bin.x86_64", noise(300_000))
            file("$digits/Linux/TerrariaServer.exe", exe, stored = storedExe)
            file("$digits/Windows/TerrariaServer.exe", ByteArray(1000) { 5 })
            zip.setComment("a zip comment")
        }
        return out.toByteArray()
    }

    @Test
    fun readsTheCentralDirectory() {
        val entries = RangedZipReader(ByteArrayRangeSource(terrariaZip())).entries()
        val exeEntry = entries.single { it.name == "1462/Linux/TerrariaServer.exe" }
        assertEquals(RangedZipReader.DEFLATED, exeEntry.method)
        assertEquals(exe.size.toLong(), exeEntry.uncompressedSize)
        assertEquals(CRC32().apply { update(exe) }.value, exeEntry.crc32)
        assertTrue(entries.single { it.name == "1462/Linux/" }.isDirectory)
        assertEquals(10, entries.size)
    }

    @Test
    fun extractsDeflatedAndStoredEntriesExactly() {
        for (stored in listOf(false, true)) {
            val zip = terrariaZip(storedExe = stored)
            val reader = RangedZipReader(ByteArrayRangeSource(zip))
            val entry = reader.entries().single { it.name == "1462/Linux/TerrariaServer.exe" }
            assertEquals(if (stored) RangedZipReader.STORED else RangedZipReader.DEFLATED, entry.method)
            val target = File(temp.newFolder(), "TerrariaServer.exe")
            var counted = 0L
            reader.extract(entry, target) { counted += it }
            assertArrayEquals(exe, target.readBytes())
            assertEquals("every compressed byte is counted once", entry.compressedSize, counted)
            assertFalse(File(target.parentFile, ".TerrariaServer.exe.part").exists())
        }
    }

    @Test
    fun crcMismatchIsRejectedAndNothingIsWritten() {
        val zip = terrariaZip(storedExe = true)
        val entry = RangedZipReader(ByteArrayRangeSource(zip)).entries().single { it.name == "1462/Linux/TerrariaServer.exe" }
        // Flip one byte of the stored data (after the local header and name).
        val dataStart = (entry.localHeaderOffset + 30 + entry.name.length).toInt()
        val corrupt = zip.copyOf().also { it[dataStart + 1000] = (it[dataStart + 1000] + 1).toByte() }
        val target = File(temp.newFolder(), "TerrariaServer.exe")
        try {
            RangedZipReader(ByteArrayRangeSource(corrupt)).extract(entry, target)
            fail("corrupt data must not be accepted")
        } catch (e: ZipFormatException) {
            assertTrue(e.message!!, e.message!!.contains("CRC-32 mismatch"))
        }
        assertFalse(target.exists())
        assertTrue(target.parentFile!!.listFiles()!!.isEmpty())
    }

    @Test
    fun notAZipIsRejected() {
        try {
            RangedZipReader(ByteArrayRangeSource(ByteArray(4_000) { 7 })).entries()
            fail()
        } catch (e: ZipFormatException) {
            assertTrue(e.message!!.contains("end of central directory"))
        }
    }

    @Test
    fun selectsOnlyTheManagedLinuxFiles() {
        val entries = RangedZipReader(ByteArrayRangeSource(terrariaZip())).entries()
        val picked = TerrariaServerPackage.select("1.4.6.2", entries)
        assertEquals(listOf("TerrariaServer.exe", "FNA.dll", "FNA.dll.config", "OpenNAT.dll"), picked.keys.toList())
        assertTrue(picked.values.all { it.name.startsWith("1462/Linux/") })
        // Older packages have no OpenNAT.dll; it is optional.
        val old = RangedZipReader(ByteArrayRangeSource(terrariaZip("1423", withOpenNat = false))).entries()
        assertEquals(listOf("TerrariaServer.exe", "FNA.dll", "FNA.dll.config"), TerrariaServerPackage.select("1.4.2.3", old).keys.toList())
    }

    @Test
    fun missingRequiredFileFails() {
        val entries = RangedZipReader(ByteArrayRangeSource(terrariaZip(withFna = false))).entries()
        try {
            TerrariaServerPackage.select("1.4.6.2", entries)
            fail()
        } catch (e: IOException) {
            assertTrue(e.message!!, e.message!!.contains("Linux/FNA.dll"))
        }
    }

    @Test
    fun fetchWritesTheFilesWithRealProgress() {
        val dest = temp.newFolder("payload")
        val progress = mutableListOf<TerrariaServerPackage.FetchProgress>()
        val files = TerrariaServerPackage.fetch(ByteArrayRangeSource(terrariaZip()), "1.4.6.2", dest, JobControl { null }) { progress += it }
        assertEquals(listOf("TerrariaServer.exe", "FNA.dll", "FNA.dll.config", "OpenNAT.dll"), files)
        assertEquals(files.toSet(), dest.list()!!.toSet())
        assertArrayEquals(exe, File(dest, "TerrariaServer.exe").readBytes())
        assertArrayEquals(fna, File(dest, "FNA.dll").readBytes())
        assertArrayEquals(fnaConfig, File(dest, "FNA.dll.config").readBytes())
        assertArrayEquals(openNat, File(dest, "OpenNAT.dll").readBytes())
        val total = progress.first().bytesTotal
        assertEquals(0L, progress.first().bytesDone)
        assertEquals(total, progress.last().bytesDone)
        assertTrue(progress.zipWithNext().all { (a, b) -> b.bytesDone >= a.bytesDone })
        assertTrue("only the selected entries are counted", total < terrariaZip().size)
    }

    @Test
    fun fetchStopsWhenPaused() {
        var calls = 0
        try {
            TerrariaServerPackage.fetch(ByteArrayRangeSource(terrariaZip()), "1.4.6.2", temp.newFolder(), JobControl { if (++calls > 3) StopRequest.PAUSE else null }) { }
            fail()
        } catch (e: JobStoppedException) {
            assertEquals(StopRequest.PAUSE, e.request)
        }
    }

    @Test
    fun httpRangeSourceFetchesByRangeFromALocalServer() {
        val zip = terrariaZip()
        TestServer().use { server ->
            server.put("/terraria-server-1462.zip", zip)
            val source = HttpRangeSource(UrlConnectionHttpClient(), server.url("/terraria-server-1462.zip"), sleeper = {})
            assertEquals(zip.size.toLong(), source.size())
            val dest = temp.newFolder()
            TerrariaServerPackage.fetch(source, "1.4.6.2", dest, JobControl { null }) { }
            assertArrayEquals(exe, File(dest, "TerrariaServer.exe").readBytes())
            assertFalse(File(dest, "System.dll").exists())
            assertTrue("every request is a closed range", server.rangeHeaders.all { it != null && Regex("bytes=\\d+-\\d+").matches(it) })
            val requested = server.rangeHeaders.sumOf { h ->
                val (a, b) = h!!.removePrefix("bytes=").split('-').map { it.toLong() }
                b - a + 1
            }
            assertTrue("downloads far less than the whole zip ($requested of ${zip.size})", requested < zip.size)
        }
    }

    @Test
    fun serverIgnoringRangeIsRefused() {
        TestServer().use { server ->
            server.put("/z.zip", TestServer.Resource(terrariaZip(), supportsRange = false))
            try {
                HttpRangeSource(UrlConnectionHttpClient(), server.url("/z.zip"), sleeper = {}).size()
                fail()
            } catch (e: IOException) {
                assertTrue(e.message!!, e.message!!.contains("ignored the Range request"))
            }
        }
    }

    @Test
    fun contentRangeTotalParses() {
        assertEquals(57392259L, HttpRangeSource.parseTotal("bytes 0-0/57392259"))
        assertEquals(null, HttpRangeSource.parseTotal("bytes */*"))
    }

    @Test
    fun terrariaVersionDigits() {
        assertEquals("1462", TerrariaServerPackage.digits("1.4.6.2"))
        assertEquals("14481", TerrariaServerPackage.digits("1.4.4.8.1"))
        assertEquals("146", TerrariaServerPackage.digits("1.4.6"))
        assertEquals("1450", TerrariaServerPackage.digits("1.4.5.0"))
        assertEquals("1.4.4.8.1", TerrariaServerPackage.versionOfDigits("14481"))
        assertEquals("1.4.6.2", TerrariaServerPackage.versionOfFileName("terraria-server-1462.zip"))
        assertEquals(null, TerrariaServerPackage.versionOfFileName("junk"))
        assertEquals("https://terraria.org/api/download/pc-dedicated-server/terraria-server-1423.zip", TerrariaServerPackage.url("1.4.2.3"))
        // Every known version maps to digits and back.
        TerrariaServerPackage.KNOWN_VERSIONS.forEach {
            assertEquals(it, TerrariaServerPackage.versionOfDigits(TerrariaServerPackage.digits(it)))
        }
        assertEquals("1.4.6.2", TerrariaServerPackage.KNOWN_VERSIONS.first())
        assertEquals("1.4.2.3", TerrariaServerPackage.KNOWN_VERSIONS.last())
    }
}
