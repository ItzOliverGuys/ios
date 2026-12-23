@file:OptIn(ExperimentalForeignApi::class)

package com.tml.pockethoster.engine

import com.tml.pockethoster.install.TerrariaServerPackageSpec
import com.tml.pockethoster.install.ZipCentralEntry
import com.tml.pockethoster.install.ZipStructure
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSMutableURLRequest
import platform.Foundation.NSURL
import platform.Foundation.NSURLSession
import platform.Foundation.dataTaskWithRequest
import platform.Foundation.setValue
import platform.darwin.DISPATCH_TIME_FOREVER
import platform.darwin.dispatch_semaphore_create
import platform.darwin.dispatch_semaphore_signal
import platform.darwin.dispatch_semaphore_wait
import platform.zlib.Z_FINISH
import platform.zlib.Z_OK
import platform.zlib.Z_STREAM_END
import platform.zlib.crc32
import platform.zlib.inflate
import platform.zlib.inflateEnd
import platform.zlib.inflateInit2_
import platform.zlib.z_stream
import platform.zlib.zlibVersion

/**
 * Downloads only the managed server files of a vanilla Terraria package from terraria.org with
 * HTTP range requests, like the Android installer: the zip's directory is read by range, then each
 * wanted entry is fetched, inflated with zlib, checked against its CRC-32 and size, and written
 * atomically. The zip parsing is the shared [ZipStructure]; only the transport and inflate are iOS.
 *
 * Blocking: call it off the main thread.
 */
class IosTerrariaPackageInstaller(private val paths: DarwinPaths) {
    class InstallException(message: String) : Exception(message)

    fun isInstalled(version: String): Boolean =
        TerrariaServerPackageSpec.REQUIRED_FILES.all { DarwinFs.exists("${paths.terrariaDir(version)}/$it") }

    /** Installs [version]; returns the file names written. Throws [InstallException] with a readable reason. */
    fun install(version: String, onProgress: (InstallProgress) -> Unit): List<String> {
        val url = TerrariaServerPackageSpec.url(version)
        try {
            val size = totalSize(url)
            val tailLength = ZipStructure.tailLength(size)
            val tail = range(url, size - tailLength, tailLength)
            val location = ZipStructure.locateDirectory(tail, size)
            val entries = ZipStructure.parseDirectory(range(url, location.offset, location.size), location.count)
            val picked = TerrariaServerPackageSpec.pick(version, entries)
            val missing = TerrariaServerPackageSpec.missingRequired(picked)
            if (missing.isNotEmpty()) throw InstallException(TerrariaServerPackageSpec.missingMessage(version, missing))

            val total = picked.values.sumOf { it.compressedSize }
            var done = 0L
            onProgress(InstallProgress(0, total))
            val dir = paths.terrariaDir(version)
            if (!DarwinFs.mkdirs(dir)) throw InstallException("Could not create the Terraria folder")
            for ((name, entry) in picked) {
                val bytes = extract(url, size, entry)
                done += entry.compressedSize
                if (!DarwinFs.write("$dir/$name", bytes)) throw InstallException("Could not write $name")
                onProgress(InstallProgress(done, total, name))
            }
            return picked.keys.toList()
        } catch (e: InstallException) {
            throw e
        } catch (e: Exception) {
            throw InstallException(e.message ?: "Download failed")
        }
    }

    private fun extract(url: String, fileSize: Long, entry: ZipCentralEntry): ByteArray {
        ZipStructure.checkExtractable(entry)
        val header = range(url, entry.localHeaderOffset, ZipStructure.LOC_SIZE.toLong())
        val start = ZipStructure.dataStart(entry, header, fileSize)
        val packed = if (entry.compressedSize > 0) range(url, start, entry.compressedSize) else ByteArray(0)
        val data = if (entry.method == ZipStructure.STORED) packed else inflateRaw(entry.name, packed, entry.uncompressedSize)
        if (data.size.toLong() != entry.uncompressedSize) {
            throw InstallException("${entry.name}: size mismatch (expected ${entry.uncompressedSize} bytes, got ${data.size})")
        }
        val crc = crc32Of(data)
        if (crc != entry.crc32) {
            throw InstallException("${entry.name}: CRC-32 mismatch (expected ${ZipStructure.crcHex(entry.crc32)}, got ${ZipStructure.crcHex(crc)})")
        }
        return data
    }

