package com.tml.pockethoster.data

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.json.JSONObject

data class WorldSnapshotMeta(
    val id: String,
    val worldFileName: String,
    val reason: String,
    val createdAtMillis: Long,
    val sizeBytes: Long,
    val includesTwld: Boolean,
) {
    fun formatTimestamp(): String =
        SimpleDateFormat("MMM d · HH:mm", Locale.US).format(Date(createdAtMillis))
}

/**
 * Rolling compressed world snapshots stored outside `servers/` at:
 * `<filesDir>/world-snapshots/<serverId>/`.
 */
class WorldSnapshotStore(private val snapshotsDir: File) {
    private val indexFile: File get() = File(snapshotsDir, "snapshots.json")

    fun archiveFile(snapshotId: String): File {
        val safe = snapshotId.replace(Regex("[^A-Za-z0-9._-]"), "_")
        return File(snapshotsDir, "$safe.zip")
    }

    fun listSnapshots(): List<WorldSnapshotMeta> {
        if (!indexFile.isFile) return emptyList()
        return runCatching {
            val arr = JSONArray(indexFile.readText(Charsets.UTF_8))
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id").trim()
                    if (id.isEmpty()) continue
                    val zip = archiveFile(id)
                    if (!zip.isFile) continue
                    add(
                        WorldSnapshotMeta(
                            id = id,
                            worldFileName = obj.optString("worldFileName"),
                            reason = obj.optString("reason", "Manual"),
                            createdAtMillis = obj.optLong("createdAt", zip.lastModified()),
                            sizeBytes = zip.length(),
                            includesTwld = obj.optBoolean("includesTwld", false),
                        ),
                    )
                }
            }.sortedByDescending { it.createdAtMillis }
        }.getOrDefault(emptyList())
    }

    fun takeSnapshot(
        worldsDir: File,
        worldFileName: String,
        reason: String = "Manual",
        nowMillis: Long = System.currentTimeMillis(),
        maxSnapshots: Int = MAX_SNAPSHOTS_PER_SERVER,
    ): WorldSnapshotMeta? {
        val wld = File(worldsDir, "$worldFileName.wld")
        if (!wld.isFile || wld.length() == 0L) return null
        val twld = File(worldsDir, "$worldFileName.twld").takeIf { it.isFile && it.length() > 0L }

        snapshotsDir.mkdirs()
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(nowMillis))
        val suffix = UUID.randomUUID().toString().substring(0, 6)
        val id = "snap-$stamp-$suffix"
        val destZip = archiveFile(id)
        val tmpZip = File(snapshotsDir, "${destZip.name}.tmp")

        try {
            ZipOutputStream(FileOutputStream(tmpZip).buffered()).use { zos ->
                writeZipFileEntry(zos, wld, wld.name)
                if (twld != null) {
                    writeZipFileEntry(zos, twld, twld.name)
                }
            }
            if (!tmpZip.renameTo(destZip)) {
                tmpZip.copyTo(destZip, overwrite = true)
                tmpZip.delete()
            }
        } catch (err: Exception) {
            tmpZip.delete()
            throw err
        }

        val created = WorldSnapshotMeta(
            id = id,
            worldFileName = worldFileName,
            reason = reason,
            createdAtMillis = nowMillis,
            sizeBytes = destZip.length(),
            includesTwld = twld != null,
        )

        val kept = (listOf(created) + listSnapshots().filterNot { it.id == id })
            .take(maxSnapshots.coerceAtLeast(1))
        val keptIds = kept.map { it.id }.toSet()

        snapshotsDir.listFiles()
            ?.filter { it.isFile && it.extension == "zip" && it.nameWithoutExtension !in keptIds }
            ?.forEach { it.delete() }

        writeIndex(kept)
        return created
    }

    fun restoreSnapshot(snapshotId: String, worldsDir: File): List<String> {
        val zip = archiveFile(snapshotId)
        if (!zip.isFile) throw IOException("Snapshot archive not found ($snapshotId)")
        worldsDir.mkdirs()
        val canonicalWorlds = worldsDir.canonicalFile
        val restored = mutableListOf<String>()
        var totalBytes = 0L

        ZipFile(zip).use { zf ->
            val entries = zf.entries()
            val buf = ByteArray(64 * 1024)
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (entry.isDirectory) continue
                val name = entry.name
                if (name.contains('/') || name.contains('\\') || name.contains('\u0000') || name == "." || name == "..") {
                    throw IOException("Blocked unsafe path in snapshot: $name")
                }
                val lower = name.lowercase(Locale.US)
                if (!lower.endsWith(".wld") && !lower.endsWith(".twld")) {
                    throw IOException("Unexpected file in world snapshot: $name")
                }
                val target = File(canonicalWorlds, name).canonicalFile
                if (target.parentFile != canonicalWorlds) {
                    throw IOException("Blocked snapshot path escaping Worlds/: $name")
                }
                val tmp = File(canonicalWorlds, ".$name.restore.tmp")
                try {
                    zf.getInputStream(entry).use { input ->
                        FileOutputStream(tmp).use { out ->
                            while (true) {
                                val r = input.read(buf)
                                if (r < 0) break
                                totalBytes += r.toLong()
                                if (totalBytes > MAX_RESTORE_BYTES) {
                                    throw IOException("World snapshot exceeds restore size limit")
                                }
                                out.write(buf, 0, r)
                            }
                        }
                    }
                    if (!tmp.renameTo(target)) {
                        tmp.copyTo(target, overwrite = true)
                        tmp.delete()
                    }
                    restored.add(name)
                } catch (err: Exception) {
                    tmp.delete()
                    throw err
                }
            }
        }
        if (restored.isEmpty()) {
            throw IOException("Snapshot archive contained no world files")
        }
        return restored
    }

    fun deleteSnapshot(snapshotId: String): Boolean {
        val deleted = archiveFile(snapshotId).delete()
        val remaining = listSnapshots().filterNot { it.id == snapshotId }
        writeIndex(remaining)
        return deleted
    }

    private fun writeZipFileEntry(zos: ZipOutputStream, file: File, entryName: String) {
        zos.putNextEntry(ZipEntry(entryName))
        file.inputStream().buffered().use { input ->
            input.copyTo(zos, bufferSize = 64 * 1024)
        }
        zos.closeEntry()
    }

    private fun writeIndex(items: List<WorldSnapshotMeta>) {
        snapshotsDir.mkdirs()
        val arr = JSONArray()
        items.forEach { snap ->
            arr.put(
                JSONObject()
                    .put("id", snap.id)
                    .put("worldFileName", snap.worldFileName)
                    .put("reason", snap.reason)
                    .put("createdAt", snap.createdAtMillis)
                    .put("sizeBytes", snap.sizeBytes)
                    .put("includesTwld", snap.includesTwld),
            )
        }
        val tmp = File(snapshotsDir, "${indexFile.name}.tmp")
        tmp.writeText(arr.toString(2), Charsets.UTF_8)
        if (!tmp.renameTo(indexFile)) {
            tmp.copyTo(indexFile, overwrite = true)
            tmp.delete()
        }
    }

    companion object {
        const val MAX_SNAPSHOTS_PER_SERVER = 5
        private const val MAX_RESTORE_BYTES = 512L * 1024L * 1024L
    }
}
