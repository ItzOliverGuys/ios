package com.tml.pockethoster.service

import androidx.core.app.ServiceCompat
import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import com.tml.pockethoster.install.InstallJob
import com.tml.pockethoster.install.InstallNotificationModel
import com.tml.pockethoster.install.JobPhase
import com.tml.pockethoster.install.NotificationThrottle
import com.tml.pockethoster.install.ParallelQueue
import java.util.concurrent.ExecutorService
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Foreground service (type dataSync) that runs queued install jobs side by side, up to
 * [MAX_CONCURRENT] at once (never two for the same component; see InstallationManager.claimNext).
 *
 * Every running job has its own notification (its own id), updated in place at most about once
 * a second with a progress bar. One of them backs the foreground service; when that job ends the
 * service moves onto another running job's notification. A finished job's notification is
 * removed; a failed one shows a short failure that dismisses itself (see InstallNotifications).
 * The service stops itself when nothing is running or queued.
 *
 * On Android 15+ dataSync services have a daily time limit; [onTimeout] pauses the running jobs
 * (their partial downloads are kept) and stops the service.
 */
class InstallService : Service() {
    private lateinit var workers: ExecutorService
    private val throttle = NotificationThrottle(1_000)
    private val lock = Any()

    /**
     * Running job id → its notification id. Changed only under [lock]; read without it by
     * [onJobUpdate], which the manager may call while holding its own lock.
     */
    private val active = ConcurrentHashMap<String, Int>()

    /** The notification id currently backing the foreground service; guarded by [lock]. */
    private var foregroundId: Int? = null
    private val threadIds = AtomicInteger()
    private val listener: (InstallJob) -> Unit = { job -> onJobUpdate(job) }

    override fun onCreate() {
        super.onCreate()
        workers = Executors.newFixedThreadPool(MAX_CONCURRENT) { r -> Thread(r, "install-worker-${threadIds.incrementAndGet()}") }
        InstallNotifications.ensureChannels(this)
        InstallationsController.manager(this).addListener(listener)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // startForegroundService() requires startForeground() promptly, before any work.
        val manager = InstallationsController.manager(this)
        val current = active.keys.firstOrNull()?.let { manager.job(it) } ?: manager.nextQueued()
        if (current == null) {
            synchronized(lock) {
                if (active.isEmpty()) {
                    goForeground(PLACEHOLDER_ID, placeholder())
                    stopForegroundCompat()
                    stopSelf(startId)
                    return START_NOT_STICKY
                }
            }
        }
        val refusal = if (current != null) goForeground(current.notificationId, notificationFor(current)) else null
        if (refusal != null) {
            // E.g. Android 15+'s daily dataSync limit is used up: queued installs wait as paused
            // (with the reason) instead of the app crashing; Resume starts them again later.
            refuse("Android refused to run installs in the background: ${refusal.message ?: refusal.javaClass.simpleName}")
            return START_NOT_STICKY
        }
        pump()
        return START_NOT_STICKY
    }

    /** Starts queued jobs while there is a free slot; stops the service when nothing is left. */
    private fun pump() {
        val manager = InstallationsController.manager(this)
        synchronized(lock) {
            while (active.size < MAX_CONCURRENT) {
                val job = manager.claimNext(MAX_CONCURRENT) ?: break
                active[job.id] = job.notificationId
                if (foregroundId == null || foregroundId !in active.values) {
                    if (goForeground(job.notificationId, notificationFor(job)) != null) {
                        active.remove(job.id)
                        // The claimed job never started: put it back as paused with the others.
                        manager.releaseClaim(job.id)
                        refuseLocked("Android refused to run installs in the background")
                        return
                    }
                } else {
                    notify(job)
                }
                workers.execute { runOne(job) }
            }
            if (active.isEmpty()) {
                stopForegroundCompat()
                stopSelf()
            } else if (foregroundId !in active.values) {
                val first = active.keys.first()
                manager.job(first)?.let { goForeground(it.notificationId, notificationFor(it)) }
            }
        }
    }

    private fun runOne(job: InstallJob) {
        val manager = InstallationsController.manager(this)
        var finished: InstallJob = job
        try {
            finished = manager.run(job.id)
        } catch (e: Exception) {
            finished = manager.job(job.id) ?: job
        } finally {
            synchronized(lock) { active.remove(job.id) }
            throttle.forget(job.id)
            // Move the foreground onto another job (or stop) before this job's notification is
            // removed or replaced by its failure.
            pump()
            InstallNotifications.show(this, finished)
            InstallationsController.refresh(this)
        }
    }

    private fun refuse(reason: String) {
        synchronized(lock) { refuseLocked(reason) }
    }

    private fun refuseLocked(reason: String) {
        val manager = InstallationsController.manager(this)
        active.keys.forEach { manager.timeout(it) }
        manager.pauseQueued(reason)
        InstallationsController.refresh(this)
        if (active.isEmpty()) {
            stopForegroundCompat()
            stopSelf()
        }
    }

    private fun onJobUpdate(job: InstallJob) {
        if (!job.phase.active) return
        if (!active.containsKey(job.id)) return
        if (!throttle.shouldPost(job, SystemClock.elapsedRealtime())) return
        notify(job)
    }

    private fun notify(job: InstallJob) {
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

    /** Returns the error when Android refuses the foreground service, null when it worked. */
    private fun goForeground(id: Int, notification: Notification): Throwable? {
        synchronized(lock) {
            try {
                val type = ForegroundServiceTypes.forInstall(Build.VERSION.SDK_INT)
                if (type != null) {
                    ServiceCompat.startForeground(this, id, notification, type)
                } else {
                    startForeground(id, notification)
                }
            } catch (error: RuntimeException) {
                if (ForegroundServiceTypes.isRefusal(error)) return error
                throw error
            }
            foregroundId = id
            return null
        }
    }

    private fun stopForegroundCompat() {
        synchronized(lock) {
            if (foregroundId == null) return
            stopForeground(STOP_FOREGROUND_REMOVE)
            foregroundId = null
        }
    }

    /** Android 15+: the daily dataSync limit was reached. Pause and stop within seconds. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        val manager = InstallationsController.manager(this)
        manager.runningJobIds.forEach { manager.timeout(it) }
        stopForegroundCompat()
        stopSelf()
    }

    override fun onDestroy() {
        val manager = InstallationsController.manager(this)
        // If the system destroys the service mid-job, stop the jobs as a pause so they can resume.
        manager.runningJobIds.forEach { manager.pause(it) }
        manager.removeListener(listener)
        workers.shutdown()
        super.onDestroy()
    }

    companion object {
        private const val PLACEHOLDER_ID = 4099

        /** Installs and downloads that run at the same time. */
        const val MAX_CONCURRENT = ParallelQueue.DEFAULT_MAX_CONCURRENT

        fun start(context: Context) {
            context.startForegroundService(Intent(context, InstallService::class.java))
        }
    }
}
