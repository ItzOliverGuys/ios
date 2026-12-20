package com.tml.pockethoster.domain

import kotlin.random.Random

/**
 * Built-in public `frps` relays (plus [CUSTOM] for user-hosted relays).
 *
 * Ports are first-come-first-served on shared public relays; [PublicIpPorts.pickNonRoundPort]
 * chooses a non-round port inside [portRange] so another user is less likely to claim it on
 * reconnect. [portRange] is the range of public ports the relay opens to clients; for [CUSTOM]
 * it is only the range the random-port button draws from, since a self-hosted relay's
 * `allowPorts` is unknown.
 *
 * The former `frp.wo25.net` preset (storage key `wo25`) was removed: that relay only accepts
 * remote ports its owner authorized (frpc logs "端口未授权" / port not authorized), so it could
 * never work for app users. Saved profiles that still name it load as [FREEFRP]; see
 * [fromStorageKey].
 */
enum class FrpRelayPreset(
    val storageKey: String,
    val label: String,
    val serverAddr: String,
    val serverPort: Int,
    val authToken: String,
    val portRange: IntRange,
) {
    FREEFRP(
        storageKey = "freefrp",
        label = "freefrp.com (140.238.31.98:8000)",
        serverAddr = "140.238.31.98",
        serverPort = 8000,
        authToken = "public.freefrp.com",
        portRange = 10000..60000,
    ),
    FREEFRP_NET(
        storageKey = "freefrp_net",
        label = "freefrp.net (frp.freefrp.net:7000)",
        serverAddr = "frp.freefrp.net",
        serverPort = 7000,
        authToken = "freefrp.net",
        portRange = 10001..50000,
    ),
    CUSTOM(
        storageKey = "custom",
        label = "Custom frps relay",
        serverAddr = "",
        serverPort = 7000,
        authToken = "",
        portRange = 1024..65535,
    ),
    ;

    /** True for shared public relays, whose open ports are limited to [portRange]. */
    val isShared: Boolean get() = this != CUSTOM

    companion object {
        /** Storage keys of presets that no longer exist; profiles naming them move to [FREEFRP]. */
        val RETIRED_STORAGE_KEYS: Set<String> = setOf("wo25")

        fun isRetired(key: String?): Boolean =
            key != null && RETIRED_STORAGE_KEYS.any { it.equals(key.trim(), ignoreCase = true) }

        fun fromStorageKey(key: String?): FrpRelayPreset =
            entries.firstOrNull { it.storageKey == key?.trim() } ?: FREEFRP
    }
}

/**
 * Per-server reverse-tunnel settings for exposing the server behind carrier-grade NAT using
 * `frpc` (fatedier/frp) against a public `frps` relay. Works identically for both Terraria
 * (`-nogns`) and tModLoader (`-nosteam`) because both listen on local TCP `127.0.0.1:<port>`.
 *
 * The server uses ONE port: the game listens on `WorldSettings.port` and the relay opens the
 * same number as the public port. [remotePort] is kept only as a mirror of that port (older
 * profiles stored a separate value; [UnifiedPort.reconcile] folds it in on load).
 */
