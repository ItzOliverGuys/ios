package com.tml.pockethoster.manifest

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.view.WindowManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tml.pockethoster.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The installed (merged) manifest keeps MainActivity on adjustResize, so the keyboard never
 * pans the window on top of the Compose IME padding (the Console's empty gap above the keyboard).
 */
@RunWith(AndroidJUnit4::class)
class SoftInputModeTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun mainActivityIsAdjustResize() {
        @Suppress("DEPRECATION")
        val info = context.packageManager.getActivityInfo(
            ComponentName(context, MainActivity::class.java),
            PackageManager.GET_META_DATA,
        )
        assertEquals(
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE,
            info.softInputMode and WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST,
        )
    }
}
