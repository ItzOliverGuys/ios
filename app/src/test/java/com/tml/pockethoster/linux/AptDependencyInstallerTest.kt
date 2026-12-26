package com.tml.pockethoster.linux

import com.tml.pockethoster.install.ComponentId
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

/** No real apt or dpkg ever runs here: a fake [GuestRunner] edits the dpkg status file. */
class AptDependencyInstallerTest {
    private lateinit var root: File
    private val commands = mutableListOf<List<String>>()

    // A one-package set, so apt's output is easy to fake; the real Mono set lists seven packages.
    private val mono = DependencySet(
        DependencySetId.MONO, ComponentId.DEBIAN_13,
        listOf(PackageSpec("mono-runtime", "Mono runtime", "/usr/bin/mono")),
        emptyList(), "test set",
    )

    private fun stanza(name: String, state: String, arch: String = "arm64", flag: String = "ok") =
        "Package: $name\nStatus: install $flag $state\nArchitecture: $arch\nVersion: 1.0\nInstalled-Size: 10\n"

    private fun writeStatus(vararg stanzas: String) {
        DpkgDatabase.statusFile(root).apply { parentFile.mkdirs(); writeText(stanzas.joinToString("\n")) }
    }

    private fun result(cmd: List<String>, out: String = "", code: Int = 0, cancelled: Boolean = false) =
        GuestResult(cmd, if (cancelled) null else code, out, "", cancelled = cancelled)

    private inner class FakeRunner(val handler: (List<String>, CancelSignal, (OutputStream, String) -> Unit) -> GuestResult) : GuestRunner {
        override fun run(
            command: List<String>,
            guestEnv: Map<String, String>,
            timeoutMillis: Long,
            cancel: CancelSignal,
            onLine: (OutputStream, String) -> Unit,
        ): GuestResult {
            synchronized(commands) { commands += command }
            return handler(command, cancel, onLine)
        }
    }

    private fun base(cmd: List<String>): GuestResult? = when {
        cmd == listOf("dpkg", "--print-architecture") -> result(cmd, "arm64\n")
        cmd == listOf("mono", "--version") -> result(cmd, "Mono JIT compiler version 6.12.0.199 (Debian 6.12.0.199+dfsg-6)\n\tArchitecture:  arm64\n")
        else -> null
    }

    private fun isConfigure(cmd: List<String>) = cmd.firstOrNull() == "dpkg" && "--configure" in cmd && "-a" in cmd
    private fun apt(cmd: List<String>, sub: String) = cmd.firstOrNull() == "apt-get" && sub in cmd