data class PublicIpConfig(
    val enabled: Boolean = false,
    val preset: FrpRelayPreset = FrpRelayPreset.FREEFRP,
    val serverAddr: String = FrpRelayPreset.FREEFRP.serverAddr,
    val serverPort: Int = FrpRelayPreset.FREEFRP.serverPort,
    val authToken: String = FrpRelayPreset.FREEFRP.authToken,
    val remotePort: Int? = null,
) {
    /** Effective relay host/IP used for `frpc.toml` and player join strings. */
    fun effectiveAddr(): String =
        if (preset == FrpRelayPreset.CUSTOM) serverAddr.trim() else serverAddr.trim().ifEmpty { preset.serverAddr }

    fun effectiveControlPort(): Int = serverPort

    fun effectiveToken(): String =
        if (preset == FrpRelayPreset.CUSTOM) authToken else authToken.ifEmpty { preset.authToken }

    /** Returns `"<host>:<remotePort>"` when valid, or null when incomplete/invalid. */
    fun publicEndpoint(): String? = remotePort?.let { publicEndpoint(it) }

    /** The address players type: relay host and the server's single [port]. Null when unusable. */
    fun publicEndpoint(port: Int): String? {
        val addr = effectiveAddr()
        if (addr.isBlank() || port !in ServerConfigValidator.MIN_PORT..ServerConfigValidator.MAX_PORT) return null
        return if (addr.contains(':') && !addr.startsWith("[")) "[$addr]:$port" else "$addr:$port"
    }

    /** This config with its public port set to the server's single [port]. */
    fun withPort(port: Int): PublicIpConfig = if (remotePort == port) this else copy(remotePort = port)

    /**
     * Cleans what a person typed or pasted for a custom relay: `frp://host:7000` or `host:7000`
     * in the address field becomes host + control port, and a token pasted with surrounding
     * quotes or spaces is trimmed. Presets are returned unchanged.
     */
    fun normalizedCustom(): PublicIpConfig {
        if (preset != FrpRelayPreset.CUSTOM) return this
        val parsed = RelayAddress.parse(serverAddr)
        return copy(
            serverAddr = parsed.host,
            serverPort = parsed.port ?: serverPort,
            authToken = RelayAddress.cleanToken(authToken),
        )
    }

    /** Applies [nextPreset] while preserving or re-rolling `remotePort` to fit its range. */
    fun withPreset(nextPreset: FrpRelayPreset, random: Random = Random.Default): PublicIpConfig {
        val nextPort = when {
            remotePort != null && remotePort in nextPreset.portRange -> remotePort
            else -> PublicIpPorts.pickNonRoundPort(nextPreset.portRange, random)
        }
        return if (nextPreset == FrpRelayPreset.CUSTOM) {
            copy(
                preset = nextPreset,
                serverAddr = if (preset == FrpRelayPreset.CUSTOM) serverAddr else "",
                serverPort = if (preset == FrpRelayPreset.CUSTOM) serverPort else nextPreset.serverPort,
                authToken = if (preset == FrpRelayPreset.CUSTOM) authToken else "",
                remotePort = nextPort,
            )
        } else {
            copy(
                preset = nextPreset,
                serverAddr = nextPreset.serverAddr,
                serverPort = nextPreset.serverPort,
                authToken = nextPreset.authToken,
                remotePort = nextPort,
            )
        }
    }

    /** Ensures `remotePort` is populated when enabling Public IP for the first time. */
    fun ensureRemotePort(random: Random = Random.Default): PublicIpConfig =
        if (remotePort != null && remotePort in ServerConfigValidator.MIN_PORT..ServerConfigValidator.MAX_PORT) {
            this
        } else {
            copy(remotePort = PublicIpPorts.pickNonRoundPort(preset.portRange, random))
        }
}

object PublicIpPorts {
    /**
     * Picks a port inside [range] avoiding round multiples of 100 and repeated digits when
     * possible, reducing port-squatting collisions on shared public relays.
     */
    fun pickNonRoundPort(range: IntRange, random: Random = Random.Default): Int {
        require(!range.isEmpty()) { "Port range must not be empty" }
        val span = range.last - range.first + 1
        if (span <= 10) return random.nextInt(range.first, range.last + 1)
        repeat(48) {
            val candidate = random.nextInt(range.first, range.last + 1)
            if (isNonRound(candidate)) return candidate
        }
        return random.nextInt(range.first, range.last + 1)
    }

    fun isNonRound(port: Int): Boolean {
        if (port % 100 == 0 || port % 10 == 0) return false
        val text = port.toString()
        if (text.all { it == text.first() }) return false
        if (text.endsWith("777")) return false
        return true
    }
}

/** Parsing of a relay address typed into the custom relay field. Pure; unit-tested. */
object RelayAddress {
    data class Parsed(val host: String, val port: Int?)

    private val SCHEME = Regex("^[A-Za-z][A-Za-z0-9+.-]*://")
    private val BRACKETED = Regex("""^\[([^\]]+)](?::(\d{1,5}))?$""")
    private val HOST_PORT = Regex("""^([^:]+):(\d{1,5})$""")

    fun parse(input: String): Parsed {
        var text = input.trim().replace(SCHEME, "")
        // Drop a path or query someone pasted with the host (e.g. "relay.example.com:7000/").
        text = text.substringBefore('/').substringBefore('?').substringBefore('#').trim()
        BRACKETED.matchEntire(text)?.let { m ->
            return Parsed(m.groupValues[1], m.groupValues[2].toIntOrNull()?.takeIf(::validPort))
        }
        HOST_PORT.matchEntire(text)?.let { m ->
            val port = m.groupValues[2].toIntOrNull()
            if (port != null && validPort(port)) return Parsed(m.groupValues[1], port)
        }
        return Parsed(text, null)
    }

    /** Trims whitespace and one pair of surrounding quotes from a pasted token. */
    fun cleanToken(token: String): String {
        val trimmed = token.trim()
        val unquoted = if (trimmed.length >= 2 &&
            ((trimmed.first() == '"' && trimmed.last() == '"') || (trimmed.first() == '\'' && trimmed.last() == '\''))
        ) {
            trimmed.substring(1, trimmed.length - 1).trim()
        } else {
            trimmed
        }
        return unquoted
    }

