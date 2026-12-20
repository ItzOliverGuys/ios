package com.tml.pockethoster.linux

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** The CPU architecture an ELF file was built for, from its e_machine field. */
enum class ElfMachine(val code: Int, val label: String) {
    AARCH64(183, "AArch64 (arm64)"),
    X86_64(62, "x86-64"),
    ARM(40, "ARM (32-bit)"),
    X86(3, "x86 (32-bit)"),
    RISCV(243, "RISC-V"),
    OTHER(-1, "other"),
    ;

    companion object {
        fun of(code: Int): ElfMachine = entries.firstOrNull { it.code == code } ?: OTHER
    }
}

enum class ElfType { RELOCATABLE, EXECUTABLE, SHARED_OBJECT, CORE, OTHER }

/**
 * Facts read from an ELF file's headers and dynamic section. Nothing is loaded or executed:
 * the bytes are only parsed, so it is safe for files built for another CPU.
 */
data class ElfInfo(
    val is64Bit: Boolean,
    val littleEndian: Boolean,
    val machineCode: Int,
    val type: ElfType,
    /** PT_INTERP, e.g. /lib/ld-linux-aarch64.so.1, or null for shared libraries and static files. */
    val interpreter: String?,
    /** DT_NEEDED entries in file order. */
    val needed: List<String>,
    /** DT_SONAME, if any. */
    val soname: String?,
) {
    val machine: ElfMachine get() = ElfMachine.of(machineCode)
    val isAarch64: Boolean get() = matches(GuestArch.ARM64)
    val classLabel: String get() = if (is64Bit) "ELF64" else "ELF32"

    fun matches(arch: GuestArch): Boolean = machine == arch.elfMachine && is64Bit == arch.is64Bit
}

class ElfFormatException(message: String) : Exception(message)

/**
 * A pure-Kotlin ELF reader for the native-library checks: header (class, endianness, e_type,
 * e_machine), PT_INTERP and the DT_NEEDED / DT_SONAME entries of PT_DYNAMIC, resolved through
 * DT_STRTAB mapped back to a file offset via the PT_LOAD segments. Handles 32/64-bit and
 * little/big-endian files; anything malformed throws [ElfFormatException] rather than reading
 * out of bounds.
 */
object ElfReader {
    private const val PT_LOAD = 1
    private const val PT_DYNAMIC = 2
    private const val PT_INTERP = 3
    private const val DT_NULL = 0L
    private const val DT_NEEDED = 1L
    private const val DT_STRTAB = 5L
    private const val DT_SONAME = 14L
    private const val MAX_TABLE = 1L shl 20
    private const val MAX_STRING = 4096

    /** Random access to the bytes of a file (or of a test fixture). */
    interface Source {
        val size: Long
        fun read(offset: Long, length: Int): ByteArray
    }

    private class ArraySource(private val bytes: ByteArray) : Source {
        override val size: Long get() = bytes.size.toLong()
        override fun read(offset: Long, length: Int): ByteArray {
            if (offset < 0 || length < 0 || offset + length > bytes.size) throw ElfFormatException("ELF data out of bounds")
            return bytes.copyOfRange(offset.toInt(), offset.toInt() + length)
        }
    }

    private class FileSource(private val raf: RandomAccessFile) : Source {
        override val size: Long = raf.length()
        override fun read(offset: Long, length: Int): ByteArray {
            if (offset < 0 || length < 0 || offset + length > size) throw ElfFormatException("ELF data out of bounds")
            val out = ByteArray(length)
            raf.seek(offset)
            raf.readFully(out)
            return out
        }
    }

    fun isElf(file: File): Boolean = runCatching {
        if (!file.isFile || file.length() < 4) return false
        RandomAccessFile(file, "r").use { raf ->
            val magic = ByteArray(4)
            raf.readFully(magic)
            magic.contentEquals(MAGIC)
        }
    }.getOrDefault(false)

    /** Reads only the headers, the dynamic section and the strings it names. */
    fun read(file: File): ElfInfo = RandomAccessFile(file, "r").use { parse(FileSource(it)) }

    fun parse(bytes: ByteArray): ElfInfo = parse(ArraySource(bytes))