    @Before
    fun setUp() {
        root = kotlin.io.path.createTempDirectory("rootfs").toFile()
        File(root, "etc/apt").mkdirs()
        File(root, "usr/bin").mkdirs()
        File(root, "usr/bin/mono").writeText("#!/bin/sh\n")
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun interruptedInstallIsRepairedFirst() {
        writeStatus(stanza("mono-runtime", "half-configured"))
        val runner = FakeRunner { cmd, _, _ ->
            base(cmd) ?: if (isConfigure(cmd)) {
                writeStatus(stanza("mono-runtime", "installed"))
                result(cmd)
            } else {
                fail("unexpected $cmd"); throw AssertionError()
            }
        }
        val phases = mutableListOf<DependencyPhase>()
        val r = AptDependencyInstaller(root, "debian-13", runner).install(mono, onProgress = { phases += it.phase })
        assertTrue(r.verification.ok)
        assertEquals(listOf("mono-runtime"), r.alreadyInstalled)
        assertTrue(r.installedNow.isEmpty())
        assertTrue(DependencyPhase.REPAIRING in phases)
        val i = commands.indexOfFirst { isConfigure(it) }
        assertEquals(1, i) // right after the architecture check
        assertTrue(commands.none { it.firstOrNull() == "apt-get" })
    }

    @Test
    fun pendingDpkgUpdatesAlsoTriggerRepair() {
        writeStatus(stanza("mono-runtime", "installed"))
        DpkgDatabase.updatesDir(root).mkdirs()
        File(DpkgDatabase.updatesDir(root), "0003").writeText("x")
        val runner = FakeRunner { cmd, _, _ ->
            base(cmd) ?: if (isConfigure(cmd)) { File(DpkgDatabase.updatesDir(root), "0003").delete(); result(cmd) } else result(cmd, code = 1)
        }
        AptDependencyInstaller(root, "debian-13", runner).install(mono)
        assertTrue(commands.any { isConfigure(it) })
    }

    @Test
    fun exit100PropagatesCauseWithoutCommandOrCredentials() {
        writeStatus(stanza("libc6", "installed"))
        val runner = FakeRunner { cmd, _, _ ->
            base(cmd) ?: GuestResult(cmd, 100, "Err:1 mirror", "E: Failed to fetch https://user:password@deb.debian.org/dists/file?token=secret Temporary failure resolving 'deb.debian.org'")
        }
        val failure = runCatching { AptDependencyInstaller(root, "debian-13", runner).install(mono) }.exceptionOrNull() as DependencyInstallException
        assertTrue(failure.message!!.contains("exit 100"))
        assertTrue(failure.message!!.contains("DNS"))
        assertFalse(failure.message!!.contains("Sandbox"))
        assertFalse(failure.message!!.contains("password"))
        assertFalse(failure.output.contains("secret"))
        assertEquals(1, commands.count { apt(it, "update") })
        assertFalse(AptDependencyInstaller.updateMarker(root).exists())
    }

    @Test
    fun partialIndexFailureWithZeroExitNeverBecomesFresh() {
        writeStatus(stanza("libc6", "installed"))
        val runner = FakeRunner { cmd, _, _ ->
            base(cmd) ?: GuestResult(cmd, 0, "Hit:1 mirror", "W: Some index files failed to download. They have been ignored.")
        }
        val failure = runCatching { AptDependencyInstaller(root, "debian-13", runner).install(mono) }.exceptionOrNull()
        assertTrue(failure is DependencyInstallException)
        assertFalse(AptDependencyInstaller.updateMarker(root).exists())
        assertFalse(commands.any { apt(it, "install") })
    }

    @Test
    fun ipv6RouteFailureRetriesOnlyOnceAndPreservesVerification() {
        writeStatus(stanza("libc6", "installed"))
        val runner = FakeRunner { cmd, _, _ ->
            base(cmd) ?: GuestResult(cmd, 100, "", "E: Cannot initiate the connection to deb.debian.org:80 (2a04:4e42::644). Network is unreachable")
        }
        val error = runCatching { AptDependencyInstaller(root, "debian-13", runner).install(mono) }.exceptionOrNull()
        assertTrue(error is DependencyInstallException)
        val updates = commands.filter { apt(it, "update") }
        assertEquals(2, updates.size)
        assertFalse("Acquire::ForceIPv4=true" in updates.first())
        assertTrue("Acquire::ForceIPv4=true" in updates.last())
        assertTrue(updates.all { "APT::Update::Error-Mode=any" in it })
    }

    @Test
    fun addressResolutionIsScopedAndFailsOpenToNormalGuestDns() {
        val hosts = DebianMirrorHosts.generate { host ->
            if (host == "security.debian.org") throw java.net.UnknownHostException()
            arrayOf(java.net.InetAddress.getByName("192.0.2.1"), java.net.InetAddress.getByName("127.0.0.1"))
        }!!
        assertTrue(hosts.contains("localhost"))
        assertTrue(hosts.contains("192.0.2.1 deb.debian.org"))
        assertFalse(hosts.contains("127.0.0.1 deb.debian.org"))
        assertTrue(DebianMirrorHosts.generate { emptyArray() } == null)
    }

    @Test
    fun oldLogRecoversClockAndStorageErrorsWithoutMisdiagnosingOtherFailures() {
        assertTrue(AptDiagnostics.summary("E: Release file for trixie is not valid yet\n== Failed: apt-get update failed (Exit code 100)")!!.contains("date and time"))
        assertTrue(AptDiagnostics.summary("E: Write error (28: No space left on device)")!!.contains("storage"))
        assertTrue(AptDiagnostics.summary("== Failed: apt-get update failed (Exit code 100)") == null)
        assertFalse(AptDiagnostics.updateFailed(result(listOf("apt-get"), "W: harmless warning")))
    }

    @Test
    fun installsMissingPackagesAfterUpdate() {
        writeStatus(stanza("libc6", "installed"))
        val runner = FakeRunner { cmd, _, onLine ->
            base(cmd) ?: when {
                apt(cmd, "update") -> {
                    File(root, "var/lib/apt/lists").mkdirs()
                    File(root, "var/lib/apt/lists/deb.debian.org_debian_dists_trixie_main_binary-arm64_Packages").writeText("x")
                    onLine(OutputStream.STDOUT, "Get:1 http://deb.debian.org/debian trixie InRelease")
                    result(cmd)
                }
                cmd.firstOrNull() == "apt-cache" -> result(cmd, "Package: mono-runtime\nArchitecture: arm64\nVersion: 6.12\n")
                apt(cmd, "install") -> {
                    assertTrue("--no-install-recommends" in cmd)
                    assertEquals("mono-runtime", cmd.last())
                    listOf("0 upgraded, 1 newly installed, 0 to remove", "Get:1 http://x mono-runtime", "Unpacking mono-runtime (6.12) ...", "Setting up mono-runtime (6.12) ...")
                        .forEach { onLine(OutputStream.STDOUT, it) }
                    writeStatus(stanza("libc6", "installed"), stanza("mono-runtime", "installed"))
                    result(cmd)
                }
                else -> result(cmd, code = 1)
            }
        }
        val phases = mutableListOf<DependencyPhase>()
        val inst = AptDependencyInstaller(root, "debian-13", runner)
        assertFalse(inst.indexesFresh())
        val r = inst.install(mono, onProgress = { phases += it.phase })
        assertEquals(listOf("mono-runtime"), r.installedNow)
        assertEquals(listOf("mono-runtime"), r.addedPackages)
        assertEquals(10L * 1024, r.addedSizeBytes)
        assertTrue(r.verification.ok)
        assertTrue(inst.indexesFresh())
        assertEquals(
            listOf(DependencyPhase.PREPARING, DependencyPhase.UPDATING_INDEXES, DependencyPhase.DOWNLOADING, DependencyPhase.INSTALLING, DependencyPhase.VERIFYING),
            phases.distinct(),
        )
        // The rootfs was prepared the way proot-distro does.
        assertTrue(File(root, "etc/resolv.conf").readText().contains("nameserver"))
        assertTrue(File(root, "etc/apt/apt.conf.d/${RootfsPreparer.APT_CONF_NAME}").isFile)
    }

    @Test
    fun wrongArchitectureCandidateIsRefused() {
        writeStatus()
        File(root, "var/lib/apt/lists").mkdirs()
        File(root, "var/lib/apt/lists/x_Packages").writeText("x")
        AptDependencyInstaller.updateMarker(root).apply { parentFile.mkdirs(); writeText("0") }
        val runner = FakeRunner { cmd, _, _ ->
            base(cmd) ?: when {
                apt(cmd, "update") -> result(cmd)
                cmd.firstOrNull() == "apt-cache" -> result(cmd, "Package: mono-runtime\nArchitecture: amd64\n")
                else -> { fail("must not install: $cmd"); throw AssertionError() }
            }
        }
        try {
            AptDependencyInstaller(root, "debian-13", runner).install(mono)
            fail("expected failure")
        } catch (e: DependencyInstallException) {
            assertTrue(e.message!!.contains("architecture amd64"))
        }
    }

    @Test
    fun nonArm64DistributionIsRefused() {
        writeStatus()
        val runner = FakeRunner { cmd, _, _ -> if (cmd.firstOrNull() == "dpkg") result(cmd, "amd64\n") else result(cmd, code = 1) }
        try {
            AptDependencyInstaller(root, "debian-13", runner).install(mono)
            fail("expected failure")
        } catch (e: DependencyInstallException) {
            assertTrue(e.message!!.contains("amd64"))
        }
    }

    private fun seedFreshIndexes() {
        writeStatus()
        File(root, "var/lib/apt/lists").mkdirs()
        File(root, "var/lib/apt/lists/x_Packages").writeText("x")
        AptDependencyInstaller.updateMarker(root).apply { parentFile.mkdirs(); writeText("1000"); check(setLastModified(1000L)) }
    }

    @Test
    fun clockCorrectionDoesNotLeaveFutureIndexesFresh() {
        seedFreshIndexes()
        val runner = FakeRunner { cmd, _, _ -> result(cmd) }
        assertTrue(AptDependencyInstaller(root, "debian-13", runner, clock = { 1000L }).indexesFresh())
        assertFalse(AptDependencyInstaller(root, "debian-13", runner, clock = { 500L }).indexesFresh())
    }

    @Test
    fun cancelBeforeDpkgStartsIsACleanCancel() {
        seedFreshIndexes()
        val cancelled = AtomicBoolean(false)
        val runner = FakeRunner { cmd, cancel, _ ->
            base(cmd) ?: when {
                cmd.firstOrNull() == "apt-cache" -> result(cmd, "Package: mono-runtime\nArchitecture: arm64\n")
                apt(cmd, "install") -> { cancelled.set(true); result(cmd, cancelled = cancel.isCancelled()) }
                else -> result(cmd, code = 1)
            }
        }
        try {
            AptDependencyInstaller(root, "debian-13", runner, clock = { 1000L }).install(mono, cancel = { cancelled.get() })
            fail("expected cancel")
        } catch (_: DependencyCancelledException) {
        }
    }

    @Test
    fun abortDuringDpkgIsAnInterruption() {
        seedFreshIndexes()
        val abort = AtomicBoolean(false)
        val runner = FakeRunner { cmd, cancel, onLine ->
            base(cmd) ?: when {
                cmd.firstOrNull() == "apt-cache" -> result(cmd, "Package: mono-runtime\nArchitecture: arm64\n")
                apt(cmd, "install") -> {
                    onLine(OutputStream.STDOUT, "Unpacking mono-runtime (6.12) ...")
                    writeStatus(stanza("mono-runtime", "unpacked"))
                    abort.set(true)
                    result(cmd, cancelled = cancel.isCancelled())
                }
                else -> result(cmd, code = 1)
            }
        }
        try {
            AptDependencyInstaller(root, "debian-13", runner, clock = { 1000L }).install(mono, abort = { abort.get() })
            fail("expected interruption")
        } catch (_: DependencyInterruptedException) {
        }
        // The next run repairs the half-installed package.
        assertEquals(listOf("mono-runtime"), DpkgDatabase.read(root).interrupted.map { it.name })
    }

    @Test
    fun userCancelIsIgnoredOnceDpkgUnpacks() {
        seedFreshIndexes()
        val cancel = AtomicBoolean(false)
        var cancelSeenDuringDpkg = true
        val runner = FakeRunner { cmd, c, onLine ->
            base(cmd) ?: when {
                cmd.firstOrNull() == "apt-cache" -> result(cmd, "Package: mono-runtime\nArchitecture: arm64\n")
                apt(cmd, "install") -> {
                    onLine(OutputStream.STDOUT, "Unpacking mono-runtime (6.12) ...")
                    cancel.set(true)
                    cancelSeenDuringDpkg = c.isCancelled()
                    writeStatus(stanza("mono-runtime", "installed"))
                    result(cmd)
                }
                else -> result(cmd, code = 1)
            }
        }
        try {
            AptDependencyInstaller(root, "debian-13", runner, clock = { 1000L }).install(mono, cancel = { cancel.get() })
        } catch (_: DependencyCancelledException) {
            // Accepted only after dpkg finished: packages must be fully installed.
        }
        assertFalse(cancelSeenDuringDpkg)
        assertTrue(DpkgDatabase.read(root).isInstalled("mono-runtime"))
    }

    @Test
    fun distroLockSerialisesRunsInOneDistribution() {
        val inside = CountDownLatch(1)
        val release = CountDownLatch(1)
        val t = Thread {
            DistroLocks.withLock("lock-test") {
                inside.countDown()
                release.await(5, TimeUnit.SECONDS)
            }
        }
        t.start()
        assertTrue(inside.await(5, TimeUnit.SECONDS))
        assertTrue(DistroLocks.isBusy("lock-test"))
        assertFalse(DistroLocks.isBusy("another-distro"))
        assertFalse(DistroLocks.lockFor("lock-test").tryLock())
        release.countDown()
        t.join(5000)
        assertFalse(DistroLocks.isBusy("lock-test"))
        assertEquals(42, DistroLocks.withLock("lock-test") { 42 })
    }

    @Test
    fun arm32InstallUsesArmhfDpkgAndMultiarchPaths() {
        val arm32Mono = DependencySets.get(com.tml.pockethoster.install.ComponentId.DEBIAN_13, DependencySetId.MONO)!!
        File(root, "usr/bin").mkdirs()
        File(root, "usr/bin/mono").writeText("elf")
        File(root, "usr/lib/arm-linux-gnueabihf").mkdirs()
        File(root, "var/lib/dpkg").mkdirs()
        val runner = FakeRunner { cmd, _, _ ->
            when {
                cmd == listOf("dpkg", "--print-architecture") -> result(cmd, "armhf\n")
                cmd.firstOrNull() == "apt-cache" -> result(
                    cmd,
                    cmd.drop(3).joinToString("\n\n") { "Package: $it\nArchitecture: armhf\nVersion: 6.12\n" } + "\n",
                )
                cmd.firstOrNull() == "apt-get" -> {
                    writeStatus(*arm32Mono.packageNames.map { stanza(it, "installed", arch = "armhf") }.toTypedArray())
                    result(cmd)
                }
                cmd == listOf("mono", "--version") -> result(cmd, "Mono JIT compiler version 6.12.0.199 (Debian)\n\tArchitecture:  arm\n")
                else -> result(cmd)
            }
        }
        val res = AptDependencyInstaller(root, "debian-13", runner, targetArch = GuestArch.ARM32, clock = { 1000L }).install(arm32Mono)
        assertTrue(res.verification.packages.isNotEmpty())
        assertTrue(res.verification.packages.all { it.architecture == "armhf" })
    }

    @Test
    fun aptOutputHelpers() {
        assertTrue(AptOutput.needsConfigure("E: dpkg was interrupted, you must manually run 'dpkg --configure -a' to correct the problem."))
        assertFalse(AptOutput.needsConfigure("E: Unable to locate package foo"))
        assertTrue(AptOutput.needsUpdate("E: Unable to locate package foo"))
        assertTrue(AptOutput.needsUpdate("Err:1 http://x 404  Not Found"))
        val show = AptOutput.parseShow("Package: a\nArchitecture: arm64\n\nPackage: b\nArchitecture: all\n")
        assertEquals(setOf("a", "b"), show.keys)
        val c = AptOutput.ProgressCounter(1)
        assertEquals(null, c.onLine("0 upgraded, 4 newly installed, 0 to remove and 0 not upgraded."))
        assertEquals(0.25, c.onLine("Get:1 http://x a")!!.fraction!!, 1e-9)
        assertEquals(DependencyPhase.INSTALLING, c.onLine("Unpacking a ...")!!.phase)
        assertEquals(0.25, c.onLine("Setting up a ...")!!.fraction!!, 1e-9)
    }
}
