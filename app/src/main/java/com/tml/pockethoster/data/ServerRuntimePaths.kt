package com.tml.pockethoster.data

import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.domain.TerrariaServerConfigGenerator
import com.tml.pockethoster.storage.ServerStorageLayout
import java.io.File
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap

/**
 * Resolves runtime, world, mod, plugin, and log paths inside Oliver's [PrivateServerStorage]
 * layout (`<filesDir>/servers/<serverId>/`), plus the app-wide shared mod library
 * (`<filesDir>/mods-library/`).
 *
 * Subdirectories under `servers/<serverId>/` are created lazily on demand so newly created server
 * folders stay empty until used, preserving all storage & provider invariants.
 */
object ServerRuntimePaths {
    private val migratedRoots = ConcurrentHashMap.newKeySet<String>()

    /**
     * Runs [migrateExistingServerModsToLibrary] at most once per app process for [filesDir]
     * so opening the Mods tab does not scan every server folder repeatedly.
     */
    fun migrateExistingServerModsToLibraryOnce(filesDir: File) {
        val key = runCatching { filesDir.canonicalPath }.getOrDefault(filesDir.absolutePath)
        if (migratedRoots.add(key)) {
            migrateExistingServerModsToLibrary(filesDir)
        }
    }

    fun sharedModsLibraryDir(filesDir: File): File =
        File(filesDir, "mods-library")

    fun worldSnapshotsDir(filesDir: File, serverId: String): File =
        File(File(filesDir, "world-snapshots"), serverId)

    fun serverDir(filesDir: File, serverId: String): File =
        File(PrivateServerStorage.serversDir(filesDir), serverId)

    fun saveDataDir(filesDir: File, serverId: String): File =
        File(serverDir(filesDir, serverId), ServerStorageLayout.SAVE_DATA_DIR_NAME)

    fun worldsDir(filesDir: File, serverId: String): File =
        File(saveDataDir(filesDir, serverId), ServerStorageLayout.WORLDS_DIR_NAME)

    fun modsDir(filesDir: File, serverId: String): File =
        File(saveDataDir(filesDir, serverId), ServerStorageLayout.MODS_DIR_NAME)

    fun modConfigsDir(filesDir: File, serverId: String): File =
        File(saveDataDir(filesDir, serverId), "ModConfigs")

    fun pluginsDir(filesDir: File, serverId: String): File =
        File(saveDataDir(filesDir, serverId), ServerStorageLayout.PLUGINS_DIR_NAME)

    fun resourcePacksDir(filesDir: File, serverId: String): File =
        File(saveDataDir(filesDir, serverId), ServerStorageLayout.RESOURCE_PACKS_DIR_NAME)

    fun logsDir(filesDir: File, serverId: String): File =
        File(serverDir(filesDir, serverId), ServerStorageLayout.LOGS_DIR_NAME)

    fun serverConfigTxtFile(filesDir: File, serverId: String): File =
        File(serverDir(filesDir, serverId), ServerStorageLayout.SERVER_CONFIG_FILE_NAME)

    fun ensureSubdirectories(filesDir: File, serverId: String) {
        worldsDir(filesDir, serverId).mkdirs()
        modsDir(filesDir, serverId).mkdirs()
        pluginsDir(filesDir, serverId).mkdirs()
        resourcePacksDir(filesDir, serverId).mkdirs()
        logsDir(filesDir, serverId).mkdirs()
    }

    /**
     * Promotes any `.tmod` files (and their Steam Workshop / plugin metadata) previously stored
     * inside individual `servers/<id>/SaveData/Mods/` folders into [sharedModsLibraryDir], so
     * every server can see and toggle previously downloaded mods without re-downloading them.
     *
     * Never modifies any server's `enabled.json` or removes existing server files.
     */
    fun migrateExistingServerModsToLibrary(filesDir: File) {
        val serversRoot = PrivateServerStorage.serversDir(filesDir)
        if (!serversRoot.isDirectory) return
        val libraryDir = sharedModsLibraryDir(filesDir)
        val libraryMemory = ServerModMemoryStore(libraryDir)
        val currentLibMem = libraryMemory.load()
        val mergedRecords = currentLibMem.workshopRecords.toMutableMap()
        val mergedPlugins = currentLibMem.pluginModIds.toMutableSet()
        var memChanged = false

        serversRoot.listFiles()
            ?.filter { it.isDirectory && !FileTrees.isSymlink(it) }
            ?.forEach { srvDir ->
                val srvModsDir = File(File(srvDir, "SaveData"), "Mods")
                if (!srvModsDir.isDirectory) return@forEach

                srvModsDir.listFiles()
                    ?.filter { it.isFile && it.extension.equals("tmod", ignoreCase = true) }
                    ?.forEach { tmod ->
                        libraryDir.mkdirs()
                        val target = File(libraryDir, tmod.name)
                        if (!target.isFile || target.length() != tmod.length()) {
                            runCatching {
                                if (target.exists()) target.delete()
                                Files.createLink(target.toPath(), tmod.toPath())
                            }.onFailure {
                                runCatching { tmod.copyTo(target, overwrite = true) }
                            }
                        }
                    }

                val srvMem = ServerModMemoryStore(srvModsDir).load()
                srvMem.workshopRecords.forEach { (k, rec) ->
                    if (!mergedRecords.containsKey(k)) {
                        mergedRecords[k] = rec
                        memChanged = true
                    }
                }
                srvMem.pluginModIds.forEach { pid ->
                    if (mergedPlugins.add(pid)) {
                        memChanged = true
                    }
                }
            }

        if (memChanged) {
            libraryDir.mkdirs()
            libraryMemory.save(
                currentLibMem.copy(
                    workshopRecords = mergedRecords,
                    pluginModIds = mergedPlugins,
                ),
            )
        }
    }

    /**
     * Writes serverconfig.txt into the server's folder. With [guestServerDir] (the folder as the
     * Linux guest sees it, e.g. /srv/server) every path in the file is a guest path, because the
     * server reads it inside PRoot; without it, the paths are the app-storage paths.
     */
    fun writeTerrariaServerConfig(filesDir: File, server: ServerConfig, guestServerDir: String? = null): File {
        if (server.software.supportsMods) {
            ensureSubdirectories(filesDir, server.id)
        } else {
            // Vanilla Terraria has no mods, plugins or resource packs: only worlds and logs.
            worldsDir(filesDir, server.id).mkdirs()
            logsDir(filesDir, server.id).mkdirs()
        }
        val saveData = guestServerDir?.let { File(it.trimEnd('/'), "SaveData") }
        val text = TerrariaServerConfigGenerator.buildConfigText(
            server = server,
            worldsDir = saveData?.let { File(it, "Worlds") } ?: worldsDir(filesDir, server.id),
            modsDir = saveData?.let { File(it, "Mods") } ?: modsDir(filesDir, server.id),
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