    fun parse(src: Source): ElfInfo {
        if (src.size < 16) throw ElfFormatException("Not an ELF file")
        val ident = src.read(0, 16)
        if (!ident.copyOfRange(0, 4).contentEquals(MAGIC)) throw ElfFormatException("Not an ELF file")
        val is64 = when (ident[4].toInt()) {
            1 -> false
            2 -> true
            else -> throw ElfFormatException("Unknown ELF class ${ident[4]}")
        }
        val little = when (ident[5].toInt()) {
            1 -> true
            2 -> false
            else -> throw ElfFormatException("Unknown ELF data encoding ${ident[5]}")
        }
        val order = if (little) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN
        fun buf(bytes: ByteArray) = ByteBuffer.wrap(bytes).order(order)
        val headerSize = if (is64) 64 else 52
        if (src.size < headerSize) throw ElfFormatException("Truncated ELF header")
        val h = buf(src.read(0, headerSize))
        val eType = u16(h, 16)
        val eMachine = u16(h, 18)
        val phoff = if (is64) u64(h, 32) else u32(h, 28)
        val phentsize = u16(h, if (is64) 54 else 42)
        val phnum = u16(h, if (is64) 56 else 44)
        val type = when (eType) {
            1 -> ElfType.RELOCATABLE
            2 -> ElfType.EXECUTABLE
            3 -> ElfType.SHARED_OBJECT
            4 -> ElfType.CORE
            else -> ElfType.OTHER
        }

        data class Segment(val type: Int, val offset: Long, val vaddr: Long, val filesz: Long)

        val segments = mutableListOf<Segment>()
        if (phnum > 0) {
            val minEntry = if (is64) 56 else 32
            if (phentsize < minEntry) throw ElfFormatException("Program header entries too small")
            val table = src.read(phoff, (phnum.toLong() * phentsize).toInt())
            val p = buf(table)
            for (i in 0 until phnum) {
                val o = i * phentsize
                segments += if (is64) {
                    Segment(p.getInt(o), u64(p, o + 8), u64(p, o + 16), u64(p, o + 32))
                } else {
                    Segment(p.getInt(o), u32(p, o + 4), u32(p, o + 8), u32(p, o + 16))
                }
            }
        }

        val interp = segments.firstOrNull { it.type == PT_INTERP }?.let { s ->
            if (s.filesz > MAX_STRING) throw ElfFormatException("Interpreter path too long")
            cString(src.read(s.offset, s.filesz.toInt()))
        }

        val needed = mutableListOf<String>()
        var soname: String? = null
        segments.firstOrNull { it.type == PT_DYNAMIC }?.let { dyn ->
            if (dyn.filesz > MAX_TABLE) throw ElfFormatException("Dynamic section too large")
            val d = buf(src.read(dyn.offset, dyn.filesz.toInt()))
            val entrySize = if (is64) 16 else 8
            val entries = mutableListOf<Pair<Long, Long>>()
            var pos = 0
            while (pos + entrySize <= dyn.filesz) {
                val tag = if (is64) d.getLong(pos) else d.getInt(pos).toLong()
                val value = if (is64) d.getLong(pos + 8) else u32(d, pos + 4)
                if (tag == DT_NULL) break
                entries += tag to value
                pos += entrySize
            }
            val strtabAddr = entries.firstOrNull { it.first == DT_STRTAB }?.second
                ?: throw ElfFormatException("Dynamic section has no string table")
            val load = segments.firstOrNull { it.type == PT_LOAD && strtabAddr >= it.vaddr && strtabAddr < it.vaddr + it.filesz }
                ?: throw ElfFormatException("String table is outside every loaded segment")
            val strtabOffset = load.offset + (strtabAddr - load.vaddr)
            fun str(index: Long): String {
                val start = strtabOffset + index
                if (index < 0 || start >= src.size) throw ElfFormatException("ELF data out of bounds")
                val len = minOf(MAX_STRING.toLong(), src.size - start).toInt()
                return cString(src.read(start, len))
            }
            entries.forEach { (tag, value) ->
                when (tag) {
                    DT_NEEDED -> needed += str(value)
                    DT_SONAME -> soname = str(value)
                }
            }
        }
        return ElfInfo(is64, little, eMachine, type, interp, needed, soname)
    }

    private val MAGIC = byteArrayOf(0x7f, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte())

    private fun u16(buf: ByteBuffer, at: Int): Int = buf.getShort(at).toInt() and 0xFFFF

    private fun u32(buf: ByteBuffer, at: Int): Long = buf.getInt(at).toLong() and 0xFFFFFFFFL

    private fun u64(buf: ByteBuffer, at: Int): Long {
        val v = buf.getLong(at)
        if (v < 0) throw ElfFormatException("ELF offset too large")
        return v
    }

    private fun cString(bytes: ByteArray): String {
        val end = bytes.indexOf(0.toByte())
        if (end < 0) throw ElfFormatException("Unterminated string")
        return String(bytes, 0, end, Charsets.UTF_8)
    }
}
