package com.tml.pockethoster.linux

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class HideAndroidShimTest {
    @get:Rule
    val temp = TemporaryFolder()

    /** A minimal ELF header: 64-bit or 32-bit, little-endian, ET_DYN, [machine]. */
    private fun elf(machine: Int = 183, type: Int = 3, extra: Int = 0, elfClass: Int = 2): ByteArray {
        val b = ByteArray(64 + extra)
        b[0] = 0x7f; b[1] = 'E'.code.toByte(); b[2] = 'L'.code.toByte(); b[3] = 'F'.code.toByte()
        b[4] = elfClass.toByte(); b[5] = 1; b[6] = 1
        b[16] = type.toByte(); b[17] = 0
        b[18] = (machine and 0xff).toByte(); b[19] = (machine shr 8).toByte()
        return b
    }

    @Test
    fun recognisesAarch64AndArm32SharedObjects() {
        assertTrue(HideAndroidShim.isAarch64SharedObject(elf()))
        assertFalse(HideAndroidShim.isAarch64SharedObject(elf(machine = 62))) // x86_64
        assertFalse(HideAndroidShim.isAarch64SharedObject(elf(type = 2))) // executable
        assertFalse(HideAndroidShim.isAarch64SharedObject("not an elf at all, really".toByteArray()))
        assertFalse(HideAndroidShim.isAarch64SharedObject(ByteArray(4)))

        assertEquals("linux/hide_android-armhf.so", HideAndroidShim.assetPath(GuestArch.ARM32))
        assertTrue(HideAndroidShim.isSharedObjectFor(elf(machine = 40, elfClass = 1), GuestArch.ARM32))
        assertFalse(HideAndroidShim.isSharedObjectFor(elf(machine = 40, elfClass = 2), GuestArch.ARM32))
        assertFalse(HideAndroidShim.isSharedObjectFor(elf(machine = 183, elfClass = 2), GuestArch.ARM32))
    }

    @Test
    fun extractsArmhfShimAndVerifiesElfClass() {
        val dir = File(temp.root, "linux/tools/hide_android_armhf")
        val armhf = elf(machine = 40, elfClass = 1)
        val out = HideAndroidShim.ensure(dir, GuestArch.ARM32) { ByteArrayInputStream(armhf) }
        assertEquals("hide_android.so", out.name)
        assertArrayEquals(armhf, out.readBytes())
    }

    @Test
    fun extractsOnceAndReplacesWhenTheAssetChanges() {
        val dir = File(temp.root, "linux/tools/hide_android")
        val first = elf()
        val out = HideAndroidShim.ensure(dir) { ByteArrayInputStream(first) }
        assertEquals("hide_android.so", out.name)
        assertArrayEquals(first, out.readBytes())
        val stamp = out.lastModified()
        // Same bytes: left alone.
        HideAndroidShim.ensure(dir) { ByteArrayInputStream(first) }
        assertEquals(stamp, out.lastModified())
        // New build: replaced, and no temporary file left behind.
        val second = elf(extra = 16)
        HideAndroidShim.ensure(dir) { ByteArrayInputStream(second) }
        assertArrayEquals(second, out.readBytes())
        assertEquals(listOf("hide_android.so"), dir.list()!!.toList())
    }

    @Test(expected = IOException::class)
    fun missingAssetIsAnError() {
        HideAndroidShim.ensure(temp.newFolder("a")) { null }
    }

    @Test(expected = IOException::class)
    fun wrongArchitectureIsRefused() {
        HideAndroidShim.ensure(temp.newFolder("b")) { ByteArrayInputStream(elf(machine = 62)) }
    }
}
