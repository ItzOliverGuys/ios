package com.tml.pockethoster.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundAccessPolicyTest {
    private fun state(sdk: Int = 36, notifications: Boolean = false, battery: Boolean = false) =
        BackgroundAccessState(sdkInt = sdk, notificationsGranted = notifications, batteryExempt = battery)

    private fun next(s: BackgroundAccessState, other: Boolean = false, notifAsked: Boolean = false, batteryAsked: Boolean = false) =
        BackgroundAccessPolicy.nextLaunchPrompt(s, other, notifAsked, batteryAsked)

    @Test
    fun notificationsFirstThenBattery() {
        assertEquals(LaunchPrompt.NOTIFICATIONS, next(state()))
        assertEquals(LaunchPrompt.BATTERY, next(state(), notifAsked = true))
        assertEquals(LaunchPrompt.NONE, next(state(), notifAsked = true, batteryAsked = true))
    }

    @Test
    fun neverWhileAnotherDialogShows() {
        assertEquals(LaunchPrompt.NONE, next(state(), other = true))
        assertEquals(LaunchPrompt.NONE, next(state(notifications = true), other = true))
    }

    @Test
    fun grantedAccessIsNotAskedAgain() {
        assertEquals(LaunchPrompt.BATTERY, next(state(notifications = true)))
        assertEquals(LaunchPrompt.NOTIFICATIONS, next(state(battery = true)))
        assertEquals(LaunchPrompt.NONE, next(state(notifications = true, battery = true)))
    }

    @Test
    fun belowAndroid13OnlyBatteryIsAsked() {
        assertEquals(LaunchPrompt.BATTERY, next(state(sdk = 32)))
        assertEquals(LaunchPrompt.NONE, next(state(sdk = 32, battery = true)))
        assertTrue(BackgroundAccessPolicy.notificationsOk(state(sdk = 32)))
    }

    @Test
    fun allGrantedNeedsBatteryAndNotifications() {
        assertFalse(BackgroundAccessPolicy.allGranted(state(notifications = true)))
        assertFalse(BackgroundAccessPolicy.allGranted(state(battery = true)))
        assertTrue(BackgroundAccessPolicy.allGranted(state(notifications = true, battery = true)))
        assertTrue(BackgroundAccessPolicy.allGranted(state(sdk = 30, battery = true)))
    }

    @Test
    fun xiaomiFamilyDetection() {
        assertTrue(BackgroundAccessPolicy.isXiaomiFamily("Xiaomi", "POCO"))
        assertTrue(BackgroundAccessPolicy.isXiaomiFamily("unknown", "Redmi"))
        assertFalse(BackgroundAccessPolicy.isXiaomiFamily("samsung", "samsung"))
        assertFalse(BackgroundAccessPolicy.isXiaomiFamily(null, null))
    }
}
