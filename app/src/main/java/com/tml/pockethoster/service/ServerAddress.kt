package com.tml.pockethoster.service

import com.tml.pockethoster.domain.ServerConfig

/**
 * The one address shown for a server anywhere in the app. Players should never have to
 * reconcile several IPs (LAN, configured public, live tunnel) by themselves: every screen
 * shows [Endpoint.text] for a server, and [Endpoint.kind] says whether it is the live one.
 *
 * Priority:
 * 1. the live public address while this server runs and its tunnel is connected,
 * 2. the configured public endpoint (Public IP turned on),
 * 3. the phone's LAN endpoint.
 */
object ServerAddress {
    enum class Kind {
        /** The tunnel's address right now, while this server is running. */
        LIVE_PUBLIC,

        /** The configured relay address; it works once the server runs with Public IP on. */
        PUBLIC,

        /** The phone's local network address; for players on the same Wi-Fi. */
        LAN,
    }

    data class Endpoint(val text: String, val kind: Kind) {
        val isLive: Boolean get() = kind == Kind.LIVE_PUBLIC
    }

    fun of(server: ServerConfig, status: ServerRunStatus? = null): Endpoint {
        val isThisServerActive = status != null && status.activeServerId == server.id
        val livePublic = status?.publicAddress
            ?.takeIf { isThisServerActive && it.isNotBlank() && status.tunnelState == TunnelState.CONNECTED }
        if (livePublic != null) return Endpoint(livePublic, Kind.LIVE_PUBLIC)
        val configured = server.publicIp.takeIf { it.enabled }?.publicEndpoint(server.world.port)
        if (configured != null) return Endpoint(configured, Kind.PUBLIC)
        return Endpoint(LocalNetwork.lanEndpoint(server.world.port), Kind.LAN)
    }
}
