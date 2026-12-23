package com.tml.pockethoster.service

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.ServiceCompat
import com.tml.pockethoster.install.NotificationSpec
import com.tml.pockethoster.runtime.WorkshopDownloads

/**
 * Foreground service (type dataSync) that keeps the app process alive while Steam Workshop
 * downloads run ([WorkshopDownloads] does the work and posts one notification per download).
 * Its foreground notification is one of those download notifications; when that download ends
 * it moves onto another running download, and it stops once none is left.
 */
class WorkshopDownloadService : Service() {
    private val lock = Any()
    private var foregroundId: Int? = null

    @Volatile
    private var lastStartId: Int = 0

    override fun onCreate() {
        super.onCreate()
        InstallNotifications.ensureChannels(this)
        instance = this
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        synchronized(lock) {
            // startForegroundService() requires startForeground() promptly.
            val first = WorkshopDownloads.active.value.values.firstOrNull()
            if (first == null) {
                goForeground(PLACEHOLDER_ID, placeholder())
                finishLocked()
                return START_NOT_STICKY
            }
            goForeground(first.notificationId, WorkshopDownloads.notificationFor(this, first))
        }
        return START_NOT_STICKY
    }

    /** A download ended: move the foreground onto another one, or stop when none is left. */
    private fun moveOff(notificationId: Int) {
        synchronized(lock) {
            val next = WorkshopDownloads.active.value.values.firstOrNull { it.notificationId != notificationId }
            when {
                next == null -> finishLocked()
                foregroundId == notificationId -> goForeground(next.notificationId, WorkshopDownloads.notificationFor(this, next))
            }
        }
    }

    private fun finishLocked() {
        if (foregroundId != null) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            foregroundId = null
        }
        // Only stops when no newer start arrived (a download queued at this moment keeps it).
        stopSelf(lastStartId)
    }

    private fun goForeground(id: Int, notification: Notification) {
        try {
            val type = ForegroundServiceTypes.forInstall(Build.VERSION.SDK_INT)
            if (type != null) {
                ServiceCompat.startForeground(this, id, notification, type)
            } else {
                startForeground(id, notification)
            }
            foregroundId = id
        } catch (error: RuntimeException) {
            if (!ForegroundServiceTypes.isRefusal(error)) throw error
            // Android refused (e.g. the daily dataSync limit): the downloads keep going while the
            // app stays open, and their notifications still show.
            Log.w(TAG, "Foreground refused for Workshop downloads: ${error.message}")
        }
    }

    private fun placeholder(): Notification = InstallNotifications.build(
        this,
        NotificationSpec(
            notificationId = PLACEHOLDER_ID, jobId = InstallNotifications.WORKSHOP_JOB_PREFIX, title = "Steam Workshop",
            text = "Checking downloads", showProgress = true, progress = 0, indeterminate = true,
            ongoing = true, autoCancel = false, actions = emptyList(),
        ),
    )

    /** Android 15+: the daily dataSync limit was reached; leave the foreground within seconds. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        synchronized(lock) { finishLocked() }
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    companion object {
        private const val TAG = "WorkshopDownloads"
        private const val PLACEHOLDER_ID = 7_099

        @Volatile
        private var instance: WorkshopDownloadService? = null

        fun start(context: Context) {
            runCatching { context.startForegroundService(Intent(context, WorkshopDownloadService::class.java)) }
                .onFailure { Log.w(TAG, "Could not start the Workshop download service: ${it.message}") }
        }

        fun onDownloadFinished(notificationId: Int) {
            instance?.moveOff(notificationId)
        }
    }
}
