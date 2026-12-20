package com.tml.pockethoster.engine

import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.storage.ServerProfileCodec
import com.tml.pockethoster.storage.ServerStorageLayout
import kotlin.concurrent.AtomicInt

/**
 * Persistent server profiles on iOS, in Android's layout and format:
 * - `<Application Support>/PocketHoster/profiles/<uuid>/server.properties`: the profile, written
 *   atomically with [ServerProfileCodec] (the same keys and text format as Android). Never in Files.
 * - `Documents/tML Pocket Hoster/servers/<uuid>/`: the server's own files, created empty with the
 *   profile and filled by the engine (serverconfig.txt, SaveData/Worlds, logs).
 *
 * Earlier iOS builds kept profiles in memory and worlds under Application Support
 * (`worlds/<id>`, `config/<id>.txt`, `terraria-save`). [load] moves those once (see [migrateLegacy]).
 */
class DarwinServerStore(private val paths: DarwinPaths = DarwinPaths.default()) {
    class StorageException(message: String) : Exception(message)

    private val migrated = AtomicInt(0)

    /** Every readable profile, newest first. Profiles that do not read back are skipped, as on Android. */
    fun load(): List<ServerConfig> {
        if (migrated.compareAndSet(0, 1)) runCatching { migrateLegacy() }
        DarwinFs.mkdirs(paths.serversDir())
        return DarwinFs.list(paths.profilesDir())
            .filter { ServerStorageLayout.isSafeSegment(it) && !it.startsWith(".") }
            .mapNotNull { id -> read(id) }
            .sortedByDescending { it.createdAt }
    }

    fun read(id: String): ServerConfig? {
        if (!ServerStorageLayout.isSafeSegment(id)) return null
        val file = paths.profileFile(id)
        if (DarwinFs.isSymlink(file)) return null
        val bytes = DarwinFs.read(file) ?: return null
        return runCatching { ServerProfileCodec.decode(bytes.decodeToString(), expectedId = id) }.getOrNull()
    }

    /**
     * Saves a new or edited profile atomically, and makes sure the server's (empty) folder exists.
     * @throws StorageException when it could not be written.
     */
    fun save(server: ServerConfig) {
        if (!ServerStorageLayout.isSafeSegment(server.id)) throw StorageException("Invalid server ID")
        val isNew = !DarwinFs.exists(paths.profileFile(server.id))
        if (!DarwinFs.mkdirs(paths.profileFile(server.id).substringBeforeLast('/'))) {
            throw StorageException("Could not create the server's profile folder.")
        }
        if (!DarwinFs.write(paths.profileFile(server.id), ServerProfileCodec.encode(server).encodeToByteArray())) {
            throw StorageException("Could not save the server profile.")
        }
        if (read(server.id) != server.normalizedForStorage()) {
            if (isNew) DarwinFs.remove(paths.profileFile(server.id).substringBeforeLast('/'))
            throw StorageException("The saved server profile did not read back.")
        }
        if (!DarwinFs.mkdirs(paths.serverDir(server.id))) {
            if (isNew) DarwinFs.remove(paths.profileFile(server.id).substringBeforeLast('/'))
            throw StorageException("Could not create the server's folder.")
        }
    }

    /**
     * Deletes the server's files, then its profile (as Android does): if the files cannot all be
     * removed the profile stays, so the server is still listed and the delete can be retried.
     */
    fun delete(id: String) {
        if (!ServerStorageLayout.isSafeSegment(id)) throw StorageException("Invalid server ID")
        if (!DarwinFs.remove(paths.serverDir(id))) throw StorageException("Could not delete the server's files.")
        if (!DarwinFs.remove(paths.profileFile(id).substringBeforeLast('/'))) {
            throw StorageException("Could not delete the server profile.")
        }
    }

    /**
     * Moves what earlier iOS builds wrote under Application Support into the new layout. Those
     * builds kept no profiles, so a world folder only goes into a server when a profile with its
     * id exists; everything else goes to `tML Pocket Hoster/Recovered/` (visible in the Files app)
     * instead of being deleted. Nothing is overwritten. The old generated `config/<id>.txt` files
     * are removed: serverconfig.txt is written again before every start.
     */
    internal fun migrateLegacy() {
        val legacyWorlds = paths.legacyWorldsDir
        DarwinFs.list(legacyWorlds).forEach { id ->
            val dir = "$legacyWorlds/$id"
            if (!DarwinFs.isDirectory(dir)) return@forEach
            val target = if (ServerStorageLayout.isSafeSegment(id) && DarwinFs.exists(paths.profileFile(id))) {
                paths.worldsDir(id)
            } else {
                "${paths.recoveredDir}/Worlds/$id"
            }
            DarwinFs.mkdirs(target)
            DarwinFs.list(dir).forEach { name -> DarwinFs.move("$dir/$name", DarwinFs.uniqueChild(target, name)) }
            if (DarwinFs.list(dir).isEmpty()) DarwinFs.remove(dir)
        }
        if (DarwinFs.list(legacyWorlds).isEmpty()) DarwinFs.remove(legacyWorlds)

        val legacySave = paths.legacyTerrariaSaveDir
        val saveItems = DarwinFs.list(legacySave)
        if (saveItems.isNotEmpty()) {
            val target = "${paths.recoveredDir}/terraria-save"
            DarwinFs.mkdirs(target)
            saveItems.forEach { name -> DarwinFs.move("$legacySave/$name", DarwinFs.uniqueChild(target, name)) }
        }
        if (DarwinFs.list(legacySave).isEmpty()) DarwinFs.remove(legacySave)

        DarwinFs.remove(paths.legacyConfigDir)
    }

    /** What [read] returns for [this] once written (the codec drops values the reader would not accept). */
    private fun ServerConfig.normalizedForStorage(): ServerConfig? =
        ServerProfileCodec.decode(ServerProfileCodec.encode(this), expectedId = id)
}
