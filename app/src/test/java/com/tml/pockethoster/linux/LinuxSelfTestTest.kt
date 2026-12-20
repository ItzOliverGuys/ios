package com.tml.pockethoster.linux

import com.tml.pockethoster.install.ComponentId
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class LinuxSelfTestTest {
    private fun ok(cmd: String, stdout: String, exit: Int = 0, stderr: String = "") =
        GuestResult(cmd.split(" "), exit, stdout, stderr, durationMillis = 5)

    // Recorded from Debian 13 (debuerreotype trixie/slim 20261218) and Ubuntu Base 24.04.5 under PRoot.
    private val debianOsRelease = """
        PRETTY_NAME="Debian GNU/Linux 13 (trixie)"
        NAME="Debian GNU/Linux"
        VERSION_ID="13"
        VERSION="13 (trixie)"
        VERSION_CODENAME=trixie
        DEBIAN_VERSION_FULL=13.8
        ID=debian
    """.trimIndent()
    private val ubuntuOsRelease = """
        PRETTY_NAME="Ubuntu 24.04.5 LTS"
        NAME="Ubuntu"
        VERSION_ID="24.04"
        VERSION="24.04.5 LTS (Noble Numbat)"
        VERSION_CODENAME=noble
        ID=ubuntu
        ID_LIKE=debian
    """.trimIndent()

    @Test
    fun osReleaseMatchesEachDistro() {
        val kv = LinuxSelfTest.parseOsRelease(debianOsRelease)
        assertEquals("debian", kv["ID"])
        assertEquals("13", kv["VERSION_ID"])
        assertTrue(LinuxSelfTest.evaluateOsRelease(ok("cat /etc/os-release", debianOsRelease), ComponentId.DEBIAN_13).ok)
        assertTrue(LinuxSelfTest.evaluateOsRelease(ok("cat /etc/os-release", ubuntuOsRelease), ComponentId.UBUNTU_24_04).ok)
        // The other distribution's file, or a failed cat, is a failure.
        val wrong = LinuxSelfTest.evaluateOsRelease(ok("cat /etc/os-release", ubuntuOsRelease), ComponentId.DEBIAN_13)
        assertFalse(wrong.ok)
        assertTrue(wrong.detail, wrong.detail.contains("expected ID=debian"))
        assertFalse(LinuxSelfTest.evaluateOsRelease(ok("cat /etc/os-release", "", exit = 1), ComponentId.DEBIAN_13).ok)
    }

    @Test
    fun rootIdAndArchitecture() {
        assertTrue(LinuxSelfTest.evaluateRootId(ok("id -u", "0\n")).ok)
        assertFalse(LinuxSelfTest.evaluateRootId(ok("id -u", "10234\n")).ok)
        assertFalse(LinuxSelfTest.evaluateRootId(ok("id -u", "0\n", exit = 1)).ok)
        assertTrue(LinuxSelfTest.evaluateArchitecture(ok("dpkg --print-architecture", "arm64\n")).ok)
        assertFalse(LinuxSelfTest.evaluateArchitecture(ok("dpkg --print-architecture", "armhf\n")).ok)
        assertTrue(LinuxSelfTest.evaluateArchitecture(ok("dpkg --print-architecture", "armhf\n"), GuestArch.ARM32).ok)
    }

    @Test
    fun packageStatesFindHalfDonePackages() {
        val out = "ii \tlibc6:arm64\niF \ttzdata\niU \tlibicu76:arm64\nrc \told-config\niHR\tbroken\nii \tmono-runtime\n"
        val states = LinuxSelfTest.parsePackageStates(out)
        assertEquals("ii ", states["libc6"])
        assertTrue(LinuxSelfTest.isInstalled(states, "libc6"))
        assertTrue(LinuxSelfTest.isInstalled(states, "mono-runtime"))
        assertFalse(LinuxSelfTest.isInstalled(states, "tzdata"))
        assertFalse(LinuxSelfTest.isInstalled(states, "old-config"))
        assertFalse(LinuxSelfTest.isInstalled(states, "absent"))
        assertEquals(listOf("broken", "libicu76", "tzdata"), LinuxSelfTest.interrupted(states))
        val e = LinuxSelfTest.evaluatePackageStates(ok("dpkg-query", out), states)
        assertFalse(e.ok)
        assertTrue(e.detail.contains("3 package(s)"))
        assertEquals("iF \ttzdata\niU \tlibicu76:arm64\niHR\tbroken", LinuxSelfTest.halfDoneLines(out))

        val clean = LinuxSelfTest.parsePackageStates("ii \tlibc6:arm64\nii \ttzdata\n")
        assertTrue(LinuxSelfTest.evaluatePackageStates(ok("dpkg-query", ""), clean).ok)
        assertFalse(LinuxSelfTest.evaluatePackageStates(ok("dpkg-query", ""), emptyMap()).ok)
    }

    @Test
    fun dpkgAuditMustBeSilent() {
        assertTrue(LinuxSelfTest.evaluateDpkgAudit(ok("dpkg --audit", "")).ok)
        val half = "The following packages are only half configured, probably due to problems\n tzdata  time zone data\n"
        // dpkg --audit exits 0 even when it lists problems, so the output decides.
        assertFalse(LinuxSelfTest.evaluateDpkgAudit(ok("dpkg --audit", half)).ok)
    }

    @Test
    fun aptUpdateNeedsServersReachedWithoutErrors() {
        val good = "Hit:1 http://deb.debian.org/debian trixie InRelease\nGet:2 http://deb.debian.org/debian trixie-updates InRelease [47.3 kB]\nReading package lists...\n"
        assertTrue(LinuxSelfTest.evaluateAptUpdate(ok("apt-get update", good)).ok)
        val dns = "Ign:1 http://deb.debian.org/debian trixie InRelease\nErr:1 http://deb.debian.org/debian trixie InRelease\n  Temporary failure resolving 'deb.debian.org'\n"
        val w = "W: Failed to fetch http://deb.debian.org/debian/dists/trixie/InRelease  Temporary failure resolving 'deb.debian.org'\n"
        // apt-get update can exit 0 with only warnings; a failed fetch is still a failure.
        val e = LinuxSelfTest.evaluateAptUpdate(ok("apt-get update", dns, stderr = w))
        assertFalse(e.ok)
        assertTrue(e.detail, e.detail.startsWith("Err:1"))
        assertFalse(LinuxSelfTest.evaluateAptUpdate(ok("apt-get update", "", exit = 100, stderr = "E: Could not open lock file")).ok)
    }

    @Test
    fun icuMonoAndDotnet() {
        val ld = "\tlibicuuc.so.76 (libc6,AArch64) => /lib/aarch64-linux-gnu/libicuuc.so.76\n"
        assertTrue(LinuxSelfTest.evaluateIcu(ok("/sbin/ldconfig -p", ld), 76).ok)
        assertFalse(LinuxSelfTest.evaluateIcu(ok("/sbin/ldconfig -p", ld), 74).ok)

        val mono = "Mono JIT compiler version 6.12.0.199 (Debian 6.12.0.199+dfsg-6)\n\tArchitecture:  arm64\n"
        val m = LinuxSelfTest.evaluateMono(ok("mono --version", mono))
        assertTrue(m.ok)
        assertEquals("Mono 6.12.0.199, architecture arm64", m.detail)
        assertFalse(LinuxSelfTest.evaluateMono(ok("mono --version", "", exit = 127, stderr = "env: 'mono': No such file or directory")).ok)

        val list = "Microsoft.NETCore.App 8.0.34 [/opt/dotnet/shared/Microsoft.NETCore.App]\n"
        assertTrue(LinuxSelfTest.evaluateDotnetList(ok("dotnet --list-runtimes", list), "8.0.34").ok)
        assertFalse(LinuxSelfTest.evaluateDotnetList(ok("dotnet --list-runtimes", list), "8.0.35").ok)

        val check = "framework=.NET 8.0.34\nprocess_arch=Arm64\nos_arch=Arm64\nglobalization_invariant=False\nicu=True\nresult=ok\n"
        assertTrue(LinuxSelfTest.evaluateRuntimeCheck(ok("dotnet RuntimeCheck.dll", check)).ok)
        val noIcu = LinuxSelfTest.evaluateRuntimeCheck(ok("dotnet RuntimeCheck.dll", "icu=False\nresult=no-icu\n", exit = 3))
        assertFalse(noIcu.ok)
        assertTrue(noIcu.detail.contains("ICU is not in use"))
    }

    @Test
    fun runtimeCheckBooleansAreCSharpStyle() {
        assertEquals(true, DotnetProbe.parseBool("True"))
        assertEquals(false, DotnetProbe.parseBool("False"))
        assertEquals(true, DotnetProbe.parseBool("true"))
        assertNull(DotnetProbe.parseBool("yes"))
        assertNull(DotnetProbe.parseBool(null))
    }

    @Test
    fun binaryFacts() {
        val good = LinuxSelfTest.BinaryFacts("libproot.so", "/lib/arm64/libproot.so", true, true, 284704, ElfMachine.AARCH64, true)
        assertTrue(LinuxSelfTest.evaluateBinaries(listOf(good, good.copy(name = "libproot-loader.so"))).first.ok)
        assertFalse(LinuxSelfTest.evaluateBinaries(listOf(good.copy(exists = false, executable = false, machine = null))).first.ok)
        assertFalse(LinuxSelfTest.evaluateBinaries(listOf(good.copy(executable = false))).first.ok)
        val arm32 = LinuxSelfTest.evaluateBinaries(listOf(good.copy(machine = ElfMachine.ARM, is64Bit = false))).first
        assertFalse(arm32.ok)
        assertTrue(arm32.detail.contains("not AArch64"))
    }

    // ---- Whole run against a scripted runner ----

    private lateinit var dir: File

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("selftest").toFile()
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    /** A minimal 64-bit little-endian AArch64 ELF header, enough for ElfReader. */
    private fun aarch64Elf(name: String): File {
        val b = ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN)
        b.put(byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte(), 2, 1, 1))
        b.position(16)
        b.putShort(3) // ET_DYN
        b.putShort(183) // EM_AARCH64
        b.putInt(1)
        b.position(52)
        b.putShort(64) // e_ehsize
        return File(dir, name).apply { writeBytes(b.array()); setExecutable(true) }
    }

    private class ScriptedRunner(private val answers: (List<String>) -> GuestResult) : GuestRunner {
        val commands = mutableListOf<List<String>>()
        override fun run(
            command: List<String>,
            guestEnv: Map<String, String>,
            timeoutMillis: Long,
            cancel: CancelSignal,
            onLine: (OutputStream, String) -> Unit,
        ): GuestResult {
            commands += command
            return answers(command)
        }
    }

    private val debianDepsInstalled = listOf("ca-certificates", "libc6", "libgcc-s1", "libicu76", "libssl3t64", "libstdc++6", "tzdata", "zlib1g")

    private fun answers(packages: List<String>): (List<String>) -> GuestResult = { cmd ->
        val line = cmd.joinToString(" ")
        when {
            cmd == listOf("id", "-u") -> ok(line, "0\n")
            cmd == listOf("dpkg", "--print-architecture") -> ok(line, "arm64\n")
            cmd == listOf("cat", "/etc/os-release") -> ok(line, debianOsRelease)
            cmd == listOf("dpkg", "--audit") -> ok(line, "")
            cmd.first() == "dpkg-query" -> ok(line, packages.joinToString("") { "ii \t$it\n" })
            cmd.last() == "update" -> ok(line, "Hit:1 http://deb.debian.org/debian trixie InRelease\n")
            cmd.first() == "/sbin/ldconfig" -> ok(line, "\tlibicuuc.so.76 (libc6,AArch64) => /lib/aarch64-linux-gnu/libicuuc.so.76\n")
            cmd == listOf("mono", "--version") -> ok(line, "Mono JIT compiler version 6.12.0.199 (Debian)\n\tArchitecture:  arm64\n")
            cmd.last() == "--list-runtimes" -> ok(line, "Microsoft.NETCore.App 8.0.34 [/opt/dotnet/shared/Microsoft.NETCore.App]\n")
            cmd.last().endsWith("RuntimeCheck.dll") -> ok(line, "framework=.NET 8.0.34\nprocess_arch=Arm64\nicu=True\nresult=ok\n")
            else -> ok(line, "", exit = 127)
        }
    }

    private fun input(
        availability: ProotAvailability = ProotAvailability.Available,
        network: Boolean = false,
        dotnet: SelfTestDotnet? = SelfTestDotnet("8.0.34", true),
    ) = SelfTestInput(
        distro = ComponentId.DEBIAN_13,
        distroVersion = "13.8+20261218",
        environment = ProotEnvironment(aarch64Elf("libproot.so"), aarch64Elf("libproot-loader.so"), File(dir, "rootfs"), File(dir, "tmp")),
        availability = availability,
        includeNetwork = network,
        dotnet = dotnet,
        totalRamBytes = 4L shl 30,
        header = listOf("Device" to "test"),
    )

    @Test
    fun fullRunPassesAndNeverUsesDataWithoutConsent() {
        val runner = ScriptedRunner(answers(debianDepsInstalled + "mono-runtime"))
        val report = LinuxSelfTest(input(network = false), runner).run()
        assertTrue(runner.commands.none { it.contains("update") })
        assertEquals(SelfTestStatus.SKIP, report.checks.first { it.id == "network" }.status)
        assertEquals(0, report.failed)
        assertEquals(11, report.passed)
        assertTrue(report.ok)
        val log = report.toLog()
        assertTrue(log.contains("[PASS] Fake root (id -u = 0)"))
        assertTrue(log.contains("\$ id -u"))
        assertTrue(log.contains("Result: PASS"))
    }

    @Test
    fun networkCheckRunsOnlyWhenAsked() {
        val runner = ScriptedRunner(answers(debianDepsInstalled))
        val report = LinuxSelfTest(input(network = true), runner).run()
        assertTrue(runner.commands.any { it.last() == "update" && it.first() == "apt-get" })
        assertEquals(SelfTestStatus.PASS, report.checks.first { it.id == "network" }.status)
        // mono-runtime is not in dpkg-query's output, so mono is skipped, not failed.
        assertEquals(SelfTestStatus.SKIP, report.checks.first { it.id == "mono" }.status)
        assertTrue(runner.commands.none { it.first() == "mono" })
    }

    @Test
    fun missingDependenciesSkipIcuAndProbe() {
        val runner = ScriptedRunner(answers(listOf("libc6", "zlib1g")))
        val report = LinuxSelfTest(input(), runner).run()
        assertEquals(SelfTestStatus.SKIP, report.checks.first { it.id == "icu" }.status)
        assertEquals(SelfTestStatus.PASS, report.checks.first { it.id == "dotnet-list" }.status)
        assertEquals(SelfTestStatus.SKIP, report.checks.first { it.id == "dotnet-probe" }.status)
        assertTrue(report.checks.first { it.id == "icu" }.detail.contains("libicu76"))
        assertTrue(runner.commands.none { it.last().endsWith("RuntimeCheck.dll") })
    }

    @Test
    fun noDotnetSkipsBothDotnetChecks() {
        val report = LinuxSelfTest(input(dotnet = null), ScriptedRunner(answers(debianDepsInstalled))).run()
        assertEquals(SelfTestStatus.SKIP, report.checks.first { it.id == "dotnet-list" }.status)
        assertEquals(SelfTestStatus.SKIP, report.checks.first { it.id == "dotnet-probe" }.status)
    }

    @Test
    fun unsupportedAbiRunsNothingInTheGuest() {
        val runner = ScriptedRunner { error("must not run") }
        val unavailable = ProotAvailability.Unavailable("PRoot not available on this ABI: this app build runs as armeabi-v7a", unsupportedAbi = true)
        val report = LinuxSelfTest(input(availability = unavailable), runner).run()
        assertTrue(runner.commands.isEmpty())
        assertFalse(report.ok)
        assertEquals(SelfTestStatus.FAIL, report.checks.first().status)
        assertTrue(report.checks.first().detail.contains("PRoot not available on this ABI"))
        assertEquals(12, report.checks.size)
        assertTrue(report.checks.drop(2).all { it.status == SelfTestStatus.SKIP })
    }

    @Test
    fun aCommandThatCannotStartIsAFailureNotACrash() {
        val runner = ScriptedRunner { cmd -> GuestResult(cmd, null, "", "", startError = "error=13, Permission denied") }
        val report = LinuxSelfTest(input(), runner).run()
        val root = report.checks.first { it.id == "root-id" }
        assertEquals(SelfTestStatus.FAIL, root.status)
        assertTrue(root.detail.contains("Permission denied"))
        assertFalse(report.ok)
    }

    @Test
    fun cancelSkipsTheRest() {
        var calls = 0
        val runner = ScriptedRunner { cmd -> calls++; answers(debianDepsInstalled)(cmd) }
        val report = LinuxSelfTest(input(), runner).run(cancel = CancelSignal { calls >= 2 })
        assertTrue(report.cancelled)
        assertFalse(report.ok)
        assertEquals(2, calls)
        assertTrue(report.summary().startsWith("Cancelled"))
    }

    private fun arm32Elf(name: String): File {
        val b = ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN)
        b.put(byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte(), 1, 1, 1))
        b.position(16)
        b.putShort(3) // ET_DYN
        b.putShort(40) // EM_ARM
        b.putInt(1)
        b.position(42)
        b.putShort(52) // e_ehsize
        return File(dir, name).apply { writeBytes(b.array()); setExecutable(true) }
    }

    @Test
    fun arm32SelfTestPassesWithArmhfAnswers() {
        val runner = ScriptedRunner { cmd ->
            val line = cmd.joinToString(" ")
            when {
                cmd == listOf("id", "-u") -> ok(line, "0\n")
                cmd == listOf("dpkg", "--print-architecture") -> ok(line, "armhf\n")
                cmd == listOf("cat", "/etc/os-release") -> ok(line, debianOsRelease)
                cmd == listOf("dpkg", "--audit") -> ok(line, "")
                cmd.first() == "dpkg-query" -> ok(line, (debianDepsInstalled + "mono-runtime").joinToString("") { "ii \t$it\n" })
                cmd.first() == "/sbin/ldconfig" -> ok(line, "\tlibicuuc.so.76 (libc6,hard-float) => /lib/arm-linux-gnueabihf/libicuuc.so.76\n")
                cmd == listOf("mono", "--version") -> ok(line, "Mono JIT compiler version 6.12.0.199 (Debian)\n\tArchitecture:  arm\n")
                cmd.last() == "--list-runtimes" -> ok(line, "Microsoft.NETCore.App 8.0.34 [/opt/dotnet/shared/Microsoft.NETCore.App]\n")
                cmd.last().endsWith("RuntimeCheck.dll") -> ok(line, "framework=.NET 8.0.34\nprocess_arch=Arm\nicu=True\nresult=ok\n")
                else -> ok(line, "", exit = 127)
            }
        }
        val arm32Input = SelfTestInput(
            distro = ComponentId.DEBIAN_13,
            distroVersion = "13.8+20261218",
            environment = ProotEnvironment(arm32Elf("libproot.so"), arm32Elf("libproot-loader.so"), File(dir, "rootfs"), File(dir, "tmp")),
            availability = ProotAvailability.Available,
            includeNetwork = false,
            dotnet = SelfTestDotnet("8.0.34", true),
            totalRamBytes = 2L shl 30,
            header = listOf("Device" to "arm32-test"),
            targetArch = GuestArch.ARM32,
        )
        val report = LinuxSelfTest(arm32Input, runner).run()
        assertEquals(0, report.failed)
        assertEquals(11, report.passed)
        assertTrue(report.ok)
    }

    @Test
    fun durationsFormat() {
        assertEquals("850 ms", LinuxSelfTest.formatDuration(850))
        assertEquals("2.5 s", LinuxSelfTest.formatDuration(2500))
        assertEquals("1 min 5 s", LinuxSelfTest.formatDuration(65_000))
    }
}
