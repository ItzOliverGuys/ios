@file:OptIn(ExperimentalForeignApi::class)

package com.tml.pockethoster.engine

import com.tml.pockethoster.domain.FreeFrpRelay
import com.tml.pockethoster.domain.FrpcConfigText
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.frpc.native.tph_frpc_available
import com.tml.pockethoster.frpc.native.tph_frpc_call_last_error
import com.tml.pockethoster.frpc.native.tph_frpc_call_start
import com.tml.pockethoster.frpc.native.tph_frpc_call_state
import com.tml.pockethoster.frpc.native.tph_frpc_call_stop
import com.tml.pockethoster.frpc.native.tph_frpc_call_version
import com.tml.pockethoster.linux.FrpLogEvent
import com.tml.pockethoster.linux.FrpLogParser
import com.tml.pockethoster.linux.FRP_RELAY_DROPPED_DETAIL
import com.tml.pockethoster.linux.isSessionLost
import kotlin.concurrent.AtomicInt
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import platform.Foundation.NSFileManager
import platform.posix.SEEK_SET
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fread
import platform.posix.fseeko
import platform.posix.usleep

/**
 * The Public IP tunnel on iOS: frpc (fatedier/frp 0.68, freefrp.com's frps version) linked into the
 * app as a static library (native/frpc-ios, built in CI), since iOS lets an app run no second
 * program. Same `frpc.toml` as Android ([FrpcConfigText]), written to the app's private data folder
 * (not a server folder the user browses). frpc logs to a file next to it; a thread follows that file
 * into the server's console with the same readable notes as Android ([FrpLogParser]).
 */
class IosFrpTunnel(private val paths: DarwinPaths) {
    private val generation = AtomicInt(0)

    val isAvailable: Boolean get() = tph_frpc_available() == 1
    val version: String get() = tph_frpc_call_version()?.toKString().orEmpty()

    /** True while frpc runs. */
    val isRunning: Boolean get() = tph_frpc_call_state() == 1

    /** Starts the tunnel for [server]; [line] gets console lines (text, isError). Returns why it failed, or null. */
    fun start(server: ServerConfig, line: (String, Boolean) -> Unit): String? {
        if (!isAvailable) return "The frp tunnel library is not part of this build (CI builds it into the IPA)."
        stop()
        val dir = "${paths.dataDir}/frp"
        DarwinFs.mkdirs(dir)
        val logFile = "$dir/frpc.log"
        val configFile = "$dir/frpc.toml"
        NSFileManager.defaultManager.removeItemAtPath(logFile, null)
        val port = server.world.port
        if (!DarwinFs.write(configFile, FrpcConfigText.build(server, port, logFile).encodeToByteArray())) return "Could not write frpc.toml"
        if (tph_frpc_call_start(configFile) != 0) {
            return "frpc did not start: " + (tph_frpc_call_last_error()?.toKString().orEmpty().ifEmpty { "unknown error" })
        }
        val gen = generation.addAndGet(1)
        line("Relay: frpc ${version.ifEmpty { "(in-app)" }} connecting to ${FreeFrpRelay.LABEL} for public port $port…", false)
        MonoHost.startThread("frpc-log") { follow(logFile, gen, server, port, line) }
        return null
    }

    fun stop() {
        generation.addAndGet(1)
        tph_frpc_call_stop()
    }

    private fun follow(path: String, gen: Int, server: ServerConfig, port: Int, line: (String, Boolean) -> Unit) {
        var offset = 0L
        val pending = StringBuilder()
        val buffer = ByteArray(8192)
        var reportedExit = false
        var loggedIn = false
        while (generation.value == gen) {
            val file = fopen(path, "rb")
            if (file != null) {
                try {
                    if (fseeko(file, offset, SEEK_SET) == 0) {
                        while (true) {
                            val n = buffer.usePinned { fread(it.addressOf(0), 1u, buffer.size.convert(), file) }.toInt()
                            if (n <= 0) break
                            offset += n
                            pending.append(buffer.decodeToString(0, n))
                        }
                    }
                } finally {
                    fclose(file)
                }
            }
            while (true) {
                val nl = pending.indexOf("\n")
                if (nl < 0) break
                val raw = pending.substring(0, nl).trimEnd('\r')
                pending.deleteRange(0, nl + 1)
                if (raw.isBlank()) continue
                val event = FrpLogParser.parse(raw)
                line("[frpc] ${FrpLogParser.stripAnsi(raw)}", event is FrpLogEvent.Error)
                if (event.isSessionLost(loggedIn)) {
                    // frp's client service reconnects on its own after a drop; stop it instead, so
                    // the tunnel stays down until the next server start (same as Android).
                    if (generation.value == gen) {
                        stop()
                        line("Relay: $FRP_RELAY_DROPPED_DETAIL Players on the Public IP were cut off; same Wi-Fi joins still work.", true)
                    }
                    return
                }
                if (event is FrpLogEvent.LoggedIn) loggedIn = true
                when (event) {
                    is FrpLogEvent.ProxyStarted ->
                        line("Relay: public address ${FreeFrpRelay.HOST}:$port is live (frp proxy ${FrpcConfigText.proxyName(server, port)} → 127.0.0.1:$port)", false)
                    is FrpLogEvent.Error -> line("Relay: ${event.detail}", true)
                    is FrpLogEvent.SessionTrouble -> line("Relay: ${event.detail}", true)
                    is FrpLogEvent.LocalServiceUnreachable -> line("Relay: ${event.detail}", true)
                    else -> Unit
                }
            }
            if (!reportedExit && tph_frpc_call_state() == 2) {
                reportedExit = true
                line("Relay: frpc stopped: ${tph_frpc_call_last_error()?.toKString().orEmpty()}", true)
            }
            usleep(500_000u)
        }
    }

    companion object {
        /**
         * Test Relay Connection (same check as Android): a 3-second TCP connect to freefrp.com's
         * control port. Blocking; returns null when it answered, else why not.
         */
        fun testRelay(): String? = TcpProbe.connect(FreeFrpRelay.HOST, FreeFrpRelay.CONTROL_PORT, timeoutMs = 3000)
    }
}
