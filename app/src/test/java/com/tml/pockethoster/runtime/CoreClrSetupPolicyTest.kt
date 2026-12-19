package com.tml.pockethoster.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreClrSetupPolicyTest {
    @Test
    fun showsWhenRuntimeMissing() {
        assertTrue(CoreClrSetupPolicy.shouldShowDialog(runtimeFilesDetected = false, serverActive = false, manualRequest = false))
    }

    @Test
    fun hiddenOnceRuntimeDetected() {
        assertFalse(CoreClrSetupPolicy.shouldShowDialog(runtimeFilesDetected = true, serverActive = false, manualRequest = false))
    }

    @Test
    fun neverShownWhileServerRuns() {
        assertFalse(CoreClrSetupPolicy.shouldShowDialog(runtimeFilesDetected = false, serverActive = true, manualRequest = false))
        assertFalse(CoreClrSetupPolicy.shouldShowDialog(runtimeFilesDetected = true, serverActive = true, manualRequest = true))
    }

    @Test
    fun manualReinstallShowsEvenWhenInstalled() {
        assertTrue(CoreClrSetupPolicy.shouldShowDialog(runtimeFilesDetected = true, serverActive = false, manualRequest = true))
    }

    @Test
    fun cannotDismissWhileFilesMissingOrInstalling() {
        assertFalse(CoreClrSetupPolicy.canDismiss(runtimeFilesDetected = false, installing = false))
        assertFalse(CoreClrSetupPolicy.canDismiss(runtimeFilesDetected = true, installing = true))
        assertTrue(CoreClrSetupPolicy.canDismiss(runtimeFilesDetected = true, installing = false))
    }

    @Test
    fun startGateOrder() {
        assertEquals(StartGate.INSTALL_RUNTIME, CoreClrSetupPolicy.startGate(true, false, false, false))
        assertEquals(StartGate.RUNTIME_BROKEN, CoreClrSetupPolicy.startGate(true, true, false, true))
        assertEquals(StartGate.INSTALL_TMODLOADER, CoreClrSetupPolicy.startGate(true, true, true, false))
        assertEquals(StartGate.START, CoreClrSetupPolicy.startGate(true, true, true, true))
        assertEquals(StartGate.START, CoreClrSetupPolicy.startGate(false, false, false, false))
    }

    @Test
    fun formatsKnownSizeAndRejectsUnknown() {
        assertEquals("31.0 MB", CoreClrSetupPolicy.formatSize(32_518_144L))
        assertNull(CoreClrSetupPolicy.formatSize(null))
        assertNull(CoreClrSetupPolicy.formatSize(0L))
    }
}
