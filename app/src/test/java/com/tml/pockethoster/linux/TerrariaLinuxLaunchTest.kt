package com.tml.pockethoster.linux

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TerrariaLinuxLaunchTest {
    private val base = ProotEnvironment(
        prootBinary = File("/data/app/x/lib/arm64/libproot.so"),
        loaderBinary = File("/data/app/x/lib/arm64/libproot-loader.so"),
        rootfs = File("/data/user/0/com.tml.pockethoster/files/linux/distros/debian-13"),
        tmpDir = File("/data/user/0/com.tml.pockethoster/cache/proot/debian-13"),
    )
    private val serverDir = File("/data/user/0/com.tml.pockethoster/files/servers/0d6f5a52-2b4e-4d7e-9f00-3c1a6f2b9e11")
    private val gib = 1024L * 1024 * 1024

    @Test
    fun guestCommandRunsTerrariaServerExeWithMonoAndNoGns() {
        assertEquals(
            listOf("/usr/bin/mono", "TerrariaServer.exe", "-nogns", "-config", "/srv/server/serverconfig.txt"),
            TerrariaLinuxLaunch.guestCommand(),
        )
    }

    @Test
    fun invocationBindsOnlyTheServerFolderAndPreloadsNothing() {
        val inv = TerrariaLinuxLaunch.build(base, serverDir, 8 * gib, memoryLimitMb = 1536)
        val a = inv.argv
        assertTrue("--cwd=/srv/server" in a)
        assertTrue("--bind=${serverDir.absolutePath}:/srv/server" in a)
        assertFalse(a.any { it.contains("/opt/dotnet") || it.contains("hide_android") || it.startsWith("LD_PRELOAD=") })
        assertTrue("MONO_GC_PARAMS=major=marksweep,max-heap-size=1536m" in a)
        assertTrue("TERM=dumb" in a)
        assertEquals(TerrariaLinuxLaunch.guestCommand(), a.takeLast(TerrariaLinuxLaunch.guestCommand().size))
        // Guest variables come after env -i so nothing from Android leaks in.
        assertTrue(a.indexOf("-i") < a.indexOf("MONO_GC_PARAMS=major=marksweep,max-heap-size=1536m"))
    }

    @Test
    fun automaticMemoryFollowsTheSharedRule() {
        val env = TerrariaLinuxLaunch.guestEnv(8 * gib, null)
        assertEquals("major=marksweep,max-heap-size=${MemoryAllocation.effectiveMb(null, 8 * gib)}m", env["MONO_GC_PARAMS"])
    }

    @Test
    fun readyLineIsListeningOnPort() {
        assertTrue(TerrariaLinuxLaunch.isReadyLine("Listening on port 7777"))
        assertTrue(TerrariaLinuxLaunch.isReadyLine(": Listening on port 7778"))
        assertTrue(TerrariaLinuxLaunch.isReadyLine("\uFEFFListening on port 7777"))
        assertFalse(TerrariaLinuxLaunch.isReadyLine("Type 'help' for a list of commands."))
        assertFalse(TerrariaLinuxLaunch.isReadyLine("12.0% - Generating world terrain - 45.3%"))
        assertFalse(TerrariaLinuxLaunch.isReadyLine("Not Listening on port 7777"))
    }

    @Test
    fun capsGlibcArenasToReduceNativeMemoryOverhead() {
        val env = TerrariaLinuxLaunch.guestEnv(8 * gib, null)
        assertEquals("2", env["MALLOC_ARENA_MAX"])
        assertEquals("131072", env["MALLOC_TRIM_THRESHOLD_"])
    }
}
