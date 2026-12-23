package com.tml.pockethoster.storage

import com.tml.pockethoster.domain.FreeFrpRelay
import com.tml.pockethoster.domain.LinuxEnvironment
import com.tml.pockethoster.domain.PublicIpConfig
import com.tml.pockethoster.domain.ServerAutomationConfig
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.domain.ServerConfigParameters
import com.tml.pockethoster.domain.ServerConfigValidator
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.domain.UnifiedPort
import com.tml.pockethoster.domain.WorldDifficulty
import com.tml.pockethoster.domain.WorldSettings
import com.tml.pockethoster.domain.WorldSize
import kotlin.random.Random

/**
 * Reads and writes a server profile (`server.properties`) in the format and with the keys
 * Android's ServerRepository uses (java.util.Properties text: `key=value` lines, ISO-8859-1 with
 * `\uXXXX` escapes), in pure Kotlin so iOS writes byte-compatible files. A profile written by
 * either app reads back on the other.
 *
 * Differences from Android's reader: the RAM allocation is kept as written (Android clamps it to
 * its own steps when it reads; iOS has no RAM setting).
 */
object ServerProfileCodec {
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
    const val KEY_PUBLIC_IP_ADDR = "publicIpAddr"
    const val KEY_PUBLIC_IP_CONTROL_PORT = "publicIpControlPort"
    const val KEY_PUBLIC_IP_TOKEN = "publicIpToken"
    const val KEY_PUBLIC_IP_REMOTE_PORT = "publicIpRemotePort"
    const val KEY_AUTO_RESTART_CRASH = "autoRestartOnCrash"
    const val KEY_AUTO_SAVE_MINUTES = "autoSaveIntervalMinutes"
    const val KEY_AUTO_SNAPSHOT_START = "autoSnapshotOnStart"
    const val KEY_RESTART_AFTER_WORLDGEN = "restartAfterFirstWorldGen"
    const val KEY_ANTI_CHEAT = "antiCheat"

    /** Prefix of the profile keys holding [ServerConfig.customConfig] (`cfg.<serverconfig key>`). */
    const val CUSTOM_CONFIG_PREFIX = "cfg."

    /** The profile's entries, in the order written; optional ones only when set (as on Android). */
    fun toMap(server: ServerConfig): LinkedHashMap<String, String> {
        val map = LinkedHashMap<String, String>()
        map[KEY_ID] = server.id
        map[KEY_NAME] = server.name
        map[KEY_SOFTWARE] = server.software.storageKey
        map[KEY_VERSION] = server.version.orEmpty()
        map[KEY_CREATED_AT] = server.createdAt.toString()
        map[KEY_WORLD_NAME] = server.world.worldName
        map[KEY_WORLD_SIZE] = server.world.worldSize.name
        map[KEY_DIFFICULTY] = server.world.difficulty.name
        map[KEY_SEED] = server.world.seed
        map[KEY_MAX_PLAYERS] = server.world.maxPlayers.toString()
        map[KEY_PORT] = server.world.port.toString()
        server.linuxEnvironment?.let { map[KEY_LINUX_ENVIRONMENT] = it.storageKey }
        server.dotnetRuntime?.let { map[KEY_DOTNET_RUNTIME] = it }
        server.memoryLimitMb?.let { map[KEY_MEMORY_LIMIT_MB] = it.toString() }
        server.password.takeIf { it.isNotEmpty() }?.let { map[KEY_PASSWORD] = it }
        server.motd.takeIf { it.isNotEmpty() }?.let { map[KEY_MOTD] = it }
        if (server.publicIp != PublicIpConfig()) {
            map[KEY_PUBLIC_IP_ENABLED] = server.publicIp.enabled.toString()
            // Only freefrp.com remains; its address, control port and token are built in, so
            // the old relay keys are no longer written (same as Android).
            map[KEY_PUBLIC_IP_PRESET] = FreeFrpRelay.STORAGE_KEY
            server.publicIp.remotePort?.let { map[KEY_PUBLIC_IP_REMOTE_PORT] = it.toString() }
        }
        if (server.automation != ServerAutomationConfig()) {
            map[KEY_AUTO_RESTART_CRASH] = server.automation.autoRestartOnCrash.toString()
            map[KEY_AUTO_SAVE_MINUTES] = server.automation.autoSaveIntervalMinutes.toString()
            map[KEY_AUTO_SNAPSHOT_START] = server.automation.autoSnapshotOnStart.toString()
            map[KEY_RESTART_AFTER_WORLDGEN] = server.automation.restartAfterFirstWorldGen.toString()
            map[KEY_ANTI_CHEAT] = server.automation.antiCheat.toString()
        }
        ServerConfigParameters.sanitize(server.customConfig).forEach { (key, value) ->
            map[CUSTOM_CONFIG_PREFIX + key] = value
        }
        return map
    }

