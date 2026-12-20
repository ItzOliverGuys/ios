package com.tml.pockethoster.install

import java.io.EOFException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.CRC32
import java.util.zip.DataFormatException
import java.util.zip.Inflater

/** Thrown when a zip cannot be read or an entry does not match its central directory record. */
class ZipFormatException(message: String) : IOException(message)

/**
 * Random access to the bytes of a remote (or local) zip file. [open] returns exactly [length]
 * bytes starting at [offset]; the caller closes the stream.
 */
interface RangeSource {
    /** Total size of the file in bytes. */
    fun size(): Long

    fun open(offset: Long, length: Long): InputStream
}

/** A [RangeSource] over a byte array, for tests and small files. */
class ByteArrayRangeSource(private val bytes: ByteArray) : RangeSource {
    override fun size(): Long = bytes.size.toLong()

    override fun open(offset: Long, length: Long): InputStream {
        require(offset >= 0 && length >= 0 && offset + length <= bytes.size) { "Range outside the file" }
        return bytes.inputStream(offset.toInt(), length.toInt())
    }
}

/**
 * A [RangeSource] over HTTP: every read is a `Range: bytes=a-b` GET that must come back as
 * `206 Partial Content` with a matching `Content-Range`. A server that ignores Range (200) is
 * refused rather than downloading the whole file unnoticed. Transient failures (5xx, 408, 429,
 * network errors) are retried with backoff; terraria.org answers an occasional 502.
 */
class HttpRangeSource(
    private val http: HttpClient,
    private val url: String,
    private val headers: Map<String, String> = emptyMap(),
    private val maxAttempts: Int = 4,
    private val retryDelayMillis: Long = 1_500,
    private val sleeper: (Long) -> Unit = { Thread.sleep(it) },
) : RangeSource {
    @Volatile private var total: Long? = null

    override fun size(): Long {
        total?.let { return it }
        // One byte is enough: Content-Range carries the full size ("bytes 0-0/57392259").
        retrying {
            http.open(url, headers + ("Range" to "bytes=0-0")).use { r ->
                if (r.status != 206) throw rangeRefused(r.status)
                total = parseTotal(r.header("content-range")) ?: throw IOException("No Content-Range from ${hostOf(url)}")
            }
        }
        return total!!
    }

    override fun open(offset: Long, length: Long): InputStream {
        require(offset >= 0 && length > 0) { "Invalid range" }
        val last = offset + length - 1
        return retrying {
            val r = http.open(url, headers + ("Range" to "bytes=$offset-$last"))
            try {
                if (r.status != 206) throw rangeRefused(r.status)
                val cr = r.header("content-range")
                val m = cr?.let { CONTENT_RANGE.find(it) }
                if (m == null || m.groupValues[1].toLong() != offset || m.groupValues[2].toLong() != last) {
                    throw IOException("Unexpected Content-Range \"$cr\" for bytes $offset-$last")
                }
                ExactLengthStream(r.body, length) { r.close() }
            } catch (e: Exception) {
                r.close()
                throw e
            }
        }
    }

    private fun rangeRefused(status: Int): IOException =
        if (status == 200) IOException("${hostOf(url)} ignored the Range request (HTTP 200)") else HttpStatusException(status, url)

    private fun <T> retrying(block: () -> T): T {
        var attempt = 0
        while (true) {
            try {
                return block()
            } catch (e: HttpStatusException) {
                if (e.status != 408 && e.status != 429 && e.status < 500) throw e
                attempt++
                if (attempt >= maxAttempts) throw e
            } catch (e: JobStoppedException) {
                throw e
            } catch (e: IOException) {
                if (e.message?.contains("ignored the Range") == true || e.message?.startsWith("Unexpected Content-Range") == true) throw e
                attempt++
                if (attempt >= maxAttempts) throw e
            }
            sleeper(retryDelayMillis * (1L shl (attempt - 1)))
        }
    }

    companion object {
        private val CONTENT_RANGE = Regex("""bytes (\d+)-(\d+)/(\d+|\*)""")

        fun parseTotal(contentRange: String?): Long? =
            contentRange?.let { CONTENT_RANGE.find(it) }?.groupValues?.get(3)?.toLongOrNull()
    }
}

/** Reads exactly [length] bytes from [inner] and fails on a short body. */
private class ExactLengthStream(private val inner: InputStream, length: Long, private val onClose: () -> Unit) : InputStream() {
    private var remaining = length

    override fun read(): Int {
        if (remaining <= 0) return -1
        val b = inner.read()
        if (b < 0) throw EOFException("Connection closed with $remaining bytes missing")
        remaining--
        return b
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (remaining <= 0) return -1
        val n = inner.read(b, off, minOf(len.toLong(), remaining).toInt())
        if (n < 0) throw EOFException("Connection closed with $remaining bytes missing")
        remaining -= n
        return n
    }

    override fun close() = onClose()
}

/**
 * Reads selected files out of a zip without downloading all of it: the end-of-central-directory
 * record and the central directory are read by range, then each wanted entry's local header and
 * data. Entries are inflated (deflate) or copied (stored), checked against the CRC-32 and size
 * the central directory lists, and written to a temporary file that is renamed into place only
 * when it is complete and correct.
 *
 * Supports the classic zip format (no ZIP64, no encryption, no multi-disk), which is what
 * terraria.org's dedicated server packages use (checked for 1.4.2.3 to 1.4.6.2).
 */
