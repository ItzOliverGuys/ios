package com.tml.pockethoster.data

import com.tml.pockethoster.domain.FreeFrpRelay
import com.tml.pockethoster.domain.LinuxEnvironment
import com.tml.pockethoster.domain.PublicIpConfig
import com.tml.pockethoster.domain.UnifiedPort
import kotlin.random.Random
import com.tml.pockethoster.domain.ServerAutomationConfig
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.domain.ServerConfigParameters
import com.tml.pockethoster.domain.ServerConfigValidator
import com.tml.pockethoster.domain.ServerDraft
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.domain.WorldDifficulty
import com.tml.pockethoster.domain.WorldSettings
import com.tml.pockethoster.domain.WorldSize
import com.tml.pockethoster.linux.MemoryAllocation
import com.tml.pockethoster.storage.ServerStorageLayout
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
 * Layout (see [PrivateServerStorage]):
 * - `<filesDir>/profiles/<serverId>/server.properties`: the server's profile. Never exposed.
 * - `<filesDir>/servers/<serverId>/`: the server's files, created empty with the profile. This
 *   folder is what the in-app Files screen and the system file picker show.
 *
 * Earlier versions kept the profile inside the server's folder
 * (`<filesDir>/servers/<serverId>/server.properties`). It is moved to `profiles/` the first time
 * this repository is used, so app metadata never shows up among the server's files.
 *
 * [onServersChanged] runs after a server is created, renamed or deleted, so the document
 * provider can tell the system picker that its list of server folders changed.
 */