    /** The profile as java.util.Properties text (ASCII only), ready to write to `server.properties`. */
    fun encode(server: ServerConfig): String = PropertiesText.write(toMap(server))

    /**
     * Reads a profile. Returns null when it is not a usable profile, or when its id is not
     * [expectedId] (the name of the folder it was found in), exactly as Android does.
     */
    fun decode(text: String, expectedId: String? = null): ServerConfig? = fromMap(PropertiesText.read(text), expectedId)

    fun fromMap(p: Map<String, String>, expectedId: String? = null): ServerConfig? {
        val id = p[KEY_ID]?.takeIf { it.isNotBlank() } ?: return null
        if (expectedId != null && id != expectedId) return null
        val name = p[KEY_NAME] ?: return null
        val software = ServerSoftware.fromStorageKey(p[KEY_SOFTWARE].orEmpty()) ?: return null
        val version = p[KEY_VERSION]?.takeIf { it.isNotBlank() }
        val createdAt = p[KEY_CREATED_AT]?.toLongOrNull() ?: return null
        val worldName = p[KEY_WORLD_NAME] ?: return null
        val worldSize = WorldSize.entries.firstOrNull { it.name == p[KEY_WORLD_SIZE] } ?: return null
        val difficulty = WorldDifficulty.entries.firstOrNull { it.name == p[KEY_DIFFICULTY] } ?: return null
        val seed = p[KEY_SEED].orEmpty()
        val maxPlayers = p[KEY_MAX_PLAYERS]?.toIntOrNull() ?: return null
        val port = p[KEY_PORT]?.toIntOrNull() ?: return null
        if (ServerConfigValidator.validateName(name) != null ||
            ServerConfigValidator.validateWorldName(worldName) != null ||
            ServerConfigValidator.validateSeed(seed) != null ||
            ServerConfigValidator.validateMaxPlayers(maxPlayers) != null ||
            ServerConfigValidator.validatePort(port) != null
        ) {
            return null
        }
        val storedPublicIp = readPublicIp(p)
        // Profiles saved before the port merge may hold a separate relay port; fold it into the
        // single port. Seeded by ID so every load of an unfixable profile agrees (as on Android).
        val unifiedPort = UnifiedPort.reconcile(port, storedPublicIp, Random(id.hashCode()))
        val publicIp = if (storedPublicIp.enabled) storedPublicIp.withPort(unifiedPort) else storedPublicIp
        return ServerConfig(
            id = id,
            name = name,
            software = software,
            version = version,
            world = WorldSettings(worldName, worldSize, difficulty, seed, maxPlayers, unifiedPort),
            createdAt = createdAt,
            linuxEnvironment = LinuxEnvironment.fromStorageKey(p[KEY_LINUX_ENVIRONMENT]),
            dotnetRuntime = p[KEY_DOTNET_RUNTIME]?.trim()?.takeIf { it.isNotEmpty() },
            memoryLimitMb = p[KEY_MEMORY_LIMIT_MB]?.trim()?.toIntOrNull(),
            password = p[KEY_PASSWORD].orEmpty().takeIf { ServerConfigValidator.validatePassword(it) == null }.orEmpty(),
            motd = p[KEY_MOTD].orEmpty().takeIf { ServerConfigValidator.validateMotd(it) == null }.orEmpty(),
            publicIp = publicIp,
            automation = readAutomation(p),
            customConfig = readCustomConfig(p),
        )
    }

    /** The `cfg.*` entries, kept only for catalog parameters with valid values. */
    fun readCustomConfig(p: Map<String, String>): Map<String, String> =
        ServerConfigParameters.sanitize(
            p.entries
                .filter { it.key.startsWith(CUSTOM_CONFIG_PREFIX) }
                .associate { it.key.removePrefix(CUSTOM_CONFIG_PREFIX) to it.value },
        )

    private fun readPublicIp(p: Map<String, String>): PublicIpConfig {
        val enabled = p[KEY_PUBLIC_IP_ENABLED]?.toBooleanStrictOrNull() ?: false
        // Only freefrp.com remains: profiles saved with an older relay load as freefrp.com and
        // UnifiedPort.reconcile moves a port it does not open into its range.
        val remotePort = p[KEY_PUBLIC_IP_REMOTE_PORT]?.toIntOrNull()
            ?.takeIf { ServerConfigValidator.validateFrpRemotePort(it) == null }
        return PublicIpConfig(enabled = enabled, remotePort = remotePort)
    }

