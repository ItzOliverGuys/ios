package com.tml.pockethoster.linux

import com.tml.pockethoster.domain.PublicIpConfig
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.domain.ServerPort
import com.tml.pockethoster.domain.TerrariaServerConfigGenerator
import com.tml.pockethoster.domain.WorldDifficulty
import com.tml.pockethoster.domain.WorldSettings
import com.tml.pockethoster.domain.WorldSize
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FrpLinuxLaunchTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun server(software: ServerSoftware, port: Int = 7777, publicIp: PublicIpConfig) = ServerConfig(
        id = "a1b2c3d4-0000-0000-0000-000000000001",
        name = "Test",
        software = software,
        version = "1.0",
        world = WorldSettings("World", WorldSize.SMALL, WorldDifficulty.NORMAL, "", 8, port),
        createdAt = 1L,
        publicIp = publicIp,
    )

    @Test
    fun locatorFindsDirectOrNestedFrpcBinary() {
        val directDir = tempFolder.newFolder("frp-direct")
        val directBin = File(directDir, "frpc").apply { writeText("bin") }
        assertEquals(directBin, FrpClientLocator.findBinary(directDir))

        val nestedRoot = tempFolder.newFolder("frp-nested")
        val sub = File(nestedRoot, "frp_0.68.0_linux_arm64").apply { mkdirs() }
        val nestedBin = File(sub, "frpc").apply { writeText("bin") }
        assertEquals(nestedBin, FrpClientLocator.findBinary(nestedRoot))

        val empty = tempFolder.newFolder("frp-empty")
        assertNull(FrpClientLocator.findBinary(empty))
    }

    @Test
    fun buildsTomlForTerrariaAndTmodloader() {
        val terraria = server(
            ServerSoftware.TERRARIA,
            port = 42713,
            publicIp = PublicIpConfig(enabled = true, remotePort = 42713),
        )
        val toml = FrpLinuxLaunch.buildConfigToml(terraria)
        assertTrue(toml.contains("serverAddr = \"140.238.31.98\""))
        assertTrue(toml.contains("serverPort = 8000"))
        assertTrue(toml.contains("auth.method = \"token\""))
        assertTrue(toml.contains("auth.token = \"public.freefrp.com\""))
        assertTrue(toml.contains("loginFailExit = true"))
        assertFalse(toml.contains("loginFailExit = false"))
        assertTrue(toml.contains("name = \"tml-a1b2c3d4-42713\""))
        assertTrue(toml.contains("localIP = \"127.0.0.1\""))
        assertTrue(toml.contains("localPort = 42713"))
        assertTrue(toml.contains("remotePort = 42713"))

        val lines = toml.lines().map { it.trim() }
        assertTrue("transport.tls.enable = true" in lines)
        assertTrue("transport.tcpMux = true" in lines)
        assertTrue("transport.poolCount = 1" in lines)
        assertTrue("type = \"tcp\"" in lines)
        assertTrue("transport.useEncryption = false" in lines)
        assertTrue("transport.useCompression = false" in lines)
        assertFalse(lines.any { it.contains("bandwidthLimit") })
        // frpc 0.68 rejects keys it does not know (strict config), so no newer-only key may appear.
        assertFalse(lines.any { it.contains("wireProtocol") })

        val tml = server(ServerSoftware.TMODLOADER, port = 32147, publicIp = PublicIpConfig(enabled = true, remotePort = 32147))
        val tmlToml = FrpLinuxLaunch.buildConfigToml(tml)
        assertTrue(tmlToml.contains("serverAddr = \"140.238.31.98\""))
        assertTrue(tmlToml.contains("localPort = 32147"))
        assertTrue(tmlToml.contains("remotePort = 32147"))
    }

    /** Pulls `key = value` from frpc.toml or `key=value` from serverconfig.txt. */
    private fun value(text: String, key: String, sep: String): String? =
        text.lines().map { it.trim() }.firstOrNull { it.startsWith("$key$sep") }?.substringAfter(sep)?.trim()

    @Test
    fun serverConfigLaunchArgsAndFrpcAllUseTheSamePort() {
        for (software in listOf(ServerSoftware.TERRARIA, ServerSoftware.TMODLOADER)) {
            for (port in listOf(10000, 27183, 60000)) {
                // A stale remotePort from an old profile must not win over the single port.
                val s = server(software, port = port, publicIp = PublicIpConfig(enabled = true, remotePort = 42713))
                val config = TerrariaServerConfigGenerator.buildConfigText(s, File("/srv/server/SaveData/Worlds"), File("/srv/server/SaveData/Mods"))
                val toml = FrpLinuxLaunch.buildConfigToml(s)
                val listen = value(config, "port", "=")
                val local = value(toml, "localPort", " = ")
                val remote = value(toml, "remotePort", " = ")
                assertEquals(port.toString(), listen)
                assertEquals(listen, local)
                assertEquals(listen, remote)
                assertEquals(port, ServerPort.of(s))
                assertEquals("\"127.0.0.1\"", value(toml, "localIP", " = "))
                assertEquals(
                    "Relay: frp proxy tml-a1b2c3d4-$port started on freefrp.com:$port -> 127.0.0.1:$port",
                    FrpLinuxLaunch.startedLine(s),
                )
            }
        }
        // Neither launch passes -port, so serverconfig.txt's port= is the only listen port.
        assertFalse("-port" in TmlLinuxLaunch.guestCommand())
        assertFalse("-port" in TerrariaLinuxLaunch.guestCommand())
        assertTrue(TmlLinuxLaunch.guestCommand().containsAll(listOf("-config", TmlLinuxLaunch.guestPath("serverconfig.txt"))))
        assertTrue(TerrariaLinuxLaunch.guestCommand().containsAll(listOf("-config", TerrariaLinuxLaunch.guestPath("serverconfig.txt"))))
    }

    @Test
    fun prootCommandBindsBinaryAndConfig() {
        val root = tempFolder.newFolder("env")
        val frpBin = File(root, "frp/frpc").apply {
            parentFile!!.mkdirs()
            writeText("elf")
        }
        val cfgDir = File(root, "cfg").apply { mkdirs() }
        val base = ProotEnvironment(
            prootBinary = File(root, "libproot.so"),
            loaderBinary = File(root, "libproot-loader.so"),
            rootfs = File(root, "rootfs"),
            tmpDir = File(root, "tmp"),
        )
        val invocation = FrpLinuxLaunch.build(base, frpBin, cfgDir)
        assertTrue("--bind=${frpBin.parentFile!!.absolutePath}:${FrpLinuxLaunch.FRP_BIN_GUEST_DIR}" in invocation.argv)
        assertTrue("--bind=${cfgDir.absolutePath}:${FrpLinuxLaunch.FRP_CFG_GUEST_DIR}" in invocation.argv)
        assertEquals(
            listOf("${FrpLinuxLaunch.FRP_BIN_GUEST_DIR}/frpc", "-c", "${FrpLinuxLaunch.FRP_CFG_GUEST_DIR}/${FrpLinuxLaunch.CONFIG_FILE}"),
            invocation.guestCommand,
        )
        assertTrue("GODEBUG=asyncpreemptoff=1" in invocation.argv)
    }

    @Test
    fun logParserRecognizesLoginProxyStartAndPortConflict() {
        assertEquals(
            FrpLogEvent.LoggedIn,
            FrpLogParser.parse("\u001B[1;34m2026/12/20 04:00:00 [I] [service.go:292] login to server success, get run id [abc]\u001B[0m"),
        )
        assertEquals(
            FrpLogEvent.ProxyStarted,
            FrpLogParser.parse("2026/12/20 04:00:01 [I] [proxy_wrapper.go:196] [tml-a1b2c3d4-42713] start proxy success"),
        )
        val conflict = FrpLogParser.parse("2026/12/20 04:00:01 [W] [control.go:167] [tml-a1b2c3d4-42713] start error: port already used")
        assertNotNull(conflict)
        assertTrue((conflict as FrpLogEvent.Error).portConflict)

        val failed = FrpLogParser.parse("2026/12/20 04:00:01 [W] [service.go:180] login to server failed: dial tcp: connection refused")
        assertNotNull(failed)
        assertFalse((failed as FrpLogEvent.Error).portConflict)
    }

    @Test
    fun tomlUsesTheServersSinglePortEvenWhenAnOldRemotePortIsStored() {
        val legacy = server(
            ServerSoftware.TMODLOADER,
            port = 27100,
            publicIp = PublicIpConfig(enabled = true, remotePort = 42713),
        )
        val lines = FrpLinuxLaunch.buildConfigToml(legacy).lines().map { it.trim() }
        assertTrue("localPort = 27100" in lines)
        assertTrue("remotePort = 27100" in lines)
        assertFalse(lines.any { it.contains("42713") })
    }

    @Test
    fun parserExplainsCommonRelayFailures() {
        val token = FrpLogParser.parse(
            "2026/12/20 04:00:01 [W] [client/service.go:380] connect to server error: token in login doesn't match token from configuration",
        )
        assertTrue((token as FrpLogEvent.Error).detail.contains("auth token"))


        val dns = FrpLogParser.parse(
            "2026/12/20 04:00:01 [W] [client/service.go:380] connect to server error: dial tcp: lookup relay.invalid: no such host",
        )
        assertTrue((dns as FrpLogEvent.Error).detail.contains("relay address"))

        val refused = FrpLogParser.parse(
            "2026/12/20 04:00:01 [W] [client/service.go:380] connect to server error: dial tcp 203.0.113.5:7000: connect: connection refused",
        )
        assertTrue((refused as FrpLogEvent.Error).detail.contains("control port 8000"))

        val unauthorized = FrpLogParser.parse("2026/12/20 04:00:01 [W] [control.go:172] [tml-x-32100] start error: 端口未授权")
        assertTrue((unauthorized as FrpLogEvent.Error).portConflict)
    }

    @Test
    fun parserFlagsLocalServiceFailuresAndSessionDrops() {
        val local = FrpLogParser.parse(
            "2026/12/20 04:00:05 [E] [proxy/proxy.go:240] [tml-a1b2c3d4-27183] connect to local service [127.0.0.1:27183] error: dial tcp 127.0.0.1:27183: connect: connection refused",
        )
        assertTrue(local is FrpLogEvent.LocalServiceUnreachable)
        assertTrue((local as FrpLogEvent.LocalServiceUnreachable).detail.contains("127.0.0.1:27183"))
        assertTrue(local.detail.contains("connection refused"))

        assertEquals(FrpLogEvent.Connecting, FrpLogParser.parse("2026/12/20 04:00:00 [I] [client/service.go:369] try to connect to server..."))
        assertTrue(FrpLogParser.parse("2026/12/20 04:01:00 [W] [client/control.go:272] heartbeat timeout") is FrpLogEvent.SessionTrouble)
        assertTrue(
            FrpLogParser.parse("2026/12/20 04:01:00 [W] [client/control.go:128] start new connection to server error: session shutdown")
                is FrpLogEvent.SessionTrouble,
        )
        assertTrue(
            FrpLogParser.parse("2026/12/20 04:01:00 [W] [client/control.go:141] work connection write to server error: i/o deadline reached")
                is FrpLogEvent.SessionTrouble,
        )
        // No auto-reconnect: after a login, a reconnect attempt or a heartbeat timeout means the
        // session is lost (the app stops frpc); a stalled work connection alone does not.
        val connecting = FrpLogParser.parse("2026/12/20 04:00:00 [I] [client/service.go:369] try to connect to server...")
        assertFalse(connecting.isSessionLost(loggedIn = false))
        assertTrue(connecting.isSessionLost(loggedIn = true))
        assertTrue(FrpLogParser.parse("2026/12/20 04:01:00 [W] [client/control.go:272] heartbeat timeout").isSessionLost(loggedIn = true))
        assertFalse(
            FrpLogParser.parse("2026/12/20 04:01:00 [W] [client/control.go:128] start new connection to server error: session shutdown")
                .isSessionLost(loggedIn = true),
        )
        val exists = FrpLogParser.parse("2026/12/20 04:00:01 [W] [client/control.go:172] [tml-a1b2c3d4-27183] start error: proxy [tml-a1b2c3d4-27183] already exists")
        assertTrue((exists as FrpLogEvent.Error).detail.contains("last run"))
        assertNull(FrpLogParser.parse("2026/12/20 04:00:01 [D] [proxy/proxy.go:250] join connections closed"))
    }

    @Test
    fun frpcVersionPrefersTheRelaysOwnMinor() {
        assertTrue(FrpcVersion.sameMinor("0.68.1"))
        assertTrue(FrpcVersion.sameMinor("v0.68.0"))
        assertFalse(FrpcVersion.sameMinor("0.72.1"))
        assertEquals("0.68.1", FrpcVersion.pick(listOf("0.72.1", "0.68.0", "0.68.1")))
        assertEquals("0.67.0", FrpcVersion.pick(listOf("0.72.1", "0.67.0")))
        assertEquals("0.70.1", FrpcVersion.pick(listOf("0.72.1", "0.70.1")))
        assertNull(FrpcVersion.pick(emptyList()))

        assertNull(FrpcVersion.note("0.68.1"))
        val newer = FrpcVersion.note("0.72.1")!!
        assertTrue(newer.contains("newer"))
        assertTrue(newer.contains("10 s"))
        assertTrue(newer.contains("0.68.0"))
        val older = FrpcVersion.note("0.66.0")!!
        assertTrue(older.contains("older"))
        assertFalse(older.contains("10 s"))
        assertTrue(FrpcVersion.compare("0.72.1", "0.68.0") > 0)
        assertTrue(FrpcVersion.compare("0.68.0", "0.68.1") < 0)
        assertEquals(0, FrpcVersion.compare("v0.68.0", "0.68.0"))
    }
}
