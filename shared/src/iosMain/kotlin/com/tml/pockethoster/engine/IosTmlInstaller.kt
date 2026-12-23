@file:OptIn(ExperimentalForeignApi::class)

package com.tml.pockethoster.engine

import com.tml.pockethoster.install.ZipCentralEntry
import com.tml.pockethoster.install.ZipStructure
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import platform.Foundation.NSError
import platform.Foundation.NSFileManager
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSURL
import platform.Foundation.NSURLResponse
import platform.Foundation.NSURLSession
import platform.Foundation.downloadTaskWithURL
import platform.darwin.DISPATCH_TIME_FOREVER
import platform.darwin.dispatch_semaphore_create
import platform.darwin.dispatch_semaphore_signal
import platform.darwin.dispatch_semaphore_wait
import platform.posix.SEEK_SET
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fread
import platform.posix.fseeko

/**
 * Puts the official tModLoader release (github.com/tModLoader/tModLoader, its `tModLoader.zip`) in
 * `Documents/tML Pocket Hoster/tModLoader/`, where the Files app shows it. Nothing of tModLoader or
 * Terraria ships in the app: the user starts the download, or drops a `tModLoader.zip` they got
 * themselves into `Documents/tML Pocket Hoster/` (Files app) and it is unpacked from there instead.
 * An unpacked release copied into the tModLoader folder by hand works too.
 *
 * Blocking: call off the main thread. Client-only parts (native FNA/SDL/Steam libraries for desktop
 * systems, Windows launchers) are skipped; a dedicated server on iOS never loads them.
 */
class IosTmlInstaller(private val paths: DarwinPaths) {
    class InstallException(message: String) : Exception(message)

    private val zipHelper = IosTerrariaPackageInstaller(paths)

    fun isInstalled(): Boolean = DarwinFs.exists(paths.tmlDll)

    /** A tModLoader.zip the user put next to the servers folder (Files app), if any. */
    fun importedZip(): String? = paths.tmlImportZip.takeIf { DarwinFs.exists(it) }

    /** Installs; returns a one-line summary. Throws [InstallException] with a readable reason. */
    fun install(onProgress: (InstallProgress) -> Unit): String {
        val local = importedZip()
        val zip = local ?: download(onProgress)
        try {
            val count = unpack(zip, onProgress)
            return if (local != null) "Unpacked $count files from the tModLoader.zip you added" else "Downloaded the official tModLoader release from GitHub and unpacked $count files"
        } finally {
            if (local == null) NSFileManager.defaultManager.removeItemAtPath(zip, null)
        }
    }

    private fun download(onProgress: (InstallProgress) -> Unit): String {
        val url = NSURL.URLWithString(RELEASE_URL) ?: throw InstallException("Bad URL")
        val target = "${paths.dataDir}/tModLoader-download.zip"
        DarwinFs.mkdirs(paths.dataDir)
        NSFileManager.defaultManager.removeItemAtPath(target, null)
        onProgress(InstallProgress(0, 0, null))
        val done = dispatch_semaphore_create(0)
        var failure: String? = null
        NSURLSession.sharedSession.downloadTaskWithURL(url) { location: NSURL?, response: NSURLResponse?, error: NSError? ->
            val status = (response as? NSHTTPURLResponse)?.statusCode?.toInt() ?: 0
            val path = location?.path
            failure = when {
                error != null -> error.localizedDescription
                status != 200 -> "GitHub answered HTTP $status"
                path == null -> "No file was downloaded"
                !NSFileManager.defaultManager.moveItemAtPath(path, target, null) -> "Could not keep the downloaded file"
                else -> null
            }
            dispatch_semaphore_signal(done)
        }.resume()
        dispatch_semaphore_wait(done, DISPATCH_TIME_FOREVER)
        failure?.let { throw InstallException("Downloading tModLoader failed: $it") }
        return target
    }

