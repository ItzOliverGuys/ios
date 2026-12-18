package com.tml.pockethoster.data

import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.domain.ServerConfigValidator
import com.tml.pockethoster.domain.ServerDraft
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.domain.WorldDifficulty
import com.tml.pockethoster.domain.WorldSettings
import com.tml.pockethoster.domain.WorldSize
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Properties
import java.util.UUID

/**
 * Persistent server profile storage.
 *
 * Layout: `<filesDir>/servers/<serverId>/server.properties`.
 * Each server gets its own app-owned data directory which will hold world and runtime files later.
 */
class ServerRepository(
    filesDir: File,
    private val sharedStorage: (() -> SharedStorageRepository?)? = null,
) {
    private val serversDir = File(filesDir, "servers")

    fun loadServers(): List<ServerConfig> {
        val dirs = serversDir.listFiles() ?: return emptyList()
        return dirs.asSequence()
            .filter { it.isDirectory }
            .mapNotNull { dir -> runCatching { readConfig(dir) }.getOrNull() }
            .sortedByDescending { it.createdAt }
            .toList()
    }

    fun loadServer(id: String): ServerConfig? {
        val serverDir = resolveServerDir(id) ?: return null
        return runCatching { readConfig(serverDir) }.getOrNull()
    }

    fun createServer(draft: ServerDraft): ServerConfig {
        val issues = ServerConfigValidator.validate(draft)
        if (issues.isNotEmpty()) {
            throw IllegalArgumentException("Invalid server configuration: ${issues.joinToString()}")
        }

        val id = UUID.randomUUID().toString()
        val serverDir = File(serversDir, id)
        if (!serverDir.mkdirs()) {
            throw IOException("Unable to create server data directory")
        }

        try {
            val server = ServerConfig(
                id = id,
                name = draft.name.trim(),
                software = draft.software,
                version = draft.version?.trim()?.takeIf { it.isNotEmpty() },
                world = WorldSettings(
                    worldName = draft.worldName.trim(),
                    worldSize = draft.worldSize,
                    difficulty = draft.difficulty,
                    seed = draft.seed.trim(),
                    maxPlayers = draft.maxPlayers,
                    port = draft.port,
                ),
                createdAt = System.currentTimeMillis(),
            )
            writeConfig(serverDir, server)
            sharedStorage?.invoke()?.ensureServerDirectory(id)
            return server
        } catch (error: Exception) {
            runCatching { sharedStorage?.invoke()?.deleteServerDirectory(id) }
            serverDir.deleteRecursively()
            throw if (error is IOException) error else IOException("Unable to save server configuration", error)
        }
    }

    fun updateServer(id: String, draft: ServerDraft): ServerConfig {
        val issues = ServerConfigValidator.validate(draft)
        if (issues.isNotEmpty()) {
            throw IllegalArgumentException("Invalid server configuration: ${issues.joinToString()}")
        }

        val serverDir = resolveServerDir(id) ?: throw IllegalArgumentException("Invalid server ID")
        val existing = runCatching { readConfig(serverDir) }.getOrNull()
            ?: throw IOException("Server profile is missing or corrupted")
        if (draft.software != existing.software) {
            throw IllegalArgumentException("Server software cannot be changed after profile creation")
        }
        val updated = ServerConfig(
            id = existing.id,
            name = draft.name.trim(),
            software = existing.software,
            version = draft.version?.trim()?.takeIf { it.isNotEmpty() } ?: existing.version,
            world = WorldSettings(
                worldName = draft.worldName.trim(),
                worldSize = draft.worldSize,
                difficulty = draft.difficulty,
                seed = draft.seed.trim(),
                maxPlayers = draft.maxPlayers,
                port = draft.port,
            ),
            createdAt = existing.createdAt,
        )

        try {
            writeConfig(serverDir, updated)
        } catch (error: Exception) {
            throw if (error is IOException) error else IOException("Unable to update server configuration", error)
        }
        return updated
    }

    fun deleteServer(id: String) {
        val serverDir = resolveServerDir(id) ?: throw IllegalArgumentException("Invalid server ID")
        sharedStorage?.invoke()?.deleteServerDirectory(id)
        if (!serverDir.exists()) return
        if (!serverDir.deleteRecursively() || serverDir.exists()) {
            throw IOException("Unable to delete server data directory")
        }
    }

    fun syncSharedServerDirectories() {
        val storage = sharedStorage?.invoke() ?: return
        storage.ensureBaseDirectories()
        loadServers().forEach { server ->
            storage.ensureServerDirectory(server.id)
            storage.migrateLegacyFiles(server.id, File(serversDir, server.id))
        }
    }

    private fun writeConfig(serverDir: File, server: ServerConfig) {
        val properties = Properties().apply {
            setProperty(KEY_ID, server.id)
            setProperty(KEY_NAME, server.name)
            setProperty(KEY_SOFTWARE, server.software.storageKey)
            setProperty(KEY_VERSION, server.version.orEmpty())
            setProperty(KEY_CREATED_AT, server.createdAt.toString())
            setProperty(KEY_WORLD_NAME, server.world.worldName)
            setProperty(KEY_WORLD_SIZE, server.world.worldSize.name)
            setProperty(KEY_DIFFICULTY, server.world.difficulty.name)
            setProperty(KEY_SEED, server.world.seed)
            setProperty(KEY_MAX_PLAYERS, server.world.maxPlayers.toString())
            setProperty(KEY_PORT, server.world.port.toString())
        }

        val target = File(serverDir, CONFIG_FILE_NAME)
        val temp = File(serverDir, "$CONFIG_FILE_NAME.tmp")
        try {
            FileOutputStream(temp).use { properties.store(it, null) }
            try {
                Files.move(
                    temp.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(
                    temp.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                )
            }
        } catch (error: Exception) {
            temp.delete()
            throw if (error is IOException) error else IOException("Unable to write server configuration", error)
        }
    }

    private fun resolveServerDir(id: String): File? {
        if (id.isBlank() || id == "." || id == ".." ||
            id.contains('/') || id.contains('\\') || id.any { it.isISOControl() }
        ) {
            return null
        }
        val canonicalServersDir = runCatching { serversDir.canonicalFile }.getOrNull() ?: return null
        val serverDir = File(canonicalServersDir, id)
        val canonicalServerDir = runCatching { serverDir.canonicalFile }.getOrNull() ?: return null
        return canonicalServerDir.takeIf { it.parentFile == canonicalServersDir }
    }

    private fun readConfig(serverDir: File): ServerConfig? {
        val file = File(serverDir, CONFIG_FILE_NAME)
        if (!file.isFile) return null

        val properties = Properties()
        FileInputStream(file).use { properties.load(it) }

        val id = properties.getProperty(KEY_ID)?.takeIf { it.isNotBlank() } ?: return null
        if (id != serverDir.name) return null
        val name = properties.getProperty(KEY_NAME) ?: return null
        val software = ServerSoftware.fromStorageKey(properties.getProperty(KEY_SOFTWARE).orEmpty()) ?: return null
        val version = properties.getProperty(KEY_VERSION)?.takeIf { it.isNotBlank() }
        val createdAt = properties.getProperty(KEY_CREATED_AT)?.toLongOrNull() ?: return null
        val worldName = properties.getProperty(KEY_WORLD_NAME) ?: return null
        val worldSize = enumOrNull<WorldSize>(properties.getProperty(KEY_WORLD_SIZE)) ?: return null
        val difficulty = enumOrNull<WorldDifficulty>(properties.getProperty(KEY_DIFFICULTY)) ?: return null
        val seed = properties.getProperty(KEY_SEED).orEmpty()
        val maxPlayers = properties.getProperty(KEY_MAX_PLAYERS)?.toIntOrNull() ?: return null
        val port = properties.getProperty(KEY_PORT)?.toIntOrNull() ?: return null

        if (ServerConfigValidator.validateName(name) != null ||
            ServerConfigValidator.validateWorldName(worldName) != null ||
            ServerConfigValidator.validateSeed(seed) != null ||
            ServerConfigValidator.validateMaxPlayers(maxPlayers) != null ||
            ServerConfigValidator.validatePort(port) != null
        ) {
            return null
        }

        return ServerConfig(
            id = id,
            name = name,
            software = software,
            version = version,
            world = WorldSettings(
                worldName = worldName,
                worldSize = worldSize,
                difficulty = difficulty,
                seed = seed,
                maxPlayers = maxPlayers,
                port = port,
            ),
            createdAt = createdAt,
        )
    }

    private inline fun <reified T : Enum<T>> enumOrNull(value: String?): T? =
        value?.let { runCatching { enumValueOf<T>(it) }.getOrNull() }

    private companion object {
        const val CONFIG_FILE_NAME = "server.properties"
        const val KEY_ID = "id"
        const val KEY_NAME = "name"
        const val KEY_SOFTWARE = "software"
        const val KEY_VERSION = "version"
        const val KEY_CREATED_AT = "createdAt"
        const val KEY_WORLD_NAME = "worldName"
        const val KEY_WORLD_SIZE = "worldSize"
        const val KEY_DIFFICULTY = "difficulty"
        const val KEY_SEED = "seed"
        const val KEY_MAX_PLAYERS = "maxPlayers"
        const val KEY_PORT = "port"
    }
}
