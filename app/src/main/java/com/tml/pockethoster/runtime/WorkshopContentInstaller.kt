package com.tml.pockethoster.runtime

import android.content.Context
import com.tml.pockethoster.data.ModRepository
import com.tml.pockethoster.data.ServerModMemoryStore
import com.tml.pockethoster.data.ServerRuntimePaths
import com.tml.pockethoster.domain.TmodMetadata
import com.tml.pockethoster.domain.TmodReader
import com.tml.pockethoster.provider.ServerDocumentsProvider
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import java.util.zip.ZipFile

data class WorkshopInstallOutcome(
    val summaryMessage: String,
    val installedModId: String? = null,
)

/**
 * Installs downloaded Steam Workshop payloads:
 * - App 1281930 (tModLoader Mods & Server Plugins) -> Shared Mod Library (`<filesDir>/mods-library/`)
 *   so every server sees the mod and can independently toggle it ON/OFF (never auto-activated).
 * - App 105600 (Terraria Worlds & Resource Packs) -> Target server's `SaveData/Worlds/` or `ResourcePacks/`.
 */
object WorkshopContentInstaller {
    fun installForServer(
        context: Context,
        filesDir: File,
        serverId: String?,
        download: WorkshopDownloadResult,
        isPlugin: Boolean,
        autoEnable: Boolean = false,
    ): WorkshopInstallOutcome {
        val payload = download.payloadFile
        if (!payload.isFile || payload.length() == 0L) {
            throw IOException("Downloaded Workshop file is empty or missing")
        }

        try {
            val outcome = when (download.appId) {
                WorkshopBridgeClient.APP_TMODLOADER -> installTmodPayload(
                    filesDir = filesDir,
                    serverId = serverId,
                    download = download,
                    isPlugin = isPlugin,
                    autoEnable = autoEnable,
                )
                WorkshopBridgeClient.APP_TERRARIA -> {
                    val targetId = serverId
                        ?: throw IOException("Create a server first (+) to install Workshop worlds or resource packs")
                    ServerRuntimePaths.ensureSubdirectories(filesDir, targetId)
                    installTerrariaPayload(
                        filesDir = filesDir,
                        serverId = targetId,
                        download = download,
                    )
                }
                else -> throw IOException("Unsupported Workshop AppId: ${download.appId}")
            }
            runCatching { ServerDocumentsProvider.notifyAll(context) }
            return outcome
        } finally {
            payload.parentFile?.deleteRecursively()
        }
    }

    private fun installTmodPayload(
        filesDir: File,
        serverId: String?,
        download: WorkshopDownloadResult,
        isPlugin: Boolean,
        autoEnable: Boolean,
    ): WorkshopInstallOutcome {
        val libraryDir = ServerRuntimePaths.sharedModsLibraryDir(filesDir).apply { mkdirs() }
        val serverModsDir = serverId?.let {
            ServerRuntimePaths.ensureSubdirectories(filesDir, it)
            ServerRuntimePaths.modsDir(filesDir, it)
        }
        val modRepo = ModRepository(modsDir = serverModsDir ?: libraryDir, libraryDir = libraryDir)
        val staging = File(libraryDir, ".workshop-stage-${UUID.randomUUID()}").apply { mkdirs() }

        try {
            val chosenTmod: File = if (isZipHeader(download.payloadFile)) {
                extractZip(download.payloadFile, staging)
                selectBestTmod(staging)
            } else {
                download.payloadFile
            }

            val meta: TmodMetadata = TmodReader.read(chosenTmod, verifyHash = true)
            chosenTmod.inputStream().use { stream ->
                modRepo.importModStream(stream, chosenTmod.name)
            }

            ServerModMemoryStore(libraryDir).recordWorkshopModInstalled(
                modId = meta.name,
                workshopId = download.id,
                title = meta.cleanTitle,
                version = meta.version,
                isPlugin = isPlugin,
            )

            if (autoEnable && serverId != null && meta.side.isServerRelevant) {
                modRepo.setModEnabled(meta.name, enable = true)
            }

            val kindLabel = if (isPlugin) "plugin" else "mod"
            return WorkshopInstallOutcome(
                summaryMessage = if (autoEnable && serverId != null && meta.side.isServerRelevant) {
                    "Installed & enabled $kindLabel ${meta.cleanTitle} v${meta.version}"
                } else {
                    "Added $kindLabel ${meta.cleanTitle} v${meta.version} to Shared Library"
                },
                installedModId = meta.name,
            )
        } finally {
            staging.deleteRecursively()
        }
    }