    private fun unpack(zipPath: String, onProgress: (InstallProgress) -> Unit): Int {
        val size = DarwinFs.size(zipPath) ?: throw InstallException("Cannot read the zip")
        val file = fopen(zipPath, "rb") ?: throw InstallException("Cannot open the zip")
        try {
            val read: (Long, Long) -> ByteArray = { offset, length ->
                if (length > Int.MAX_VALUE) throw InstallException("Entry too large")
                val out = ByteArray(length.toInt())
                if (length > 0) {
                    if (fseeko(file, offset, SEEK_SET) != 0) throw InstallException("Seek failed")
                    val n = out.usePinned { fread(it.addressOf(0), 1u, length.convert(), file) }
                    if (n.toLong() != length) throw InstallException("Short read in the zip")
                }
                out
            }
            val tailLength = ZipStructure.tailLength(size)
            val location = ZipStructure.locateDirectory(read(size - tailLength, tailLength), size)
            val entries = ZipStructure.parseDirectory(read(location.offset, location.size), location.count)
            // A release zip has tModLoader.dll at its root or inside one folder.
            val dllEntry = entries.firstOrNull { it.name.substringAfterLast('/') == "tModLoader.dll" && it.name.count { c -> c == '/' } <= 1 }
                ?: throw InstallException("This zip has no tModLoader.dll; use the official tModLoader.zip release")
            val prefix = dllEntry.name.removeSuffix("tModLoader.dll")
            val wanted = entries.filter { e -> !e.name.endsWith("/") && e.name.startsWith(prefix) && keep(e.name.removePrefix(prefix)) }
            val staging = "${paths.serversRoot}/.tModLoader-unpacking"
            NSFileManager.defaultManager.removeItemAtPath(staging, null)
            val total = wanted.sumOf { it.compressedSize }
            var done = 0L
            var written = 0
            for (entry in wanted) {
                val rel = entry.name.removePrefix(prefix)
                if (rel.split('/').any { it == ".." || it.isEmpty() }) continue
                val bytes = extract(entry, size, read)
                val out = "$staging/$rel"
                if (rel.contains('/')) DarwinFs.mkdirs(out.substringBeforeLast('/')) else DarwinFs.mkdirs(staging)
                if (!DarwinFs.write(out, bytes)) throw InstallException("Could not write $rel")
                written++
                done += entry.compressedSize
                onProgress(InstallProgress(done, total, null))
            }
            NSFileManager.defaultManager.removeItemAtPath(paths.tmlDir, null)
            if (!NSFileManager.defaultManager.moveItemAtPath(staging, paths.tmlDir, null)) throw InstallException("Could not move tModLoader into place")
            return written
        } finally {
            fclose(file)
        }
    }

    private fun extract(entry: ZipCentralEntry, fileSize: Long, read: (Long, Long) -> ByteArray): ByteArray {
        ZipStructure.checkExtractable(entry)
        val header = read(entry.localHeaderOffset, ZipStructure.LOC_SIZE.toLong())
        val start = ZipStructure.dataStart(entry, header, fileSize)
        val packed = read(start, entry.compressedSize)
        val data = try {
            if (entry.method == ZipStructure.STORED) packed else zipHelper.inflateRaw(entry.name, packed, entry.uncompressedSize)
        } catch (e: IosTerrariaPackageInstaller.InstallException) {
            throw InstallException(e.message ?: "Corrupt zip")
        }
        if (data.size.toLong() != entry.uncompressedSize) throw InstallException("${entry.name}: size mismatch")
        if (zipHelper.crc32Of(data) != entry.crc32) throw InstallException("${entry.name}: CRC-32 mismatch")
        return data
    }

    companion object {
        /** The official release asset (GitHub's latest-release redirect). */
        const val RELEASE_URL = "https://github.com/tModLoader/tModLoader/releases/latest/download/tModLoader.zip"

        /** Client-only files a dedicated server on iOS never loads. */
        internal fun keep(relative: String): Boolean {
            val lower = relative.lowercase()
            return !(lower.startsWith("libraries/native/") || lower.contains("/runtimes/win") || lower.endsWith(".pdb") ||
                lower.endsWith(".exe") || lower.endsWith(".bat") || lower.startsWith("dedicatedserverutils/"))
        }
    }
}
