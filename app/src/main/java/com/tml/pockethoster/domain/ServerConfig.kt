package com.tml.pockethoster.domain

enum class WorldSize {
    SMALL,
    MEDIUM,
    LARGE,
}

enum class WorldDifficulty {
    NORMAL,
    EXPERT,
    MASTER,
    JOURNEY,
}

enum class ValidationIssue {
    NAME_REQUIRED,
    NAME_TOO_LONG,
    NAME_INVALID,
    WORLD_NAME_REQUIRED,
    WORLD_NAME_TOO_LONG,
    WORLD_NAME_INVALID,
    SEED_TOO_LONG,
    SEED_INVALID,
    MAX_PLAYERS_OUT_OF_RANGE,
    PORT_OUT_OF_RANGE,
    PASSWORD_TOO_LONG,
    PASSWORD_INVALID,
    MOTD_TOO_LONG,
    MOTD_INVALID,
    FRP_SERVER_ADDR_REQUIRED,
    FRP_SERVER_ADDR_INVALID,
    FRP_CONTROL_PORT_OUT_OF_RANGE,
    FRP_REMOTE_PORT_OUT_OF_RANGE,
    /** The server's port is valid but outside the ports the chosen shared relay opens. */
    FRP_PORT_OUTSIDE_RELAY_RANGE,
    FRP_TOKEN_INVALID,
}

data class WorldSettings(
    val worldName: String,
    val worldSize: WorldSize,
    val difficulty: WorldDifficulty,
    val seed: String,
    val maxPlayers: Int,
    val port: Int,
)

data class ServerAutomationConfig(
    /** Automatically restart the server if it crashes unexpectedly (capped at 3 restarts / 10 min). */
    val autoRestartOnCrash: Boolean = false,
    /** Send `save` every N minutes while RUNNING; 0 disables periodic auto-save. */
    val autoSaveIntervalMinutes: Int = 0,
    /** Take a rolling pre-start snapshot of the world before each launch. */
    val autoSnapshotOnStart: Boolean = true,
    /** When creating a brand-new world, save and restart cleanly right after WorldGen to free peak heap. */
    val restartAfterFirstWorldGen: Boolean = false,
) {
    companion object {
        val AUTO_SAVE_OPTIONS = listOf(0, 15, 30, 60)

        fun normalizeAutoSaveMinutes(minutes: Int): Int =
            if (minutes in AUTO_SAVE_OPTIONS) minutes else 0
    }
}

data class ServerConfig(
    val id: String,
    val name: String,
    val software: ServerSoftware,
    val version: String?,
    val world: WorldSettings,
    val createdAt: Long,
    /** Null for profiles created before the Linux environment was chosen at creation. */
    val linuxEnvironment: LinuxEnvironment? = null,
    /** The .NET runtime version chosen at creation (e.g. "8.0.34"); null for older profiles. */
    val dotnetRuntime: String? = null,
    /**
     * RAM allocation for the server's .NET runtime in MiB (its GC heap limit), set in Server
     * settings; null means automatic (see linux.MemoryAllocation).
     */
    val memoryLimitMb: Int? = null,
    /** Join password written to serverconfig.txt; empty means anyone can join. */
    val password: String = "",
    /** Message of the day written to serverconfig.txt (`motd=`); empty writes none. */
    val motd: String = "",
    /** Public IP reverse tunnel configuration (frpc); disabled by default. */
    val publicIp: PublicIpConfig = PublicIpConfig(),
    /** Reliability & automation settings (watchdog, auto-save, snapshots, post-WorldGen restart). */
    val automation: ServerAutomationConfig = ServerAutomationConfig(),
)

data class ServerDraft(
    val name: String,
    val software: ServerSoftware,
    val version: String? = null,
    val worldName: String,
    val worldSize: WorldSize = WorldSize.SMALL,
    val difficulty: WorldDifficulty = WorldDifficulty.NORMAL,
    val seed: String = "",
    val maxPlayers: Int = 8,
    val port: Int = 7777,
    val linuxEnvironment: LinuxEnvironment? = null,
    val dotnetRuntime: String? = null,
    /** RAM allocation chosen in the wizard; null means Automatic. */
    val memoryLimitMb: Int? = null,
    /** Public IP reverse tunnel configuration chosen in the wizard. */
    val publicIp: PublicIpConfig = PublicIpConfig(),
)

object ServerConfigValidator {
    const val MAX_NAME_LENGTH = 48
    const val MAX_WORLD_NAME_LENGTH = 48
    const val MAX_SEED_LENGTH = 64
    const val MIN_PLAYERS = 1
    const val MAX_PLAYERS = 255
    const val MIN_PORT = 1
    const val MAX_PORT = 65535
    const val MAX_PASSWORD_LENGTH = 64
    const val MAX_MOTD_LENGTH = 120
    const val MAX_FRP_ADDR_LENGTH = 253
    const val MAX_FRP_TOKEN_LENGTH = 256

