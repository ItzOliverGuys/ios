package com.tml.pockethoster.linux

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryAllocationTest {
    private val mib = 1024L * 1024
    private val gib = 1024 * mib

    @Test
    fun optionsRunFrom768MbTo16GbIn256ThenIn512Steps() {
        val o = MemoryAllocation.options
        assertEquals(768, o.first())
        assertEquals(16 * 1024, o.last())
        assertEquals(listOf(768, 1024, 1280, 1536), o.take(4))
        assertTrue(4096 in o)
        assertEquals(4608, o[o.indexOf(4096) + 1])
        o.zipWithNext().forEach { (a, b) -> assertEquals(if (a < 4096) 256 else 512, b - a) }
        assertEquals(o.sorted(), o)
    }

    @Test
    fun clampKeepsTheFixedRangeAndSnapsToSteps() {
        assertEquals(768, MemoryAllocation.clamp(0))
        assertEquals(768, MemoryAllocation.clamp(-5))
        assertEquals(768, MemoryAllocation.clamp(600))
        assertEquals(768, MemoryAllocation.clamp(700))
        assertEquals(2048, MemoryAllocation.clamp(2048))
        assertEquals(4096, MemoryAllocation.clamp(4200))
        assertEquals(4608, MemoryAllocation.clamp(4500))
        assertEquals(16384, MemoryAllocation.clamp(16384))
        assertEquals(16384, MemoryAllocation.clamp(100_000))
        assertEquals(16384, MemoryAllocation.clamp(Int.MAX_VALUE))
    }

    @Test
    fun automaticIsHalfOfFreeRamBetween768MbAnd4Gb() {
        assertEquals(2048, MemoryAllocation.automaticMb(4 * gib))
        assertEquals(1792, MemoryAllocation.automaticMb(3_865_470_566L))
        assertEquals(3072, MemoryAllocation.automaticMb(6 * gib))
        assertEquals(4096, MemoryAllocation.automaticMb(16 * gib))
        assertEquals(768, MemoryAllocation.automaticMb(1 * gib))
        assertEquals(2048, MemoryAllocation.automaticMb(null))
        assertEquals(2048, MemoryAllocation.automaticMb(0))
    }

    @Test
    fun automaticCapsAt1536MbOn32Bit() {
        assertEquals(1536, MemoryAllocation.automaticMb(4 * gib, is32Bit = true))
        assertEquals(1536, MemoryAllocation.automaticMb(16 * gib, is32Bit = true))
        assertEquals(1536, MemoryAllocation.automaticMb(null, is32Bit = true))
        assertEquals(768, MemoryAllocation.automaticMb(1 * gib, is32Bit = true))
        assertEquals(1536, MemoryAllocation.effectiveMb(null, 8 * gib, is32Bit = true))
    }

    @Test
    fun effectiveUsesTheChosenValueWhenSetAndIsNotTiedToDeviceRam() {
        assertEquals(3072, MemoryAllocation.effectiveMb(null, 6 * gib))
        assertEquals(1024, MemoryAllocation.effectiveMb(1024, 6 * gib))
        // Above the phone's RAM is allowed (warned about in the screen).
        assertEquals(16384, MemoryAllocation.effectiveMb(16384, 4 * gib))
        assertEquals(768, MemoryAllocation.effectiveMb(100, 4 * gib))
    }

    @Test
    fun hexIsTheBytesDotNetExpects() {
        assertEquals("0x80000000", MemoryAllocation.hex(2048))
        assertEquals("0x20000000", MemoryAllocation.hex(512))
        assertEquals("0x400000000", MemoryAllocation.hex(16384))
    }

    @Test
    fun warningsAbove70PercentAndAboveTheDevice() {
        val phone = 6 * gib
        assertEquals(MemoryAllocation.Warning.NONE, MemoryAllocation.warning(4096, phone))
        assertEquals(MemoryAllocation.Warning.HIGH, MemoryAllocation.warning(4608, phone))
        assertEquals(MemoryAllocation.Warning.HIGH, MemoryAllocation.warning(6144, phone))
        assertEquals(MemoryAllocation.Warning.ABOVE_DEVICE, MemoryAllocation.warning(6656, phone))
        assertEquals(MemoryAllocation.Warning.NONE, MemoryAllocation.warning(16384, null))
    }

    @Test
    fun labels() {
        assertEquals("512 MB", MemoryAllocation.label(512))
        assertEquals("1.75 GB", MemoryAllocation.label(1792))
        assertEquals("16 GB", MemoryAllocation.label(16384))
        assertEquals("6 GB", MemoryAllocation.gb(6 * gib, 1))
        assertEquals("2.1 GB", MemoryAllocation.gb((2.1 * gib).toLong(), 1))
        assertEquals("512 MB", MemoryAllocation.formatBytes(512 * mib))
        assertEquals("2 GB", MemoryAllocation.formatBytes(2 * gib))
    }

    @Test
    fun breakdownComputesUsedServerAndRemainingRam() {
        val total = 4 * gib
        val avail = 2 * gib
        val b = MemoryAllocation.breakdown(total, avail, 1024)
        assertEquals(2 * gib, b.usedNowBytes)
        assertEquals(1 * gib, b.serverBytes)
        assertEquals(1 * gib, b.leftBytes)
        assertEquals(0L, b.overAvailableBytes)
        assertEquals(0.5f, b.usedFraction, 0.001f)
        assertEquals(0.25f, b.serverFraction, 0.001f)
        assertEquals(0.25f, b.leftFraction, 0.001f)

        val over = MemoryAllocation.breakdown(total, avail, 3072)
        assertEquals(0L, over.leftBytes)
        assertEquals(1 * gib, over.overAvailableBytes)
        assertTrue(over.usedFraction + over.serverFraction <= 1.001f)
    }
}
