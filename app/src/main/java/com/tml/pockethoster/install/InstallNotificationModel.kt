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
    /** Removes the notification on its own after this long (a failure's short note); null keeps it. */
    val timeoutAfterMillis: Long? = null,
) {
    companion object {
        const val PROGRESS_MAX = 1000

        /** How long a failure stays before it dismisses itself. */
        const val FAILURE_TIMEOUT_MILLIS = 10_000L
    }
}

object InstallNotificationModel {
    /**
     * Returns the notification for [job], or null when it should be removed (installed or
     * cancelled). A failure is a short note that dismisses itself after
     * [NotificationSpec.FAILURE_TIMEOUT_MILLIS].
     */
    fun map(job: InstallJob): NotificationSpec? {
        val name = job.displayName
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
            timeoutAfterMillis = if (isFailure) NotificationSpec.FAILURE_TIMEOUT_MILLIS else null,
        )
        if (job.isDependency) dependencySpec(job, name, ::spec)?.let { return it }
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
            JobPhase.PREPARING, JobPhase.UPDATING_INDEXES -> spec("${job.phaseLabel}: $name", job.phaseMessage ?: job.phaseLabel, job.phaseProgress)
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
            // A finished install removes its notification: nothing stacks up in the shade.
            JobPhase.COMPLETED, JobPhase.CANCELLED -> null
        }
    }

    /**
     * Dependency jobs (apt inside a distribution): the phase is the title (Updating indexes,
     * Downloading packages, Installing, Verifying) and the current apt line the text. Cancel is
     * offered only before dpkg starts changing files; there is no pause.
     */
    private fun dependencySpec(
        job: InstallJob,
        name: String,
        spec: (String, String, Double?, Boolean, Boolean, List<NotificationAction>, Boolean) -> NotificationSpec,
    ): NotificationSpec? {
        val cancel = listOf(NotificationAction.CANCEL)
        return when (job.phase) {
            JobPhase.QUEUED -> spec("Waiting to install $name", "Queued", null, true, true, cancel, false)
            JobPhase.PREPARING, JobPhase.UPDATING_INDEXES, JobPhase.DOWNLOADING ->
                spec("${job.phaseLabel}: $name", job.phaseMessage ?: job.packages.joinToString(" "), job.phaseProgress, true, true, cancel, false)
            JobPhase.INSTALLING, JobPhase.VERIFYING, JobPhase.EXTRACTING ->
                spec("${job.phaseLabel}: $name", job.phaseMessage ?: job.phaseLabel, job.phaseProgress, true, true, emptyList(), false)
            JobPhase.PAUSED -> spec("Interrupted: $name", job.pauseReason ?: "Paused", null, false, false, listOf(NotificationAction.RESUME), false)
            JobPhase.FAILED -> spec("Could not install $name", job.error ?: "Install failed", null, false, false, emptyList(), true)
            else -> null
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

    @Synchronized
    fun forget(jobId: String) {
        last.remove(jobId)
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

/**
 * When to ask for POST_NOTIFICATIONS before an install (Android 13+, API 33): only when it is not
 * granted and it was not asked already in this app run. Installs never wait on the answer.
 */
object NotificationPermissionPolicy {
    const val TIRAMISU = 33

    @Volatile
    var askedThisRun: Boolean = false

    fun shouldRequest(sdkInt: Int, granted: Boolean, alreadyAsked: Boolean): Boolean =
        sdkInt >= TIRAMISU && !granted && !alreadyAsked
}