    fun validateName(value: String): ValidationIssue? {
        val trimmed = value.trim()
        return when {
            trimmed.isEmpty() -> ValidationIssue.NAME_REQUIRED
            trimmed.length > MAX_NAME_LENGTH -> ValidationIssue.NAME_TOO_LONG
            trimmed.any { it.isISOControl() } -> ValidationIssue.NAME_INVALID
            else -> null
        }
    }

    fun validateWorldName(value: String): ValidationIssue? {
        val trimmed = value.trim()
        return when {
            trimmed.isEmpty() -> ValidationIssue.WORLD_NAME_REQUIRED
            trimmed.length > MAX_WORLD_NAME_LENGTH -> ValidationIssue.WORLD_NAME_TOO_LONG
            trimmed.any { it.isISOControl() } ||
                trimmed.contains('/') ||
                trimmed.contains('\\') ||
                trimmed == "." ||
                trimmed == ".." -> ValidationIssue.WORLD_NAME_INVALID
            else -> null
        }
    }

    fun validateSeed(value: String): ValidationIssue? {
        val trimmed = value.trim()
        return when {
            trimmed.length > MAX_SEED_LENGTH -> ValidationIssue.SEED_TOO_LONG
            trimmed.any { it.isISOControl() } -> ValidationIssue.SEED_INVALID
            else -> null
        }
    }

    fun validateMaxPlayers(value: Int): ValidationIssue? =
        if (value in MIN_PLAYERS..MAX_PLAYERS) null else ValidationIssue.MAX_PLAYERS_OUT_OF_RANGE

    fun validatePort(value: Int): ValidationIssue? =
        if (value in MIN_PORT..MAX_PORT) null else ValidationIssue.PORT_OUT_OF_RANGE

    /** Empty is allowed (no password). Control characters would break serverconfig.txt. */
    fun validatePassword(value: String): ValidationIssue? = when {
        value.length > MAX_PASSWORD_LENGTH -> ValidationIssue.PASSWORD_TOO_LONG
        value.any { it.isISOControl() } || value != value.trim() -> ValidationIssue.PASSWORD_INVALID
        else -> null
    }

    /** Empty is allowed (no message). One line: a line break would end the serverconfig.txt entry. */
    fun validateMotd(value: String): ValidationIssue? = when {
        value.length > MAX_MOTD_LENGTH -> ValidationIssue.MOTD_TOO_LONG
        value.any { it.isISOControl() } -> ValidationIssue.MOTD_INVALID
        else -> null
    }

    fun validateFrpServerAddr(value: String): ValidationIssue? {
        val trimmed = value.trim()
        return when {
            trimmed.isEmpty() -> ValidationIssue.FRP_SERVER_ADDR_REQUIRED
            trimmed.length > MAX_FRP_ADDR_LENGTH ||
                trimmed.any { it.isWhitespace() || it.isISOControl() || it == '"' || it == '\\' } ->
                ValidationIssue.FRP_SERVER_ADDR_INVALID
            else -> null
        }
    }

    fun validateFrpPort(value: Int): ValidationIssue? =
        if (value in MIN_PORT..MAX_PORT) null else ValidationIssue.FRP_CONTROL_PORT_OUT_OF_RANGE

    fun validateFrpRemotePort(value: Int): ValidationIssue? =
        if (value in MIN_PORT..MAX_PORT) null else ValidationIssue.FRP_REMOTE_PORT_OUT_OF_RANGE

    fun validateFrpToken(value: String): ValidationIssue? = when {
        value.length > MAX_FRP_TOKEN_LENGTH ||
            value.any { it.isISOControl() || it == '"' || it == '\\' } ->
            ValidationIssue.FRP_TOKEN_INVALID
        else -> null
    }

    fun validatePublicIp(config: PublicIpConfig): List<ValidationIssue> {
        if (!config.enabled) return emptyList()
        val issues = mutableListOf<ValidationIssue>()
        validateFrpServerAddr(config.effectiveAddr())?.let(issues::add)
        validateFrpPort(config.serverPort)?.let(issues::add)
        val remotePort = config.remotePort
        if (remotePort == null) {
            issues += ValidationIssue.FRP_REMOTE_PORT_OUT_OF_RANGE
        } else {
            val portIssue = validateFrpRemotePort(remotePort)
                ?: if (remotePort !in UnifiedPort.allowedRange(config)) ValidationIssue.FRP_PORT_OUTSIDE_RELAY_RANGE else null
            portIssue?.let(issues::add)
        }
        validateFrpToken(config.effectiveToken())?.let(issues::add)
        return issues
    }

    /** [validatePublicIp] for a server whose single port is [port] (the relay's public port too). */
    fun validatePublicIp(config: PublicIpConfig, port: Int): List<ValidationIssue> =
        validatePublicIp(config.withPort(port))

    fun validate(draft: ServerDraft): List<ValidationIssue> {
        val issues = mutableListOf<ValidationIssue>()
        validateName(draft.name)?.let(issues::add)
        validateWorldName(draft.worldName)?.let(issues::add)
        validateSeed(draft.seed)?.let(issues::add)
        validateMaxPlayers(draft.maxPlayers)?.let(issues::add)
        validatePort(draft.port)?.let(issues::add)
        issues.addAll(validatePublicIp(draft.publicIp, draft.port))
        return issues
    }
}