    private fun readAutomation(p: Map<String, String>): ServerAutomationConfig = ServerAutomationConfig(
        autoRestartOnCrash = p[KEY_AUTO_RESTART_CRASH]?.toBooleanStrictOrNull() ?: false,
        autoSaveIntervalMinutes = p[KEY_AUTO_SAVE_MINUTES]?.toIntOrNull()
            ?.let(ServerAutomationConfig::normalizeAutoSaveMinutes) ?: 0,
        autoSnapshotOnStart = p[KEY_AUTO_SNAPSHOT_START]?.toBooleanStrictOrNull() ?: true,
        restartAfterFirstWorldGen = p[KEY_RESTART_AFTER_WORLDGEN]?.toBooleanStrictOrNull() ?: false,
        antiCheat = p[KEY_ANTI_CHEAT]?.toBooleanStrictOrNull() ?: false,
    )
}

/** The text format of java.util.Properties (load and store), in pure Kotlin. */
object PropertiesText {
    private const val HEX = "0123456789ABCDEF"

    /** Like Properties.store without the date comment: one `key=value` line each, ASCII only. */
    fun write(entries: Map<String, String>): String = buildString {
        entries.forEach { (key, value) ->
            escape(key, isKey = true, out = this)
            append('=')
            escape(value, isKey = false, out = this)
            append('\n')
        }
    }

    private fun escape(text: String, isKey: Boolean, out: StringBuilder) {
        text.forEachIndexed { index, c ->
            when (c) {
                ' ' -> if (index == 0 || isKey) out.append("\\ ") else out.append(' ')
                '\t' -> out.append("\\t")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\u000C' -> out.append("\\f")
                '\\', '=', ':', '#', '!' -> out.append('\\').append(c)
                else -> if (c.code < 0x20 || c.code > 0x7E) {
                    out.append("\\u")
                    val code = c.code
                    for (shift in intArrayOf(12, 8, 4, 0)) out.append(HEX[(code shr shift) and 0xF])
                } else {
                    out.append(c)
                }
            }
        }
    }

    /** Like Properties.load: comments, continuation lines, `=`/`:`/whitespace separators and escapes. */
    fun read(text: String): LinkedHashMap<String, String> {
        val result = LinkedHashMap<String, String>()
        for (line in logicalLines(text)) {
            var i = 0
            while (i < line.length && line[i].isPropWhitespace()) i++
            if (i >= line.length) continue
            if (line[i] == '#' || line[i] == '!') continue
            val keyStart = i
            var backslash = false
            while (i < line.length) {
                val c = line[i]
                if (backslash) {
                    backslash = false
                } else if (c == '\\') {
                    backslash = true
                } else if (c == '=' || c == ':' || c.isPropWhitespace()) {
                    break
                }
                i++
            }
            val rawKey = line.substring(keyStart, i)
            while (i < line.length && line[i].isPropWhitespace()) i++
            if (i < line.length && (line[i] == '=' || line[i] == ':')) i++
            while (i < line.length && line[i].isPropWhitespace()) i++
            result[unescape(rawKey)] = unescape(line.substring(i))
        }
        return result
    }

    private fun Char.isPropWhitespace(): Boolean = this == ' ' || this == '\t' || this == '\u000C'

    /** Joins lines ending in an odd number of backslashes with the next one (its leading whitespace dropped). */
    private fun logicalLines(text: String): List<String> {
        val physical = text.split("\r\n", "\n", "\r")
        val out = ArrayList<String>()
        var current: StringBuilder? = null
        for (raw in physical) {
            val line = if (current != null) raw.trimStart(' ', '\t', '\u000C') else raw
            if (current == null) {
                val trimmed = line.trimStart(' ', '\t', '\u000C')
                if (trimmed.startsWith("#") || trimmed.startsWith("!")) {
                    out += line
                    continue
                }
            }
            var slashes = 0
            var j = line.length - 1
            while (j >= 0 && line[j] == '\\') { slashes++; j-- }
            val continues = slashes % 2 == 1
            val part = if (continues) line.dropLast(1) else line
            val builder = current ?: StringBuilder()
            builder.append(part)
            if (continues) {
                current = builder
            } else {
                out += builder.toString()
                current = null
            }
        }
        current?.let { out += it.toString() }
        return out
    }

    private fun unescape(s: String): String {
        if ('\\' !in s) return s
        val out = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i++]
            if (c != '\\' || i >= s.length) {
                if (c != '\\') out.append(c)
                continue
            }
            when (val e = s[i++]) {
                't' -> out.append('\t')
                'n' -> out.append('\n')
                'r' -> out.append('\r')
                'f' -> out.append('\u000C')
                'u' -> {
                    val hex = s.substring(i, minOf(i + 4, s.length))
                    val code = hex.takeIf { it.length == 4 }?.toIntOrNull(16)
                        ?: throw IllegalArgumentException("Malformed \\uxxxx encoding")
                    out.append(code.toChar())
                    i += 4
                }
                else -> out.append(e)
            }
        }
        return out.toString()
    }
}
