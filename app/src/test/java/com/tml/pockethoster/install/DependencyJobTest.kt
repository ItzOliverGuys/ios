package com.tml.pockethoster.install

import com.tml.pockethoster.linux.CancelSignal
import com.tml.pockethoster.linux.DependencyCancelledException
import com.tml.pockethoster.linux.DependencyInstallException
import com.tml.pockethoster.linux.DependencyInstallResult
import com.tml.pockethoster.linux.DependencyInterruptedException
import com.tml.pockethoster.linux.DependencyPhase
import com.tml.pockethoster.linux.DependencyProgress
import com.tml.pockethoster.linux.DependencySetId
import com.tml.pockethoster.linux.DependencyVerification
import com.tml.pockethoster.linux.DpkgPackage
import com.tml.pockethoster.linux.VerificationItem
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Dependency (apt) jobs in [InstallationManager], with a fake executor: no package manager runs. */
class DependencyJobTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val server = TestServer()
    private lateinit var layout: InstallLayout

    @Before
    fun setUp() {
        layout = InstallLayout(temp.newFolder("files"))
    }

    @After
    fun tearDown() = server.close()

    private fun manager(executor: DependencyExecutor?) = InstallationManager(
        layout,
        UrlConnectionHttpClient(),
        JvmFileSystemOps,
        downloader = Downloader(UrlConnectionHttpClient(), sleeper = {}),
        dependencyExecutor = executor,
    )

    private fun installDebian(m: InstallationManager) {
        val version = "13.8+20261123"
        val bytes = Fixtures.rootfs(version)
        val artifact = Fixtures.artifact(ComponentId.DEBIAN_13, version, server.put("/debian.tar.gz", bytes), bytes)
        val job = (m.enqueue(artifact, Compatibility.Compatible) as EnqueueResult.Enqueued).job
        assertEquals(JobPhase.COMPLETED, m.run(job.id).phase)
    }

    private val okResult = DependencyInstallResult(
        installedNow = listOf("libicu76"),
        alreadyInstalled = emptyList(),
        verification = DependencyVerification(
            listOf(VerificationItem("libicu76", true, "76.1-4 (arm64)")),
            listOf(DpkgPackage("libicu76", "76.1-4", "arm64", "install", "ok", "installed", 37220)),
            1,
        ),
        addedPackages = listOf("libicu76"),
        addedSizeBytes = 37220L * 1024,
    )

    private class Fake(val body: (InstallJob, CancelSignal, CancelSignal, (DependencyProgress) -> Unit, (String) -> Unit) -> DependencyInstallResult) : DependencyExecutor {
        override fun execute(job: InstallJob, cancel: CancelSignal, abort: CancelSignal, onProgress: (DependencyProgress) -> Unit, log: (String) -> Unit) =
            body(job, cancel, abort, onProgress, log)
    }

    private fun enqueueDeps(m: InstallationManager, missing: List<String> = listOf("libicu76")) =
        m.enqueueDependencies(ComponentId.DEBIAN_13, DependencySetId.DOTNET8, missing)

    @Test
    fun refusedWithoutExecutorOrDistro() {
        assertTrue(enqueueDeps(manager(null)) is EnqueueResult.NotInstallable)
        val m = manager(Fake { _, _, _, _, _ -> okResult })
        val r = enqueueDeps(m)
        assertTrue(r is EnqueueResult.NotInstallable)
        assertTrue((r as EnqueueResult.NotInstallable).reason.contains("Install Debian"))
    }

    @Test
    fun successSavesRecordAndLog() {
        var seen: InstallJob? = null
        val m = manager(Fake { job, _, _, progress, log ->
            seen = job
            progress(DependencyProgress(DependencyPhase.UPDATING_INDEXES, null, null))
            progress(DependencyProgress(DependencyPhase.INSTALLING, 0.5, "Setting up libicu76"))
            log("Setting up libicu76 (76.1-4) ...")
            okResult
        })
        installDebian(m)
        val job = (enqueueDeps(m) as EnqueueResult.Enqueued).job
        assertTrue(job.isDependency)
        assertEquals(listOf("libicu76"), job.packages)
        val done = m.run(job.id)
        assertEquals(JobPhase.COMPLETED, done.phase)
        assertEquals(DependencySetId.DOTNET8.id, seen!!.dependencySet)
        val record = m.dependencyRecords.load(ComponentId.DEBIAN_13, DependencySetId.DOTNET8.id)
        assertNotNull(record)
        assertTrue(record!!.verified)
        assertTrue(m.jobLog(job.id).contains("Setting up libicu76"))
        // The distribution itself stays installed and untouched.
        assertTrue(m.installed().any { it.component == ComponentId.DEBIAN_13 })
    }

    @Test
    fun onlyOneJobPerDistribution() {
        val m = manager(Fake { _, _, _, _, _ -> okResult })
        installDebian(m)
        enqueueDeps(m)
        assertTrue(m.enqueueDependencies(ComponentId.DEBIAN_13, DependencySetId.MONO, listOf("mono-runtime")) is EnqueueResult.AlreadyRunning)
    }

    @Test
    fun interruptionPausesAndResumeRunsAgain() {
        var calls = 0
        val m = manager(Fake { _, _, _, _, _ ->
            calls++
            if (calls == 1) throw DependencyInterruptedException("time limit") else okResult
        })
        installDebian(m)
        val job = (enqueueDeps(m) as EnqueueResult.Enqueued).job
        val paused = m.run(job.id)
        assertEquals(JobPhase.PAUSED, paused.phase)
        assertTrue(paused.pauseReason!!.contains("dpkg --configure -a"))
        assertNull(m.dependencyRecords.load(ComponentId.DEBIAN_13, DependencySetId.DOTNET8.id))
        assertEquals(JobPhase.QUEUED, m.resume(job.id)!!.phase)
        assertEquals(JobPhase.COMPLETED, m.run(job.id).phase)
        assertEquals(2, calls)
    }

    @Test
    fun appDyingMidInstallIsRecoveredAsPausedForRepair() {
        lateinit var recovered: List<InstallJob>
        val m = manager(Fake { _, _, _, progress, _ ->
            progress(DependencyProgress(DependencyPhase.INSTALLING, 0.3, "Unpacking libicu76"))
            // A fresh process (the app restarted) finds the job active with nobody running it.
            recovered = manager(Fake { _, _, _, _, _ -> okResult }).recover()
            throw DependencyInterruptedException("killed")
        })
        installDebian(m)
        val job = (enqueueDeps(m) as EnqueueResult.Enqueued).job
        m.run(job.id)
        val r = recovered.first { it.id == job.id }
        assertEquals(JobPhase.PAUSED, r.phase)
        assertTrue(r.pauseReason!!.contains("dpkg --configure -a"))
    }

    @Test
    fun cancelAndFailureAreReported() {
        val m = manager(Fake { _, _, _, _, _ -> throw DependencyCancelledException() })
        installDebian(m)
        val job = (enqueueDeps(m) as EnqueueResult.Enqueued).job
        assertEquals(JobPhase.CANCELLED, m.run(job.id).phase)

        val m2 = manager(Fake { _, _, _, _, _ -> throw DependencyInstallException("apt-get install failed (exit 100)", "E: Unable to locate package libicu76") })
        val job2 = (enqueueDeps(m2) as EnqueueResult.Enqueued).job
        val failed = m2.run(job2.id)
        assertEquals(JobPhase.FAILED, failed.phase)
        assertTrue(failed.error!!.contains("apt-get install failed"))
        assertTrue(m2.jobLog(job2.id).contains("Unable to locate package"))
    }

    @Test
    fun removingDistributionDropsItsPackageRecords() {
        val m = manager(Fake { _, _, _, _, _ -> okResult })
        installDebian(m)
        m.run((enqueueDeps(m) as EnqueueResult.Enqueued).job.id)
        assertNotNull(m.dependencyRecords.load(ComponentId.DEBIAN_13, DependencySetId.DOTNET8.id))
        val key = m.installed().first { it.component == ComponentId.DEBIAN_13 }.installKey
        assertEquals(RemoveResult.Removed, m.remove(key))
        assertNull(m.dependencyRecords.load(ComponentId.DEBIAN_13, DependencySetId.DOTNET8.id))
    }
}
