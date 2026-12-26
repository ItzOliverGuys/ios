package com.tml.pockethoster.desktop.sync

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

data class PackedWorldBundle(
    val zipFile: File,
    val sha256: String,
    val sizeBytes: Long,
    val entryCount: Int,
)

/**
 * Packs and extracts cloud-synced world state (`Worlds/<name>.wld`, `.twld`, and `ModConfigs/`)
 * using standard ZIP compression with strict zip-slip and file-extension guards.
 */
object WorldSyncPacker {
    private const val MAX_EXTRACT_BYTES = 512L * 1024L * 1024L

    /**
     * Resolves the `.wld` file to sync for a server. Prefers `<worldFileName>.wld`, then a
     * case-insensitive match, then falls back to the most recently modified non-empty `.wld`
     * in [worldsDir] so imported worlds still upload cleanly.
     */
    fun resolveWorldFile(worldsDir: File, worldFileName: String): File? {
        if (!worldsDir.isDirectory) return null
        val exact = File(worldsDir, "$worldFileName.wld")
        if (exact.isFile && exact.length() > 0L) return exact

        val wldFiles = worldsDir.listFiles()
            ?.filter { it.isFile && it.length() > 0L && it.name.lowercase(Locale.US).endsWith(".wld") }
            .orEmpty()
        if (wldFiles.isEmpty()) return null

        val targetLower = "$worldFileName.wld".lowercase(Locale.US)
        return wldFiles.firstOrNull { it.name.lowercase(Locale.US) == targetLower }
            ?: wldFiles.maxByOrNull { it.lastModified() }
    }

    fun packWorldBundle(
        worldsDir: File,
        modConfigsDir: File?,
        worldFileName: String,
        outputZip: File,
    ): PackedWorldBundle? {
        val wld = resolveWorldFile(worldsDir, worldFileName) ?: return null
        val baseName = wld.name.removeSuffix(".wld")
        val twld = File(worldsDir, "$baseName.twld").takeIf { it.isFile && it.length() > 0L }

        val entries = mutableListOf<Pair<String, File>>()
        entries += "Worlds/${wld.name}" to wld
        if (twld != null) {
            entries += "Worlds/${twld.name}" to twld
        }
        if (modConfigsDir != null && modConfigsDir.isDirectory) {
            modConfigsDir.listFiles()
                ?.filter { it.isFile && it.length() > 0L && it.extension.lowercase(Locale.US) in ALLOWED_CONFIG_EXTS }
                ?.sortedBy { it.name.lowercase(Locale.US) }
                ?.forEach { cfg ->
                    entries += "ModConfigs/${cfg.name}" to cfg
                }
        }

        outputZip.parentFile?.mkdirs()
        val tmpZip = File(outputZip.parentFile, "${outputZip.name}.tmp")
        try {
            ZipOutputStream(FileOutputStream(tmpZip).buffered()).use { zos ->
                // Sort and zero timestamps so identical world contents produce identical SHA-256 hashes.
                entries.sortedBy { it.first }.forEach { (entryName, file) ->
                    val entry = ZipEntry(entryName).apply { time = 0L }
                    zos.putNextEntry(entry)
                    file.inputStream().buffered().use { input ->
                        input.copyTo(zos, bufferSize = 64 * 1024)
                    }
                    zos.closeEntry()
                }
            }
            if (!tmpZip.renameTo(outputZip)) {
                tmpZip.copyTo(outputZip, overwrite = true)
                tmpZip.delete()
            }
        } catch (err: Exception) {
            tmpZip.delete()
            throw err
        }

        return PackedWorldBundle(
            zipFile = outputZip,
            sha256 = sha256File(outputZip),
            sizeBytes = outputZip.length(),
            entryCount = entries.size,
        )
    }

    /**
     * Safely extracts a downloaded world bundle into [worldsDir] and [modConfigsDir].
     * Maps any `.wld`/`.twld` entry to [targetWorldFileName] if provided so groupmates whose local
     * server profile has the same or different configured world name load the synced world seamlessly.
     */
    fun extractWorldBundle(
        zipFile: File,
        worldsDir: File,
        modConfigsDir: File?,
        targetWorldFileName: String? = null,
    ): List<String> {
        if (!zipFile.isFile) throw IOException("Bundle archive not found")
        worldsDir.mkdirs()
        modConfigsDir?.mkdirs()

        val canonicalWorlds = worldsDir.canonicalFile
        val canonicalConfigs = modConfigsDir?.canonicalFile
        val extracted = mutableListOf<String>()
        var totalBytes = 0L

        ZipFile(zipFile).use { zf ->
            val buf = ByteArray(64 * 1024)
            val entries = zf.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (entry.isDirectory) continue
                val normalized = entry.name.replace('\\', '/').trimStart('/')
                if (normalized.contains('\u0000') || normalized.split('/').any { it.isEmpty() || it == "." || it == ".." }) {
                    throw IOException("Blocked unsafe path in sync bundle: ${entry.name}")
                }
                val parts = normalized.split('/')
                val targetFile: File = when {
                    parts.size == 2 && parts[0] == "Worlds" -> {
                        val fileName = parts[1]
                        val lower = fileName.lowercase(Locale.US)
                        val ext = when {
                            lower.endsWith(".wld") -> ".wld"
                            lower.endsWith(".twld") -> ".twld"
                            else -> throw IOException("Unexpected world entry: $normalized")
                        }
                        val destName = targetWorldFileName?.takeIf { it.isNotBlank() }?.let { "$it$ext" } ?: fileName
                        File(canonicalWorlds, destName).canonicalFile.also {
                            if (it.parentFile != canonicalWorlds) {
                                throw IOException("Blocked path escaping Worlds/: $normalized")
                            }
                        }
                    }
                    parts.size == 2 && parts[0] == "ModConfigs" && canonicalConfigs != null -> {
                        val fileName = parts[1]
                        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
                        if (ext !in ALLOWED_CONFIG_EXTS) {
                            continue
                        }
                        File(canonicalConfigs, fileName).canonicalFile.also {
                            if (it.parentFile != canonicalConfigs) {
                                throw IOException("Blocked path escaping ModConfigs/: $normalized")
                            }
                        }
                    }
                    else -> continue
                }

                val tmp = File(targetFile.parentFile, ".${targetFile.name}.sync.tmp")
                try {
                    zf.getInputStream(entry).use { input ->
                        FileOutputStream(tmp).use { out ->
                            while (true) {
                                val read = input.read(buf)
                                if (read < 0) break
                                totalBytes += read.toLong()
                                if (totalBytes > MAX_EXTRACT_BYTES) {
                                    throw IOException("Sync bundle exceeds maximum extract size")
                                }
                                out.write(buf, 0, read)
                            }
                        }
                    }
                    if (!tmp.renameTo(targetFile)) {
                        tmp.copyTo(targetFile, overwrite = true)
                        tmp.delete()
                    }
                    extracted.add(normalized)
                } catch (err: Exception) {
                    tmp.delete()
                    throw err
                }
            }
        }
        if (extracted.none { it.startsWith("Worlds/") && it.lowercase(Locale.US).endsWith(".wld") }) {
            throw IOException("Sync bundle did not contain a .wld world file")
        }
        return extracted
    }

    fun sha256File(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        FileInputStream(file).use { input ->
            while (true) {
                val r = input.read(buf)
                if (r < 0) break
                digest.update(buf, 0, r)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private val ALLOWED_CONFIG_EXTS = setOf("json", "txt", "cfg", "toml", "ini")
}
