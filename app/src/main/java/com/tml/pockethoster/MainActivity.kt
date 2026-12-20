package com.tml.pockethoster

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import android.content.ComponentCallbacks2
import com.tml.pockethoster.runtime.WorkshopImageLoader
import com.tml.pockethoster.runtime.WorkshopQueryCache
import com.tml.pockethoster.service.InstallationsController
import com.tml.pockethoster.ui.components.ModIconCache
import com.tml.pockethoster.ui.navigation.MainScreen
import com.tml.pockethoster.ui.theme.AppearancePreferences
import com.tml.pockethoster.ui.theme.TMLPocketHosterTheme

class MainActivity : ComponentActivity() {
    /** Incremented each time a notification asks to open the Installations screen. */
    private val openInstallationsRequest = mutableIntStateOf(0)
    private val openInstallationsJobId = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) handleIntent(intent)
        val appearancePrefs = AppearancePreferences(applicationContext)
        setContent {
            var appearance by remember { mutableStateOf(appearancePrefs.load()) }
            TMLPocketHosterTheme(appearance = appearance) {
                MainScreen(
                    appearance = appearance,
                    onAppearanceChange = { updated ->
                        appearance = updated
                        appearancePrefs.save(updated)
                    },
                    openInstallationsRequest = openInstallationsRequest.intValue,
                    openInstallationsJobId = openInstallationsJobId.value,
                )
            }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            ModIconCache.clear()
            WorkshopImageLoader.clearMemoryCache()
            WorkshopQueryCache.clearMemoryCache()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent?.action != ACTION_OPEN_INSTALLATIONS) return
        // Every install notification names its job, so its details open (Resume included).
        openInstallationsJobId.value = intent.getStringExtra(EXTRA_JOB_ID) ?: intent.getStringExtra(EXTRA_RESUME_JOB_ID)
        intent.getStringExtra(EXTRA_RESUME_JOB_ID)?.let { jobId ->
            // Resume from a notification: the app is now visible, so the service may start.
            InstallationsController.resume(this, jobId)
            intent.removeExtra(EXTRA_RESUME_JOB_ID)
        }
        openInstallationsRequest.intValue += 1
    }

    companion object {
        const val ACTION_OPEN_INSTALLATIONS = "com.tml.pockethoster.action.OPEN_INSTALLATIONS"
        const val EXTRA_RESUME_JOB_ID = "resumeJobId"
        const val EXTRA_JOB_ID = "jobId"
    }
}
