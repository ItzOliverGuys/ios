package com.tml.pockethoster.data

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.util.Properties

/** Real progress of one copy: counted from the files actually written. */
data class TmlCopyProgress(
    val filesDone: Int,
    val filesTotal: Int,
    val bytesDone: Long,
    val bytesTotal: Long,
) {
    val fraction: Float get() = if (bytesTotal > 0) (bytesDone.toDouble() / bytesTotal).toFloat().coerceIn(0f, 1f) else if (filesTotal > 0) filesDone.toFloat() / filesTotal else 0f
    val percent: Int get() = (fraction * 100).toInt()
}

/** What was copied into a server, saved in the server's profile folder (never among its files). */
data class TmlCopyMarker(
    val version: String,
    val sourcePath: String,
    val files: Int,
    val bytes: Long,
    val copiedAtMillis: Long,
    /** Top-level names in the server folder that came from tModLoader. */
    val entries: List<String>,
)

class NotEnoughSpaceException(val neededBytes: Long, val freeBytes: Long, what: String = "tModLoader") : IOException(
    "Not enough free space to copy $what into this server: needs ${mb(neededBytes)}, ${mb(freeBytes)} free",
) {
    private companion object {
        fun mb(bytes: Long) = "${bytes / (1024 * 1024)} MB"
    }
}

class CopyCancelledException : IOException("Copy cancelled")

/**
 * What one kind of server software copies into a server folder: its label, the file that must be
 * there for the copy to count, the marker and lock names in the profile folder, and the items
 * whose loss stops the server from starting.
 */
data class ServerCopySpec(
    val label: String,
    val entryFile: String,
    val markerFile: String,
    val lockFile: String,
    val coreItems: Set<String>,
    /** Extra space kept free on top of the copy's size. */
    val spaceMarginBytes: Long,
) {
    companion object {
        val TMODLOADER = ServerCopySpec(
            label = "tModLoader",
            entryFile = "tModLoader.dll",
            markerFile = "tml-copy.properties",
            lockFile = ".tml-copy.lock",
            coreItems = setOf("tModLoader.dll", "tModLoader.deps.json", "tModLoader.runtimeconfig.json", "Libraries", "Content"),
            spaceMarginBytes = 64L * 1024 * 1024,
        )

        /**
         * Vanilla Terraria: only the managed server files (TerrariaServer.exe, FNA.dll and the
         * optional configs and OpenNAT.dll) from software/terraria/<version>/.
         */
        val TERRARIA = ServerCopySpec(
            label = "the Terraria server",
            entryFile = "TerrariaServer.exe",
            markerFile = "terraria-copy.properties",
            lockFile = ".terraria-copy.lock",
            coreItems = setOf("TerrariaServer.exe", "FNA.dll"),
            spaceMarginBytes = 32L * 1024 * 1024,
        )
    }
}

/**
 * Gives each tModLoader server its own full copy of the installed tModLoader (the master
 * template in filesDir/software/tmodloader/<version>/), so the server folder looks like a
 * normal hosted server: tModLoader.dll, Libraries, Content… next to SaveData, logs and
 * serverconfig.txt, and the server launches from that copy.
 *
 * A copy:
 *  1. takes a file lock in the server's profile folder (works across the app's processes, so the
 *     UI and the server service never copy into the same server at once);
 *  2. checks free space for the template's size plus [SPACE_MARGIN_BYTES];
 *  3. copies everything into filesDir/server-copy-staging/<id>, reporting real progress;
 *  4. renames each top-level item into the server folder (same file system, so each rename is
 *     atomic), replacing a leftover item of the same name from an interrupted copy;
 *  5. writes the marker last. Without the marker the copy counts as missing and is redone.
 * The server's own items (serverconfig.txt, SaveData, logs) are never taken from the template
 * and never replaced.
 */
