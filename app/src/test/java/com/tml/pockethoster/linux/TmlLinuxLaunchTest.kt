package com.tml.pockethoster.linux

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TmlLinuxLaunchTest {
    private val base = ProotEnvironment(
        prootBinary = File("/data/app/x/lib/arm64/libproot.so"),
        loaderBinary = File("/data/app/x/lib/arm64/libproot-loader.so"),
        rootfs = File("/data/user/0/com.tml.pockethoster/files/linux/distros/debian-13"),
        tmpDir = File("/data/user/0/com.tml.pockethoster/cache/proot/debian-13"),
    )
    private val serverDir = File("/data/user/0/com.tml.pockethoster/files/servers/0d6f5a52-2b4e-4d7e-9f00-3c1a6f2b9e11")
    private val dotnetDir = File("/data/user/0/com.tml.pockethoster/files/runtimes/dotnet/8.0.22")
    private val shimDir = File("/data/user/0/com.tml.pockethoster/files/linux/tools/hide_android")

    private val gib = 1024L * 1024 * 1024
    private val mib = 1024L * 1024

    @Test
    fun guestCommandIsTheProvenRecipe() {
        assertEquals(
            listOf(
                "/opt/dotnet/dotnet", "tModLoader.dll", "-server", "-nosteam",
                "-config", "/srv/server/serverconfig.txt",
                "-tmlsavedirectory", "/srv/server/SaveData",
            ),
            TmlLinuxLaunch.guestCommand(),
        )
    }

    @Test
    fun invocationBindsServerRuntimeAndShimAndRunsFromServerFolder() {
        val inv = TmlLinuxLaunch.build(base, serverDir, dotnetDir, shimDir, 8 * gib)
        val a = inv.argv
        assertTrue("--cwd=/srv/server" in a)
        assertTrue("--bind=${dotnetDir.absolutePath}:/opt/dotnet" in a)
        assertTrue("--bind=${shimDir.absolutePath}:/opt/tml-pocket-hoster/shim" in a)
        assertTrue("--bind=${serverDir.absolutePath}:/srv/server" in a)
        assertTrue("--kill-on-exit" in a)
        // Environment for the server inside the guest, after env -i.
        val envAt = a.indexOf("/usr/bin/env")
        assertEquals("-i", a[envAt + 1])
        assertTrue("LD_PRELOAD=/opt/tml-pocket-hoster/shim/hide_android.so" in a)
        assertTrue("DOTNET_ROOT=/opt/dotnet" in a)
        assertTrue("DOTNET_gcServer=0" in a)
        assertTrue("DOTNET_GCHeapHardLimit=0x100000000" in a)
        assertTrue("TERM=dumb" in a)
        // Exactly one TERM, the server command last.
        assertEquals(1, a.count { it.startsWith("TERM=") })
        assertEquals(TmlLinuxLaunch.guestCommand(), a.takeLast(8))
        // Nothing Android leaks into PRoot's own environment.
        assertTrue(inv.processEnv.keys.none { it == "LD_PRELOAD" })
    }

    @Test
    fun gcLimitIsHalfOfRamRoundedAndClamped() {
        assertEquals("0x" + java.lang.Long.toHexString(2 * gib), TmlLinuxLaunch.gcHeapHardLimit(4 * gib))
        // 6 GB -> 3 GiB
        assertEquals("0x" + java.lang.Long.toHexString(3 * gib), TmlLinuxLaunch.gcHeapHardLimit(6 * gib))
        // 3.6 GB phone -> 1.8 GB rounded down to 256 MiB = 1792 MiB
        assertEquals("0x" + java.lang.Long.toHexString(1792 * mib), TmlLinuxLaunch.gcHeapHardLimit(3_865_470_566L))
        // Large devices cap at 4 GiB; tiny ones keep the 768 MiB floor; unknown RAM -> 2 GiB.
        assertEquals("0x100000000", TmlLinuxLaunch.gcHeapHardLimit(16 * gib))
        assertEquals("0x" + java.lang.Long.toHexString(768 * mib), TmlLinuxLaunch.gcHeapHardLimit(1 * gib))
        assertEquals("0x80000000", TmlLinuxLaunch.gcHeapHardLimit(null))
    }

    @Test
    fun describeQuotesOnlyWhatNeedsIt() {
        val inv = TmlLinuxLaunch.build(base, serverDir, dotnetDir, shimDir, 8 * gib)
        val line = TmlLinuxLaunch.describe(inv)
        assertTrue(line.startsWith("/data/app/x/lib/arm64/libproot.so --kill-on-exit"))
        assertTrue(line.endsWith("/opt/dotnet/dotnet tModLoader.dll -server -nosteam -config /srv/server/serverconfig.txt -tmlsavedirectory /srv/server/SaveData"))
    }
}
