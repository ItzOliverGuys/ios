package com.tml.pockethoster.install

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.system.Os
import android.system.OsConstants
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tml.pockethoster.service.AndroidFileSystemOps
import com.tml.pockethoster.service.InstallNotifications
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Runs the installer's file-system work with android.system.Os on a real device/emulator. */
@RunWith(AndroidJUnit4::class)
class InstallationsInstrumentedTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var root: File

    @Before
    fun setUp() {
        root = File(context.cacheDir, "install-test-${System.nanoTime()}").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        FileTreeOps.deleteRecursively(root)
    }

    private fun tarGz(build: TarArchiveOutputStream.() -> Unit): File {
        val bytes = ByteArrayOutputStream()
        TarArchiveOutputStream(GzipCompressorOutputStream(bytes)).use { it.build() }
        return File(root, "a.tar.gz").apply { writeBytes(bytes.toByteArray()) }
    }

    private fun TarArchiveOutputStream.file(name: String, content: String, mode: Int) {
        putArchiveEntry(TarArchiveEntry(name).apply { size = content.length.toLong(); this.mode = mode or 0x8000 })
        write(content.toByteArray())
        closeArchiveEntry()
    }

    @Test
    fun extractsSymlinksHardlinksAndExecBitsWithOs() {
        val archive = tarGz {
            putArchiveEntry(TarArchiveEntry("./usr/bin/", TarArchiveEntry.LF_DIR).apply { mode = 0b111_101_101 or 0x4000 }); closeArchiveEntry()
            file("./usr/bin/tool", "#!/bin/sh\n", 0b111_101_101)
            putArchiveEntry(TarArchiveEntry("./bin", TarArchiveEntry.LF_SYMLINK).apply { linkName = "usr/bin" }); closeArchiveEntry()
            putArchiveEntry(TarArchiveEntry("./usr/bin/tool2", TarArchiveEntry.LF_LINK).apply { linkName = "./usr/bin/tool" }); closeArchiveEntry()
        }
        val dest = File(root, "out")
        val result = ArchiveExtractor(AndroidFileSystemOps).extract(archive, ArchiveFormat.TAR_GZ, dest)
        assertEquals(1, result.symlinks)
        assertEquals(1, result.hardlinks)
        val tool = File(dest, "usr/bin/tool")
        assertTrue(tool.canExecute())
        assertEquals("usr/bin", Os.readlink(File(dest, "bin").path))
        assertTrue(OsConstants.S_ISLNK(Os.lstat(File(dest, "bin").path).st_mode))
        // A real hard link where the storage allows link(); otherwise an identical copy.
        val tool2 = File(dest, "usr/bin/tool2")
        assertEquals(tool.readText(), tool2.readText())
        assertTrue(tool2.canExecute())
        assertEquals(Os.stat(tool.path).st_mode, Os.stat(tool2.path).st_mode)
        if (result.hardlinksCopied == 0) assertEquals(Os.stat(tool.path).st_ino, Os.stat(tool2.path).st_ino)
        assertTrue(FileTreeOps.deleteRecursively(dest))
        assertFalse(dest.exists())
    }

    @Test
    fun rejectsTraversalOnDevice() {
        val archive = tarGz { file("../escape.txt", "x", 0b110_100_100) }
        try {
            ArchiveExtractor(AndroidFileSystemOps).extract(archive, ArchiveFormat.TAR_GZ, File(root, "out"))
            fail("expected rejection")
        } catch (_: UnsafeArchiveException) {
        }
        assertFalse(File(root, "escape.txt").exists())
    }

    @Test
    fun removalGuardProtectsProfilesAndServersInRealFilesDir() {
        val layout = InstallLayout(context.filesDir)
        listOf(context.filesDir, File(context.filesDir, "profiles"), File(context.filesDir, "servers")).forEach {
            try {
                layout.requireRemovable(it)
                fail("accepted $it")
            } catch (_: IOException) {
            }
        }
        val dir = layout.installDir(ComponentId.DOTNET_RUNTIME, "0.0.0-test").apply { mkdirs() }
        try {
            assertEquals(dir.canonicalFile, layout.requireRemovable(dir))
        } finally {
            FileTreeOps.deleteRecursively(dir)
        }
    }

    @Test
    fun progressNotificationIsOngoingAndResultIsDismissible() {
        InstallNotifications.ensureChannels(context)
        val nm = context.getSystemService(NotificationManager::class.java)
        assertNotNull(nm.getNotificationChannel(InstallNotifications.CHANNEL_PROGRESS))
        assertNull(nm.getNotificationChannel("installations_results"))
        val job = InstallJob(
            id = "instrumented", notificationId = 4321, component = ComponentId.DEBIAN_13, version = "13.8",
            architecture = "arm64", url = "https://example.invalid", format = ArchiveFormat.TAR_GZ, checksum = null,
            expectedSize = 100, phase = JobPhase.DOWNLOADING, downloadedBytes = 40, totalBytes = 100, rangeSupported = true,
            createdAtMillis = 0, updatedAtMillis = 0,
        )
        val ongoing = InstallNotifications.build(context, InstallNotificationModel.map(job)!!)
        assertTrue(ongoing.flags and Notification.FLAG_ONGOING_EVENT != 0)
        assertTrue(ongoing.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
        assertEquals(2, ongoing.actions.size)
        assertNotNull(ongoing.contentIntent)
        assertEquals(400, ongoing.extras.getInt(Notification.EXTRA_PROGRESS))
        val failed = InstallNotifications.build(context, InstallNotificationModel.map(job.copy(phase = JobPhase.FAILED, error = "x"))!!)
        assertEquals(0, failed.flags and Notification.FLAG_ONGOING_EVENT)
        assertNotEquals(0, failed.flags and Notification.FLAG_AUTO_CANCEL)
        assertNotNull(failed.contentIntent)
    }
}
