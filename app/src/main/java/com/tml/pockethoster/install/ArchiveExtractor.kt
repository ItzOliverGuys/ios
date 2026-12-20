package com.tml.pockethoster.install

import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Paths
import java.nio.file.attribute.PosixFilePermission
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.zip.ZipFile
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream

class UnsafeArchiveException(message: String) : IOException(message)

/**
 * File-system calls that differ between Android (android.system.Os) and the JVM used by unit
 * tests. Implementations must never follow a link when creating one.
 */
interface FileSystemOps {
    fun symlink(target: String, link: File)
    fun hardlink(existing: File, link: File)
    fun chmod(file: File, mode: Int)

    /** Permission bits (0..0777) of a file, not following links. */
    fun modeOf(file: File): Int
}

/** java.nio implementation, used by JVM tests. */
object JvmFileSystemOps : FileSystemOps {
    override fun symlink(target: String, link: File) {
        Files.createSymbolicLink(link.toPath(), Paths.get(target))
    }

    override fun hardlink(existing: File, link: File) {
        Files.createLink(link.toPath(), existing.toPath())
    }

    override fun chmod(file: File, mode: Int) {
        val perms = mutableSetOf<PosixFilePermission>()
        val all = listOf(
            0b100_000_000 to PosixFilePermission.OWNER_READ, 0b010_000_000 to PosixFilePermission.OWNER_WRITE,
            0b001_000_000 to PosixFilePermission.OWNER_EXECUTE, 0b000_100_000 to PosixFilePermission.GROUP_READ,
            0b000_010_000 to PosixFilePermission.GROUP_WRITE, 0b000_001_000 to PosixFilePermission.GROUP_EXECUTE,
            0b000_000_100 to PosixFilePermission.OTHERS_READ, 0b000_000_010 to PosixFilePermission.OTHERS_WRITE,
            0b000_000_001 to PosixFilePermission.OTHERS_EXECUTE,
        )
        all.forEach { (bit, perm) -> if (mode and bit != 0) perms += perm }
        Files.setPosixFilePermissions(file.toPath(), perms)
    }

    override fun modeOf(file: File): Int =
        (Files.getAttribute(file.toPath(), "unix:mode", LinkOption.NOFOLLOW_LINKS) as Int) and 0x1FF
}

data class ExtractionResult(
    val files: Int,
    val directories: Int,
    val symlinks: Int,
    val hardlinks: Int,
    /** Hard links the storage refused (Android 9+ app storage usually does), stored as copies. */
    val hardlinksCopied: Int,
    /** Device nodes and FIFOs: an app cannot create them, so they are counted and skipped. */
    val skippedSpecial: Int,
    val bytesWritten: Long,
)

/**
 * Extracts tar.gz and zip archives into a staging folder. Every entry name is normalised and
 * rejected if it is absolute after stripping "./", contains "..", or would be written through a
 * symbolic link created earlier in the same archive. Links are created as links (never
 * followed), hard links must point at a regular file already extracted, and permission bits
 * (including executable bits) are kept, minus setuid/setgid/sticky.
 */
