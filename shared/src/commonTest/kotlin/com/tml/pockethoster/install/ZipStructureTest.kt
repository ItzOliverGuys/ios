package com.tml.pockethoster.install

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ZipStructureTest {
    /** A one-entry stored zip ("1462/Linux/FNA.dll" holding "abc"), built byte by byte. */
    private fun zip(): ByteArray {
        val name = "1462/Linux/FNA.dll".encodeToByteArray()
        val data = "abc".encodeToByteArray()
        val crc = 0x352441c2L // CRC-32 of "abc"
        val out = ArrayList<Byte>()
        fun u16(v: Int) { out += (v and 0xFF).toByte(); out += ((v shr 8) and 0xFF).toByte() }
        fun u32(v: Long) { u16((v and 0xFFFF).toInt()); u16(((v shr 16) and 0xFFFF).toInt()) }
        // local header
        u32(0x04034b50); u16(20); u16(0); u16(0); u16(0); u16(0); u32(crc); u32(3); u32(3); u16(name.size); u16(0)
        out += name.toList(); out += data.toList()
        val cdOffset = out.size.toLong()
        u32(0x02014b50); u16(20); u16(20); u16(0); u16(0); u16(0); u16(0); u32(crc); u32(3); u32(3)
        u16(name.size); u16(0); u16(0); u16(0); u16(0); u32(0); u32(0)
        out += name.toList()
        val cdSize = out.size - cdOffset
        u32(0x06054b50); u16(0); u16(0); u16(1); u16(1); u32(cdSize); u32(cdOffset); u16(0)
        return out.toByteArray()
    }

    @Test
    fun parsesDirectoryAndDataStart() {
        val bytes = zip()
        val size = bytes.size.toLong()
        val tail = bytes.copyOfRange((size - ZipStructure.tailLength(size)).toInt(), bytes.size)
        val location = ZipStructure.locateDirectory(tail, size)
        val entries = ZipStructure.parseDirectory(bytes.copyOfRange(location.offset.toInt(), (location.offset + location.size).toInt()), location.count)
        val entry = entries.single()
        assertEquals("1462/Linux/FNA.dll", entry.name)
        assertEquals(ZipStructure.STORED, entry.method)
        assertEquals(0x352441c2L, entry.crc32)
        val start = ZipStructure.dataStart(entry, bytes.copyOfRange(0, ZipStructure.LOC_SIZE), size)
        assertEquals("abc", bytes.copyOfRange(start.toInt(), start.toInt() + 3).decodeToString())
        assertEquals("352441c2", ZipStructure.crcHex(entry.crc32))
    }

    @Test
    fun picksFilesAndReportsMissingExe() {
        val entry = ZipCentralEntry("1462/Linux/FNA.dll", 0, 0, 3, 3, 0, 0)
        val picked = TerrariaServerPackageSpec.pick("1.4.6.2", listOf(entry))
        assertEquals(listOf("FNA.dll"), picked.keys.toList())
        assertEquals(listOf("TerrariaServer.exe"), TerrariaServerPackageSpec.missingRequired(picked))
    }

    @Test
    fun rejectsGarbage() {
        assertFailsWith<ZipStructureException> { ZipStructure.locateDirectory(ByteArray(64) { 7 }, 64) }
        assertFailsWith<ZipStructureException> { ZipStructure.tailLength(10) }
    }
}