class ServerRepository(
    filesDir: File,
    private val onServersChanged: () -> Unit = {},
) {
    private val serversDir = PrivateServerStorage.serversDir(filesDir)
    private val profilesDir = PrivateServerStorage.profilesDir(filesDir)
    private val migrationLock = Any()

    @Volatile
    private var profilesMigrated = false

    fun loadServers(): List<ServerConfig> {
        migrateProfilesOutOfServerFolders()
        val dirs = profilesDir.listFiles() ?: return emptyList()
        return dirs.asSequence()
            .filter { it.isDirectory && !FileTrees.isSymlink(it) }
            .mapNotNull { dir -> runCatching { readConfig(dir) }.getOrNull() }
            .sortedByDescending { it.createdAt }
            .toList()
    }

    fun loadServer(id: String): ServerConfig? {
        migrateProfilesOutOfServerFolders()
        val profileDir = resolveChildDir(profilesDir, id) ?: return null
        val server = runCatching { readConfig(profileDir) }.getOrNull() ?: return null
        persistRelayMigration(profileDir, server)
        return server
    }

    /**
     * Rewrites a profile saved with a relay earlier builds offered (frp.wo25.net, freefrp.net, a
     * custom relay) or with the old relay keys, so the file itself says freefrp.com and the port
     * [readConfig] already moved into its range. A failed write is harmless: every load migrates.
     */
    private fun persistRelayMigration(profileDir: File, server: ServerConfig) {
        val file = File(profileDir, CONFIG_FILE_NAME)
        val properties = runCatching { Properties().apply { FileInputStream(file).use { load(it) } } }.getOrNull() ?: return
        val legacy = FreeFrpRelay.isLegacyStorageKey(properties.getProperty(KEY_PUBLIC_IP_PRESET)) ||
            properties.getProperty(KEY_PUBLIC_IP_ADDR) != null ||
            properties.getProperty(KEY_PUBLIC_IP_CONTROL_PORT) != null ||
            properties.getProperty(KEY_PUBLIC_IP_TOKEN) != null
        val portMoved = properties.getProperty(KEY_PORT)?.toIntOrNull() != server.world.port
        if (legacy || (server.publicIp.enabled && portMoved)) {
            runCatching { writeConfig(profileDir, server) }
        }
    }

    /** The folder holding [id]'s server files, or null for an unsafe ID. Never creates it. */
    fun serverFilesDir(id: String): File? = resolveChildDir(serversDir, id)

    fun createServer(draft: ServerDraft): ServerConfig {
        val issues = ServerConfigValidator.validate(draft)
        if (issues.isNotEmpty()) {
            throw IllegalArgumentException("Invalid server configuration: ${issues.joinToString()}")
        }
        migrateProfilesOutOfServerFolders()

        val id = UUID.randomUUID().toString()
        val profileDir = File(profilesDir, id)
        val filesDir = File(serversDir, id)
        if (!profileDir.mkdirs()) {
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
                linuxEnvironment = draft.linuxEnvironment,
                dotnetRuntime = draft.dotnetRuntime?.trim()?.takeIf { it.isNotEmpty() },
                memoryLimitMb = draft.memoryLimitMb?.let(MemoryAllocation::clamp),
                // One port: the relay's public port is always the game port.
                publicIp = draft.publicIp.let { if (it.enabled) it.withPort(draft.port) else it },
            )
            writeConfig(profileDir, server)
            // The server's own files folder starts empty; nothing is created inside it.
            if (!filesDir.isDirectory && !filesDir.mkdirs()) {
                throw IOException("Unable to create server files directory")
            }
            notifyChanged()
            return server
        } catch (error: Exception) {
            FileTrees.deleteSafely(filesDir)
            FileTrees.deleteSafely(profileDir)
            throw if (error is IOException) error else IOException("Unable to save server configuration", error)
        }
    }

    fun updateServer(id: String, draft: ServerDraft): ServerConfig {
        val issues = ServerConfigValidator.validate(draft)
        if (issues.isNotEmpty()) {
            throw IllegalArgumentException("Invalid server configuration: ${issues.joinToString()}")
        }
        migrateProfilesOutOfServerFolders()

        val profileDir = resolveChildDir(profilesDir, id) ?: throw IllegalArgumentException("Invalid server ID")
        val existing = runCatching { readConfig(profileDir) }.getOrNull()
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
            // Editing never changes the environment; an older profile without one keeps none.
            linuxEnvironment = existing.linuxEnvironment,
            dotnetRuntime = existing.dotnetRuntime,
            memoryLimitMb = existing.memoryLimitMb,
            password = existing.password,
            motd = existing.motd,
            // One port: changing the game port moves the relay's public port with it.
            publicIp = existing.publicIp.let { if (it.enabled) it.withPort(draft.port) else it },
            automation = existing.automation,
            customConfig = existing.customConfig,
        )

        try {
            writeConfig(profileDir, updated)
        } catch (error: Exception) {
            throw if (error is IOException) error else IOException("Unable to update server configuration", error)
        }
        if (updated.name != existing.name) notifyChanged()
        return updated
    }

    /**
     * Sets the server's RAM allocation in MiB (clamped to MemoryAllocation's range and steps), or
     * back to automatic with null. Only this setting changes.
     */
    fun setMemoryLimit(id: String, memoryLimitMb: Int?): ServerConfig {
        migrateProfilesOutOfServerFolders()
        val profileDir = resolveChildDir(profilesDir, id) ?: throw IllegalArgumentException("Invalid server ID")
        val existing = runCatching { readConfig(profileDir) }.getOrNull()
            ?: throw IOException("Server profile is missing or corrupted")
        val updated = existing.copy(memoryLimitMb = memoryLimitMb?.let(MemoryAllocation::clamp))
        if (updated == existing) return existing
        try {
            writeConfig(profileDir, updated)
        } catch (error: Exception) {
            throw if (error is IOException) error else IOException("Unable to update server configuration", error)
        }
        return updated
    }

    /**
     * Sets the server's join password ("" for none). Only this setting changes.
     * @throws IllegalArgumentException when the password is not valid for serverconfig.txt.
     */
    fun setPassword(id: String, password: String): ServerConfig {
        require(ServerConfigValidator.validatePassword(password) == null) { "Invalid server password" }
        migrateProfilesOutOfServerFolders()
        val profileDir = resolveChildDir(profilesDir, id) ?: throw IllegalArgumentException("Invalid server ID")
        val existing = runCatching { readConfig(profileDir) }.getOrNull()
            ?: throw IOException("Server profile is missing or corrupted")
        val updated = existing.copy(password = password)
        if (updated == existing) return existing
        try {
            writeConfig(profileDir, updated)
        } catch (error: Exception) {
            throw if (error is IOException) error else IOException("Unable to update server configuration", error)
        }
        return updated
    }

    /**
     * Sets the server's message of the day ("" for none). Only this setting changes.
     * @throws IllegalArgumentException when the message is not valid for serverconfig.txt.
     */
    fun setMotd(id: String, motd: String): ServerConfig {
        val trimmed = motd.trim()
        require(ServerConfigValidator.validateMotd(trimmed) == null) { "Invalid message of the day" }
        migrateProfilesOutOfServerFolders()
        val profileDir = resolveChildDir(profilesDir, id) ?: throw IllegalArgumentException("Invalid server ID")
        val existing = runCatching { readConfig(profileDir) }.getOrNull()
            ?: throw IOException("Server profile is missing or corrupted")
        val updated = existing.copy(motd = trimmed)
        if (updated == existing) return existing
        try {
            writeConfig(profileDir, updated)
        } catch (error: Exception) {
            throw if (error is IOException) error else IOException("Unable to update server configuration", error)
        }
        return updated
    }

    /**
     * Updates the server's Public IP (`frpc`) reverse tunnel configuration.
     * @throws IllegalArgumentException when enabled with a port freefrp.com does not open.
     */
    fun setPublicIp(id: String, publicIp: PublicIpConfig): ServerConfig {
        migrateProfilesOutOfServerFolders()
        val profileDir = resolveChildDir(profilesDir, id) ?: throw IllegalArgumentException("Invalid server ID")
        val existing = runCatching { readConfig(profileDir) }.getOrNull()
            ?: throw IOException("Server profile is missing or corrupted")
        // One port: the relay's public port is the server's game port, whatever remotePort says.
        val normalized = if (publicIp.enabled) publicIp.withPort(existing.world.port) else publicIp
        val issues = ServerConfigValidator.validatePublicIp(normalized)
        require(issues.isEmpty()) { "Invalid Public IP configuration: ${issues.joinToString()}" }
        val updated = existing.copy(publicIp = normalized)
        if (updated == existing) return existing
        try {
            writeConfig(profileDir, updated)
        } catch (error: Exception) {
            throw if (error is IOException) error else IOException("Unable to update server configuration", error)
        }
        return updated
    }

    /** Updates the server's reliability and automation settings (watchdog, auto-save, snapshots). */
    fun setAutomation(id: String, automation: ServerAutomationConfig): ServerConfig {
        val normalized = automation.copy(
            autoSaveIntervalMinutes = ServerAutomationConfig.normalizeAutoSaveMinutes(automation.autoSaveIntervalMinutes),
        )
        migrateProfilesOutOfServerFolders()
        val profileDir = resolveChildDir(profilesDir, id) ?: throw IllegalArgumentException("Invalid server ID")
        val existing = runCatching { readConfig(profileDir) }.getOrNull()
            ?: throw IOException("Server profile is missing or corrupted")
        val updated = existing.copy(automation = normalized)
        if (updated == existing) return existing
        try {
            writeConfig(profileDir, updated)
        } catch (error: Exception) {
            throw if (error is IOException) error else IOException("Unable to update server configuration", error)
        }
        return updated
    }

    /**
     * Saves the Server config editor's values: `secure` sets the Anti-cheat switch, every other
     * catalog parameter goes to customConfig (invalid or unknown entries are dropped).
     */
    fun setServerConfigParameters(id: String, values: Map<String, String>): ServerConfig {
        migrateProfilesOutOfServerFolders()
        val profileDir = resolveChildDir(profilesDir, id) ?: throw IllegalArgumentException("Invalid server ID")
        val existing = runCatching { readConfig(profileDir) }.getOrNull()
            ?: throw IOException("Server profile is missing or corrupted")
        val updated = ServerConfigParameters.applyEditorValues(existing, values)
        if (updated == existing) return existing
        try {
            writeConfig(profileDir, updated)
        } catch (error: Exception) {
            throw if (error is IOException) error else IOException("Unable to update server configuration", error)
        }
        return updated
    }

    /**
     * Deletes the server's files and then its profile. When the files cannot all be removed
     * the profile is kept, so the server stays listed and the delete can be retried.
     */
    fun deleteServer(id: String) {
        val filesDir = resolveChildDir(serversDir, id) ?: throw IllegalArgumentException("Invalid server ID")
        val profileDir = resolveChildDir(profilesDir, id) ?: throw IllegalArgumentException("Invalid server ID")
        val hadAnything = filesDir.exists() || profileDir.exists()
        if (!FileTrees.deleteSafely(filesDir) || filesDir.exists()) {
            throw IOException("Unable to delete server files directory")
        }
        if (!FileTrees.deleteSafely(profileDir) || profileDir.exists()) {
            throw IOException("Unable to delete server profile")
        }
        if (hadAnything) notifyChanged()
    }

    /**
     * Moves profiles that earlier versions stored at `servers/<id>/server.properties` to
     * `profiles/<id>/server.properties`, so the server folder holds only server files.
     *
     * Only a file that reads as this app's own profile for that folder's ID is moved; a
     * `server.properties` that belongs to the server software itself is left alone. The new
     * copy is written atomically and read back before the old one is removed, and a run that
     * was interrupted is finished the next time (it is safe to repeat). Returns how many
     * profiles were moved by this call.
     */
    fun migrateProfilesOutOfServerFolders(): Int {
        if (profilesMigrated) return 0
        synchronized(migrationLock) {
            if (profilesMigrated) return 0
            var moved = 0
            serversDir.listFiles()?.forEach { dir ->
                if (!dir.isDirectory || FileTrees.isSymlink(dir)) return@forEach
                if (!SharedStorageRepository.isValidServerId(dir.name)) return@forEach
                runCatching { if (migrateProfile(dir)) moved++ }
            }
            profilesMigrated = true
            if (moved > 0) notifyChanged()
            return moved
        }
    }

    private fun migrateProfile(serverFilesDir: File): Boolean {
        val legacy = File(serverFilesDir, CONFIG_FILE_NAME)
        val legacyTemp = File(serverFilesDir, "$CONFIG_FILE_NAME.tmp")
        if (!legacy.isFile || FileTrees.isSymlink(legacy)) return false
        val legacyConfig = runCatching { readConfig(serverFilesDir) }.getOrNull() ?: return false
        val profileDir = File(profilesDir, legacyConfig.id)
        val current = runCatching { readConfig(profileDir) }.getOrNull()
        if (current == null) {
            if (File(profileDir, CONFIG_FILE_NAME).exists()) {
                // An unreadable profile already sits in profiles/; never overwrite it.
                return false
            }
            if (!profileDir.isDirectory && !profileDir.mkdirs()) return false
            writeConfig(profileDir, legacyConfig)
            val written = runCatching { readConfig(profileDir) }.getOrNull()
            if (written != legacyConfig) return false
        }
        // profiles/ now holds a readable profile for this server; the old copy can go.
        legacy.delete()
        if (legacyTemp.isFile && !FileTrees.isSymlink(legacyTemp)) legacyTemp.delete()
        return current == null
    }

    private fun notifyChanged() {
        runCatching { onServersChanged() }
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
            // Written only when set, so a profile saved without one reads back unchanged.
            server.linuxEnvironment?.let { setProperty(KEY_LINUX_ENVIRONMENT, it.storageKey) }
            server.dotnetRuntime?.let { setProperty(KEY_DOTNET_RUNTIME, it) }
            server.memoryLimitMb?.let { setProperty(KEY_MEMORY_LIMIT_MB, it.toString()) }
            server.password.takeIf { it.isNotEmpty() }?.let { setProperty(KEY_PASSWORD, it) }
            server.motd.takeIf { it.isNotEmpty() }?.let { setProperty(KEY_MOTD, it) }
            if (server.publicIp != PublicIpConfig()) {
                setProperty(KEY_PUBLIC_IP_ENABLED, server.publicIp.enabled.toString())
                // Only freefrp.com remains; its address, control port and token are built in, so
                // the old relay keys (address, control port, token) are no longer written.
                setProperty(KEY_PUBLIC_IP_PRESET, FreeFrpRelay.STORAGE_KEY)
                server.publicIp.remotePort?.let { setProperty(KEY_PUBLIC_IP_REMOTE_PORT, it.toString()) }
            }
            if (server.automation != ServerAutomationConfig()) {
                setProperty(KEY_AUTO_RESTART_CRASH, server.automation.autoRestartOnCrash.toString())
                setProperty(KEY_AUTO_SAVE_MINUTES, server.automation.autoSaveIntervalMinutes.toString())
                setProperty(KEY_AUTO_SNAPSHOT_START, server.automation.autoSnapshotOnStart.toString())
                setProperty(KEY_RESTART_AFTER_WORLDGEN, server.automation.restartAfterFirstWorldGen.toString())
                setProperty(KEY_ANTI_CHEAT, server.automation.antiCheat.toString())
            }
            // Extra serverconfig.txt parameters, same `cfg.<key>` entries as the shared codec.
            ServerConfigParameters.sanitize(server.customConfig).forEach { (key, value) ->
                setProperty(KEY_CUSTOM_CONFIG_PREFIX + key, value)
            }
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

    private fun resolveChildDir(parent: File, id: String): File? {
        if (id.isBlank() || id == "." || id == ".." ||
            id.contains('/') || id.contains('\\') || id.any { it.isISOControl() }
        ) {
            return null
        }
        val canonicalParent = runCatching { parent.canonicalFile }.getOrNull() ?: return null
        val child = File(canonicalParent, id)
        if (FileTrees.isSymlink(child)) return null
        val canonicalChild = runCatching { child.canonicalFile }.getOrNull() ?: return null
        return canonicalChild.takeIf { it.parentFile == canonicalParent }
    }

    private fun readConfig(serverDir: File): ServerConfig? {
        val file = File(serverDir, CONFIG_FILE_NAME)
        if (!file.isFile || FileTrees.isSymlink(file)) return null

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
        // Optional: absent in profiles created before it existed. An unknown value (from a
        // newer app version) is read as "not set" rather than hiding the whole profile.
        val linuxEnvironment = LinuxEnvironment.fromStorageKey(properties.getProperty(KEY_LINUX_ENVIRONMENT))
        val dotnetRuntime = properties.getProperty(KEY_DOTNET_RUNTIME)?.trim()?.takeIf { it.isNotEmpty() }
        // Optional; an unreadable value is treated as automatic.
        val memoryLimitMb = properties.getProperty(KEY_MEMORY_LIMIT_MB)?.trim()?.toIntOrNull()?.let(MemoryAllocation::clamp)

        if (ServerConfigValidator.validateName(name) != null ||
            ServerConfigValidator.validateWorldName(worldName) != null ||
            ServerConfigValidator.validateSeed(seed) != null ||
            ServerConfigValidator.validateMaxPlayers(maxPlayers) != null ||
            ServerConfigValidator.validatePort(port) != null
        ) {
            return null
        }

        val storedPublicIp = readPublicIp(properties)
        // Profiles saved before the port merge may hold a separate relay port; fold it into the
        // single port. Seeded by ID so every load of an unfixable profile agrees.
        val unifiedPort = UnifiedPort.reconcile(port, storedPublicIp, Random(id.hashCode()))
        val publicIp = if (storedPublicIp.enabled) storedPublicIp.withPort(unifiedPort) else storedPublicIp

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
                port = unifiedPort,
            ),
            createdAt = createdAt,
            linuxEnvironment = linuxEnvironment,
            dotnetRuntime = dotnetRuntime,
            memoryLimitMb = memoryLimitMb,
            // Optional; an unusable value is treated as no password.
            password = properties.getProperty(KEY_PASSWORD).orEmpty()
                .takeIf { ServerConfigValidator.validatePassword(it) == null }.orEmpty(),
            // Optional; an unusable value is treated as no message.
            motd = properties.getProperty(KEY_MOTD).orEmpty()
                .takeIf { ServerConfigValidator.validateMotd(it) == null }.orEmpty(),
            publicIp = publicIp,
            automation = readAutomation(properties),
            customConfig = readCustomConfig(properties),
        )
    }

    /** The `cfg.*` entries; unknown keys and invalid values are dropped. */
    private fun readCustomConfig(properties: Properties): Map<String, String> =
        ServerConfigParameters.sanitize(
            properties.stringPropertyNames()
                .filter { it.startsWith(KEY_CUSTOM_CONFIG_PREFIX) }
                .associate { it.removePrefix(KEY_CUSTOM_CONFIG_PREFIX) to properties.getProperty(it).orEmpty() },
        )

    private fun readPublicIp(properties: Properties): PublicIpConfig {
        val enabled = properties.getProperty(KEY_PUBLIC_IP_ENABLED)?.toBooleanStrictOrNull() ?: false
        // Only freefrp.com remains. Profiles saved with frp.wo25.net, freefrp.net or a custom
        // relay (FreeFrpRelay.LEGACY_STORAGE_KEYS) load as freefrp.com: their stored address,
        // control port and token are ignored, and UnifiedPort.reconcile moves a port freefrp.com
        // does not open into 10000–60000.
        val remotePort = properties.getProperty(KEY_PUBLIC_IP_REMOTE_PORT)?.toIntOrNull()
            ?.takeIf { ServerConfigValidator.validateFrpRemotePort(it) == null }
        return PublicIpConfig(enabled = enabled, remotePort = remotePort)
    }

    private fun readAutomation(properties: Properties): ServerAutomationConfig {
        val autoRestart = properties.getProperty(KEY_AUTO_RESTART_CRASH)?.toBooleanStrictOrNull() ?: false
        val autoSave = properties.getProperty(KEY_AUTO_SAVE_MINUTES)?.toIntOrNull()
            ?.let(ServerAutomationConfig::normalizeAutoSaveMinutes) ?: 0
        val autoSnap = properties.getProperty(KEY_AUTO_SNAPSHOT_START)?.toBooleanStrictOrNull() ?: true
        val restartWg = properties.getProperty(KEY_RESTART_AFTER_WORLDGEN)?.toBooleanStrictOrNull() ?: false
        val antiCheat = properties.getProperty(KEY_ANTI_CHEAT)?.toBooleanStrictOrNull() ?: false
        return ServerAutomationConfig(
            autoRestartOnCrash = autoRestart,
            autoSaveIntervalMinutes = autoSave,
            autoSnapshotOnStart = autoSnap,
            restartAfterFirstWorldGen = restartWg,
            antiCheat = antiCheat,
        )
    }

    private inline fun <reified T : Enum<T>> enumOrNull(value: String?): T? =
        value?.let { runCatching { enumValueOf<T>(it) }.getOrNull() }

    private companion object {
        const val CONFIG_FILE_NAME = ServerStorageLayout.PROFILE_FILE_NAME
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
        const val KEY_LINUX_ENVIRONMENT = "linuxEnvironment"
        const val KEY_DOTNET_RUNTIME = "dotnetRuntime"
        const val KEY_MEMORY_LIMIT_MB = "memoryLimitMb"
        const val KEY_PASSWORD = "password"
        const val KEY_MOTD = "motd"
        const val KEY_PUBLIC_IP_ENABLED = "publicIpEnabled"
        const val KEY_PUBLIC_IP_PRESET = "publicIpPreset"
        // Written by builds that offered several relays; no longer read or written (see readPublicIp).
        const val KEY_PUBLIC_IP_ADDR = "publicIpAddr"
        const val KEY_PUBLIC_IP_CONTROL_PORT = "publicIpControlPort"
        const val KEY_PUBLIC_IP_TOKEN = "publicIpToken"
        const val KEY_PUBLIC_IP_REMOTE_PORT = "publicIpRemotePort"
        const val KEY_AUTO_RESTART_CRASH = "autoRestartOnCrash"
        const val KEY_AUTO_SAVE_MINUTES = "autoSaveIntervalMinutes"
        const val KEY_AUTO_SNAPSHOT_START = "autoSnapshotOnStart"
        const val KEY_RESTART_AFTER_WORLDGEN = "restartAfterFirstWorldGen"
        const val KEY_ANTI_CHEAT = "antiCheat"
        const val KEY_CUSTOM_CONFIG_PREFIX = "cfg."
    }
}
