package com.tml.pockethoster.linux

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ProotAvailabilityTest {
    private lateinit var dir: File
    private lateinit var env: ProotEnvironment

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("proot-avail").toFile()
        val lib = File(dir, "lib/arm64").apply { mkdirs() }
        File(lib, ProotRunner.PROOT_LIB).writeText("x")
        File(lib, ProotRunner.LOADER_LIB).writeText("x")
        val rootfs = File(dir, "rootfs").apply { File(this, "usr").mkdirs() }
        env = ProotEnvironment(File(lib, ProotRunner.PROOT_LIB), File(lib, ProotRunner.LOADER_LIB), rootfs, File(dir, "tmp"))
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    @Test
    fun arm64BuildOnArm64DeviceIsAvailable() {
        assertEquals(ProotAvailability.Available, ProotRunner.availability(env, listOf("arm64-v8a", "armeabi-v7a"), appAbi = "arm64-v8a"))
        // Unknown app ABI (JVM, sandbox) keeps the old behaviour.
        assertEquals(ProotAvailability.Available, ProotRunner.availability(env, listOf("arm64-v8a")))
    }

    @Test
    fun armeabiV7aBuildIsAvailableOnArmDevices() {
        assertEquals(ProotAvailability.Available, ProotRunner.availability(env, listOf("arm64-v8a", "armeabi-v7a", "armeabi"), appAbi = "armeabi-v7a"))
        assertEquals(ProotAvailability.Available, ProotRunner.availability(env, listOf("armeabi-v7a", "armeabi"), appAbi = "armeabi-v7a"))
    }

    @Test
    fun x86BuildReportsUnsupportedAbi() {
        val a = ProotRunner.availability(env, listOf("x86_64", "x86"), appAbi = "x86")
        assertTrue(a is ProotAvailability.Unavailable)
        a as ProotAvailability.Unavailable
        assertTrue(a.unsupportedAbi)
        assertTrue(a.reason, a.reason.startsWith("PRoot not available on this ABI"))
        assertTrue(a.reason.contains("x86"))
    }

    @Test
    fun runnerOnUnsupportedAbiFailsToStartInsteadOfCrashing() {
        val r = ProotRunner(env, listOf("x86_64", "arm64-v8a"), appAbi = "x86_64").run(listOf("id", "-u"))
        assertFalse(r.ok)
        assertNull(r.exitCode)
        assertTrue(r.startError!!.startsWith("PRoot not available on this ABI"))
    }

    @Test
    fun nonArmDeviceIsUnsupportedAbi() {
        val a = ProotRunner.availability(env, listOf("x86_64"), appAbi = "x86_64") as ProotAvailability.Unavailable
        assertTrue(a.unsupportedAbi)
    }

    @Test
    fun missingBinaryIsNotAnAbiProblem() {
        File(env.prootBinary.path).delete()
        val a = ProotRunner.availability(env, listOf("arm64-v8a"), appAbi = "arm64-v8a") as ProotAvailability.Unavailable
        assertFalse(a.unsupportedAbi)
    }

    @Test
    fun abiFromNativeLibraryDir() {
        assertEquals("arm64-v8a", ProotRunner.abiOfNativeLibraryDir("/data/app/~~a==/com.tml.pockethoster-b==/lib/arm64"))
        assertEquals("armeabi-v7a", ProotRunner.abiOfNativeLibraryDir("/data/app/~~a==/com.tml.pockethoster-b==/lib/arm/"))
        assertEquals("x86_64", ProotRunner.abiOfNativeLibraryDir("/data/app/x/lib/x86_64"))
        assertNull(ProotRunner.abiOfNativeLibraryDir("/data/app/x/lib"))
    }
}
