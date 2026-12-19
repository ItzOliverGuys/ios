package com.tml.pockethoster.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.tml.pockethoster.MainActivity
import com.tml.pockethoster.install.InstallJob
import com.tml.pockethoster.install.InstallNotificationModel
import com.tml.pockethoster.install.NotificationAction
import com.tml.pockethoster.install.NotificationSpec

/** Builds and posts the per-job notifications described by [InstallNotificationModel]. */
object InstallNotifications {
    const val CHANNEL_PROGRESS = "installations_progress"
    const val CHANNEL_RESULTS = "installations_results"

    fun ensureChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_PROGRESS, "Install progress", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Ongoing downloads and installs of Linux distributions, runtimes and server software"
                setShowBadge(false)
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_RESULTS, "Install results", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Finished, paused and failed installs"
            },
        )
    }

    fun canPost(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun build(context: Context, spec: NotificationSpec): Notification {
        ensureChannels(context)
        val channel = if (spec.ongoing) CHANNEL_PROGRESS else CHANNEL_RESULTS
        val builder = Notification.Builder(context, channel)
            .setSmallIcon(if (spec.isFailure) android.R.drawable.stat_notify_error else android.R.drawable.stat_sys_download)
            .setContentTitle(spec.title)
            .setContentText(spec.text)
            .setStyle(Notification.BigTextStyle().bigText(spec.text))
            .setOngoing(spec.ongoing)
            .setOnlyAlertOnce(true)
            .setAutoCancel(spec.autoCancel)
            .setShowWhen(!spec.ongoing)
            .setCategory(if (spec.ongoing) Notification.CATEGORY_PROGRESS else Notification.CATEGORY_STATUS)
            .setContentIntent(openInstallations(context, spec.notificationId, spec.jobId))
        if (spec.showProgress) builder.setProgress(NotificationSpec.PROGRESS_MAX, spec.progress, spec.indeterminate)
        if (!spec.isFailure && !spec.ongoing) builder.setSmallIcon(android.R.drawable.stat_sys_download_done)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && spec.ongoing) {
            builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        }
        spec.actions.forEach { action ->
            val intent = when (action) {
                NotificationAction.RESUME -> resumeIntent(context, spec)
                else -> actionIntent(context, action, spec)
            }
            builder.addAction(Notification.Action.Builder(null as android.graphics.drawable.Icon?, action.label, intent).build())
        }
        return builder.build()
    }

    /** Posts (or removes) the notification for [job] when it is not tied to the service. */
    fun show(context: Context, job: InstallJob) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val spec = InstallNotificationModel.map(job)
        if (spec == null) {
            nm.cancel(job.notificationId)
            return
        }
        if (!canPost(context)) return
        nm.notify(spec.notificationId, build(context, spec))
    }

    fun cancel(context: Context, notificationId: Int) {
        context.getSystemService(NotificationManager::class.java)?.cancel(notificationId)
    }

    private fun openInstallations(context: Context, requestCode: Int, jobId: String): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            action = MainActivity.ACTION_OPEN_INSTALLATIONS
            if (jobId.isNotEmpty()) putExtra(MainActivity.EXTRA_JOB_ID, jobId)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        return PendingIntent.getActivity(context, requestCode, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    /** Resume starts a foreground service, which Android only allows from a visible app. */
    private fun resumeIntent(context: Context, spec: NotificationSpec): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            action = MainActivity.ACTION_OPEN_INSTALLATIONS
            putExtra(MainActivity.EXTRA_RESUME_JOB_ID, spec.jobId)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        return PendingIntent.getActivity(context, spec.notificationId + 100_000, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun actionIntent(context: Context, action: NotificationAction, spec: NotificationSpec): PendingIntent {
        val intent = Intent(context, InstallActionReceiver::class.java).apply {
            this.action = action.name
            putExtra(InstallActionReceiver.EXTRA_JOB_ID, spec.jobId)
        }
        val code = spec.notificationId * 4 + action.ordinal
        return PendingIntent.getBroadcast(context, code, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }
}

/** Pause and Cancel buttons on install notifications. */
class InstallActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val jobId = intent.getStringExtra(EXTRA_JOB_ID) ?: return
        when (intent.action) {
            NotificationAction.PAUSE.name -> InstallationsController.pause(context, jobId)
            NotificationAction.CANCEL.name -> InstallationsController.cancel(context, jobId)
        }
    }

    companion object {
        const val EXTRA_JOB_ID = "jobId"
    }
}
