package com.tml.pockethoster.domain

import kotlin.random.Random

/**
 * Built-in public `frps` relays (plus [CUSTOM] for user-hosted relays).
 *
 * Ports are first-come-first-served on shared public relays; [pickNonRoundPort] chooses a
 * non-round port inside [portRange] so another user is less likely to claim it on reconnect.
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

    companion object {
        fun fromStorageKey(key: String?): FrpRelayPreset =
            entries.firstOrNull { it.storageKey == key } ?: FREEFRP
    }
}

/**
 * Per-server reverse-tunnel settings for exposing the server behind carrier-grade NAT using
 * `frpc` (fatedier/frp) against a public `frps` relay. Works identically for both Terraria
 * (`-nogns`) and tModLoader (`-nosteam`) because both listen on local TCP `127.0.0.1:<port>`.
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
    fun publicEndpoint(): String? {
        val addr = effectiveAddr()
        val rp = remotePort ?: return null
        if (addr.isBlank() || rp !in ServerConfigValidator.MIN_PORT..ServerConfigValidator.MAX_PORT) return null
        return "$addr:$rp"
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
