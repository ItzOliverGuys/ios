package com.tml.pockethoster.linux

import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tml.pockethoster.install.ComponentId
import com.tml.pockethoster.service.LinuxTools
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On a device or emulator whose app build is not arm64-v8a (CI runs x86_64), PRoot is not in the
 * APK: availability must name the ABI and the self-test must report it, without running anything
 * and without crashing.
 */
@RunWith(AndroidJUnit4::class)
class LinuxSelfTestInstrumentedTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun appAbiComesFromNativeLibraryDir() {
        val abi = LinuxTools.appAbi(context)
        assertTrue("app ABI $abi not in ${Build.SUPPORTED_ABIS.toList()}", abi in Build.SUPPORTED_ABIS)
    }

    @Test
    fun nonArmBuildReportsAbiInsteadOfCrashing() {
        assumeFalse("only meaningful where the app is not ARM", LinuxTools.appAbi(context) in listOf("arm64-v8a", "armeabi-v7a"))
        val env = LinuxTools.environment(context, ComponentId.DEBIAN_13)
        val runner = LinuxTools.runner(context, env)
        val availability = runner.availability() as ProotAvailability.Unavailable
        assertTrue(availability.unsupportedAbi)
        assertTrue(availability.reason, availability.reason.startsWith("PRoot not available on this ABI"))
        val started = runner.run(listOf("id", "-u"))
        assertFalse(started.ok)

        val input = SelfTestInput(ComponentId.DEBIAN_13, null, env, availability, includeNetwork = false, dotnet = null, totalRamBytes = null)
        val report = LinuxSelfTest(input, runner).run()
        assertFalse(report.ok)
        assertEquals(SelfTestStatus.FAIL, report.checks.first().status)
        assertTrue(report.checks.drop(2).all { it.status == SelfTestStatus.SKIP })
        assertTrue(report.toLog().contains("PRoot not available on this ABI"))
    }
}
