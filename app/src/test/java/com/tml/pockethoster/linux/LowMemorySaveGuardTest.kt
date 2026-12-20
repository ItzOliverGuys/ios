package com.tml.pockethoster.linux

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LowMemorySaveGuardTest {
    @Test
    fun requiresSustainedHighRssAndHonorsCooldown() {
        val guard = LowMemorySaveGuard(
            highRssRatio = 0.85,
            requiredConsecutiveSamples = 2,
            cooldownMillis = 180_000L,
        )
        val mib = 1024L * 1024L
        val limitMb = 2048 // 85% = 1740.8 MiB

        // Normal usage never triggers
        assertFalse(guard.evaluateRss(1200L * mib, limitMb, 10_000L))
        // Single spike does not trigger
        assertFalse(guard.evaluateRss(1800L * mib, limitMb, 14_000L))
        // Drop back resets streak
        assertFalse(guard.evaluateRss(1400L * mib, limitMb, 18_000L))
        assertFalse(guard.evaluateRss(1800L * mib, limitMb, 22_000L))
        // Second consecutive high sample triggers protective save
        assertTrue(guard.evaluateRss(1850L * mib, limitMb, 26_000L))

        // Inside cooldown: suppressed even on sustained high RSS
        assertFalse(guard.evaluateRss(1900L * mib, limitMb, 60_000L))
        assertFalse(guard.evaluateRss(1900L * mib, limitMb, 64_000L))

        // After cooldown elapses: triggers again
        assertTrue(guard.evaluateRss(1900L * mib, limitMb, 210_000L))
    }

    @Test
    fun triggersOnUrgentTrimMemoryLevelsWithCooldown() {
        val guard = LowMemorySaveGuard(cooldownMillis = 180_000L)
        // Non-urgent UI hidden (20) does not trigger emergency save
        assertFalse(guard.shouldSaveOnTrimMemory(20, 10_000L))
        // RUNNING_LOW (10) triggers
        assertTrue(guard.shouldSaveOnTrimMemory(LowMemorySaveGuard.TRIM_RUNNING_LOW, 20_000L))
        // Immediate RUNNING_CRITICAL (15) suppressed during cooldown
        assertFalse(guard.shouldSaveOnTrimMemory(LowMemorySaveGuard.TRIM_RUNNING_CRITICAL, 30_000L))
        // After cooldown, COMPLETE (80) triggers
        assertTrue(guard.shouldSaveOnTrimMemory(LowMemorySaveGuard.TRIM_COMPLETE, 210_000L))
    }
}