    private fun installTerrariaPayload(
        filesDir: File,
        serverId: String,
        download: WorkshopDownloadResult,
    ): WorkshopInstallOutcome {
        val modsDir = ServerRuntimePaths.modsDir(filesDir, serverId)
        val modRepo = ModRepository(modsDir)
        val worldsDir = ServerRuntimePaths.worldsDir(filesDir, serverId)
        val packsDir = ServerRuntimePaths.resourcePacksDir(filesDir, serverId)
        val staging = File(modsDir, ".workshop-terraria-${UUID.randomUUID()}").apply { mkdirs() }

        try {
            if (isZipHeader(download.payloadFile)) {
                extractZip(download.payloadFile, staging)
            } else {
                val fallbackName = download.fileName.substringAfterLast('/').ifBlank { "workshop_${download.id}.bin" }
                download.payloadFile.copyTo(File(staging, fallbackName), overwrite = true)
            }

            val wldFiles = staging.walkTopDown()
                .filter { it.isFile && it.extension.equals("wld", ignoreCase = true) }
                .toList()

            if (wldFiles.isNotEmpty()) {
                worldsDir.mkdirs()
                var copied = 0
                wldFiles.forEach { wld ->
                    val dest = File(worldsDir, wld.name)
                    wld.copyTo(dest, overwrite = true)
                    val twld = File(wld.parentFile, wld.nameWithoutExtension + ".twld")
                    if (twld.isFile) {
                        twld.copyTo(File(worldsDir, twld.name), overwrite = true)
                    }
                    copied++
                }
                modRepo.memoryStore.recordWorkshopWorldInstalled(download.id)
                return WorkshopInstallOutcome("Installed $copied Workshop world(s) to Worlds/")
            }

            val safeName = (download.title.ifBlank { "pack" })
                .replace(Regex("""[\\/:*?"<>|]"""), "_")
                .take(40)
            val packTarget = File(packsDir, "$safeName [${download.id}]").apply {
                deleteRecursively()
                mkdirs()
            }
            staging.copyRecursively(packTarget, overwrite = true)
            modRepo.memoryStore.recordWorkshopPackInstalled(download.id)
            return WorkshopInstallOutcome("Installed Resource Pack '${download.title.ifBlank { download.id }}' to ResourcePacks/")
        } finally {
            staging.deleteRecursively()
        }
    }

    private fun selectBestTmod(directory: File): File {
        val candidates = directory.walkTopDown()
            .filter { it.isFile && it.extension.equals("tmod", ignoreCase = true) }
            .mapNotNull { f -> runCatching { TmodReader.read(f) to f }.getOrNull() }
            .toList()

        if (candidates.isEmpty()) {
            throw IOException("Workshop archive does not contain any readable .tmod file")
        }

        return candidates
            .sortedWith(compareByDescending<Pair<TmodMetadata, File>> { versionTuple(it.first.loaderVersion) })
            .first().second
    }

    private fun versionTuple(ver: String): String =
        ver.split('.').joinToString(".") { part -> part.filter { it.isDigit() }.padStart(6, '0') }

    private fun isZipHeader(file: File): Boolean = runCatching {
        file.inputStream().use { input ->
            val hdr = ByteArray(4)
            input.read(hdr) == 4 && hdr[0] == 0x50.toByte() && hdr[1] == 0x4B.toByte()
        }
    }.getOrDefault(false)

    private const val MAX_ZIP_ENTRIES = 5_000
    private const val MAX_UNCOMPRESSED_BYTES = 1_536L * 1024L * 1024L

    private fun extractZip(zipFile: File, destDir: File) =
        extractZipSafely(zipFile, destDir, MAX_ZIP_ENTRIES, MAX_UNCOMPRESSED_BYTES)

    internal fun extractZipSafely(
        zipFile: File,
        destDir: File,
        maxEntries: Int = MAX_ZIP_ENTRIES,
        maxTotalBytes: Long = MAX_UNCOMPRESSED_BYTES,
    ) {
        val canonicalDest = destDir.canonicalFile
        var entryCount = 0
        var totalBytes = 0L
        ZipFile(zipFile).use { zip ->
            val entries = zip.entries()
            val buf = ByteArray(64 * 1024)
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                entryCount++
                if (entryCount > maxEntries) {
                    throw IOException("Blocked Workshop ZIP exceeding entry limit ($maxEntries)")
                }
                val entryName = entry.name
                if (entryName.contains('\u0000')) {
                    throw IOException("Blocked unsafe NUL path in Workshop ZIP")
                }
                val out = File(canonicalDest, entryName).canonicalFile
                if (!out.path.startsWith(canonicalDest.path + File.separator) && out != canonicalDest) {
                    throw IOException("Blocked unsafe path in Workshop ZIP: $entryName")
                }
                if (entry.isDirectory) {
                    out.mkdirs()
                } else {
                    out.parentFile?.mkdirs()
                    zip.getInputStream(entry).use { input ->
                        FileOutputStream(out).use { fos ->
                            while (true) {
                                val r = input.read(buf)
                                if (r < 0) break
                                totalBytes += r.toLong()
                                if (totalBytes > maxTotalBytes) {
                                    throw IOException("Blocked Workshop ZIP exceeding uncompressed size limit")
                                }
                                fos.write(buf, 0, r)
                            }
                        }
                    }
                }
            }
        }
    }
}