class TmlServerCopier(
    private val filesDir: File,
    private val freeBytes: (File) -> Long = { it.usableSpace },
    private val clock: () -> Long = System::currentTimeMillis,
    /** tModLoader by default; [ServerCopySpec.TERRARIA] copies vanilla Terraria's server files. */
    val spec: ServerCopySpec = ServerCopySpec.TMODLOADER,
) {
    fun serverDir(serverId: String): File = ServerRuntimePaths.serverDir(filesDir, serverId)

    fun markerFile(serverId: String): File =
        File(File(PrivateServerStorage.profilesDir(filesDir), requireId(serverId)), spec.markerFile)

    fun stagingDir(serverId: String): File = File(File(filesDir, STAGING_ROOT), requireId(serverId))

    fun readMarker(serverId: String): TmlCopyMarker? {
        val file = markerFile(serverId)
        if (!file.isFile) return null
        val p = runCatching { Properties().apply { file.inputStream().use { load(it) } } }.getOrNull() ?: return null
        return TmlCopyMarker(
            version = p.getProperty("version") ?: return null,
            sourcePath = p.getProperty("sourcePath").orEmpty(),
            files = p.getProperty("files")?.toIntOrNull() ?: 0,
            bytes = p.getProperty("bytes")?.toLongOrNull() ?: 0,
            copiedAtMillis = p.getProperty("copiedAt")?.toLongOrNull() ?: 0,
            entries = p.getProperty("entries").orEmpty().split('/').filter { it.isNotEmpty() },
        )
    }

    /**
     * True when the server has a finished copy: the marker, and every core item (tModLoader.dll,
     * Libraries, Content…) the copy put there still exists. A deleted core item makes the next
     * Start copy tModLoader in again.
     */
    fun isCopyPresent(serverId: String): Boolean {
        val marker = readMarker(serverId) ?: return false
        val dir = serverDir(serverId)
        if (!File(dir, spec.entryFile).isFile) return false
        return marker.entries.filter { it in spec.coreItems }.all { File(dir, it).exists() }
    }

    /** Bytes the copy needs: the template's files plus a margin. */
    fun requiredBytes(sourceDir: File): Long = scan(sourceDir).sumOf { it.size } + spec.spaceMarginBytes

    fun copy(
        serverId: String,
        version: String,
        sourceDir: File,
        isCancelled: () -> Boolean = { false },
        onProgress: (TmlCopyProgress) -> Unit = {},
    ): TmlCopyMarker {
        requireId(serverId)
        if (!File(sourceDir, spec.entryFile).isFile) throw IOException("The installed ${spec.label} $version has no ${spec.entryFile}")
        val profileDir = markerFile(serverId).parentFile!!
        if (!profileDir.isDirectory) throw IOException("Server profile is missing")
        val lockFile = File(profileDir, spec.lockFile)
        RandomAccessFile(lockFile, "rw").use { raf ->
            val lock: FileLock = try {
                raf.channel.tryLock()
            } catch (_: OverlappingFileLockException) {
                null
            } ?: throw IOException("${spec.label.replaceFirstChar { it.uppercase() }} is already being copied into this server")
            try {
                return copyLocked(serverId, version, sourceDir, isCancelled, onProgress)
            } finally {
                runCatching { lock.release() }
            }
        }
    }

    private fun copyLocked(
        serverId: String,
        version: String,
        sourceDir: File,
        isCancelled: () -> Boolean,
        onProgress: (TmlCopyProgress) -> Unit,
    ): TmlCopyMarker {
        val items = scan(sourceDir)
        val files = items.filter { it.kind == Kind.FILE }
        val totalBytes = files.sumOf { it.size }
        val serverDir = serverDir(serverId)
        if (!serverDir.isDirectory && !serverDir.mkdirs()) throw IOException("Could not create the server folder")
        val needed = totalBytes + spec.spaceMarginBytes
        val free = freeBytes(serverDir)
        if (free < needed) throw NotEnoughSpaceException(needed, free, spec.label)

        // A copy may already be in place without its marker (interrupted after the moves).
        markerFile(serverId).delete()
        val staging = stagingDir(serverId)
        deleteTree(staging)
        if (!staging.mkdirs()) throw IOException("Could not create the copy staging folder")
        try {
            var doneFiles = 0
            var doneBytes = 0L
            var lastReport = -1L
            onProgress(TmlCopyProgress(0, files.size, 0, totalBytes))
            val buffer = ByteArray(256 * 1024)
            for (item in items) {
                if (isCancelled()) throw CopyCancelledException()
                val target = File(staging, item.relative)
                when (item.kind) {
                    Kind.DIR -> if (!target.isDirectory && !target.mkdirs()) throw IOException("Could not create ${item.relative}")
                    Kind.LINK -> {
                        target.parentFile?.mkdirs()
                        Files.createSymbolicLink(target.toPath(), Files.readSymbolicLink(item.file.toPath()))
                    }
                    Kind.FILE -> {
                        target.parentFile?.mkdirs()
                        item.file.inputStream().use { input ->
                            target.outputStream().use { output ->
                                while (true) {
                                    val n = input.read(buffer)
                                    if (n < 0) break
                                    output.write(buffer, 0, n)
                                    doneBytes += n
                                    if (doneBytes - lastReport >= REPORT_EVERY_BYTES) {
                                        lastReport = doneBytes
                                        onProgress(TmlCopyProgress(doneFiles, files.size, doneBytes, totalBytes))
                                    }
                                    if (isCancelled()) throw CopyCancelledException()
                                }
                            }
                        }
                        if (item.file.canExecute()) target.setExecutable(true, false)
                        target.setLastModified(item.file.lastModified())
                        doneFiles++
                    }
                }
            }
            onProgress(TmlCopyProgress(doneFiles, files.size, doneBytes, totalBytes))

            val entries = staging.listFiles()?.map { it.name }?.sorted().orEmpty()
            for (name in entries) {
                val from = File(staging, name)
                val to = File(serverDir, name)
                if (Files.exists(to.toPath(), LinkOption.NOFOLLOW_LINKS) && !deleteTree(to)) {
                    throw IOException("Could not replace $name in the server folder")
                }
                try {
                    Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE)
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(from.toPath(), to.toPath())
                }
            }
            val marker = TmlCopyMarker(version, sourceDir.absolutePath, doneFiles, doneBytes, clock(), entries)
            writeMarker(serverId, marker)
            return marker
        } finally {
            deleteTree(staging)
        }
    }

    private fun writeMarker(serverId: String, marker: TmlCopyMarker) {
        val file = markerFile(serverId)
        val p = Properties().apply {
            setProperty("version", marker.version)
            setProperty("sourcePath", marker.sourcePath)
            setProperty("files", marker.files.toString())
            setProperty("bytes", marker.bytes.toString())
            setProperty("copiedAt", marker.copiedAtMillis.toString())
            setProperty("entries", marker.entries.joinToString("/"))
        }
        val temp = File(file.parentFile, ".${file.name}.tmp")
        temp.outputStream().use { out ->
            p.store(out, null)
            out.fd.sync()
        }
        try {
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private enum class Kind { DIR, FILE, LINK }

    private data class Item(val relative: String, val file: File, val kind: Kind, val size: Long)

    /** Every item of the template, parents before children, minus the server's own items. */
    private fun scan(sourceDir: File): List<Item> {
        val out = mutableListOf<Item>()
        fun walk(dir: File, prefix: String) {
            dir.listFiles()?.sortedBy { it.name }?.forEach { child ->
                val relative = if (prefix.isEmpty()) child.name else "$prefix/${child.name}"
                if (prefix.isEmpty() && isServerOwned(child.name)) return@forEach
                val path = child.toPath()
                when {
                    Files.isSymbolicLink(path) -> out += Item(relative, child, Kind.LINK, 0)
                    child.isDirectory -> {
                        out += Item(relative, child, Kind.DIR, 0)
                        walk(child, relative)
                    }
                    child.isFile -> out += Item(relative, child, Kind.FILE, child.length())
                }
            }
        }
        walk(sourceDir, "")
        return out
    }

    private fun deleteTree(root: File): Boolean {
        val path = root.toPath()
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return true
        if (!Files.isSymbolicLink(path) && Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
            root.listFiles()?.forEach { deleteTree(it) }
        }
        return runCatching { Files.deleteIfExists(path) }.isSuccess && !Files.exists(path, LinkOption.NOFOLLOW_LINKS)
    }

    companion object {
        const val ENTRY_DLL = "tModLoader.dll"
        const val MARKER_FILE = "tml-copy.properties"
        const val LOCK_FILE = ".tml-copy.lock"
        const val STAGING_ROOT = "server-copy-staging"
        const val SPACE_MARGIN_BYTES = 64L * 1024 * 1024
        private const val REPORT_EVERY_BYTES = 4L * 1024 * 1024

        /** Items in a server folder that belong to the server, never to the tModLoader copy. */
        val SERVER_OWNED = setOf("serverconfig.txt", "SaveData", "logs")

        /** tModLoader items whose deletion stops the server from starting (Files warns first). */
        val CORE_ITEMS = ServerCopySpec.TMODLOADER.coreItems

        fun isServerOwned(name: String): Boolean = name in SERVER_OWNED || name.startsWith(".tml-install")

        /**
         * True for a top-level server item (server-relative [path]) a tModLoader or vanilla
         * Terraria server needs to run.
         */
        fun isCoreItem(path: List<String>): Boolean =
            path.size == 1 && (path[0] in CORE_ITEMS || path[0] in ServerCopySpec.TERRARIA.coreItems)

        /** The copier for [software]'s server files. */
        fun forSoftware(filesDir: File, software: com.tml.pockethoster.domain.ServerSoftware): TmlServerCopier =
            TmlServerCopier(
                filesDir,
                spec = if (software == com.tml.pockethoster.domain.ServerSoftware.TERRARIA) ServerCopySpec.TERRARIA else ServerCopySpec.TMODLOADER,
            )

        private fun requireId(id: String): String {
            require(SharedStorageRepository.isValidServerId(id)) { "Invalid server ID" }
            return id
        }
    }
}
