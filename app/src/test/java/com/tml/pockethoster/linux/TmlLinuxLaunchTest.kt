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
        assertTrue("HIDE_ANDROID_DEBUG=1" in a)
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

    @Test
    fun runtimeServerAndShimAreAlsoBoundAtTheirHostPaths() {
        // MonoMod dlopen()s libclrjit by the host path it reads in /proc/self/maps.
        val a = TmlLinuxLaunch.build(base, serverDir, dotnetDir, shimDir, 8 * gib).argv
        for (dir in listOf(dotnetDir, serverDir, shimDir)) {
            val user0 = dir.absolutePath
            val dataData = user0.replace("/data/user/0/", "/data/data/")
            assertTrue("--bind=$user0" in a)
            assertTrue("--bind=$user0:$dataData" in a)
        }
        // Nothing is ever bound at /system, so MonoMod's Android test (/data + /system/build.prop) stays false.
        val guestPaths = a.filter { it.startsWith("--bind=") }.map { it.removePrefix("--bind=").substringAfter(':') }
        assertTrue(guestPaths.none { it == "/system" || it.startsWith("/system/") })
        assertEquals(guestPaths.size, guestPaths.toSet().size)
    }

    @Test
    fun hostAliasesCoverBothAndroidSpellingsOfAppData() {
        assertEquals(
            listOf("/data/user/0/p/files/x", "/data/data/p/files/x"),
            TmlLinuxLaunch.hostAliases(File("/data/user/0/p/files/x")).take(2),
        )
        assertEquals(
            listOf("/data/data/p/files/x", "/data/user/0/p/files/x"),
            TmlLinuxLaunch.hostAliases(File("/data/data/p/files/x")).take(2),
        )
    }

    @Test
    fun chosenRamAllocationSetsTheGcLimit() {
        val a = TmlLinuxLaunch.build(base, serverDir, dotnetDir, shimDir, 4 * gib, memoryLimitMb = 3072).argv
        assertTrue("DOTNET_GCHeapHardLimit=0xc0000000" in a)
        val auto = TmlLinuxLaunch.build(base, serverDir, dotnetDir, shimDir, 4 * gib, memoryLimitMb = null).argv
        assertTrue("DOTNET_GCHeapHardLimit=0x80000000" in auto)
        val big = TmlLinuxLaunch.build(base, serverDir, dotnetDir, shimDir, 4 * gib, memoryLimitMb = 99_999).argv
        assertTrue("DOTNET_GCHeapHardLimit=0x400000000" in big)
    }

    @Test
    fun diagnosticsRunWithoutThePreloadAndCheckWhatMonoModChecks() {
        val cmd = TmlLinuxLaunch.diagnosticCommand("8.0.34")
        assertEquals(listOf("/bin/sh", "-c"), cmd.take(2))
        val script = cmd[2]
        assertTrue(script.contains("uname -m"))
        assertTrue(script.contains("/system/build.prop"))
        assertTrue(script.contains("/proc/self/maps"))
        assertTrue(script.contains("/opt/dotnet/shared/Microsoft.NETCore.App/8.0.34/libclrjit.so"))
        assertTrue(script.contains("/opt/dotnet/dotnet --info"))
        val env = TmlLinuxLaunch.diagnosticEnv(4 * gib, 1024)
        assertTrue("LD_PRELOAD" !in env)
        assertEquals("0x40000000", env["DOTNET_GCHeapHardLimit"])
    }

    @Test
    fun preloadFailureAndServerLogExcerpt() {
        assertTrue(TmlLinuxLaunch.isPreloadFailure("ERROR: ld.so: object '/opt/x.so' from LD_PRELOAD cannot be preloaded (cannot open shared object file): ignored."))
        assertTrue(!TmlLinuxLaunch.isPreloadFailure("[hide_android] active in pid 3: hiding /data"))
        val log = listOf(
            "[12:00:01] [Main Thread/INFO] [tML]: Starting tModLoader",
            "[12:00:02] [Main Thread/FATAL] [tML]: Main engine crash",
            "System.TypeInitializationException: The type initializer for 'MonoMod.Core.DetourFactory' threw an exception.",
            " ---> System.PlatformNotSupportedException: Could not open clrjit library",
            "   at MonoMod.Core.Platforms.Runtimes.CoreBaseRuntime.GetJitObject()",
        )
        val ex = TmlLinuxLaunch.exceptionExcerpt(log)
        assertEquals(log[2], ex.first())
        assertEquals(3, ex.size)
        assertTrue(TmlLinuxLaunch.exceptionExcerpt(listOf("all fine")).isEmpty())
    }

    @Test
    fun ramOptimizationEnvVarsEnableLohCompactionAndCapGlibcArenas() {
        val env8g = TmlLinuxLaunch.guestEnv(8 * gib, memoryLimitMb = null, is32Bit = false)
        assertEquals("7", env8g["DOTNET_GCConserveMemory"])
        assertEquals("0x4B", env8g["DOTNET_GCHighMemPercent"])
        assertEquals("0", env8g["DOTNET_TieredPGO"])
        assertEquals("2", env8g["MALLOC_ARENA_MAX"])
        assertEquals("131072", env8g["MALLOC_TRIM_THRESHOLD_"])

        val env4g = TmlLinuxLaunch.guestEnv(4 * gib, memoryLimitMb = null, is32Bit = false)
        assertEquals("8", env4g["DOTNET_GCConserveMemory"])

        val env32 = TmlLinuxLaunch.guestEnv(8 * gib, memoryLimitMb = null, is32Bit = true)
        assertEquals("8", env32["DOTNET_GCConserveMemory"])
    }
}
