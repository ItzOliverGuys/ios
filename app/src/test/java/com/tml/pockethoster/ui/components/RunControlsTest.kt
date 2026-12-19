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

    // Console / Server details row: Start · Restart · Force stop, always shown, enabled by state.

    @Test
    fun rowStartOnlyWhenStoppedOrErrored() {
        for (state in ServerRunState.entries) {
            val expected = state == ServerRunState.STOPPED || state == ServerRunState.ERROR
            assertEquals(state.name, expected, RunRowControls.of(state, isThisServer = true).startEnabled)
        }
    }

    @Test
    fun rowRestartOnlyWhenRunning() {
        for (state in ServerRunState.entries) {
            assertEquals(state.name, state == ServerRunState.RUNNING, RunRowControls.of(state, isThisServer = true).restartEnabled)
        }
    }

    @Test
    fun rowForceStopWhenStartingRunningOrStopping() {
        val busy = setOf(ServerRunState.STARTING, ServerRunState.RUNNING, ServerRunState.STOPPING)
        for (state in ServerRunState.entries) {
            assertEquals(state.name, state in busy, RunRowControls.of(state, isThisServer = true).forceStopEnabled)
        }
    }

    @Test
    fun rowShowsProgressOnlyWhileChangingState() {
        assertTrue(RunRowControls.of(ServerRunState.STARTING, true).showProgress)
        assertTrue(RunRowControls.of(ServerRunState.STOPPING, true).showProgress)
        assertFalse(RunRowControls.of(ServerRunState.RUNNING, true).showProgress)
        assertFalse(RunRowControls.of(ServerRunState.STOPPED, true).showProgress)
    }

    @Test
    fun rowIgnoresAnotherServersState() {
        for (state in ServerRunState.entries) {
            assertEquals(RunRowControls(true, false, false, false), RunRowControls.of(state, isThisServer = false))
        }
    }

    @Test
    fun homeCardControlsKeepPr12Behaviour() {
        // Stopped: Start. Running: Stop + Restart. Starting/stopping: Force stop pill.
        assertTrue(RunControls.of(ServerRunState.STOPPED, true).showStart)
        assertTrue(RunControls.of(ServerRunState.RUNNING, true).let { it.showStopRestart && !it.showForceStop })
        assertTrue(RunControls.of(ServerRunState.STARTING, true).showForceStop)
        assertTrue(RunControls.of(ServerRunState.STOPPING, true).showForceStop)
    }

    @Test
    fun rowStopOnlyWhileRunning() {
        for (state in ServerRunState.entries) {
            assertEquals(state.name, state == ServerRunState.RUNNING, RunRowControls.of(state, isThisServer = true).stopEnabled)
        }
        assertFalse(RunRowControls.of(ServerRunState.RUNNING, isThisServer = false).stopEnabled)
    }
}