    private class Reply(val status: Int, val body: ByteArray, val contentRange: String?, val error: String?)

    private fun get(url: String, rangeHeader: String): Reply {
        val nsUrl = NSURL.URLWithString(url) ?: throw InstallException("Bad URL $url")
        val request = NSMutableURLRequest.requestWithURL(nsUrl)
        request.setValue(rangeHeader, forHTTPHeaderField = "Range")
        request.setTimeoutInterval(60.0)
        val done = dispatch_semaphore_create(0)
        var reply = Reply(0, ByteArray(0), null, "No response")
        NSURLSession.sharedSession.dataTaskWithRequest(request) { data, response, error ->
            val http = response as? NSHTTPURLResponse
            reply = Reply(
                status = http?.statusCode?.toInt() ?: 0,
                body = data?.toByteArray() ?: ByteArray(0),
                contentRange = http?.valueForHTTPHeaderField("Content-Range"),
                error = error?.localizedDescription,
            )
            dispatch_semaphore_signal(done)
        }.resume()
        dispatch_semaphore_wait(done, DISPATCH_TIME_FOREVER)
        return reply
    }

    /** Retries network errors and 5xx/408/429 a few times; terraria.org answers an occasional 502. */
    private fun getRetrying(url: String, rangeHeader: String): Reply {
        var last: Reply? = null
        repeat(MAX_ATTEMPTS) { attempt ->
            val reply = get(url, rangeHeader)
            val transient = reply.error != null || reply.status >= 500 || reply.status == 408 || reply.status == 429
            if (!transient) return reply
            last = reply
            if (attempt < MAX_ATTEMPTS - 1) platform.posix.usleep((1_500_000u * (attempt + 1).toUInt()))
        }
        val r = last!!
        throw InstallException(r.error ?: "HTTP ${r.status} from terraria.org")
    }

    private fun totalSize(url: String): Long {
        val reply = getRetrying(url, "bytes=0-0")
        if (reply.status != 206) throw InstallException("terraria.org did not answer a range request (HTTP ${reply.status})")
        return reply.contentRange?.substringAfterLast('/')?.trim()?.toLongOrNull()
            ?: throw InstallException("terraria.org sent no file size")
    }

    private fun range(url: String, offset: Long, length: Long): ByteArray {
        if (length == 0L) return ByteArray(0)
        val reply = getRetrying(url, "bytes=$offset-${offset + length - 1}")
        if (reply.status != 206) throw InstallException("terraria.org did not answer a range request (HTTP ${reply.status})")
        if (reply.body.size.toLong() != length) {
            throw InstallException("Short read from terraria.org: ${reply.body.size} of $length bytes")
        }
        return reply.body
    }

    internal fun inflateRaw(name: String, packed: ByteArray, expected: Long): ByteArray {
        if (expected > Int.MAX_VALUE) throw InstallException("$name is too large")
        val out = ByteArray(expected.toInt())
        if (expected == 0L) return out
        memScoped {
            val stream = alloc<z_stream>()
            stream.zalloc = null
            stream.zfree = null
            stream.opaque = null
            stream.next_in = null
            stream.avail_in = 0u
            val version = zlibVersion()?.toKString()
            if (inflateInit2_(stream.ptr, -15, version, sizeOf<z_stream>().toInt()) != Z_OK) {
                throw InstallException("$name: zlib could not start")
            }
            try {
                packed.usePinned { input ->
                    out.usePinned { output ->
                        stream.next_in = input.addressOf(0).reinterpret<UByteVar>()
                        stream.avail_in = packed.size.convert()
                        stream.next_out = output.addressOf(0).reinterpret<UByteVar>()
                        stream.avail_out = out.size.convert()
                        val rc = inflate(stream.ptr, Z_FINISH)
                        if (rc != Z_STREAM_END) throw InstallException("$name: corrupt deflate data (zlib $rc)")
                        if (stream.total_out.toLong() != expected) {
                            throw InstallException("$name: size mismatch (expected $expected bytes, got ${stream.total_out})")
                        }
                    }
                }
            } finally {
                inflateEnd(stream.ptr)
            }
        }
        return out
    }

    internal fun crc32Of(data: ByteArray): Long {
        if (data.isEmpty()) return 0L
        return data.usePinned { crc32(0u, it.addressOf(0).reinterpret(), data.size.convert()).toLong() }
    }

    private companion object {
        const val MAX_ATTEMPTS = 4
    }
}
