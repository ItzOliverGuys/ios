package com.tml.pockethoster.install

import com.tml.pockethoster.install.Fixtures.TarItem
import java.io.File
import java.io.IOException
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class InstallationManagerTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val server = TestServer()
    private lateinit var filesDir: File
    private lateinit var layout: InstallLayout

    @Before
    fun setUp() {
        filesDir = temp.newFolder("files")
        layout = InstallLayout(filesDir)
    }

    @After
    fun tearDown() = server.close()

    private fun manager() = InstallationManager(
        layout,
        UrlConnectionHttpClient(),
        JvmFileSystemOps,
        downloader = Downloader(UrlConnectionHttpClient(), sleeper = {}),
    )

    private fun enqueue(m: InstallationManager, artifact: RemoteArtifact): InstallJob =
        (m.enqueue(artifact, Compatibility.Compatible) as EnqueueResult.Enqueued).job

    private fun debian(version: String = "13.8+20261123", bytes: ByteArray = Fixtures.rootfs(version), path: String = "/debian-$version.tar.gz") =
        Fixtures.artifact(ComponentId.DEBIAN_13, version, server.put(path, bytes), bytes)

    private fun temporaryFiles() = layout.temporaryDir.listFiles()?.toList().orEmpty()

    @Test
    fun installWritesManifestOnlyAfterEverythingSucceeded() {
        val m = manager()
        val job = enqueue(m, debian())
        val phases = mutableListOf<JobPhase>()
        val manifestSeenBeforeComplete = mutableListOf<Boolean>()
        m.addListener { job ->
            if (phases.lastOrNull() != job.phase) {
                phases += job.phase
                if (job.phase != JobPhase.COMPLETED) manifestSeenBeforeComplete += layout.manifestFile(job.installKey).exists()
            }
        }
        val done = m.run(job.id)
        assertEquals(JobPhase.COMPLETED, done.phase)
        assertEquals(
            listOf(JobPhase.DOWNLOADING, JobPhase.VERIFYING, JobPhase.EXTRACTING, JobPhase.INSTALLING, JobPhase.COMPLETED),
            phases,
        )
        assertTrue(manifestSeenBeforeComplete.none { it })
        val installed = m.installed().single()
        assertEquals("13.8+20261123", installed.version)
        assertEquals("linux/distros/debian-13", installed.relativePath)
        assertTrue(installed.checksumVerified)
        assertTrue(installed.sizeBytes > 0)
        assertEquals(0, installed.hardlinksCopied)
        assertEquals("13.8+20261123\n", File(filesDir, "linux/distros/debian-13/etc/debian_version").readText())
        assertTrue(Files.isSymbolicLink(File(filesDir, "linux/distros/debian-13/bin").toPath()))
        assertTrue("temporary files cleaned", temporaryFiles().isEmpty())
        assertEquals("App storage › linux/distros/debian-13", layout.locationLabel(ComponentId.DEBIAN_13, installed.version))
    }

    @Test
    fun checksumFailureLeavesNothingInstalled() {
        val bytes = Fixtures.rootfs()
        val wrong = Checksum(ChecksumAlgorithm.SHA256, "0".repeat(64))
        val artifact = Fixtures.artifact(ComponentId.DEBIAN_13, "13.8", server.put("/d.tar.gz", bytes), bytes, checksum = wrong)
        val m = manager()
        val done = m.run(enqueue(m, artifact).id)
        assertEquals(JobPhase.FAILED, done.phase)
        assertTrue(done.error!!, done.error!!.startsWith("Verification failed: SHA-256 mismatch"))
        assertTrue(m.installed().isEmpty())
        assertFalse(layout.installDir(ComponentId.DEBIAN_13, "13.8").exists())
        assertFalse(layout.manifestFile("debian-13").exists())
        assertTrue("bad download is not kept", temporaryFiles().isEmpty())
    }

    @Test
    fun sizeCheckIsUsedWhenNoChecksumIsPublished() {
        val zip = Fixtures.zip("tModLoader.dll" to "x".toByteArray())
        val good = Fixtures.artifact(ComponentId.TMODLOADER_SERVER, "2026.10.3.1", server.put("/t.zip", zip), zip, ArchiveFormat.ZIP, checksum = null)
        val m = manager()
        val done = m.run(enqueue(m, good).id)
        assertEquals(JobPhase.COMPLETED, done.phase)
        assertFalse(m.installed().single().checksumVerified)
    }

    @Test
    fun extractionFailureAndTraversalLeaveNothingInstalled() {
        val bytes = Fixtures.tarGz(TarItem.FileItem("../../profiles/evil", "x".toByteArray()))
        val artifact = Fixtures.artifact(ComponentId.UBUNTU_24_04, "24.04.5", server.put("/u.tar.gz", bytes), bytes)
        val m = manager()
        val done = m.run(enqueue(m, artifact).id)
        assertEquals(JobPhase.FAILED, done.phase)
        assertTrue(done.error!!, done.error!!.startsWith("Extraction failed: Path traversal"))
        assertFalse(File(filesDir, "profiles/evil").exists())
        assertFalse(layout.installDir(ComponentId.UBUNTU_24_04, "24.04.5").exists())
        assertTrue(m.installed().isEmpty())
        assertTrue(temporaryFiles().isEmpty())
    }

    @Test
    fun duplicateJobsAndReinstallsAreRefused() {
        val m = manager()
        val artifact = debian()
        val job = enqueue(m, artifact)
        assertTrue(m.enqueue(artifact, Compatibility.Compatible) is EnqueueResult.AlreadyRunning)
        assertTrue(m.enqueue(debian("13.9", path = "/other.tar.gz"), Compatibility.Compatible) is EnqueueResult.AlreadyRunning)
        m.run(job.id)
        assertTrue(m.enqueue(artifact, Compatibility.Compatible) is EnqueueResult.AlreadyInstalled)
        assertEquals(1, m.jobs().size)
    }

    @Test
    fun incompatibleOrUnverifiableArtifactsAreNotQueued() {
        val m = manager()
        assertTrue(m.enqueue(debian(), Compatibility.Incompatible("no")) is EnqueueResult.NotInstallable)
        val unverifiable = debian().copy(checksum = null, sizeBytes = null)
        assertTrue(m.enqueue(unverifiable, Compatibility.Compatible) is EnqueueResult.NotInstallable)
        val noBuild = debian().copy(notInstallableReason = "no arm64 build")
        assertTrue(m.enqueue(noBuild, Compatibility.Compatible) is EnqueueResult.NotInstallable)
        assertTrue(m.jobs().isEmpty())
    }

    private fun terrariaZip(): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(out).use { zip ->
            listOf(
                "1462/Linux/FNA.dll" to ByteArray(40_000) { 2 },
                "1462/Linux/FNA.dll.config" to "<configuration/>".toByteArray(),
                "1462/Linux/System.dll" to ByteArray(30_000) { 4 },
                "1462/Linux/TerrariaServer.exe" to ByteArray(300_000) { (it % 97).toByte() },
                "1462/Windows/TerrariaServer.exe" to ByteArray(10) { 1 },
            ).forEach { (name, bytes) ->
                zip.putNextEntry(java.util.zip.ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    @Test
    fun terrariaInstallsOnlyTheManagedFilesByRange() {
        val m = manager()
        val url = server.put("/terraria-server-1462.zip", terrariaZip())
        val artifact = TerrariaSource.artifact("1.4.6.2").copy(url = url)
        val job = (m.enqueue(artifact, CompatibilityChecker.evaluate(artifact, ARM64_DEVICE)) as EnqueueResult.Enqueued).job
        assertEquals(true, job.rangeSupported)
        val phases = mutableListOf<JobPhase>()
        m.addListener { if (phases.lastOrNull() != it.phase) phases += it.phase }
        val done = m.run(job.id)
        assertEquals(JobPhase.COMPLETED, done.phase)
        assertEquals(listOf(JobPhase.DOWNLOADING, JobPhase.VERIFYING, JobPhase.INSTALLING, JobPhase.COMPLETED), phases)
        assertEquals(done.totalBytes, done.downloadedBytes)
        val dir = layout.installDir(ComponentId.TERRARIA_SERVER, "1.4.6.2")
        assertEquals(setOf("TerrariaServer.exe", "FNA.dll", "FNA.dll.config"), dir.list()!!.toSet())
        assertEquals(300_000L, File(dir, "TerrariaServer.exe").length())
        val installed = m.installed().single()
        assertEquals(ComponentId.TERRARIA_SERVER, installed.component)
        assertEquals("software/terraria/1.4.6.2", installed.relativePath)
        assertTrue(temporaryFiles().isEmpty())
        assertTrue(server.rangeHeaders.all { it != null })
    }

    @Test
    fun terrariaPackageWithoutTheExeFailsCleanly() {
        val m = manager()
        val url = server.put("/bad.zip", Fixtures.zip("1462/Linux/FNA.dll" to ByteArray(10) { 1 }))
        val artifact = TerrariaSource.artifact("1.4.6.2").copy(url = url)
        val job = (m.enqueue(artifact, Compatibility.Compatible) as EnqueueResult.Enqueued).job
        val done = m.run(job.id)
        assertEquals(JobPhase.FAILED, done.phase)
        assertTrue(done.error!!, done.error!!.contains("Linux/TerrariaServer.exe"))
        assertTrue(m.installed().isEmpty())
        assertTrue(temporaryFiles().isEmpty())
    }

    @Test
    fun removalNeverTouchesProfilesOrServers() {
        val id = "3f2b5d1e-8c4a-4e7b-9d6f-1a2b3c4d5e6f"
        val profile = File(filesDir, "profiles/$id/server.properties").write("name=Mine")
        val world = File(filesDir, "servers/$id/world.wld").write("world")
        val m = manager()
        m.run(enqueue(m, debian()).id)
        assertEquals(RemoveResult.Removed, m.remove("debian-13"))
        assertFalse(layout.installDir(ComponentId.DEBIAN_13, "x").exists())
        assertTrue(m.installed().isEmpty())
        assertEquals("name=Mine", profile.readText())
        assertEquals("world", world.readText())
        assertEquals(RemoveResult.NotInstalled, m.remove("debian-13"))
    }

    @Test
    fun removableGuardRejectsEverythingButInstallFolders() {
        listOf(
            filesDir,
            File(filesDir, "profiles"),
            File(filesDir, "servers"),
            File(filesDir, "servers/abc"),
            File(filesDir, "runtimes/dotnet"),
            File(filesDir, "runtimes/dotnet/8.0.34/shared"),
            File(filesDir, "linux/distros"),
            File(filesDir, "linux/distros/debian-13/../../../servers"),
            File(filesDir, "downloads"),
            temp.root,
        ).forEach { dir ->
            dir.mkdirs()
            try {
                layout.requireRemovable(dir)
                fail("accepted $dir")
            } catch (_: IOException) {
            }
        }
        // A link placed where an install folder belongs, pointing at user data, is refused.
        File(filesDir, "servers/s1").mkdirs()
        File(filesDir, "software/tmodloader").mkdirs()
        val link = File(filesDir, "software/tmodloader/1.0")
        Files.createSymbolicLink(link.toPath(), File(filesDir, "servers/s1").toPath())
        try {
            layout.requireRemovable(link)
            fail("accepted link")
        } catch (_: IOException) {
        }
        assertEquals(
            File(filesDir, "runtimes/dotnet/8.0.34").canonicalFile,
            layout.requireRemovable(File(filesDir, "runtimes/dotnet/8.0.34").apply { mkdirs() }),
        )
    }

    @Test
    fun stateSurvivesRestartAndResumesThePartFile() {
        val bytes = Fixtures.rootfs() + ByteArray(0)
        val artifact = debian(bytes = bytes)
        val first = manager()
        val job = enqueue(first, artifact)
        // Simulate the app dying mid-download: a persisted DOWNLOADING job and half a .part file.
        val half = bytes.size / 2
        layout.partFile(job.id).apply { parentFile.mkdirs(); writeBytes(bytes.copyOfRange(0, half)) }
        JobStore(layout).save(job.copy(phase = JobPhase.DOWNLOADING, downloadedBytes = half.toLong(), rangeSupported = true, etag = "\"v1\""))
        File(layout.stagingDir(job.id), "payload/junk").write("left over")

        val restarted = manager()
        val recovered = restarted.recover().single()
        assertEquals(JobPhase.PAUSED, recovered.phase)
        assertEquals(half.toLong(), recovered.downloadedBytes)
        assertEquals("Interrupted when the app was closed", recovered.pauseReason)
        assertFalse(layout.stagingDir(job.id).exists())
        assertTrue(layout.partFile(job.id).exists())

        assertEquals(JobPhase.QUEUED, restarted.resume(job.id)!!.phase)
        val done = restarted.run(job.id)
        assertEquals(JobPhase.COMPLETED, done.phase)
        assertEquals("bytes=$half-", server.rangeHeaders.single())
        assertNotNull(restarted.installed().single())
    }

    @Test
    fun recoveryRemovesOrphanedTemporaryFiles() {
        File(layout.temporaryDir, "unknown-job.part").write("x")
        File(layout.temporaryDir, "unknown-job.stage/payload/a").write("x")
        manager().recover()
        assertTrue(temporaryFiles().isEmpty())
    }

    @Test
    fun pauseKeepsProgressAndResumeFinishes() {
        val big = Fixtures.tarGz(TarItem.FileItem("big.bin", kotlin.random.Random(1).nextBytes(400_000)))
        val artifact = Fixtures.artifact(ComponentId.UBUNTU_24_04, "24.04.5", server.put("/big.tar.gz", big), big)
        val m = manager()
        val job = enqueue(m, artifact)
        m.addListener { if (it.phase == JobPhase.DOWNLOADING && it.downloadedBytes > 0) m.pause(it.id) }
        val paused = m.run(job.id)
        assertEquals(JobPhase.PAUSED, paused.phase)
        assertTrue(paused.downloadedBytes > 0)
        assertTrue(layout.partFile(job.id).exists())
        assertTrue(m.installed().isEmpty())
        val fresh = manager()
        fresh.resume(job.id)
        assertEquals(JobPhase.COMPLETED, fresh.run(job.id).phase)
        assertEquals(400_000L, File(filesDir, "linux/distros/ubuntu-24.04/big.bin").length())
    }

    @Test
    fun cancelDeletesPartialDownload() {
        val big = Fixtures.tarGz(TarItem.FileItem("big.bin", kotlin.random.Random(2).nextBytes(400_000)))
        val artifact = Fixtures.artifact(ComponentId.UBUNTU_24_04, "24.04.5", server.put("/big.tar.gz", big), big)
        val m = manager()
        val job = enqueue(m, artifact)
        m.addListener { if (it.phase == JobPhase.DOWNLOADING && it.downloadedBytes > 0) m.cancel(it.id) }
        assertEquals(JobPhase.CANCELLED, m.run(job.id).phase)
        assertFalse(layout.partFile(job.id).exists())
        assertTrue(m.installed().isEmpty())
        // A cancelled job does not block a new install.
        assertTrue(manager().enqueue(artifact, Compatibility.Compatible) is EnqueueResult.Enqueued)
    }

    @Test
    fun updateReplacesSingleVersionDistro() {
        val m = manager()
        m.run(enqueue(m, debian("13.8")).id)
        File(filesDir, "linux/distros/debian-13/old-only").write("old")
        m.run(enqueue(m, debian("13.9")).id)
        val installed = m.installed().single()
        assertEquals("13.9", installed.version)
        assertEquals("13.9\n", File(filesDir, "linux/distros/debian-13/etc/debian_version").readText())
        assertFalse(File(filesDir, "linux/distros/debian-13/old-only").exists())
        assertEquals(listOf("debian-13"), File(filesDir, "linux/distros").list()!!.toList())
    }

    @Test
    fun interruptedReplaceRollsBackToPreviousVersion() {
        val m = manager()
        m.run(enqueue(m, debian("13.8")).id)
        val update = enqueue(m, debian("13.9"))
        // Crash after the old install was moved aside and the new one moved in, before the manifest.
        val target = layout.installDir(ComponentId.DEBIAN_13, "13.9")
        val replaced = layout.replacedDir(ComponentId.DEBIAN_13, "13.9", update.id)
        Files.move(target.toPath(), replaced.toPath())
        File(target, "etc/debian_version").write("13.9\n")
        JobStore(layout).save(update.copy(phase = JobPhase.INSTALLING))

        val job = manager().recover().first { it.id == update.id }
        assertEquals(JobPhase.PAUSED, job.phase)
        assertFalse(replaced.exists())
        assertEquals("13.8\n", File(target, "etc/debian_version").readText())
        assertEquals("13.8", manager().installed().single().version)
    }

    @Test
    fun tmodloaderManifestRecordsRequiredDotnet() {
        val zip = Fixtures.zip(
            "tModLoader.runtimeconfig.json" to """{"runtimeOptions":{"framework":{"name":"Microsoft.NETCore.App","version":"8.0.0"}}}""".toByteArray(),
            "start-tModLoaderServer.sh" to "#!/bin/bash".toByteArray(),
        )
        val artifact = Fixtures.artifact(ComponentId.TMODLOADER_SERVER, "2026.10.3.1", server.put("/tml.zip", zip), zip, ArchiveFormat.ZIP)
        val m = manager()
        assertEquals(JobPhase.COMPLETED, m.run(enqueue(m, artifact).id).phase)
        val installed = m.installed().single()
        assertEquals("8.0.0", installed.requiredDotnet)
        assertEquals("software/tmodloader/2026.10.3.1", installed.relativePath)
    }

    @Test
    fun versionedComponentsInstallSideBySide() {
        val m = manager()
        val a = Fixtures.tarGz(TarItem.FileItem("dotnet", "8".toByteArray(), 0b111_101_101))
        val b = Fixtures.tarGz(TarItem.FileItem("dotnet", "8.0.33".toByteArray(), 0b111_101_101))
        m.run(enqueue(m, Fixtures.artifact(ComponentId.DOTNET_RUNTIME, "8.0.34", server.put("/a", a), a)).id)
        m.run(enqueue(m, Fixtures.artifact(ComponentId.DOTNET_RUNTIME, "8.0.33", server.put("/b", b), b)).id)
        assertEquals(setOf("8.0.34", "8.0.33"), m.installed().map { it.version }.toSet())
        assertTrue(Files.isExecutable(File(filesDir, "runtimes/dotnet/8.0.34/dotnet").toPath()))
        assertEquals(RemoveResult.Removed, m.remove("dotnet-runtime@8.0.34"))
        assertEquals(listOf("8.0.33"), m.installed().map { it.version })
    }

    @Test
    fun networkFailureKeepsPartForRetry() {
        val bytes = Fixtures.tarGz(TarItem.FileItem("big.bin", kotlin.random.Random(3).nextBytes(200_000)))
        val artifact = Fixtures.artifact(
            ComponentId.UBUNTU_24_04, "24.04.5",
            server.put("/flaky", TestServer.Resource(bytes, cutAfter = 50_000, cutTimes = 4)), bytes,
        )
        val m = manager()
        val failed = m.run(enqueue(m, artifact).id)
        assertEquals(JobPhase.FAILED, failed.phase)
        assertTrue(failed.error!!.startsWith("Download failed"))
        assertTrue(layout.partFile(failed.id).length() > 0)
        assertNull(layout.manifestFile("ubuntu-24.04").takeIf { it.exists() })
        m.resume(failed.id)
        assertEquals(JobPhase.COMPLETED, m.run(failed.id).phase)
    }
}
