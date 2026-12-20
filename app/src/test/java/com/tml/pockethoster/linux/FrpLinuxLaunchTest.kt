package com.tml.pockethoster.linux

import com.tml.pockethoster.domain.FrpRelayPreset
import com.tml.pockethoster.domain.PublicIpConfig
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.domain.ServerSoftware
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
            port = 7777,
            publicIp = PublicIpConfig(enabled = true, remotePort = 42713),
        )
        val toml = FrpLinuxLaunch.buildConfigToml(terraria)
        assertTrue(toml.contains("serverAddr = \"140.238.31.98\""))
        assertTrue(toml.contains("serverPort = 8000"))
        assertTrue(toml.contains("auth.method = \"token\""))
        assertTrue(toml.contains("auth.token = \"public.freefrp.com\""))
        assertTrue(toml.contains("loginFailExit = false"))
        assertTrue(toml.contains("name = \"tml-a1b2c3d4-42713\""))
        assertTrue(toml.contains("localIP = \"127.0.0.1\""))
        assertTrue(toml.contains("localPort = 7777"))
        assertTrue(toml.contains("remotePort = 42713"))

        val tmlCustomNoToken = server(
            ServerSoftware.TMODLOADER,
            port = 7780,
            publicIp = PublicIpConfig(
                enabled = true,
                preset = FrpRelayPreset.CUSTOM,
                serverAddr = "relay.example.net",
                serverPort = 7000,
                authToken = "",
                remotePort = 32147,
            ),
        )
        val customToml = FrpLinuxLaunch.buildConfigToml(tmlCustomNoToken)
        assertTrue(customToml.contains("serverAddr = \"relay.example.net\""))
        assertTrue(customToml.contains("serverPort = 7000"))
        assertFalse(customToml.contains("auth.method"))
        assertTrue(customToml.contains("localPort = 7780"))
        assertTrue(customToml.contains("remotePort = 32147"))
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
}
