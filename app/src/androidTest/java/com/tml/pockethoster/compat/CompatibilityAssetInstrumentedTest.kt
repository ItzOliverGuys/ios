package com.tml.pockethoster.compat

import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tml.pockethoster.domain.LinuxEnvironment
import com.tml.pockethoster.domain.ServerSoftware
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The bundled compatibility data loads from the APK's assets with Android's own org.json. */
@RunWith(AndroidJUnit4::class)
class CompatibilityAssetInstrumentedTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun bundledDataLoadsAndHasNoVerifiedEntries() {
        val data = CompatibilityRepository.load(context)
        assertTrue(data.entries.isNotEmpty())
        assertTrue(data.entries.none { it.status == CompatStatus.VERIFIED })
        assertTrue(data.entries.all { it.sources.isNotEmpty() && it.lastVerified.isNotBlank() })
    }

    @Test
    fun engineRunsOnDeviceWithRealAbis() {
        val data = CompatibilityRepository.load(context)
        val device = DeviceProfile(Build.SUPPORTED_ABIS.toList(), null)
        ServerSoftware.entries.forEach { software ->
            val r = RecommendationEngine(data).recommend(
                RecommendationInput(software, null, LinuxEnvironment.DEBIAN_13, device, emptyList(), emptyList(), null, "2026-12-19"),
            )
            assertNotEquals(CompatStatus.VERIFIED, r.status)
            assertEquals(LinuxEnvironment.DEBIAN_13, r.distro)
            if (!device.isSupportedArm) assertTrue(r.status == CompatStatus.UNKNOWN || r.status == CompatStatus.UNSUPPORTED)
        }
    }
}
