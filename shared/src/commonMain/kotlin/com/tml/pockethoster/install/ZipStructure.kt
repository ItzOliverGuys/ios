package com.tml.pockethoster.install

/** One file listed in a zip's central directory. */
data class ZipCentralEntry(
    val name: String,
    /** 0 = stored, 8 = deflate; nothing else is supported. */
    val method: Int,
    val crc32: Long,
    val compressedSize: Long,
    val uncompressedSize: Long,
    val localHeaderOffset: Long,
    val flags: Int,
) {
    val isDirectory: Boolean get() = name.endsWith("/")
}

/** A zip structure problem found by [ZipStructure]; each platform reader rethrows it as its own error. */
class ZipStructureException(message: String) : Exception(message)

/** Where the central directory is, read from the end-of-central-directory record. */
data class ZipDirectoryLocation(val offset: Long, val size: Long, val count: Int)

/**
 * The platform-free half of the ranged zip reader: finding and parsing the end-of-central-directory
 * record, the central directory and local headers out of byte ranges. Fetching the ranges and
 * inflating entries stays per platform (java.util.zip on Android, zlib on iOS).
 *
 * Supports the classic zip format (no ZIP64, no encryption, no multi-disk), which is what
 * terraria.org's dedicated server packages use.
 */
object ZipStructure {
    const val STORED = 0
    const val DEFLATED = 8
    const val EOCD_SIZE = 22
    const val LOC_SIZE = 30
    const val MAX_COMMENT = 0xFFFF
    const val FLAG_ENCRYPTED = 0x1
    const val FLAG_UTF8 = 0x800
    private const val EOCD_SIG = 0x06054b50L
    private const val CEN_SIG = 0x02014b50L
    private const val LOC_SIG = 0x04034b50L

    /** How many bytes from the end of a file of [fileSize] bytes hold the EOCD record. */
    fun tailLength(fileSize: Long): Long {
        if (fileSize < EOCD_SIZE) throw ZipStructureException("File is too small to be a zip")
        return minOf(fileSize, (EOCD_SIZE + MAX_COMMENT).toLong())
    }

    fun locateDirectory(tail: ByteArray, fileSize: Long): ZipDirectoryLocation {
        val at = findEocd(tail) ?: throw ZipStructureException("No end of central directory record")
        val disk = u16(tail, at + 4)
        val cdDisk = u16(tail, at + 6)
        val count = u16(tail, at + 10)
        val cdSize = u32(tail, at + 12)
        val cdOffset = u32(tail, at + 16)
        if (disk != 0 || cdDisk != 0) throw ZipStructureException("Multi-part zips are not supported")
        if (count == 0xFFFF || cdSize == 0xFFFFFFFFL || cdOffset == 0xFFFFFFFFL) throw ZipStructureException("ZIP64 is not supported")
        if (cdOffset + cdSize > fileSize) throw ZipStructureException("Central directory lies outside the file")
        return ZipDirectoryLocation(cdOffset, cdSize, count)
    }

    fun parseDirectory(cd: ByteArray, count: Int): List<ZipCentralEntry> {
        val list = ArrayList<ZipCentralEntry>(count)
        var p = 0
        repeat(count) {
            if (p + 46 > cd.size || u32(cd, p) != CEN_SIG) throw ZipStructureException("Corrupt central directory")
            val flags = u16(cd, p + 8)
            val method = u16(cd, p + 10)
            val crc = u32(cd, p + 16)
            val csize = u32(cd, p + 20)
            val usize = u32(cd, p + 24)
            val nameLen = u16(cd, p + 28)
            val extraLen = u16(cd, p + 30)
            val commentLen = u16(cd, p + 32)
            val lho = u32(cd, p + 42)
            if (p + 46 + nameLen > cd.size) throw ZipStructureException("Corrupt central directory")
            val name = if (flags and FLAG_UTF8 != 0) {
                cd.decodeToString(p + 46, p + 46 + nameLen)
            } else {
                latin1(cd, p + 46, nameLen)
            }
            list += ZipCentralEntry(name, method, crc, csize, usize, lho, flags)
            p += 46 + nameLen + extraLen + commentLen
        }
        return list
    }

    /** Checks that [entry] can be extracted at all, before anything is downloaded for it. */
    fun checkExtractable(entry: ZipCentralEntry) {
        if (entry.isDirectory) throw ZipStructureException("${entry.name} is a folder")
        if (entry.flags and FLAG_ENCRYPTED != 0) throw ZipStructureException("${entry.name} is encrypted")
        if (entry.method != STORED && entry.method != DEFLATED) {
            throw ZipStructureException("${entry.name} uses unsupported compression method ${entry.method}")
        }
        if (entry.method == STORED && entry.compressedSize != entry.uncompressedSize) {
            throw ZipStructureException("${entry.name}: stored sizes differ")
        }
    }

    /** Offset of [entry]'s data, from its [LOC_SIZE]-byte local header. */
    fun dataStart(entry: ZipCentralEntry, localHeader: ByteArray, fileSize: Long): Long {
        if (u32(localHeader, 0) != LOC_SIG) {
            throw ZipStructureException("${entry.name}: no local file header at ${entry.localHeaderOffset}")
        }
        val start = entry.localHeaderOffset + LOC_SIZE + u16(localHeader, 26) + u16(localHeader, 28)
        if (start + entry.compressedSize > fileSize) throw ZipStructureException("${entry.name}: data lies outside the file")
        return start
    }

    fun u16(b: ByteArray, at: Int): Int = (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8)

    fun u32(b: ByteArray, at: Int): Long = (u16(b, at).toLong()) or (u16(b, at + 2).toLong() shl 16)

    /** CRC-32 as lowercase 8-digit hex, as error messages print it. */
    fun crcHex(value: Long): String = value.toString(16).padStart(8, '0')

    private fun latin1(b: ByteArray, from: Int, length: Int): String {
        val chars = CharArray(length) { i -> (b[from + i].toInt() and 0xFF).toChar() }
        return chars.concatToString()
    }

    /**
     * The last EOCD signature whose comment length fits the rest of [tail] exactly, or else
     * the last EOCD signature at all (some writers pad the end of the file).
     */
    private fun findEocd(tail: ByteArray): Int? {
        var any: Int? = null
        var i = tail.size - EOCD_SIZE
        while (i >= 0) {
            if (u32(tail, i) == EOCD_SIG) {
                if (i + EOCD_SIZE + u16(tail, i + 20) == tail.size) return i
                if (any == null) any = i
            }
            i--
        }
        return any
    }
}
