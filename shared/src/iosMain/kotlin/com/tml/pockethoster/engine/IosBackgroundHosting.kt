@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package com.tml.pockethoster.engine

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.AVFAudio.setActive
import platform.AVFAudio.AVAudioPlayer
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryOptionMixWithOthers
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.AVAudioSessionInterruptionNotification
import platform.AVFAudio.AVAudioSessionInterruptionTypeKey
import platform.AVFAudio.AVAudioSessionMediaServicesWereResetNotification
import platform.Foundation.NSBundle
import platform.Foundation.NSData
import platform.Foundation.NSNotification
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSNumber
import platform.Foundation.NSOperationQueue
import platform.Foundation.create
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIApplicationWillEnterForegroundNotification
import platform.UIKit.UIBackgroundTaskIdentifier
import platform.UIKit.UIBackgroundTaskInvalid
import platform.UserNotifications.UNAuthorizationOptionAlert
import platform.UserNotifications.UNMutableNotificationContent
import platform.UserNotifications.UNNotificationRequest
import platform.UserNotifications.UNUserNotificationCenter
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

/**
 * Keeps the app, and so the in-process server, running in the background and with the screen
 * locked, the way Android's foreground service does. The app is sideloaded (no App Store review),
 * so it uses the background audio mode (Info.plist UIBackgroundModes: audio): while any server is
 * starting or running, an AVAudioSession in the playback category (mixing with other apps, so it
 * never stops the user's music) plays a looping silent sound at volume 0. iOS does not suspend an
 * app that is playing audio. When the last server stops, the sound stops and the session is released.
 *
 * Also, while hosting:
 * - interruptions (a phone call, an app that takes audio over) and media-services resets restart the
 *   silent sound once they end, and every return to the foreground re-checks it;
 * - one local notification "Server running — <name>" stays posted (same identifier, updated in
 *   place) and is removed when hosting ends;
 * - the screen is kept from auto-locking while the app is open (UIApplication.idleTimerDisabled);
 * - critical moments (the world save on stop, the move to the background) are wrapped in a UIKit
 *   background task as a second safety net.
 *
 * iOS can still end the app (low memory, the user swiping it away). Everything here runs on the
 * main queue; the public entry points may be called from any thread.
 */
internal object IosBackgroundHosting {
    private const val NOTIFICATION_ID = "tph.server-running"

    // Main-queue state only.
    private val active = LinkedHashMap<String, String>()
    private var player: AVAudioPlayer? = null
    private var sessionActive = false
    private var observersInstalled = false
    private var askedNotificationPermission = false
    private var saveTask: UIBackgroundTaskIdentifier = UIBackgroundTaskInvalid
    private var graceTask: UIBackgroundTaskIdentifier = UIBackgroundTaskInvalid
    private var lineSink: ((text: String, isError: Boolean) -> Unit)? = null

    /** Console lines from here ("[app] Backgrounded: ..."); the engine prefixes and scopes them. */
    fun setLineSink(sink: (text: String, isError: Boolean) -> Unit) {
        lineSink = sink
        onMain { installObservers() }
    }

    /** A server is starting (or running): keep the app alive and show the notification. */
    fun serverStarted(serverId: String, serverName: String) = onMain {
        installObservers()
        active[serverId] = serverName
        setIdleTimerDisabled(true)
        startKeepAlive()
        requestNotificationPermissionOnce()
        postNotification()
    }

    /** A server stopped or ended: release everything once no server is left. */
    fun serverStopped(serverId: String) = onMain {
        active.remove(serverId)
        endTask(saveTask).also { saveTask = UIBackgroundTaskInvalid }
        if (active.isEmpty()) {
            setIdleTimerDisabled(false)
            if (setups.isEmpty()) {
                stopKeepAlive()
                removeNotification()
            } else {
                postNotification()
            }
            endTask(graceTask).also { graceTask = UIBackgroundTaskInvalid }
        } else {
            postNotification()
        }
    }

    // Main-queue state only: installs running now (id to what is being set up).
    private val setups = LinkedHashMap<String, String>()

    /**
     * An install (Terraria download, tModLoader download and unpack) started: keep the app running in
     * the background like a hosted server, so leaving the app or locking the screen does not pause setup.
     */
    fun setupStarted(id: String, what: String) = onMain {
        installObservers()
        setups[id] = what
        startKeepAlive()
        requestNotificationPermissionOnce()
        postNotification()
    }

    /** An install finished or failed: release the keep-alive once nothing else needs it. */
    fun setupEnded(id: String) = onMain {
        setups.remove(id)
        if (!isHosting) {
            stopKeepAlive()
            removeNotification()
        } else {
            postNotification()
        }
    }

