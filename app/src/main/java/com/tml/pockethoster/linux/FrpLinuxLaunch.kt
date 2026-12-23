package com.tml.pockethoster.linux

import com.tml.pockethoster.domain.FreeFrpRelay
import com.tml.pockethoster.domain.FrpcConfigText
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.domain.ServerPort
import java.io.File
import java.nio.file.Files

/** Finds the `frpc` binary inside an extracted `fatedier/frp` install folder. */
object FrpClientLocator {
    const val BINARY_NAME = "frpc"

    fun findBinary(installDir: File): File? {
        if (!installDir.isDirectory || Files.isSymbolicLink(installDir.toPath())) return null
        val direct = File(installDir, BINARY_NAME)
        if (direct.isFile && !Files.isSymbolicLink(direct.toPath())) return direct
        val subdirs = installDir.listFiles()
            ?.filter { it.isDirectory && !Files.isSymbolicLink(it.toPath()) }
            ?.sortedBy { it.name }
            .orEmpty()
        for (sub in subdirs) {
            val candidate = File(sub, BINARY_NAME)
            if (candidate.isFile && !Files.isSymbolicLink(candidate.toPath())) return candidate
        }
        return null
    }
}

/**
 * Builds the `frpc.toml` config and PRoot command that runs `frpc` inside the server's Linux
 * distribution alongside either Terraria (`-nogns`) or tModLoader (`-nosteam`).
 *
 * PRoot is needed to execute it at all: Android (targetSdk 29+) refuses to exec a file the app
 * downloaded into its own storage, and only the bundled PRoot loader in nativeLibraryDir can start
 * it. PRoot does not isolate the network, so `127.0.0.1:<localPort>` reaches the game server.
 * Pure Kotlin; unit-tested.
 */
object FrpLinuxLaunch {
    const val FRP_BIN_GUEST_DIR = "/opt/tml-pocket-hoster/frp"
    const val FRP_CFG_GUEST_DIR = "/opt/tml-pocket-hoster/frp-cfg"
    const val CONFIG_FILE = "frpc.toml"

    fun proxyName(server: ServerConfig, remotePort: Int): String = FrpcConfigText.proxyName(server, remotePort)

    /**
     * The server uses one port: the game listens on `world.port` (serverconfig.txt `port=` and
     * the `-port` launch argument, see [ServerPort]) and the relay opens the same number publicly,
     * so players join `<relay>:<port>`.
     *
     * Every key here is one frpc 0.68 (freefrp.com's frps version) already reads: frpc rejects
     * unknown keys, so newer-only options such as `transport.wireProtocol` are left out.
     * - `transport.tcpMux = true`: freefrp.com runs frps with its default (tcpMux on); frpc must
     *   match or login fails, so it cannot be turned off from this side.
     * - `transport.poolCount = 1`: one work connection is ready before a player connects.
     * - no `useEncryption` / `useCompression` / `bandwidthLimit`: game data is already compressed
     *   and the control connection is TLS; a bandwidth limit would only slow tile data.
     */
    fun buildConfigToml(server: ServerConfig): String = FrpcConfigText.build(server, ServerPort.of(server))

    const val LOCAL_IP = FrpcConfigText.LOCAL_IP

    /**
     * Variables for frpc inside the guest. `GODEBUG=asyncpreemptoff=1` stops the Go runtime from
     * signalling its own threads (SIGURG) every few milliseconds; under PRoot every signal is a
     * ptrace stop, so this trims overhead while frpc copies tile data. A mitigation, not a proven
     * fix.
     */
    fun guestEnv(): Map<String, String> = linkedMapOf("GODEBUG" to "asyncpreemptoff=1")

    /** The console line shown once frpc reports the proxy started. */
    fun startedLine(server: ServerConfig): String {
        val port = ServerPort.of(server)
        return "Relay: frp proxy ${proxyName(server, port)} started on ${FreeFrpRelay.LABEL}:$port -> $LOCAL_IP:$port"
    }

    fun binds(frpcBinary: File, configDir: File): List<Bind> = listOf(
        Bind(frpcBinary.parentFile!!.absolutePath, FRP_BIN_GUEST_DIR),
        Bind(configDir.absolutePath, FRP_CFG_GUEST_DIR),
    )

