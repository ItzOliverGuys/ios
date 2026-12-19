package com.tml.pockethoster.install

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InstallNotificationModelTest {
    private val base = InstallJob(
        id = "job-1",
        notificationId = 4101,
        component = ComponentId.DEBIAN_13,
        version = "13.8",
        architecture = "arm64",
        url = "https://example.invalid/rootfs.tar.gz",
        format = ArchiveFormat.TAR_GZ,
        checksum = Checksum(ChecksumAlgorithm.SHA256, "a".repeat(64)),
        expectedSize = 30L * 1024 * 1024,
        phase = JobPhase.QUEUED,
        createdAtMillis = 0,
        updatedAtMillis = 0,
    )

    @Test
    fun everyActivePhaseIsOneOngoingNotificationWithTheSameId() {
        val phases = listOf(JobPhase.QUEUED, JobPhase.DOWNLOADING, JobPhase.VERIFYING, JobPhase.EXTRACTING, JobPhase.INSTALLING)
        val specs = phases.map { InstallNotificationModel.map(base.copy(phase = it))!! }
        assertTrue(specs.all { it.ongoing && !it.autoCancel })
        assertEquals(setOf(4101), specs.map { it.notificationId }.toSet())
        assertEquals(
            listOf("Waiting to install", "Downloading", "Verifying", "Extracting", "Installing"),
            specs.map { it.title.substringBefore(" Debian") },
        )
        assertTrue(specs.all { it.title.endsWith("Debian 13 (trixie) 13.8") })
    }

    @Test
    fun downloadingShowsBytesPercentSpeedAndDeterminateProgress() {
        val spec = InstallNotificationModel.map(
            base.copy(
                phase = JobPhase.DOWNLOADING,
                downloadedBytes = 15L * 1024 * 1024,
                totalBytes = 30L * 1024 * 1024,
                bytesPerSecond = 2L * 1024 * 1024,
                rangeSupported = true,
            ),
        )!!
        assertEquals("15.0 MB / 30.0 MB · 50% · 2.0 MB/s", spec.text)
        assertFalse(spec.indeterminate)
        assertEquals(500, spec.progress)
        assertEquals(listOf(NotificationAction.PAUSE, NotificationAction.CANCEL), spec.actions)
    }

    @Test
    fun pauseIsOfferedOnlyWhenTheServerSupportsRanges() {
        listOf(null, false).forEach { range ->
            val spec = InstallNotificationModel.map(base.copy(phase = JobPhase.DOWNLOADING, rangeSupported = range))!!
            assertEquals(listOf(NotificationAction.CANCEL), spec.actions)
        }
    }

    @Test
    fun unknownTotalIsIndeterminate() {
        val spec = InstallNotificationModel.map(base.copy(phase = JobPhase.DOWNLOADING, totalBytes = null, downloadedBytes = 2048))!!
        assertTrue(spec.indeterminate)
        assertEquals("2.0 KB", spec.text)
    }

    @Test
    fun installingHasNoActionsAndIsIndeterminate() {
        val spec = InstallNotificationModel.map(base.copy(phase = JobPhase.INSTALLING))!!
        assertTrue(spec.indeterminate)
        assertTrue(spec.actions.isEmpty())
    }

    @Test
    fun completionAndFailureAreDismissible() {
        val done = InstallNotificationModel.map(base.copy(phase = JobPhase.COMPLETED))!!
        assertFalse(done.ongoing)
        assertTrue(done.autoCancel)
        assertFalse(done.showProgress)
        assertEquals("Installed Debian 13 (trixie) 13.8", done.title)

        val failed = InstallNotificationModel.map(base.copy(phase = JobPhase.FAILED, error = "Verification failed: SHA-256 mismatch"))!!
        assertFalse(failed.ongoing)
        assertTrue(failed.isFailure)
        assertEquals("Verification failed: SHA-256 mismatch", failed.text)
        assertEquals(4101, failed.notificationId)
    }

    @Test
    fun pausedOffersResumeAndCancel() {
        val spec = InstallNotificationModel.map(
            base.copy(phase = JobPhase.PAUSED, pauseReason = "Paused", downloadedBytes = 3, totalBytes = 10),
        )!!
        assertFalse(spec.ongoing)
        assertEquals(listOf(NotificationAction.RESUME, NotificationAction.CANCEL), spec.actions)
        assertEquals("Paused · 30% downloaded", spec.text)
    }

    @Test
    fun cancelledRemovesTheNotification() {
        assertNull(InstallNotificationModel.map(base.copy(phase = JobPhase.CANCELLED)))
    }

    @Test
    fun throttleLimitsProgressButLetsPhaseChangesThrough() {
        val throttle = NotificationThrottle(1_000)
        val downloading = base.copy(phase = JobPhase.DOWNLOADING)
        assertTrue(throttle.shouldPost(downloading, 0))
        assertFalse(throttle.shouldPost(downloading.copy(downloadedBytes = 10), 300))
        assertFalse(throttle.shouldPost(downloading.copy(downloadedBytes = 20), 999))
        assertTrue(throttle.shouldPost(downloading.copy(downloadedBytes = 30), 1_000))
        assertTrue(throttle.shouldPost(base.copy(phase = JobPhase.VERIFYING), 1_100))
        assertTrue(throttle.shouldPost(base.copy(phase = JobPhase.COMPLETED), 1_150))
    }

    @Test
    fun bytesFormat() {
        assertEquals("512 B", Bytes.format(512))
        assertEquals("1.5 KB", Bytes.format(1536))
        assertEquals("120 MB", Bytes.format(120L * 1024 * 1024))
        assertEquals("2.9 GB", Bytes.format((2.9 * 1024 * 1024 * 1024).toLong()))
    }
}
