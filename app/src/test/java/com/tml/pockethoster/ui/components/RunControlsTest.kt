package com.tml.pockethoster.ui.components

import com.tml.pockethoster.service.ServerRunState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RunControlsTest {
    @Test
    fun stoppedShowsStartOnly() {
        listOf(ServerRunState.STOPPED, ServerRunState.ERROR).forEach {
            val c = RunControls.of(it, isThisServer = true)
            assertTrue(c.showStart)
            assertFalse(c.showStopRestart)
            assertFalse(c.showForceStop)
        }
    }

    @Test
    fun runningShowsStopAndRestart() {
        val c = RunControls.of(ServerRunState.RUNNING, true)
        assertFalse(c.showStart)
        assertTrue(c.showStopRestart && c.stopEnabled && c.restartEnabled)
        assertFalse(c.showForceStop)
    }

    @Test
    fun startingShowsStopRestartDisabledAndForceStop() {
        val c = RunControls.of(ServerRunState.STARTING, true)
        assertTrue(c.showStopRestart)
        assertFalse(c.restartEnabled)
        assertTrue(c.showForceStop && c.showProgress)
    }

    @Test
    fun stoppingShowsOnlyForceStopWithProgress() {
        val c = RunControls.of(ServerRunState.STOPPING, true)
        assertEquals(RunControls(false, false, false, false, true, true), c)
    }

    @Test
    fun anotherServersStateDoesNotApply() {
        assertTrue(RunControls.of(ServerRunState.RUNNING, isThisServer = false).showStart)
    }
}
