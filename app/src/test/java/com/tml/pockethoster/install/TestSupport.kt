package com.tml.pockethoster.install

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.BufferedInputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream

/**
 * A minimal local HTTP/1.1 server for installer tests (plain sockets, since Android unit tests
 * compile against android.jar, which has no com.sun.net.httpserver). Serves byte payloads with
 * optional Range support, can drop the connection part-way through, follows /redirect/<path>,
 * and records the Range header of each request.
 */
class TestServer : AutoCloseable {
    class Resource(
        @Volatile var bytes: ByteArray,
        @Volatile var supportsRange: Boolean = true,
        /** Close the connection after this many body bytes on the next [cutTimes] requests. */
        @Volatile var cutAfter: Long? = null,
        @Volatile var cutTimes: Int = 0,
        @Volatile var status: Int = 200,
        @Volatile var etag: String? = "\"v1\"",
    )

    private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    private val resources = HashMap<String, Resource>()
    private val pool = Executors.newCachedThreadPool { r -> Thread(r, "test-http").apply { isDaemon = true } }
    val rangeHeaders = CopyOnWriteArrayList<String?>()
    val requestCount = AtomicInteger()

    init {
        pool.execute {
            while (!socket.isClosed) {
                val client = try {
                    socket.accept()
                } catch (_: IOException) {
                    break
                }
                pool.execute { runCatching { client.use { handle(it) } } }
            }
        }
    }

    private fun handle(client: Socket) {
        val input = BufferedInputStream(client.getInputStream())
        val requestLine = readLine(input) ?: return
        val headers = HashMap<String, String>()
        while (true) {
            val line = readLine(input) ?: return
            if (line.isEmpty()) break
            val i = line.indexOf(':')
            if (i > 0) headers[line.substring(0, i).trim().lowercase()] = line.substring(i + 1).trim()
        }
        requestCount.incrementAndGet()
        val (method, path) = requestLine.split(' ').let { it[0] to it[1] }
        val out = client.getOutputStream()
        fun respond(status: Int, extra: Map<String, String>, length: Long?) {
            val sb = StringBuilder("HTTP/1.1 $status X\r\nConnection: close\r\n")
            extra.forEach { (k, v) -> sb.append("$k: $v\r\n") }
            if (length != null) sb.append("Content-Length: $length\r\n")
            sb.append("\r\n")
            out.write(sb.toString().toByteArray())
        }
        if (path.startsWith("/redirect/")) {
            respond(302, mapOf("Location" to path.removePrefix("/redirect")), 0)
            out.flush()
            return
        }
        val res = synchronized(resources) { resources[path] }
        if (res == null || res.status != 200) {
            respond(res?.status ?: 404, emptyMap(), 0)
            out.flush()
            return
        }
        val range = headers["range"]
        rangeHeaders += range
        val bytes = res.bytes
        val extra = LinkedHashMap<String, String>()
        res.etag?.let { extra["ETag"] = it }
        var start = 0L
        var endExclusive = bytes.size.toLong()
        var status = 200
        if (res.supportsRange) {
            extra["Accept-Ranges"] = "bytes"
            // "bytes=a-" (resume) and "bytes=a-b" (ranged zip reads).
            val m = range?.let { Regex("bytes=(\\d+)-(\\d*)").matchEntire(it) }
            if (m != null) {
                start = m.groupValues[1].toLong()
                if (start >= bytes.size) {
                    extra["Content-Range"] = "bytes */${bytes.size}"
                    respond(416, extra, 0)
                    out.flush()
                    return
                }
                status = 206
                endExclusive = m.groupValues[2].toLongOrNull()?.let { minOf(it + 1, bytes.size.toLong()) } ?: bytes.size.toLong()
                extra["Content-Range"] = "bytes $start-${endExclusive - 1}/${bytes.size}"
            }
        }
        val length = endExclusive - start
        respond(status, extra, length)
        if (method == "HEAD") {
            out.flush()
            return
        }
        val cut = synchronized(res) {
            if (res.cutTimes > 0) {
                res.cutTimes--
                res.cutAfter
            } else {
                null
            }
        }
        val end = if (cut != null) minOf(endExclusive, start + cut) else endExclusive
        out.write(bytes, start.toInt(), (end - start).toInt())
        out.flush()
    }

    private fun readLine(input: BufferedInputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val c = input.read()
            if (c < 0) return if (sb.isEmpty()) null else sb.toString()
            if (c == '\n'.code) return sb.toString().trimEnd('\r')
            sb.append(c.toChar())
        }
    }

    fun put(path: String, resource: Resource): String {
        synchronized(resources) { resources[path] = resource }
        return url(path)
    }

    fun put(path: String, bytes: ByteArray): String = put(path, Resource(bytes))

    fun url(path: String) = "http://127.0.0.1:${socket.localPort}$path"

    override fun close() {
        socket.close()
        pool.shutdownNow()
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
