package com.tml.pockethoster.linux

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProotCommandBuilderTest {
    private val env = ProotEnvironment(
        prootBinary = File("/data/app/x/lib/arm64/libproot.so"),
        loaderBinary = File("/data/app/x/lib/arm64/libproot-loader.so"),
        rootfs = File("/data/user/0/app/files/x/debian-13"),
        tmpDir = File("/data/user/0/app/cache/proot-tmp"),
    )

    @Test
    fun buildsProotDistroStyleArguments() {
        val inv = ProotCommandBuilder.build(env, listOf("dpkg", "--print-architecture"))
        val a = inv.argv
        assertEquals("/data/app/x/lib/arm64/libproot.so", a[0])
        listOf("--kill-on-exit", "--link2symlink", "-L", "-0", "--rootfs=/data/user/0/app/files/x/debian-13", "--cwd=/root",
            "--bind=/dev", "--bind=/proc", "--bind=/sys", "--bind=/dev/urandom:/dev/random", "--bind=/proc/self/fd:/dev/fd",
            "--bind=/data/user/0/app/cache/proot-tmp:/tmp").forEach { assertTrue(it, it in a) }
        // Guest command runs under env -i with the clean guest environment, last.
        val envAt = a.indexOf("/usr/bin/env")
        assertEquals("-i", a[envAt + 1])
        assertTrue("PATH=${ProotCommandBuilder.GUEST_PATH}" in a)
        assertTrue("DEBIAN_FRONTEND=noninteractive" in a)
        assertEquals(listOf("dpkg", "--print-architecture"), a.takeLast(2))
        assertEquals(listOf("dpkg", "--print-architecture"), inv.guestCommand)
    }

    @Test
    fun processEnvPointsAtUnbundledLoader() {
        val inv = ProotCommandBuilder.build(env, listOf("true"))
        assertEquals("/data/app/x/lib/arm64/libproot-loader.so", inv.processEnv["PROOT_LOADER"])
        assertEquals("/data/user/0/app/cache/proot-tmp", inv.processEnv["PROOT_TMP_DIR"])
        assertFalse(inv.processEnv.containsKey("LD_PRELOAD"))
    }

    @Test
    fun extraBindsAndGuestEnvOverride() {
        val e = env.copy(extraBinds = listOf(Bind("/files/runtimes/dotnet/8.0.34", ProotCommandBuilder.DOTNET_GUEST_DIR)), bindDevFd = false)
        val inv = ProotCommandBuilder.build(e, listOf("/opt/dotnet/dotnet", "--info"), mapOf("DOTNET_gcServer" to "0", "LANG" to "en_US.UTF-8"), workDir = "/tmp")
        assertTrue("--bind=/files/runtimes/dotnet/8.0.34:/opt/dotnet" in inv.argv)
        assertFalse("--bind=/proc/self/fd:/dev/fd" in inv.argv)
        assertTrue("--cwd=/tmp" in inv.argv)
        assertTrue("DOTNET_gcServer=0" in inv.argv)
        assertTrue("LANG=en_US.UTF-8" in inv.argv)
        assertFalse("LANG=C.UTF-8" in inv.argv.subList(inv.argv.indexOf("/usr/bin/env"), inv.argv.size))
    }

    @Test
    fun sameHostAndGuestBindIsShort() {
        assertEquals("--bind=/sdcard", Bind("/sdcard").argument)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsEmptyCommand() {
        ProotCommandBuilder.build(env, emptyList())
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNulInCommand() {
        ProotCommandBuilder.build(env, listOf("echo", "a\u0000b"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsBadVariableName() {
        ProotCommandBuilder.build(env, listOf("true"), mapOf("A=B" to "c"))
    }
}
