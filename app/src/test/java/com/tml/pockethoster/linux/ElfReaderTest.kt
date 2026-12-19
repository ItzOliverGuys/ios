package com.tml.pockethoster.linux

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ElfReaderTest {
    /** A minimal little-endian ELF64 with PT_INTERP, PT_LOAD and PT_DYNAMIC (NEEDED + SONAME). */
    private fun elf64(
        machine: Int,
        type: Int = 3,
        interp: String? = null,
        needed: List<String> = emptyList(),
        soname: String? = null,
    ): ByteArray {
        val size = 1024
        val b = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
        b.put(0, 0x7f); b.put(1, 'E'.code.toByte()); b.put(2, 'L'.code.toByte()); b.put(3, 'F'.code.toByte())
        b.put(4, 2); b.put(5, 1); b.put(6, 1)
        b.putShort(16, type.toShort())
        b.putShort(18, machine.toShort())
        b.putLong(32, 64) // e_phoff
        b.putShort(54, 56) // e_phentsize
        // strings
        val strtab = 400
        val strings = mutableListOf<Pair<String, Int>>()
        var pos = strtab + 1
        (needed + listOfNotNull(soname)).forEach { s ->
            strings += s to (pos - strtab)
            s.toByteArray().forEachIndexed { i, c -> b.put(pos + i, c) }
            pos += s.length + 1
        }
        val phdrs = mutableListOf<LongArray>() // type, offset, vaddr, filesz
        if (interp != null) {
            interp.toByteArray().forEachIndexed { i, c -> b.put(300 + i, c) }
            phdrs += longArrayOf(3, 300, 300, (interp.length + 1).toLong())
        }
        phdrs += longArrayOf(1, 0, 0, size.toLong())
        val dyn = 600
        var d = dyn
        fun entry(tag: Long, value: Long) { b.putLong(d, tag); b.putLong(d + 8, value); d += 16 }
        needed.forEach { n -> entry(1, strings.first { it.first == n }.second.toLong()) }
        soname?.let { s -> entry(14, strings.first { it.first == s }.second.toLong()) }
        entry(5, strtab.toLong())
        entry(0, 0)
        phdrs += longArrayOf(2, dyn.toLong(), dyn.toLong(), (d - dyn).toLong())
        b.putShort(56, phdrs.size.toShort())
        phdrs.forEachIndexed { i, p ->
            val o = 64 + i * 56
            b.putInt(o, p[0].toInt()); b.putLong(o + 8, p[1]); b.putLong(o + 16, p[2]); b.putLong(o + 32, p[3])
        }
        return b.array()
    }

    @Test
    fun readsAarch64SharedObject() {
        val info = ElfReader.parse(elf64(183, needed = listOf("libc.so.6", "libstdc++.so.6"), soname = "libFAudio.so.0"))
        assertTrue(info.is64Bit)
        assertTrue(info.littleEndian)
        assertEquals(ElfMachine.AARCH64, info.machine)
        assertTrue(info.isAarch64)
        assertEquals(ElfType.SHARED_OBJECT, info.type)
        assertEquals(listOf("libc.so.6", "libstdc++.so.6"), info.needed)
        assertEquals("libFAudio.so.0", info.soname)
        assertNull(info.interpreter)
        assertEquals("ELF64", info.classLabel)
    }

    @Test
    fun readsX86_64ExecutableWithInterpreter() {
        val info = ElfReader.parse(elf64(62, type = 2, interp = "/lib64/ld-linux-x86-64.so.2", needed = listOf("libc.so.6")))
        assertEquals(ElfMachine.X86_64, info.machine)
        assertFalse(info.isAarch64)
        assertEquals(ElfType.EXECUTABLE, info.type)
        assertEquals("/lib64/ld-linux-x86-64.so.2", info.interpreter)
    }

    @Test
    fun unknownMachineIsOther() {
        assertEquals(ElfMachine.OTHER, ElfReader.parse(elf64(9999)).machine)
    }

    @Test(expected = ElfFormatException::class)
    fun rejectsNonElf() {
        ElfReader.parse("#!/bin/sh\necho hello world\n".toByteArray())
    }

    @Test(expected = ElfFormatException::class)
    fun rejectsTruncatedHeader() {
        ElfReader.parse(elf64(183).copyOf(40))
    }

    @Test(expected = ElfFormatException::class)
    fun rejectsUnknownClass() {
        val bytes = elf64(183)
        bytes[4] = 7
        ElfReader.parse(bytes)
    }

    @Test
    fun isElfOnFiles() {
        val dir = kotlin.io.path.createTempDirectory("elf").toFile()
        val elf = java.io.File(dir, "a.so").apply { writeBytes(elf64(183)) }
        val text = java.io.File(dir, "b.txt").apply { writeText("not elf") }
        assertTrue(ElfReader.isElf(elf))
        assertFalse(ElfReader.isElf(text))
        assertTrue(ElfReader.read(elf).isAarch64)
        dir.deleteRecursively()
    }
}