class ArchiveExtractor(
    private val ops: FileSystemOps,
    private val maxTotalBytes: Long = 8L * 1024 * 1024 * 1024,
) {
    fun extract(
        archive: File,
        format: ArchiveFormat,
        destination: File,
        control: JobControl = JobControl { null },
        onProgress: (Double) -> Unit = {},
    ): ExtractionResult {
        if (!destination.isDirectory && !destination.mkdirs()) throw IOException("Could not create staging folder")
        val root = destination.canonicalFile
        return when (format) {
            ArchiveFormat.TAR_GZ -> extractTarGz(archive, root, control, onProgress)
            ArchiveFormat.ZIP -> extractZip(archive, root, control, onProgress)
            // Fetched entry by entry with range requests, never as a whole archive.
            ArchiveFormat.ZIP_ENTRIES -> throw IOException("Files from zip are not extracted from a downloaded archive")
        }
    }

    private class Counters {
        var files = 0
        var dirs = 0
        var symlinks = 0
        var hardlinks = 0
        var hardlinksCopied = 0
        var special = 0
        var bytes = 0L
        fun result() = ExtractionResult(files, dirs, symlinks, hardlinks, hardlinksCopied, special, bytes)
    }

    private fun extractTarGz(archive: File, root: File, control: JobControl, onProgress: (Double) -> Unit): ExtractionResult {
        val counters = Counters()
        val total = archive.length().coerceAtLeast(1)
        val counting = CountingInputStream(archive.inputStream().buffered(256 * 1024))
        TarArchiveInputStream(GzipCompressorInputStream(counting)).use { tar ->
            var lastReported = -1.0
            while (true) {
                val entry = tar.nextEntry ?: break
                control.throwIfStopped()
                val segments = normalize(entry.name) ?: continue
                when {
                    entry.isDirectory -> makeDirectory(root, segments, entry.mode, counters)
                    entry.isSymbolicLink -> makeSymlink(root, segments, entry.linkName, counters)
                    entry.isLink -> makeHardlink(root, segments, entry.linkName, counters)
                    entry.isCharacterDevice || entry.isBlockDevice || entry.isFIFO -> counters.special++
                    entry.isFile -> writeFile(root, segments, tar, entry.mode, counters)
                    else -> counters.special++
                }
                val fraction = counting.count.toDouble() / total
                if (fraction - lastReported >= 0.01) {
                    lastReported = fraction
                    onProgress(fraction.coerceAtMost(1.0))
                }
            }
        }
        onProgress(1.0)
        return counters.result()
    }

    private fun extractZip(archive: File, root: File, control: JobControl, onProgress: (Double) -> Unit): ExtractionResult {
        val counters = Counters()
        ZipFile.builder().setFile(archive).get().use { zip ->
            val entries = zip.entries.toList()
            entries.forEachIndexed { index, entry ->
                control.throwIfStopped()
                val segments = normalize(entry.name) ?: return@forEachIndexed
                val unixMode = entry.unixMode
                when {
                    entry.isDirectory -> makeDirectory(root, segments, if (unixMode != 0) unixMode else 0b111_101_101, counters)
                    entry.isUnixSymlink -> {
                        val target = zip.getInputStream(entry).use { it.readBytes() }.toString(Charsets.UTF_8)
                        makeSymlink(root, segments, target, counters)
                    }
                    else -> zip.getInputStream(entry).use { input ->
                        writeFile(root, segments, input, if (unixMode != 0) unixMode else 0b110_100_100, counters)
                    }
                }
                if (index % 16 == 0) onProgress(index.toDouble() / entries.size.coerceAtLeast(1))
            }
        }
        onProgress(1.0)
        return counters.result()
    }

    /** Returns the path segments, null for the archive root itself, or throws if unsafe. */
    internal fun normalize(name: String): List<String>? {
        if (name.contains('\u0000')) throw UnsafeArchiveException("Entry name contains NUL")
        var trimmed = name.replace('\\', '/')
        if (trimmed.startsWith("/")) throw UnsafeArchiveException("Absolute path in archive: $name")
        while (trimmed.startsWith("./")) trimmed = trimmed.removePrefix("./")
        val segments = trimmed.split('/').filter { it.isNotEmpty() && it != "." }
        if (segments.any { it == ".." }) throw UnsafeArchiveException("Path traversal in archive: $name")
        if (segments.isNotEmpty() && segments[0].length == 2 && segments[0][1] == ':') {
            throw UnsafeArchiveException("Drive path in archive: $name")
        }
        return segments.ifEmpty { null }
    }

    /** Resolves [segments] under [root], refusing to pass through any symbolic link. */
    private fun resolveSafely(root: File, segments: List<String>): File {
        var current = root
        segments.dropLast(1).forEach { segment ->
            current = File(current, segment)
            val path = current.toPath()
            if (Files.isSymbolicLink(path)) throw UnsafeArchiveException("Archive writes through a link: ${segments.joinToString("/")}")
            if (Files.exists(path, LinkOption.NOFOLLOW_LINKS) && !Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
                throw UnsafeArchiveException("Archive path goes through a file: ${segments.joinToString("/")}")
            }
        }
        val target = File(current, segments.last())
        val parentCanonical = target.parentFile!!.canonicalFile
        if (parentCanonical != root && !parentCanonical.path.startsWith(root.path + File.separator)) {
            throw UnsafeArchiveException("Archive entry escapes destination: ${segments.joinToString("/")}")
        }
        return target
    }

    private fun ensureParents(root: File, segments: List<String>) {
        var current = root
        segments.dropLast(1).forEach { segment ->
            current = File(current, segment)
            if (!current.isDirectory) {
                if (!current.mkdir()) throw IOException("Could not create folder ${segment}")
                ops.chmod(current, 0b111_101_101)
            }
        }
    }

    private fun removeExisting(target: File) {
        val path = target.toPath()
        if (Files.isSymbolicLink(path) || (Files.exists(path, LinkOption.NOFOLLOW_LINKS) && !target.isDirectory)) {
            Files.delete(path)
        }
    }

    private fun makeDirectory(root: File, segments: List<String>, mode: Int, counters: Counters) {
        val target = resolveSafely(root, segments)
        ensureParents(root, segments)
        removeExisting(target)
        if (!target.isDirectory && !target.mkdir()) throw IOException("Could not create folder ${segments.last()}")
        ops.chmod(target, (mode and 0x1FF) or 0b111_000_000)
        counters.dirs++
    }

    private fun makeSymlink(root: File, segments: List<String>, linkTarget: String, counters: Counters) {
        if (linkTarget.isEmpty() || linkTarget.contains('\u0000')) throw UnsafeArchiveException("Invalid link target")
        val target = resolveSafely(root, segments)
        ensureParents(root, segments)
        if (target.isDirectory && !Files.isSymbolicLink(target.toPath())) {
            throw UnsafeArchiveException("Link would replace a folder: ${segments.joinToString("/")}")
        }
        removeExisting(target)
        ops.symlink(linkTarget, target)
        counters.symlinks++
    }

    private fun makeHardlink(root: File, segments: List<String>, linkName: String, counters: Counters) {
        val sourceSegments = normalize(linkName) ?: throw UnsafeArchiveException("Hard link to archive root")
        val source = resolveSafely(root, sourceSegments)
        val sourcePath = source.toPath()
        if (Files.isSymbolicLink(sourcePath) || !Files.isRegularFile(sourcePath, LinkOption.NOFOLLOW_LINKS)) {
            throw UnsafeArchiveException("Hard link target is not an extracted file: $linkName")
        }
        val target = resolveSafely(root, segments)
        ensureParents(root, segments)
        removeExisting(target)
        try {
            ops.hardlink(source, target)
        } catch (_: Exception) {
            // SELinux refuses link() in app storage on Android 9+; a copy keeps the content and
            // permission bits identical (the two names just no longer share an inode).
            Files.copy(sourcePath, target.toPath())
            ops.chmod(target, ops.modeOf(source))
            counters.hardlinksCopied++
        }
        counters.hardlinks++
    }

    private fun writeFile(root: File, segments: List<String>, input: InputStream, mode: Int, counters: Counters) {
        val target = resolveSafely(root, segments)
        ensureParents(root, segments)
        if (target.isDirectory && !Files.isSymbolicLink(target.toPath())) {
            throw UnsafeArchiveException("File would replace a folder: ${segments.joinToString("/")}")
        }
        removeExisting(target)
        target.outputStream().use { out ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                counters.bytes += read
                if (counters.bytes > maxTotalBytes) throw UnsafeArchiveException("Archive expands beyond the size limit")
                out.write(buffer, 0, read)
            }
        }
        ops.chmod(target, (mode and 0x1FF) or 0b110_000_000)
        counters.files++
    }
}

internal class CountingInputStream(input: InputStream) : FilterInputStream(input) {
    @Volatile
    var count = 0L
        private set

    override fun read(): Int = super.read().also { if (it >= 0) count++ }

    override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) count += it }

    override fun skip(n: Long): Long = super.skip(n).also { count += it }
}
