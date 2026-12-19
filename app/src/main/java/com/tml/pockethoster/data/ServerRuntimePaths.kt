package com.tml.pockethoster.data

import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.domain.TerrariaServerConfigGenerator
import java.io.File

/**
 * Resolves runtime, world, mod, plugin, and log paths inside Oliver's [PrivateServerStorage]
 * layout (`<filesDir>/servers/<serverId>/`).
 *
 * Subdirectories are created lazily on demand (when managing mods or starting a server) so
 * newly created server folders stay empty until used, preserving all storage & provider invariants.
 */
object ServerRuntimePaths {
    fun serverDir(filesDir: File, serverId: String): File =
        File(PrivateServerStorage.serversDir(filesDir), serverId)

    fun saveDataDir(filesDir: File, serverId: String): File =
        File(serverDir(filesDir, serverId), "SaveData")

    fun worldsDir(filesDir: File, serverId: String): File =
        File(saveDataDir(filesDir, serverId), "Worlds")

    fun modsDir(filesDir: File, serverId: String): File =
        File(saveDataDir(filesDir, serverId), "Mods")

    fun pluginsDir(filesDir: File, serverId: String): File =
        File(saveDataDir(filesDir, serverId), "Plugins")

    fun resourcePacksDir(filesDir: File, serverId: String): File =
        File(saveDataDir(filesDir, serverId), "ResourcePacks")

    fun logsDir(filesDir: File, serverId: String): File =
        File(serverDir(filesDir, serverId), "logs")

    fun serverConfigTxtFile(filesDir: File, serverId: String): File =
        File(serverDir(filesDir, serverId), "serverconfig.txt")

    fun ensureSubdirectories(filesDir: File, serverId: String) {
        worldsDir(filesDir, serverId).mkdirs()
        modsDir(filesDir, serverId).mkdirs()
        pluginsDir(filesDir, serverId).mkdirs()
        resourcePacksDir(filesDir, serverId).mkdirs()
        logsDir(filesDir, serverId).mkdirs()
    }

    fun writeTerrariaServerConfig(filesDir: File, server: ServerConfig): File {
        ensureSubdirectories(filesDir, server.id)
        val text = TerrariaServerConfigGenerator.buildConfigText(
            server = server,
            worldsDir = worldsDir(filesDir, server.id),
            modsDir = modsDir(filesDir, server.id),
        )
        val file = serverConfigTxtFile(filesDir, server.id)
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(text, Charsets.UTF_8)
        if (!tmp.renameTo(file)) {
            tmp.copyTo(file, overwrite = true)
            tmp.delete()
        }
        return file
    }

    fun readRecentLogs(filesDir: File, serverId: String, maxLines: Int = 250): List<String> {
        val logFile = File(logsDir(filesDir, serverId), "latest.log")
        if (!logFile.isFile) return emptyList()
        return runCatching {
            logFile.readLines().takeLast(maxLines)
        }.getOrDefault(emptyList())
    }
}