    private fun validPort(port: Int): Boolean =
        port in ServerConfigValidator.MIN_PORT..ServerConfigValidator.MAX_PORT
}

/**
 * Parsing of a port typed into a text field. Pure; unit-tested.
 *
 * Accepts ASCII or other Unicode decimal digits with stray spaces (including the no-break
 * spaces some keyboards insert); anything else is not a port.
 */
object PortInput {
    fun parse(text: String): Int? {
        val cleaned = text.filterNot { it.isWhitespace() || it.isISOControl() || it == '\u200B' || it == '\uFEFF' }
        if (cleaned.isEmpty() || cleaned.length > 5) return null
        var value = 0
        for (c in cleaned) {
            val digit = Character.digit(c, 10)
            if (digit < 0) return null
            value = value * 10 + digit
        }
        return value
    }
}

/**
 * Rules for the server's single port, which is both the game's listen port and, with Public IP
 * on, the relay's public port. Pure; unit-tested.
 */
object UnifiedPort {
    private val ANY = ServerConfigValidator.MIN_PORT..ServerConfigValidator.MAX_PORT

    /** Ports the server may use: a shared relay's open range while Public IP is on, else any. */
    fun allowedRange(publicIp: PublicIpConfig): IntRange =
        if (publicIp.enabled && publicIp.preset.isShared) publicIp.preset.portRange else ANY

    /** Null when [text] is a usable port for this server; otherwise what is wrong with it. */
    fun issue(text: String, publicIp: PublicIpConfig): ValidationIssue? {
        val port = PortInput.parse(text) ?: return ValidationIssue.PORT_OUT_OF_RANGE
        return issue(port, publicIp)
    }

    fun issue(port: Int, publicIp: PublicIpConfig): ValidationIssue? = when {
        port !in ANY -> ValidationIssue.PORT_OUT_OF_RANGE
        port !in allowedRange(publicIp) -> ValidationIssue.FRP_PORT_OUTSIDE_RELAY_RANGE
        else -> null
    }

    /** [port] when it fits [publicIp]'s relay, otherwise a fresh non-round port that does. */
    fun fit(port: Int?, publicIp: PublicIpConfig, random: Random = Random.Default): Int {
        val range = allowedRange(publicIp)
        return if (port != null && port in range) {
            port
        } else {
            PublicIpPorts.pickNonRoundPort(if (publicIp.preset.isShared) range else publicIp.preset.portRange, random)
        }
    }

    /**
     * The single port for a profile saved with [gamePort] and [publicIp]. Profiles from before
     * the merge stored a separate public port: while Public IP is on, that public port wins when
     * the relay accepts it (so the address players already have keeps working), then the game
     * port, then a port picked with [random] (seed it per server so every load agrees).
     */
    fun reconcile(gamePort: Int, publicIp: PublicIpConfig, random: Random): Int {
        if (!publicIp.enabled) return gamePort
        val range = allowedRange(publicIp)
        val saved = publicIp.remotePort
        return when {
            saved != null && saved in range -> saved
            gamePort in range -> gamePort
            else -> fit(null, publicIp, random)
        }
    }
}

/** Plain-English reasons for Public IP issues, for console lines outside the UI. Pure; unit-tested. */
object PublicIpIssueText {
    fun describe(issues: List<ValidationIssue>, publicIp: PublicIpConfig, port: Int): String {
        if (issues.isEmpty()) return "relay address or port missing"
        return issues.distinct().joinToString("; ") { issue ->
            when (issue) {
                ValidationIssue.FRP_SERVER_ADDR_REQUIRED -> "relay address is empty"
                ValidationIssue.FRP_SERVER_ADDR_INVALID -> "relay address has spaces or quotes"
                ValidationIssue.FRP_CONTROL_PORT_OUT_OF_RANGE -> "relay control port must be 1–65535"
                ValidationIssue.FRP_REMOTE_PORT_OUT_OF_RANGE, ValidationIssue.PORT_OUT_OF_RANGE ->
                    "port must be 1–65535"
                ValidationIssue.FRP_PORT_OUTSIDE_RELAY_RANGE -> {
                    val range = UnifiedPort.allowedRange(publicIp)
                    "port $port is outside ${publicIp.preset.label}'s open ports ${range.first}–${range.last}"
                }
                ValidationIssue.FRP_TOKEN_INVALID -> "relay token has unsupported characters"
                else -> issue.name
            }
        }
    }
}