    /** The world save on stop: extra time from UIKit in case the audio keep-alive was lost. */
    fun beginSaveTask() = onMain {
        if (saveTask != UIBackgroundTaskInvalid) return@onMain
        saveTask = beginTask("tph-world-save") { saveTask = UIBackgroundTaskInvalid }
    }

    private val isHosting: Boolean get() = active.isNotEmpty() || setups.isNotEmpty()

    // ── Silent audio ────────────────────────────────────────────────────────────

    private fun startKeepAlive() {
        if (!activateSession()) return
        val current = player ?: makePlayer()?.also { player = it } ?: return
        if (!current.playing && !current.play()) {
            // A player whose session was torn down under it does not play again; build a fresh one.
            player = null
            val fresh = makePlayer() ?: return
            player = fresh
            if (!fresh.play()) line("Background audio did not start; the server may pause when the app is in the background.", true)
        }
    }

    private fun stopKeepAlive() {
        player?.stop()
        player = null
        if (sessionActive) {
            // Lets other apps' audio, ducked or paused, resume.
            try {
                AVAudioSession.sharedInstance().setActive(false, error = null)
            } catch (e: Throwable) {
                NativeCrashLog.record("Releasing the audio session", e)
            }
            sessionActive = false
        }
    }

    private fun activateSession(): Boolean = try {
        val session = AVAudioSession.sharedInstance()
        val categoryOk = session.setCategory(
            AVAudioSessionCategoryPlayback,
            withOptions = AVAudioSessionCategoryOptionMixWithOthers,
            error = null,
        )
        val activeOk = session.setActive(true, error = null)
        if (!categoryOk || !activeOk) {
            line("Could not start background audio (iOS refused the audio session); the server may pause in the background.", true)
        }
        sessionActive = activeOk
        activeOk
    } catch (e: Throwable) {
        NativeCrashLog.record("Starting the background audio session", e)
        false
    }

    private fun makePlayer(): AVAudioPlayer? = try {
        val wav = silentWav()
        val data = wav.usePinned { NSData.create(bytes = it.addressOf(0), length = wav.size.toULong()) }
        AVAudioPlayer(data = data, error = null).also {
            it.numberOfLoops = -1
            it.volume = 0f
            it.prepareToPlay()
        }
    } catch (e: Throwable) {
        NativeCrashLog.record("Creating the silent audio player", e)
        null
    }

    /** One second of 16-bit mono PCM silence at 22.05 kHz, as a WAV file in memory. */
    private fun silentWav(): ByteArray {
        val rate = 22_050
        val dataBytes = rate * 2
        val out = ByteArray(44 + dataBytes)
        fun ascii(at: Int, s: String) = s.forEachIndexed { i, c -> out[at + i] = c.code.toByte() }
        fun le32(at: Int, v: Int) { for (i in 0 until 4) out[at + i] = (v ushr (8 * i)).toByte() }
        fun le16(at: Int, v: Int) { for (i in 0 until 2) out[at + i] = (v ushr (8 * i)).toByte() }
        ascii(0, "RIFF"); le32(4, 36 + dataBytes); ascii(8, "WAVE")
        ascii(12, "fmt "); le32(16, 16); le16(20, 1); le16(22, 1)
        le32(24, rate); le32(28, rate * 2); le16(32, 2); le16(34, 16)
        ascii(36, "data"); le32(40, dataBytes)
        return out
    }

    // ── System events ──────────────────────────────────────────────────────────

    private fun installObservers() {
        if (observersInstalled) return
        observersInstalled = true
        val center = NSNotificationCenter.defaultCenter
        val main = NSOperationQueue.mainQueue
        center.addObserverForName(AVAudioSessionInterruptionNotification, `object` = null, queue = main) { note: NSNotification? ->
            onInterruption(note)
        }
        center.addObserverForName(AVAudioSessionMediaServicesWereResetNotification, `object` = null, queue = main) { _: NSNotification? ->
            // Every audio object is invalid after a reset: rebuild the session and the player.
            player = null
            sessionActive = false
            if (isHosting) {
                line("iOS restarted its audio services; restarting background audio.")
                startKeepAlive()
            }
        }
        center.addObserverForName(UIApplicationDidEnterBackgroundNotification, `object` = null, queue = main) { _: NSNotification? ->
            if (isHosting) {
                line("Backgrounded: server keeps running (background audio)")
                startKeepAlive()
                postNotification()
                // A short UIKit grace period on top, in case the audio session was lost.
                if (graceTask == UIBackgroundTaskInvalid) {
                    graceTask = beginTask("tph-backgrounded") { graceTask = UIBackgroundTaskInvalid }
                }
            }
        }
        center.addObserverForName(UIApplicationWillEnterForegroundNotification, `object` = null, queue = main) { _: NSNotification? ->
            endTask(graceTask).also { graceTask = UIBackgroundTaskInvalid }
            if (isHosting) {
                line("Back in foreground")
                setIdleTimerDisabled(true)
                startKeepAlive()
            }
        }
    }

