package com.tml.pockethoster.linux

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkshopBridgeLaunchTest {
    private val base = ProotEnvironment(
        prootBinary = File("/lib/libproot.so"),
        loaderBinary = File("/lib/libproot-loader.so"),
        rootfs = File("/files/linux/distros/debian-13"),
        tmpDir = File("/cache/proot/debian-13"),
    )

    @Test
    fun runsBridgeWithLinuxDotnetAndSamePathIpc() {
        val ipc = File("/files/workshop-ipc")
        val inv = WorkshopBridgeLaunch.build(
            base, File("/files/runtimes/dotnet/8.0.22"), File("/files/runtime/workshop-bridge"), ipc,
            File("/cache/workshop-downloads"), File(ipc, "workshop.sock"), "s3cret", null,
        )
        assertTrue("--bind=/files/runtimes/dotnet/8.0.22:/opt/dotnet" in inv.argv)
        assertTrue("--bind=/files/runtime/workshop-bridge:/opt/tml-pocket-hoster/workshop" in inv.argv)
        assertTrue("--bind=/files/workshop-ipc" in inv.argv)
        assertTrue("--bind=/cache/workshop-downloads" in inv.argv)
        assertTrue("DOTNET_SYSTEM_GLOBALIZATION_INVARIANT=1" in inv.argv)
        assertTrue(inv.argv.none { it.startsWith("LD_PRELOAD=") })
        // Secret is passed via guest env var, never exposed in CLI guestCommand.
        assertTrue("${WorkshopBridgeLaunch.SECRET_ENV_VAR}=s3cret" in inv.argv)
        assertTrue("s3cret" !in inv.guestCommand)
        assertEquals(
            listOf("/opt/dotnet/dotnet", "/opt/tml-pocket-hoster/workshop/PocketHoster.Workshop.dll", "/cache/workshop-downloads", "/files/workshop-ipc/workshop.sock"),
            inv.guestCommand,
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun socketMustLiveInTheBoundFolder() {
        WorkshopBridgeLaunch.build(
            base, File("/d"), File("/b"), File("/files/workshop-ipc"), File("/dl"), File("/elsewhere/workshop.sock"), "s", null,
        )
    }

    @Test
    fun bridgeUsesTightFixedMemoryCapAndConservationFlags() {
        val env64 = WorkshopBridgeLaunch.guestEnv(totalRamBytes = 12L * 1024 * 1024 * 1024, is32Bit = false)
        assertEquals("0xc000000", env64["DOTNET_GCHeapHardLimit"])
        assertEquals("9", env64["DOTNET_GCConserveMemory"])
        assertEquals("0", env64["DOTNET_TieredPGO"])
        assertEquals("2", env64["MALLOC_ARENA_MAX"])

        val env32 = WorkshopBridgeLaunch.guestEnv(totalRamBytes = 4L * 1024 * 1024 * 1024, is32Bit = true)
        assertEquals("0xa000000", env32["DOTNET_GCHeapHardLimit"])
    }
}
