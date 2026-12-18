package com.tml.pockethoster.install

import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream

/**
 * A local HTTP server for installer tests: serves byte payloads with optional Range support,
 * can drop the connection part-way through, and records the Range header of each request.
 */
class TestServer : AutoCloseable {
    class Resource(
        @Volatile var bytes: ByteArray,
        @Volatile var supportsRange: Boolean = true,
        /** Close the connection after this many body bytes on the next N requests. */
        @Volatile var cutAfter: Long? = null,
        @Volatile var cutTimes: Int = 0,
        @Volatile var status: Int = 200,
        @Volatile var etag: String? = "\"v1\"",
    )

    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val resources = HashMap<String, Resource>()
    val rangeHeaders = CopyOnWriteArrayList<String?>()
    val requestCount = AtomicInteger()

    init {
        server.createContext("/") { exchange ->
            requestCount.incrementAndGet()
            val path = exchange.requestURI.path
            if (path.startsWith("/redirect/")) {
                exchange.responseHeaders.add("Location", path.removePrefix("/redirect"))
                exchange.sendResponseHeaders(302, -1)
                exchange.close()
                return@createContext
            }
            val res = synchronized(resources) { resources[path] }
            if (res == null || res.status != 200) {
                exchange.sendResponseHeaders(res?.status ?: 404, -1)
                exchange.close()
                return@createContext
            }
            val range = exchange.requestHeaders.getFirst("Range")
            rangeHeaders += range
            val bytes = res.bytes
            res.etag?.let { exchange.responseHeaders.add("ETag", it) }
            var start = 0L
            var status = 200
            if (res.supportsRange) {
                exchange.responseHeaders.add("Accept-Ranges", "bytes")
                val m = range?.let { Regex("bytes=(\\d+)-").matchEntire(it) }
                if (m != null) {
                    start = m.groupValues[1].toLong()
                    if (start >= bytes.size) {
                        exchange.responseHeaders.add("Content-Range", "bytes */${bytes.size}")
                        exchange.sendResponseHeaders(416, -1)
                        exchange.close()
                        return@createContext
                    }
                    status = 206
                    exchange.responseHeaders.add("Content-Range", "bytes $start-${bytes.size - 1}/${bytes.size}")
                }
            }
            val length = bytes.size - start
            if (exchange.requestMethod == "HEAD") {
                exchange.responseHeaders.add("Content-Length", length.toString())
                exchange.sendResponseHeaders(status, -1)
                exchange.close()
                return@createContext
            }
            exchange.sendResponseHeaders(status, length)
            val cut = if (res.cutTimes > 0) res.cutAfter else null
            if (cut != null) res.cutTimes--
            exchange.responseBody.use { out ->
                val end = if (cut != null) minOf(bytes.size.toLong(), start + cut) else bytes.size.toLong()
                out.write(bytes, start.toInt(), (end - start).toInt())
                out.flush()
            }
            exchange.close()
        }
        server.start()
    }

    fun put(path: String, resource: Resource): String {
        synchronized(resources) { resources[path] = resource }
        return url(path)
    }

    fun put(path: String, bytes: ByteArray): String = put(path, Resource(bytes))

    fun url(path: String) = "http://127.0.0.1:${server.address.port}$path"

    override fun close() {
        server.stop(0)
    }
}

object Fixtures {
    fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    fun sha512(bytes: ByteArray): String = MessageDigest.getInstance("SHA-512").digest(bytes).joinToString("") { "%02x".format(it) }

    sealed class TarItem(val name: String) {
        class Dir(name: String, val mode: Int = 0b111_101_101) : TarItem(name)
        class FileItem(name: String, val content: ByteArray, val mode: Int = 0b110_100_100) : TarItem(name)
        class Symlink(name: String, val target: String) : TarItem(name)
        class Hardlink(name: String, val target: String) : TarItem(name)
        class CharDevice(name: String) : TarItem(name)
    }

    fun tarGz(vararg items: TarItem): ByteArray {
        val bytes = ByteArrayOutputStream()
        TarArchiveOutputStream(GzipCompressorOutputStream(bytes)).use { tar ->
            tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
            items.forEach { item ->
                when (item) {
                    is TarItem.Dir -> tar.putArchiveEntry(TarArchiveEntry(item.name, TarArchiveEntry.LF_DIR).apply { mode = item.mode or 0x4000 })
                    is TarItem.FileItem -> tar.putArchiveEntry(TarArchiveEntry(item.name).apply { size = item.content.size.toLong(); mode = item.mode or 0x8000 })
                    is TarItem.Symlink -> tar.putArchiveEntry(TarArchiveEntry(item.name, TarArchiveEntry.LF_SYMLINK).apply { linkName = item.target })
                    is TarItem.Hardlink -> tar.putArchiveEntry(TarArchiveEntry(item.name, TarArchiveEntry.LF_LINK).apply { linkName = item.target })
                    is TarItem.CharDevice -> tar.putArchiveEntry(TarArchiveEntry(item.name, TarArchiveEntry.LF_CHR))
                }
                if (item is TarItem.FileItem) tar.write(item.content)
                tar.closeArchiveEntry()
            }
        }
        return bytes.toByteArray()
    }

    fun zip(vararg entries: Pair<String, ByteArray?>, modes: Map<String, Int> = emptyMap()): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZipArchiveOutputStream(bytes).use { zip ->
            entries.forEach { (name, content) ->
                val entry = ZipArchiveEntry(name)
                modes[name]?.let { entry.unixMode = it }
                zip.putArchiveEntry(entry)
                content?.let { zip.write(it) }
                zip.closeArchiveEntry()
            }
        }
        return bytes.toByteArray()
    }

    fun artifact(
        component: ComponentId,
        version: String,
        url: String,
        bytes: ByteArray,
        format: ArchiveFormat = ArchiveFormat.TAR_GZ,
        checksum: Checksum? = Checksum(ChecksumAlgorithm.SHA256, sha256(bytes)),
        size: Long? = bytes.size.toLong(),
    ) = RemoteArtifact(
        component = component,
        version = version,
        architecture = if (component == ComponentId.TMODLOADER_SERVER) "any (.NET)" else "arm64",
        url = url,
        sizeBytes = size,
        checksum = checksum,
        format = format,
        sourceName = "test",
        sourcePage = url,
        channel = if (component == ComponentId.DOTNET_RUNTIME) version.split('.').take(2).joinToString(".") else null,
    )

    fun rootfs(marker: String = "13.8") = tarGz(
        TarItem.Dir("./"),
        TarItem.Dir("./etc/"),
        TarItem.FileItem("./etc/debian_version", "$marker\n".toByteArray()),
        TarItem.Dir("./usr/"),
        TarItem.Dir("./usr/bin/"),
        TarItem.FileItem("./usr/bin/tool", "#!/bin/sh\necho hi\n".toByteArray(), 0b111_101_101),
        TarItem.Symlink("./bin", "usr/bin"),
        TarItem.Hardlink("./usr/bin/tool-link", "./usr/bin/tool"),
    )
}

fun File.write(text: String): File = apply {
    parentFile?.mkdirs()
    writeText(text)
}

val ARM64_DEVICE = DeviceInfo(listOf("arm64-v8a", "armeabi-v7a"), 64L * 1024 * 1024 * 1024)