    private fun onInterruption(note: NSNotification?) {
        // AVAudioSessionInterruptionType: began = 1, ended = 0.
        val type = (note?.userInfo?.get(AVAudioSessionInterruptionTypeKey) as? NSNumber)?.unsignedLongValue ?: return
        if (!isHosting) return
        if (type == 1uL) {
            sessionActive = false
            line("Audio interrupted (a call or another app); the server keeps going and background audio restarts when it ends.")
        } else {
            startKeepAlive()
            line("Audio interruption ended; background audio restarted.")
        }
    }

    // ── Notification ───────────────────────────────────────────────────────────

    /** UserNotifications throws in a process without a bundle identifier (unit-test binaries). */
    private val canNotify: Boolean get() = NSBundle.mainBundle.bundleIdentifier != null

    private fun requestNotificationPermissionOnce() {
        if (askedNotificationPermission || !canNotify) return
        askedNotificationPermission = true
        try {
            UNUserNotificationCenter.currentNotificationCenter()
                .requestAuthorizationWithOptions(UNAuthorizationOptionAlert) { granted, _ ->
                    onMain { if (granted && isHosting) postNotification() }
                }
        } catch (e: Throwable) {
            NativeCrashLog.record("Asking for notification permission", e)
        }
    }

    private fun postNotification() {
        if (!isHosting || !canNotify) return
        try {
            val names = active.values.toList()
            val content = UNMutableNotificationContent()
            if (names.isNotEmpty()) {
                content.setTitle("Server running — ${names.joinToString(", ")}")
                content.setBody("Pocket Hoster keeps hosting in the background and with the screen locked. Open the app to see the console or stop the server.")
            } else {
                content.setTitle("Setting up — ${setups.values.joinToString(", ")}")
                content.setBody("Setup keeps going in the background and with the screen locked. You'll be able to start the server when it's done.")
            }
            val request = UNNotificationRequest.requestWithIdentifier(NOTIFICATION_ID, content, null)
            UNUserNotificationCenter.currentNotificationCenter().addNotificationRequest(request, withCompletionHandler = null)
        } catch (e: Throwable) {
            NativeCrashLog.record("Posting the server notification", e)
        }
    }

    private fun removeNotification() {
        if (!canNotify) return
        try {
            val center = UNUserNotificationCenter.currentNotificationCenter()
            center.removePendingNotificationRequestsWithIdentifiers(listOf(NOTIFICATION_ID))
            center.removeDeliveredNotificationsWithIdentifiers(listOf(NOTIFICATION_ID))
        } catch (e: Throwable) {
            NativeCrashLog.record("Removing the server notification", e)
        }
    }

    // ── UIKit helpers ──────────────────────────────────────────────────────────

    private fun setIdleTimerDisabled(on: Boolean) {
        try {
            UIApplication.sharedApplication.idleTimerDisabled = on
        } catch (e: Throwable) {
            NativeCrashLog.record("Keeping the screen awake", e)
        }
    }

    private fun beginTask(name: String, onExpired: () -> Unit): UIBackgroundTaskIdentifier = try {
        var id: UIBackgroundTaskIdentifier = UIBackgroundTaskInvalid
        id = UIApplication.sharedApplication.beginBackgroundTaskWithName(name) {
            // Runs on the main thread; iOS ends the app if an expired task is not ended here.
            endTask(id)
            onExpired()
        }
        id
    } catch (e: Throwable) {
        NativeCrashLog.record("Starting a background task", e)
        UIBackgroundTaskInvalid
    }

    private fun endTask(id: UIBackgroundTaskIdentifier) {
        if (id == UIBackgroundTaskInvalid) return
        try {
            UIApplication.sharedApplication.endBackgroundTask(id)
        } catch (e: Throwable) {
            NativeCrashLog.record("Ending a background task", e)
        }
    }

    private fun line(text: String, isError: Boolean = false) {
        lineSink?.invoke(text, isError)
    }

    private fun onMain(block: () -> Unit) {
        dispatch_async(dispatch_get_main_queue()) { block() }
    }
}
