package com.tml.pockethoster.install

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InstallProgressTest {
    @Test
    fun phasedProgressMapsIntoTheSlice() {
        assertEquals(0.2, PhasedProgress.overall(0.2, 0.7, null), 1e-9)
        assertEquals(0.45, PhasedProgress.overall(0.2, 0.7, 0.5), 1e-9)
        assertEquals(0.7, PhasedProgress.overall(0.2, 0.7, 3.0), 1e-9)
        assertEquals(0.5, PhasedProgress.combine(listOf(1.0, 0.0)), 1e-9)
        assertEquals(0.0, PhasedProgress.combine(emptyList()), 1e-9)
        assertEquals(42, PhasedProgress.percent(0.429))
    }

    @Test
    fun monotonicNeverGoesBackUntilReset() {
        val m = MonotonicProgress()
        assertEquals(0.3, m.update(0.3), 1e-9)
        assertEquals(0.3, m.update(0.1), 1e-9)
        assertEquals(0.6, m.update(0.6), 1e-9)
        m.reset()
        assertEquals(0.1, m.update(0.1), 1e-9)
    }

    @Test
    fun throttleLimitsRateButLetsForcedThrough() {
        val t = UpdateThrottle(200)
        assertTrue(t.allow("a", 1_000))
        assertFalse(t.allow("a", 1_100))
        assertTrue(t.allow("b", 1_100))
        assertTrue(t.allow("a", 1_150, force = true))
        assertFalse(t.allow("a", 1_300))
        assertTrue(t.allow("a", 1_350))
        t.forget("a")
        assertTrue(t.allow("a", 1_360))
    }

    @Test
    fun parallelQueueRespectsCapAndConflicts() {
        data class J(val id: String, val key: String)
        val queued = listOf(J("1", "debian"), J("2", "debian"), J("3", "dotnet"), J("4", "tml"), J("5", "frp"))
        val picked = ParallelQueue.startable(queued, emptyList(), 3, J::key).map { it.id }
        assertEquals(listOf("1", "3", "4"), picked)
        val withRunning = ParallelQueue.startable(queued.drop(1), listOf(J("1", "debian")), 3, J::key).map { it.id }
        assertEquals(listOf("3", "4"), withRunning)
        assertTrue(ParallelQueue.startable(queued, List(3) { J("r$it", "x$it") }, 3, J::key).isEmpty())
    }
}
