package com.tml.pockethoster.service

import android.app.ForegroundServiceStartNotAllowedException
import android.content.pm.ServiceInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ForegroundServiceTypesTest {
    @Test
    fun constantsMatchTheFramework() {
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE, ForegroundServiceTypes.SPECIAL_USE)
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC, ForegroundServiceTypes.DATA_SYNC)
    }

    @Test
    fun serverHostIsSpecialUseNeverDataSync() {
        for (sdk in 34..40) {
            assertEquals(ForegroundServiceTypes.SPECIAL_USE, ForegroundServiceTypes.forServerHost(sdk))
        }
        for (sdk in 26..33) assertNull(ForegroundServiceTypes.forServerHost(sdk))
        for (sdk in 26..40) {
            assertTrue(ForegroundServiceTypes.forServerHost(sdk) != ForegroundServiceTypes.DATA_SYNC)
        }
    }

    @Test
    fun installStaysDataSync() {
        assertNull(ForegroundServiceTypes.forInstall(28))
        assertEquals(ForegroundServiceTypes.DATA_SYNC, ForegroundServiceTypes.forInstall(29))
        assertEquals(ForegroundServiceTypes.DATA_SYNC, ForegroundServiceTypes.forInstall(37))
    }

    @Test
    fun refusalsAreRecognisedAndExplained() {
        assertTrue(ForegroundServiceTypes.isRefusal(IllegalStateException("Time limit already exhausted for foreground service type dataSync")))
        assertTrue(ForegroundServiceTypes.isRefusal(SecurityException("missing permission")))
        assertFalse(ForegroundServiceTypes.isRefusal(NullPointerException()))
        assertTrue(IllegalStateException::class.java.isAssignableFrom(ForegroundServiceStartNotAllowedException::class.java))
        assertEquals(
            "Android refused to start the server service: Time limit already exhausted for foreground service type dataSync",
            ForegroundServiceTypes.serverRefusalMessage(IllegalStateException(" Time limit already exhausted for foreground service type dataSync ")),
        )
        assertEquals(
            "Android refused to start the server service: IllegalStateException",
            ForegroundServiceTypes.serverRefusalMessage(IllegalStateException()),
        )
    }
}