class RangedZipReader(private val source: RangeSource) {
    /** All entries of the central directory, in order. */
    fun entries(): List<ZipCentralEntry> = zipChecked {
        val size = source.size()
        val tailLength = ZipStructure.tailLength(size)
        val tail = readFully(size - tailLength, tailLength)
        val location = ZipStructure.locateDirectory(tail, size)
        val cd = readFully(location.offset, location.size)
        ZipStructure.parseDirectory(cd, location.count)
    }

    /**
     * Writes [entry] to [target] (atomically: a sibling temp file renamed over it). Calls
     * [onBytes] with the number of compressed bytes read since the last call, so progress is
     * counted from what was really downloaded. [control] is checked between reads.
     */
    fun extract(entry: ZipCentralEntry, target: File, control: JobControl = JobControl { null }, onBytes: (Long) -> Unit = {}) {
        zipChecked { ZipStructure.checkExtractable(entry) }
        val header = readFully(entry.localHeaderOffset, LOC_SIZE.toLong())
        val dataStart = zipChecked { ZipStructure.dataStart(entry, header, source.size()) }

        val parent = target.parentFile ?: throw IOException("No parent folder for ${target.name}")
        if (!parent.isDirectory && !parent.mkdirs()) throw IOException("Could not create ${parent.name}")
        val temp = File(parent, ".${target.name}.part")
        temp.delete()
        val crc = CRC32()
        var written = 0L
        try {
            FileOutputStream(temp).use { out ->
                val input = if (entry.compressedSize > 0) source.open(dataStart, entry.compressedSize) else ByteArray(0).inputStream()
                input.use { raw ->
                    val inBuf = ByteArray(BUFFER)
                    val outBuf = ByteArray(BUFFER)
                    val inflater = if (entry.method == DEFLATED) Inflater(true) else null
                    try {
                        while (true) {
                            control.throwIfStopped()
                            val n = raw.read(inBuf)
                            if (n < 0) break
                            if (n == 0) continue
                            onBytes(n.toLong())
                            if (inflater == null) {
                                out.write(inBuf, 0, n)
                                crc.update(inBuf, 0, n)
                                written += n
                            } else {
                                inflater.setInput(inBuf, 0, n)
                                while (true) {
                                    val k = try {
                                        inflater.inflate(outBuf)
                                    } catch (e: DataFormatException) {
                                        throw ZipFormatException("${entry.name}: corrupt deflate data (${e.message})")
                                    }
                                    if (k > 0) {
                                        out.write(outBuf, 0, k)
                                        crc.update(outBuf, 0, k)
                                        written += k
                                        if (written > entry.uncompressedSize) throw ZipFormatException("${entry.name} is larger than listed")
                                    }
                                    if (k == 0 && (inflater.needsInput() || inflater.finished())) break
                                }
                            }
                        }
                        if (inflater != null && !inflater.finished()) {
                            // A final empty input lets a stream ending exactly on a block boundary finish.
                            while (!inflater.finished()) {
                                val k = try { inflater.inflate(outBuf) } catch (e: DataFormatException) { throw ZipFormatException("${entry.name}: ${e.message}") }
                                if (k == 0) break
                                out.write(outBuf, 0, k)
                                crc.update(outBuf, 0, k)
                                written += k
                            }
                            if (!inflater.finished()) throw ZipFormatException("${entry.name}: deflate data ended early")
                        }
                    } finally {
                        inflater?.end()
                    }
                }
                out.fd.sync()
            }
            if (written != entry.uncompressedSize) {
                throw ZipFormatException("${entry.name}: size mismatch (expected ${entry.uncompressedSize} bytes, got $written)")
            }
            if (crc.value != entry.crc32) {
                throw ZipFormatException(
                    "${entry.name}: CRC-32 mismatch (expected ${"%08x".format(entry.crc32)}, got ${"%08x".format(crc.value)})",
                )
            }
            try {
                Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            temp.delete()
        }
    }

    private fun readFully(offset: Long, length: Long): ByteArray {
        require(length <= Int.MAX_VALUE) { "Range too large" }
        if (length == 0L) return ByteArray(0)
        val out = ByteArray(length.toInt())
        source.open(offset, length).use { input ->
            var done = 0
            while (done < out.size) {
                val n = input.read(out, done, out.size - done)
                if (n < 0) throw EOFException("Short read at $offset")
                done += n
            }
        }
        return out
    }

    /** Runs [block], turning the shared parser's [ZipStructureException] into a [ZipFormatException]. */
    private inline fun <T> zipChecked(block: () -> T): T = try {
        block()
    } catch (e: ZipStructureException) {
        throw ZipFormatException(e.message ?: "Corrupt zip")
    }

    companion object {
        const val STORED = ZipStructure.STORED
        const val DEFLATED = ZipStructure.DEFLATED
        private const val LOC_SIZE = ZipStructure.LOC_SIZE
        private const val BUFFER = 64 * 1024
    }
}