    fun build(base: ProotEnvironment, frpcBinary: File, configDir: File): ProotInvocation {
        val env = base.copy(extraBinds = base.extraBinds + binds(frpcBinary, configDir))
        val command = listOf(
            "$FRP_BIN_GUEST_DIR/${frpcBinary.name}",
            "-c",
            "$FRP_CFG_GUEST_DIR/$CONFIG_FILE",
        )
        return ProotCommandBuilder.build(env, command, guestEnv(), workDir = FRP_CFG_GUEST_DIR)
    }

}

/**
 * Which installed frpc to run and how it compares with freefrp.com's frps. Pure; unit-tested.
 *
 * frp asks that frps is never older than frpc ("upgrade frps first, then frpc"). freefrp.com
 * runs frps [FreeFrpRelay.FRPS_VERSION]. frpc 0.72.0 and later carry fatedier/yamux 0.3.x, which
 * ends the whole relay session when one write to the relay stays blocked for 10 s (yamux commit
 * 377c6b4, `ConnectionWriteTimeout`); per frp's v0.72.0 notes, frps before 0.72 keeps a failed
 * session's streams until its keepalive times out, so a player in the middle of a join can sit
 * on a stream that carries no more data. frpc 0.68–0.70 use the same yamux build as frps 0.68.
 * This is the leading suspect for joins stalling on tile data, not a confirmed cause.
 */
object FrpcVersion {
    /** frpc minor versions from which the multiplexer drops the session on a 10 s blocked write. */
    private const val WRITE_DEADLINE_MINOR = 72

    private fun parts(version: String): List<Int> =
        version.trim().removePrefix("v").substringBefore('-').split('.').map { it.toIntOrNull() ?: -1 }

    private fun minorKey(version: String): Pair<Int, Int>? {
        val p = parts(version)
        if (p.size < 2 || p[0] < 0 || p[1] < 0) return null
        return p[0] to p[1]
    }

    /** True when [frpc] is the same major.minor as [frps]. */
    fun sameMinor(frpc: String, frps: String = FreeFrpRelay.FRPS_VERSION): Boolean {
        val a = minorKey(frpc) ?: return false
        return a == minorKey(frps)
    }

    /**
     * The best of [installed] versions for freefrp.com: the newest of the relay's own minor,
     * otherwise the newest one that is not newer than the relay, otherwise the oldest.
     */
    fun pick(installed: List<String>, frps: String = FreeFrpRelay.FRPS_VERSION): String? {
        if (installed.isEmpty()) return null
        val cmp = Comparator<String> { x, y -> compare(x, y) }
        installed.filter { sameMinor(it, frps) }.maxWithOrNull(cmp)?.let { return it }
        installed.filter { compare(it, frps) <= 0 }.maxWithOrNull(cmp)?.let { return it }
        return installed.minWithOrNull(cmp)
    }

    /** A console note when [frpc] is not the relay's version; null when it matches. */
    fun note(frpc: String, frps: String = FreeFrpRelay.FRPS_VERSION): String? {
        if (sameMinor(frpc, frps)) return null
        val key = minorKey(frpc) ?: return null
        val newer = compare(frpc, frps) > 0
        return buildString {
            append("frpc $frpc is ${if (newer) "newer" else "older"} than ${FreeFrpRelay.LABEL}'s frps $frps.")
            if (newer && key.first == 0 && key.second >= WRITE_DEADLINE_MINOR) {
                append(" frpc 0.72+ ends the whole relay session when one upload to the relay stalls for 10 s, which can leave a joining player waiting on tile data.")
            }
            append(" Install frpc $frps in Settings → Installations for the best match.")
        }
    }

    fun compare(a: String, b: String): Int {
        val x = parts(a)
        val y = parts(b)
        for (i in 0 until maxOf(x.size, y.size)) {
            val c = (x.getOrElse(i) { 0 }).compareTo(y.getOrElse(i) { 0 })
            if (c != 0) return c
        }
        return 0
    }
}
