package com.tml.pockethoster.service

import java.net.Inet4Address
import java.net.NetworkInterface

/** The phone's address on the local network (Wi-Fi or hotspot), for players on the same network. */
object LocalNetwork {
    const val LOCALHOST = "127.0.0.1"

    /** First private IPv4 address of an interface that is up, preferring Wi-Fi/hotspot; localhost when there is none. */
    fun lanAddress(): String = runCatching {
        val candidates = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .filter { runCatching { it.isUp && !it.isLoopback }.getOrDefault(false) }
            .flatMap { nif -> nif.inetAddresses.toList().filterIsInstance<Inet4Address>().map { nif.name to it } }
            .filter { (_, addr) -> addr.isSiteLocalAddress }
        val preferred = candidates.firstOrNull { (name, _) -> name.startsWith("wlan") || name.startsWith("ap") || name.startsWith("swlan") }
            ?: candidates.firstOrNull()
        preferred?.second?.hostAddress
    }.getOrNull() ?: LOCALHOST

    fun lanEndpoint(port: Int): String = "${lanAddress()}:$port"
}
