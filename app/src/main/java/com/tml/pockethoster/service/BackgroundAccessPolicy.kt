package com.tml.pockethoster.service

import com.tml.pockethoster.install.NotificationPermissionPolicy
import java.util.Locale

/** What the app knows about running in the background right now. */
data class BackgroundAccessState(
    val sdkInt: Int,
    val notificationsGranted: Boolean,
    /** PowerManager.isIgnoringBatteryOptimizations for this app. */
    val batteryExempt: Boolean,
    /** Xiaomi / Redmi / POCO (MIUI or HyperOS), where Autostart is a separate switch. */
    val xiaomiFamily: Boolean = false,
)

/** Which launch-time request to show next; at most one at a time. */
enum class LaunchPrompt {
    NONE,

    /** The Android 13+ system notification permission dialog. */
    NOTIFICATIONS,

    /** The in-app battery explainer (Allow → Android's "ignore battery optimizations" request). */
    BATTERY,
}

/**
 * Background access asked for on launch: notifications (Android 13+) first, then the battery
 * optimization exemption. Each is asked at most once per launch while it is not granted, never
 * while another dialog (such as the required-components dialog) is showing. Pure, so it is
 * unit-tested.
 */
object BackgroundAccessPolicy {
    /** Per app run, like [NotificationPermissionPolicy.askedThisRun]. */
    @Volatile
    var batteryAskedThisRun: Boolean = false

    fun nextLaunchPrompt(
        state: BackgroundAccessState,
        otherDialogShowing: Boolean,
        notificationsAskedThisRun: Boolean,
        batteryAskedThisRun: Boolean,
    ): LaunchPrompt = when {
        otherDialogShowing -> LaunchPrompt.NONE
        NotificationPermissionPolicy.shouldRequest(state.sdkInt, state.notificationsGranted, notificationsAskedThisRun) ->
            LaunchPrompt.NOTIFICATIONS
        !state.batteryExempt && !batteryAskedThisRun -> LaunchPrompt.BATTERY
        else -> LaunchPrompt.NONE
    }

    /** Notifications only count from Android 13; below that they need no permission. */
    fun notificationsOk(state: BackgroundAccessState): Boolean =
        state.sdkInt < NotificationPermissionPolicy.TIRAMISU || state.notificationsGranted

    /** Everything the app can check is granted (Autostart cannot be read, so it is not counted). */
    fun allGranted(state: BackgroundAccessState): Boolean = state.batteryExempt && notificationsOk(state)

    fun isXiaomiFamily(manufacturer: String?, brand: String?): Boolean {
        val names = listOfNotNull(manufacturer, brand).map { it.lowercase(Locale.ROOT) }
        return names.any { it == "xiaomi" || it == "redmi" || it == "poco" }
    }
}
