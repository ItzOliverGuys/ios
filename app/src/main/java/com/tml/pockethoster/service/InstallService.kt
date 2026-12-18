package com.tml.pockethoster.service

import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import com.tml.pockethoster.install.InstallJob
import com.tml.pockethoster.install.InstallNotificationModel
import com.tml.pockethoster.install.JobPhase
import com.tml.pockethoster.install.NotificationThrottle
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Foreground service (type dataSync) that runs queued install jobs one at a time. The running
 * job's notification is the foreground notification: it is ongoing, updated in place at most
 * about once a second, and replaced by a dismissible result (installed, paused or failed) when
 * the job ends. The service stops itself when the queue is empty.
 *
 * On Android 15+ dataSync services have a daily time limit; [onTimeout] pauses the running job
 * (its partial download is kept) and stops the service.
 */
class InstallService : Service() {
    private lateinit var worker: ExecutorService
    private val looping = AtomicBoolean(false)
    private val throttle = NotificationThrottle(1_000)
    private var foregroundId: Int? = null
    private val listener: (InstallJob) -> Unit = { job -> onJobUpdate(job) }

    override fun onCreate() {
        super.onCreate()
        worker = Executors.newSingleThreadExecutor { r -> Thread(r, "install-worker") }
        InstallNotifications.ensureChannels(this)
        InstallationsController.manager(this).addListener(listener)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // startForegroundService() requires startForeground() promptly, before any work.
        val manager = InstallationsController.manager(this)
        val first = manager.nextQueued()
        if (first == null && manager.runningJobId == null) {
            goForeground(PLACEHOLDER_ID, placeholder())
            stopForegroundCompat()
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val current = manager.runningJobId?.let { manager.job(it) } ?: first!!
        goForeground(current.notificationId, notificationFor(current))
        if (looping.compareAndSet(false, true)) worker.execute { runQueue() }
        return START_NOT_STICKY
    }

    private fun runQueue() {
        val manager = InstallationsController.manager(this)
        try {
            while (true) {
                val job = manager.nextQueued() ?: break
                goForeground(job.notificationId, notificationFor(job))
                val finished = manager.run(job.id)
                val next = manager.nextQueued()
                if (next != null) {
                    goForeground(next.notificationId, notificationFor(next))
                } else {
                    stopForegroundCompat()
                }
                InstallNotifications.show(this, finished)
                InstallationsController.refresh(this)
            }
        } finally {
            looping.set(false)
            // A job queued while the loop was finishing still gets run.
            if (manager.nextQueued() != null && looping.compareAndSet(false, true)) {
                worker.execute { runQueue() }
            } else {
                stopForegroundCompat()
                stopSelf()
            }
        }
    }

    private fun onJobUpdate(job: InstallJob) {
        if (!job.phase.active) return
        if (InstallationsController.manager(this).runningJobId != job.id) return
        if (!throttle.shouldPost(job, SystemClock.elapsedRealtime())) return
        if (!InstallNotifications.canPost(this)) return
        val spec = InstallNotificationModel.map(job) ?: return
        getSystemService(NotificationManager::class.java)?.notify(spec.notificationId, InstallNotifications.build(this, spec))
    }

    private fun notificationFor(job: InstallJob): Notification =
        InstallNotifications.build(this, InstallNotificationModel.map(job) ?: InstallNotificationModel.map(job.copy(phase = JobPhase.QUEUED))!!)

    private fun placeholder(): Notification = InstallNotifications.build(
        this,
        com.tml.pockethoster.install.NotificationSpec(
            notificationId = PLACEHOLDER_ID, jobId = "", title = "Installations", text = "Checking install queue",
            showProgress = true, progress = 0, indeterminate = true, ongoing = true, autoCancel = false, actions = emptyList(),
        ),
    )

    private fun goForeground(id: Int, notification: Notification) {
        synchronized(this) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(id, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(id, notification)
            }
            foregroundId = id
        }
    }

    private fun stopForegroundCompat() {
        synchronized(this) {
            if (foregroundId == null) return
            stopForeground(STOP_FOREGROUND_REMOVE)
            foregroundId = null
        }
    }

    /** Android 15+: the daily dataSync limit was reached. Pause and stop within seconds. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        val manager = InstallationsController.manager(this)
        manager.runningJobId?.let { manager.timeout(it) }
        stopForegroundCompat()
        stopSelf()
    }

    override fun onDestroy() {
        val manager = InstallationsController.manager(this)
        // If the system destroys the service mid-job, stop the job as a pause so it can resume.
        manager.runningJobId?.let { manager.pause(it) }
        manager.removeListener(listener)
        worker.shutdown()
        super.onDestroy()
    }

    companion object {
        private const val PLACEHOLDER_ID = 4099

        fun start(context: Context) {
            context.startForegroundService(Intent(context, InstallService::class.java))
        }
    }
}
