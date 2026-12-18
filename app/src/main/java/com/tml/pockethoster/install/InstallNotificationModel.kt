package com.tml.pockethoster.install

import java.util.Locale

enum class NotificationAction(val label: String) { PAUSE("Pause"), RESUME("Resume"), CANCEL("Cancel") }

/**
 * Platform-free description of the one notification a job shows. The service turns it into an
 * Android notification; tests check the mapping directly.
 */
data class NotificationSpec(
    val notificationId: Int,
    val jobId: String,
    val title: String,
    val text: String,
    val showProgress: Boolean,
    /** 0..[PROGRESS_MAX]; ignored when [indeterminate]. */
    val progress: Int,
    val indeterminate: Boolean,
    /** Ongoing notifications cannot be swiped away; they back the foreground service. */
    val ongoing: Boolean,
    val autoCancel: Boolean,
    val actions: List<NotificationAction>,
    val isFailure: Boolean = false,
) {
    companion object {
        const val PROGRESS_MAX = 1000
    }
}

object InstallNotificationModel {
    /** Returns the notification for [job], or null when it should be removed. */
    fun map(job: InstallJob): NotificationSpec? {
        val name = "${job.component.displayName} ${job.version}"
        fun spec(
            title: String,
            text: String,
            fraction: Double?,
            showProgress: Boolean = true,
            ongoing: Boolean = true,
            actions: List<NotificationAction> = listOf(NotificationAction.CANCEL),
            isFailure: Boolean = false,
        ) = NotificationSpec(
            notificationId = job.notificationId,
            jobId = job.id,
            title = title,
            text = text,
            showProgress = showProgress,
            progress = ((fraction ?: 0.0) * NotificationSpec.PROGRESS_MAX).toInt().coerceIn(0, NotificationSpec.PROGRESS_MAX),
            indeterminate = showProgress && fraction == null,
            ongoing = ongoing,
            autoCancel = !ongoing,
            actions = actions,
            isFailure = isFailure,
        )
        return when (job.phase) {
            JobPhase.QUEUED -> spec("Waiting to install $name", "Queued", null)
            JobPhase.DOWNLOADING -> spec(
                title = "Downloading $name",
                text = downloadText(job),
                fraction = job.downloadFraction,
                actions = if (job.rangeSupported == true) {
                    listOf(NotificationAction.PAUSE, NotificationAction.CANCEL)
                } else {
                    listOf(NotificationAction.CANCEL)
                },
            )
            JobPhase.VERIFYING -> spec(
                "Verifying $name",
                "Checking ${job.checksum?.algorithm?.label ?: "file size"}",
                job.phaseProgress,
            )
            JobPhase.EXTRACTING -> spec("Extracting $name", percentText(job.phaseProgress, "Unpacking files"), job.phaseProgress)
            JobPhase.INSTALLING -> spec("Installing $name", "Moving files into place", null, actions = emptyList())
            JobPhase.PAUSED -> spec(
                title = "Paused: $name",
                text = listOfNotNull(
                    job.pauseReason,
                    job.downloadFraction?.let { "${percent(it)} downloaded" },
                ).joinToString(" · "),
                fraction = job.downloadFraction,
                showProgress = false,
                ongoing = false,
                actions = listOf(NotificationAction.RESUME, NotificationAction.CANCEL),
            )
            JobPhase.FAILED -> spec(
                title = "Could not install $name",
                text = job.error ?: "Install failed",
                fraction = null,
                showProgress = false,
                ongoing = false,
                actions = emptyList(),
                isFailure = true,
            )
            JobPhase.COMPLETED -> spec("Installed $name", "Ready in Installations", null, showProgress = false, ongoing = false, actions = emptyList())
            JobPhase.CANCELLED -> null
        }
    }

    fun downloadText(job: InstallJob): String {
        val parts = mutableListOf<String>()
        val total = job.totalBytes
        parts += if (total != null) "${Bytes.format(job.downloadedBytes)} / ${Bytes.format(total)}" else Bytes.format(job.downloadedBytes)
        job.downloadFraction?.let { parts += percent(it) }
        if (job.bytesPerSecond > 0) parts += "${Bytes.format(job.bytesPerSecond)}/s"
        return parts.joinToString(" · ")
    }

    private fun percentText(fraction: Double?, fallback: String) = fraction?.let { percent(it) } ?: fallback

    private fun percent(fraction: Double) = "${(fraction * 100).toInt().coerceIn(0, 100)}%"
}

/**
 * Lets a progress notification through at most once per [intervalMillis] per job, but always
 * when the phase changes, so updates stay in place without flooding the notification manager.
 */
class NotificationThrottle(private val intervalMillis: Long = 1_000) {
    private val last = HashMap<String, Pair<Long, JobPhase>>()

    @Synchronized
    fun shouldPost(job: InstallJob, nowMillis: Long): Boolean {
        val previous = last[job.id]
        val post = previous == null || previous.second != job.phase || nowMillis - previous.first >= intervalMillis
        if (post) last[job.id] = nowMillis to job.phase
        if (job.phase.finished) last.remove(job.id)
        return post
    }
}

object Bytes {
    fun format(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val units = listOf("KB", "MB", "GB", "TB")
        var value = bytes.toDouble() / 1024
        var unit = 0
        while (value >= 1024 && unit < units.lastIndex) {
            value /= 1024
            unit++
        }
        return if (value >= 100) String.format(Locale.US, "%.0f %s", value, units[unit]) else String.format(Locale.US, "%.1f %s", value, units[unit])
    }
}
