package com.tml.pockethoster.linux

import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.UnknownHostException

sealed class RelayProbeResult {
    data class Reachable(
        val host: String,
        val port: Int,
        val latencyMs: Long,
    ) : RelayProbeResult()

    data class Unreachable(
        val host: String,
        val port: Int,
        val reason: String,
    ) : RelayProbeResult()
}

/**
 * Lightweight 3-second TCP connect probe for `frps` relay endpoints.
 * Lets Server Settings -> Network flag offline or ISP-blocked relays before starting a server.
 */
object FrpRelayProbe {
    fun probe(host: String, port: Int, timeoutMs: Int = 3_000): RelayProbeResult {
        val cleanHost = host.trim()
        if (cleanHost.isEmpty() || port !in 1..65535) {
            return RelayProbeResult.Unreachable(cleanHost, port, "Invalid relay host or port")
        }
        val startNs = System.nanoTime()
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(cleanHost, port), timeoutMs)
            }
            val ms = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
            RelayProbeResult.Reachable(cleanHost, port, ms)
        } catch (_: SocketTimeoutException) {
            val secs = (timeoutMs / 1000).coerceAtLeast(1)
            RelayProbeResult.Unreachable(
                cleanHost,
                port,
                "Timed out after ${secs}s (relay offline or blocked by Wi-Fi/ISP)",
            )
        } catch (_: UnknownHostException) {
            RelayProbeResult.Unreachable(cleanHost, port, "DNS lookup failed (unknown host)")
        } catch (_: ConnectException) {
            RelayProbeResult.Unreachable(cleanHost, port, "Connection refused by relay")
        } catch (err: Exception) {
            RelayProbeResult.Unreachable(
                cleanHost,
                port,
                err.message?.takeIf { it.isNotBlank() } ?: err.javaClass.simpleName,
            )
        }
    }
}
