package com.tml.pockethoster.domain

import kotlin.random.Random

/**
 * The one public `frps` relay the app uses: freefrp.com (https://freefrp.com/, checked
 * 2026-12-20: node 140.238.31.98, control port 8000, frps 0.68.0, token public.freefrp.com,
 * open ports 10000–60000, TCP/UDP/HTTP/HTTPS).
 *
 * Ports are first-come-first-served on a shared relay; [PublicIpPorts.pickNonRoundPort] picks a
 * non-round port inside [PORT_RANGE] so another user is less likely to claim it.
 *
 * Earlier builds also offered frp.wo25.net (`wo25`), freefrp.net (`freefrp_net`) and a custom
 * relay (`custom`). Profiles that name any of them load as freefrp.com; see [isLegacyStorageKey]
 * and `UnifiedPort.reconcile`, which moves their port into [PORT_RANGE].
 */
object FreeFrpRelay {
    const val STORAGE_KEY = "freefrp"
    const val LABEL = "freefrp.com"
    const val HOST = "140.238.31.98"
    const val CONTROL_PORT = 8000
    const val TOKEN = "public.freefrp.com"
    val PORT_RANGE: IntRange = 10000..60000

    /** The frps version freefrp.com reports on its page; frpc of the same minor is preferred. */
    const val FRPS_VERSION = "0.68.0"

    /** The one frpc version the app installs and runs (Android and the iOS in-app library): same line as the relay's frps. */
    const val FRPC_VERSION = "0.68.1"

    /** Storage keys of relays earlier builds offered; profiles naming them move to freefrp.com. */
    val LEGACY_STORAGE_KEYS: Set<String> = setOf("wo25", "freefrp_net", "custom")

    fun isLegacyStorageKey(key: String?): Boolean =
        key != null && LEGACY_STORAGE_KEYS.any { it.equals(key.trim(), ignoreCase = true) }
}

/**
 * Per-server reverse-tunnel settings for exposing the server behind carrier-grade NAT using
 * `frpc` (fatedier/frp) against [FreeFrpRelay]. Works identically for both Terraria (`-nogns`)
 * and tModLoader (`-nosteam`) because both listen on TCP `<port>` on every IPv4 address.
 *
 * The server uses ONE port: the game listens on `WorldSettings.port` and the relay opens the
 * same number as the public port. [remotePort] is kept only as a mirror of that port (older
 * profiles stored a separate value; [UnifiedPort.reconcile] folds it in on load).
 */
data class PublicIpConfig(
    val enabled: Boolean = false,
    val remotePort: Int? = null,
) {
    /** Relay host/IP used for `frpc.toml` and player join strings. */
    fun effectiveAddr(): String = FreeFrpRelay.HOST

    fun effectiveControlPort(): Int = FreeFrpRelay.CONTROL_PORT

    fun effectiveToken(): String = FreeFrpRelay.TOKEN

    /** Returns `"<host>:<remotePort>"` when valid, or null when incomplete/invalid. */
    fun publicEndpoint(): String? = remotePort?.let { publicEndpoint(it) }

    /** The address players type: relay host and the server's single [port]. Null when unusable. */
    fun publicEndpoint(port: Int): String? {
        if (port !in ServerConfigValidator.MIN_PORT..ServerConfigValidator.MAX_PORT) return null
        return "${effectiveAddr()}:$port"
    }

    /** This config with its public port set to the server's single [port]. */
    fun withPort(port: Int): PublicIpConfig = if (remotePort == port) this else copy(remotePort = port)

    /** Ensures `remotePort` is populated with a port the relay opens. */
    fun ensureRemotePort(random: Random = Random.Default): PublicIpConfig =
        if (remotePort != null && remotePort in FreeFrpRelay.PORT_RANGE) {
            this
        } else {
            copy(remotePort = PublicIpPorts.pickNonRoundPort(FreeFrpRelay.PORT_RANGE, random))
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
            val digit = c.digitToIntOrNull(10) ?: return null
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

    /** Ports the server may use: the relay's open range while Public IP is on, else any. */
    fun allowedRange(publicIp: PublicIpConfig): IntRange =
        if (publicIp.enabled) FreeFrpRelay.PORT_RANGE else ANY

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
            PublicIpPorts.pickNonRoundPort(if (publicIp.enabled) range else FreeFrpRelay.PORT_RANGE, random)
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
        if (issues.isEmpty()) return "relay port missing"
        return issues.distinct().joinToString("; ") { issue ->
            when (issue) {
                ValidationIssue.FRP_REMOTE_PORT_OUT_OF_RANGE, ValidationIssue.PORT_OUT_OF_RANGE ->
                    "port must be 1–65535"
                ValidationIssue.FRP_PORT_OUTSIDE_RELAY_RANGE -> {
                    val range = UnifiedPort.allowedRange(publicIp)
                    "port $port is outside ${FreeFrpRelay.LABEL}'s open ports ${range.first}–${range.last}"
                }
                else -> issue.name
            }
        }
    }
}
