package com.tml.pockethoster.linux

import com.tml.pockethoster.install.ComponentId
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

enum class SelfTestStatus { PASS, FAIL, SKIP }

/**
 * One line of the Linux environment self-test. Every PASS or FAIL comes from a real command run
 * in the distribution through PRoot (its exit code and output), or, for the PRoot binaries, from
 * the files themselves on the Android side; a SKIP says why the command was not run.
 */
data class SelfTestCheck(
    val id: String,
    val title: String,
    val status: SelfTestStatus,
    val detail: String,
    /** The guest command line; null for host checks and skipped checks. */
    val command: String? = null,
    /** For checks made on the Android side (no command): what was examined. */
    val examined: String? = null,
    val exitCode: Int? = null,
    val durationMillis: Long = 0,
    /** The end of the command's output, for the log. */
    val output: String = "",
)

data class SelfTestReport(
    val distroId: String,
    val distroName: String,
    val distroVersion: String?,
    /** Device and build facts printed at the top of the log (model, Android, ABIs, app version). */
    val header: List<Pair<String, String>>,
    val checks: List<SelfTestCheck>,
    val startedAtMillis: Long,
    val durationMillis: Long,
    val cancelled: Boolean = false,
) {
    val passed: Int get() = checks.count { it.status == SelfTestStatus.PASS }
    val failed: Int get() = checks.count { it.status == SelfTestStatus.FAIL }
    val skipped: Int get() = checks.count { it.status == SelfTestStatus.SKIP }

    /** True when nothing failed, something actually ran, and the run was not cancelled. */
    val ok: Boolean get() = failed == 0 && passed > 0 && !cancelled

    fun summary(): String =
        (if (cancelled) "Cancelled: " else "") +
            "$passed passed, $failed failed, $skipped skipped in ${LinuxSelfTest.formatDuration(durationMillis)}"

    /** Plain text the user can copy or share; holds no file contents beyond command output. */
    fun toLog(): String = buildString {
        appendLine("tML Pocket Hoster - Linux environment self-test")
        appendLine("Distribution: $distroName${distroVersion?.let { " ($it)" } ?: ""} [$distroId]")
        appendLine("Started: ${LinuxSelfTest.formatTimestamp(startedAtMillis)}")
        header.forEach { (k, v) -> appendLine("$k: $v") }
        appendLine("Result: ${if (ok) "PASS" else "FAIL"} - ${summary()}")
        appendLine()
        checks.forEach { c ->
            appendLine("[${c.status}] ${c.title} (${LinuxSelfTest.formatDuration(c.durationMillis)})")
            c.command?.let { appendLine("  \$ $it") }
            c.examined?.let { appendLine("  examined: $it") }
            c.exitCode?.let { appendLine("  exit code: $it") }
            appendLine("  ${c.detail}")
            if (c.output.isNotBlank()) {
                c.output.trimEnd().lines().forEach { appendLine("  | $it") }
            }
            appendLine()
        }
    }
}

/** What the self-test needs to know about the installed .NET 8 runtime, bound at /opt/dotnet. */
data class SelfTestDotnet(
    val version: String,
    /** True when RuntimeCheck.dll is bound at [DotnetProbe.CHECK_GUEST_DIR]. */
    val checkProgramBound: Boolean,
)

data class SelfTestInput(
    val distro: ComponentId,
    val distroVersion: String?,
    val environment: ProotEnvironment,
    val availability: ProotAvailability,
    /** Runs `apt-get update` (uses data); only when the user said yes. */
    val includeNetwork: Boolean,
    /** The installed .NET 8 runtime, null when none is installed. */
    val dotnet: SelfTestDotnet?,
    val totalRamBytes: Long?,
    val header: List<Pair<String, String>> = emptyList(),
    val targetArch: GuestArch = GuestArch.ARM64,
)

/**
 * Runs real checks inside one installed distribution and evaluates each from its command's exit
 * code and output. The evaluation functions are pure, so they are unit-tested against recorded
 * output; [run] only strings them together with a [GuestRunner].
 */
class LinuxSelfTest(
    private val input: SelfTestInput,
    private val runner: GuestRunner,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    fun run(
        cancel: CancelSignal = CancelSignal { false },
        onRunning: (String) -> Unit = {},
        onCheck: (SelfTestCheck) -> Unit = {},
    ): SelfTestReport {
        val start = clock()
        val checks = mutableListOf<SelfTestCheck>()
        var cancelled = false
        fun add(c: SelfTestCheck) {
            checks += c
            runCatching { onCheck(c) }
        }
        fun skipRest(ids: List<Pair<String, String>>, why: String) = ids.forEach { (id, title) -> add(skip(id, title, why)) }

        val guestChecks = listOf(
            "root-id" to "Fake root (id -u = 0)",
            "arch" to "dpkg architecture is ${input.targetArch.dpkgArch}",
            "os-release" to "/etc/os-release matches ${input.distro.displayName}",
            "dpkg-audit" to "dpkg database healthy (dpkg --audit)",
            "packages" to "Package states (dpkg-query)",
            "network" to "DNS and network (apt-get update)",
            "icu" to "ICU library loadable (ldconfig -p)",
            "mono" to "Mono runs (mono --version)",
            "dotnet-list" to ".NET runtimes (dotnet --list-runtimes)",
            "dotnet-probe" to ".NET runtime check program",
        )

        onRunning("PRoot")
        add(timed("proot-available", "PRoot available for this build") { evaluateAvailability(input.availability, input.targetArch) })
        onRunning("PRoot binaries")
        add(timed("proot-binaries", "PRoot binaries in nativeLibraryDir") {
            evaluateBinaries(listOf(input.environment.prootBinary, input.environment.loaderBinary).map(BinaryFacts::of), input.targetArch)
        })
        if (checks.any { it.status == SelfTestStatus.FAIL }) {
            skipRest(guestChecks, "Not run: PRoot is not usable in this build (see above)")
            return report(checks, start, cancelled = false)
        }

        var index = 0
        fun next(): Pair<String, String> = guestChecks[index++]
        fun guest(
            command: List<String>,
            env: Map<String, String> = emptyMap(),
            timeout: Long = 120_000,
            evaluate: (GuestResult) -> Evaluation,
        ): Boolean {
            val (id, title) = next()
            if (cancel.isCancelled()) {
                cancelled = true
                add(skip(id, title, "Not run: cancelled"))
                return false
            }
            onRunning(title)
            val r = runner.run(command, env, timeout, cancel)
            if (r.cancelled) cancelled = true
            val e = if (r.startError != null || r.timedOut || r.cancelled) Evaluation(false, r.describe()) else evaluate(r)
            add(fromResult(id, title, r, e))
            return e.ok
        }

        guest(listOf("id", "-u")) { evaluateRootId(it) }
        guest(listOf("dpkg", "--print-architecture")) { evaluateArchitecture(it, input.targetArch) }
        guest(listOf("cat", "/etc/os-release")) { evaluateOsRelease(it, input.distro) }
        guest(listOf("dpkg", "--audit")) { evaluateDpkgAudit(it) }
        var states: Map<String, String> = emptyMap()
        guest(listOf("dpkg-query", "-W", "-f=\${db:Status-Abbrev}\\t\${binary:Package}\\n")) { r ->
            states = parsePackageStates(r.stdout)
            evaluatePackageStates(r, states)
        }

        if (input.includeNetwork) {
            guest(AptDependencyInstaller.APT_GET + "update", timeout = 10 * 60_000L) { evaluateAptUpdate(it) }
        } else {
            val (id, title) = next()
            add(skip(id, title, "Not run: you chose not to use data for this test"))
        }

        val dotnetSet = DependencySets.get(input.distro, DependencySetId.DOTNET8)
        val missingDeps = dotnetSet?.packageNames?.filter { !isInstalled(states, it) } ?: listOf("(no .NET 8 set for this distribution)")
        val icuMajor = DependencySets.icuMajor(input.distro)
        if (missingDeps.isEmpty() && icuMajor != null) {
            guest(listOf("/sbin/ldconfig", "-p"), timeout = 60_000) { evaluateIcu(it, icuMajor, input.targetArch) }
        } else {
            val (id, title) = next()
            add(skip(id, title, "Not run: .NET 8 dependencies are not installed (missing: ${missingDeps.joinToString()})"))
        }

        if (isInstalled(states, "mono-runtime")) {
            guest(listOf("mono", "--version")) { evaluateMono(it) }
        } else {
            val (id, title) = next()
            add(skip(id, title, "Not run: mono-runtime is not installed in this distribution"))
        }

        val dotnet = input.dotnet
        var listed = false
        if (dotnet != null) {
            listed = guest(listOf(DotnetProbe.HOST, "--list-runtimes"), DotnetProbe.env(input.totalRamBytes)) { evaluateDotnetList(it, dotnet.version) }
        } else {
            val (id, title) = next()
            add(skip(id, title, "Not run: no .NET 8 runtime is installed"))
        }

        when {
            dotnet == null -> next().let { (id, title) -> add(skip(id, title, "Not run: no .NET 8 runtime is installed")) }
            !dotnet.checkProgramBound -> next().let { (id, title) -> add(skip(id, title, "Not run: RuntimeCheck.dll is not in this app build")) }
            missingDeps.isNotEmpty() -> next().let { (id, title) -> add(skip(id, title, "Not run: .NET 8 dependencies are not installed")) }
            !listed -> next().let { (id, title) -> add(skip(id, title, "Not run: dotnet --list-runtimes failed")) }
            else -> guest(
                listOf(DotnetProbe.HOST, "${DotnetProbe.CHECK_GUEST_DIR}/${DotnetProbe.CHECK_DLL}"),
                DotnetProbe.env(input.totalRamBytes),
                timeout = 180_000,
            ) { evaluateRuntimeCheck(it) }
        }
        return report(checks, start, cancelled)
    }

    private fun report(checks: List<SelfTestCheck>, start: Long, cancelled: Boolean) = SelfTestReport(
        distroId = input.distro.id,
        distroName = input.distro.displayName,
        distroVersion = input.distroVersion,
        header = input.header,
        checks = checks.toList(),
        startedAtMillis = start,
        durationMillis = clock() - start,
        cancelled = cancelled,
    )

    private fun timed(id: String, title: String, block: () -> Pair<Evaluation, String>): SelfTestCheck {
        val t = clock()
        val (e, examined) = block()
        return SelfTestCheck(id, title, if (e.ok) SelfTestStatus.PASS else SelfTestStatus.FAIL, e.detail, examined = examined, durationMillis = clock() - t)
    }

    private fun skip(id: String, title: String, why: String) = SelfTestCheck(id, title, SelfTestStatus.SKIP, why)

    private fun fromResult(id: String, title: String, r: GuestResult, e: Evaluation) = SelfTestCheck(
        id = id,
        title = title,
        status = if (e.ok) SelfTestStatus.PASS else SelfTestStatus.FAIL,
        detail = e.detail,
        command = r.command.joinToString(" "),
        exitCode = r.exitCode,
        durationMillis = r.durationMillis,
        // The full package list is long; the log keeps only the packages left half done.
        output = if (id == "packages" && r.ok) halfDoneLines(r.stdout) else tailOf(r),
    )

    /** Facts about one PRoot file, read on the Android side (no execution). */
    data class BinaryFacts(
        val name: String,
        val path: String,
        val exists: Boolean,
        val executable: Boolean,
        val sizeBytes: Long,
        /** The ELF machine, or null when the file is missing or not ELF. */
        val machine: ElfMachine?,
        val is64Bit: Boolean,
    ) {
        companion object {
            fun of(file: File): BinaryFacts {
                val exists = file.isFile
                val elf = if (exists) runCatching { ElfReader.read(file) }.getOrNull() else null
                return BinaryFacts(file.name, file.absolutePath, exists, exists && file.canExecute(), if (exists) file.length() else 0, elf?.machine, elf?.is64Bit == true)
            }
        }
    }

    data class Evaluation(val ok: Boolean, val detail: String)

    companion object {
        private const val TAIL_LINES = 40
        private const val TAIL_CHARS = 4000

        fun tailOf(r: GuestResult): String {
            val text = (r.stdout.trimEnd() + (if (r.stderr.isNotBlank()) "\n[stderr]\n" + r.stderr.trimEnd() else "")).trim()
            return text.lines().takeLast(TAIL_LINES).joinToString("\n").takeLast(TAIL_CHARS)
        }

        fun halfDoneLines(stdout: String): String {
            val bad = interrupted(parsePackageStates(stdout)).toSet()
            return stdout.lines().filter { line -> line.substringAfter('\t', "").trim().substringBefore(':') in bad }.joinToString("\n")
        }

        fun evaluateAvailability(a: ProotAvailability, targetArch: GuestArch = GuestArch.ARM64): Pair<Evaluation, String> = when (a) {
            ProotAvailability.Available -> Evaluation(true, "Device and build are ${targetArch.androidAbi}; PRoot and the root filesystem are present") to "ABI, nativeLibraryDir and root filesystem"
            is ProotAvailability.Unavailable -> Evaluation(false, a.reason) to "ABI, nativeLibraryDir and root filesystem"
        }

        fun evaluateBinaries(files: List<BinaryFacts>, targetArch: GuestArch = GuestArch.ARM64): Pair<Evaluation, String> {
            val problems = mutableListOf<String>()
            val facts = files.map { f ->
                when {
                    !f.exists -> { problems += "${f.name} is missing"; "${f.name}: missing" }
                    !f.executable -> { problems += "${f.name} is not executable"; "${f.name}: not executable" }
                    f.machine != targetArch.elfMachine || f.is64Bit != targetArch.is64Bit -> {
                        problems += "${f.name} is ${f.machine?.label ?: "not an ELF file"}, not ${targetArch.archLabel}"
                        "${f.name}: ${f.machine?.label ?: "not ELF"}"
                    }
                    else -> "${f.name}: ${f.sizeBytes} bytes, executable, ${targetArch.archLabel}"
                }
            }
            val examined = files.joinToString(", ") { it.path }
            return if (problems.isEmpty()) Evaluation(true, facts.joinToString("; ")) to examined
            else Evaluation(false, problems.joinToString("; ")) to examined
        }

        fun evaluateRootId(r: GuestResult): Evaluation {
            val out = r.stdout.trim()
            return when {
                !r.ok -> Evaluation(false, "id -u failed (exit ${r.exitCode})")
                out == "0" -> Evaluation(true, "uid 0 (PRoot fake root)")
                else -> Evaluation(false, "uid is '$out', expected 0")
            }
        }

        fun evaluateArchitecture(r: GuestResult, targetArch: GuestArch = GuestArch.ARM64): Evaluation {
            val out = r.stdout.trim()
            return when {
                !r.ok -> Evaluation(false, "dpkg --print-architecture failed (exit ${r.exitCode})")
                out == targetArch.dpkgArch -> Evaluation(true, targetArch.dpkgArch)
                else -> Evaluation(false, "dpkg reports '$out', expected ${targetArch.dpkgArch}")
            }
        }

        /** KEY=value pairs of os-release(5), quotes removed. */
        fun parseOsRelease(text: String): Map<String, String> = text.lines().mapNotNull { line ->
            val t = line.trim()
            if (t.isEmpty() || t.startsWith("#")) return@mapNotNull null
            val i = t.indexOf('=')
            if (i <= 0) return@mapNotNull null
            t.substring(0, i) to t.substring(i + 1).trim().removeSurrounding("\"").removeSurrounding("'")
        }.toMap()

        /** The os-release ID and VERSION_ID each distribution must report. */
        fun expectedOsRelease(distro: ComponentId): Pair<String, String>? = when (distro) {
            ComponentId.DEBIAN_13 -> "debian" to "13"
            ComponentId.UBUNTU_24_04 -> "ubuntu" to "24.04"
            else -> null
        }

        fun evaluateOsRelease(r: GuestResult, distro: ComponentId): Evaluation {
            if (!r.ok) return Evaluation(false, "cat /etc/os-release failed (exit ${r.exitCode})")
            val kv = parseOsRelease(r.stdout)
            val pretty = kv["PRETTY_NAME"] ?: "no PRETTY_NAME"
            val (id, version) = expectedOsRelease(distro) ?: return Evaluation(false, "No expected os-release for ${distro.displayName}")
            val okId = kv["ID"] == id
            val okVersion = kv["VERSION_ID"] == version
            return if (okId && okVersion) Evaluation(true, "$pretty (ID=$id, VERSION_ID=$version)")
            else Evaluation(false, "$pretty: ID=${kv["ID"]}, VERSION_ID=${kv["VERSION_ID"]}; expected ID=$id, VERSION_ID=$version")
        }

        /** `dpkg --audit` prints nothing and exits 0 when no package is broken or half done. */
        fun evaluateDpkgAudit(r: GuestResult): Evaluation {
            val out = r.stdout.trim()
            return when {
                r.ok && out.isEmpty() -> Evaluation(true, "No half-installed, unconfigured or broken packages")
                out.isNotEmpty() -> Evaluation(false, "dpkg --audit reports problems: " + out.lines().first().take(200))
                else -> Evaluation(false, "dpkg --audit failed (exit ${r.exitCode})")
            }
        }

        /** Package name (architecture qualifier removed) to the three-letter db:Status-Abbrev, e.g. "ii ". */
        fun parsePackageStates(stdout: String): Map<String, String> = stdout.lines().mapNotNull { line ->
            val tab = line.indexOf('\t')
            if (tab < 0) return@mapNotNull null
            val abbrev = line.substring(0, tab).padEnd(3)
            val name = line.substring(tab + 1).trim().substringBefore(':')
            if (name.isEmpty()) null else name to abbrev
        }.toMap()

        /** Installed means dpkg's current state is "i" (installed, second letter of the abbreviation). */
        fun isInstalled(states: Map<String, String>, name: String): Boolean = states[name]?.getOrNull(1) == 'i'

        /**
         * Half-done states (second letter): U unpacked, F half-configured, H half-installed,
         * W triggers-awaited, t triggers-pending; third letter R means reinstall required.
         */
        fun interrupted(states: Map<String, String>): List<String> =
            states.filter { (_, a) -> a.getOrNull(1) in setOf('U', 'F', 'H', 'W', 't') || a.getOrNull(2) == 'R' }.keys.sorted()

        fun evaluatePackageStates(r: GuestResult, states: Map<String, String>): Evaluation {
            if (!r.ok) return Evaluation(false, "dpkg-query failed (exit ${r.exitCode})")
            if (states.isEmpty()) return Evaluation(false, "dpkg-query listed no packages")
            val bad = interrupted(states)
            val installed = states.keys.count { isInstalled(states, it) }
            return if (bad.isEmpty()) Evaluation(true, "$installed packages installed, none half-installed")
            else Evaluation(false, "${bad.size} package(s) left half done: ${bad.take(10).joinToString()}" + if (bad.size > 10) ", …" else "")
        }

        private val APT_FAIL = Regex("""^(E:|W: Failed to fetch|Err:)|Temporary failure resolving|Could not resolve""", RegexOption.MULTILINE)

        fun evaluateAptUpdate(r: GuestResult): Evaluation {
            val all = r.stdout + "\n" + r.stderr
            val hits = all.lines().count { it.startsWith("Hit:") || it.startsWith("Get:") }
            val failure = all.lines().firstOrNull { APT_FAIL.containsMatchIn(it) }
            return when {
                r.ok && failure == null && hits > 0 -> Evaluation(true, "Reached the package servers ($hits Hit/Get lines)")
                failure != null -> Evaluation(false, failure.trim().take(240))
                else -> Evaluation(false, "apt-get update failed (exit ${r.exitCode})")
            }
        }

        fun evaluateIcu(r: GuestResult, icuMajor: Int, targetArch: GuestArch = GuestArch.ARM64): Evaluation {
            if (!r.ok) return Evaluation(false, "ldconfig -p failed (exit ${r.exitCode})")
            val line = r.stdout.lines().firstOrNull { it.contains("libicuuc.so.$icuMajor") && targetArch.ldconfigMatches(it) }
            return if (line != null) Evaluation(true, line.trim()) else Evaluation(false, "libicuuc.so.$icuMajor (${targetArch.archLabel}) is not in the dynamic linker cache")
        }

        fun evaluateMono(r: GuestResult): Evaluation {
            val parsed = MonoVersion.parse(r.stdout)
            return when {
                r.ok && parsed != null -> Evaluation(true, "Mono ${parsed.version}" + (parsed.architecture?.let { ", architecture $it" } ?: ""))
                parsed == null && r.ok -> Evaluation(false, "mono --version printed no version")
                else -> Evaluation(false, "mono --version failed (exit ${r.exitCode})")
            }
        }

        fun evaluateDotnetList(r: GuestResult, version: String): Evaluation {
            val runtimes = DotnetProbe.parseListRuntimes(r.stdout)
            val names = runtimes.joinToString { "${it.framework} ${it.version}" }.ifEmpty { "none" }
            return when {
                !r.ok -> Evaluation(false, "dotnet --list-runtimes failed (exit ${r.exitCode})")
                runtimes.any { it.framework == "Microsoft.NETCore.App" && it.version == version } -> Evaluation(true, names)
                else -> Evaluation(false, "Microsoft.NETCore.App $version not listed ($names)")
            }
        }

        fun evaluateRuntimeCheck(r: GuestResult): Evaluation {
            val kv = DotnetProbe.parseRuntimeCheck(r.stdout)
            val result = kv["result"]
            return when {
                r.ok && result == "ok" -> Evaluation(
                    true,
                    "${kv["framework"] ?: ".NET"} ran as ${kv["process_arch"] ?: "?"}; ICU in use (icu=${kv["icu"]})",
                )
                result == "no-icu" -> Evaluation(false, "Runtime started but ICU is not in use (globalization_invariant=${kv["globalization_invariant"]})")
                else -> Evaluation(false, "Runtime check failed (exit ${r.exitCode})" + (result?.let { ", result=$it" } ?: ""))
            }
        }

        fun formatDuration(millis: Long): String = when {
            millis < 1000 -> "$millis ms"
            millis < 60_000 -> String.format(Locale.US, "%.1f s", millis / 1000.0)
            else -> "${millis / 60_000} min ${(millis % 60_000) / 1000} s"
        }

        fun formatTimestamp(millis: Long): String =
            SimpleDateFormat("yyyy-MM-dd HH:mm:ss 'UTC'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(millis))
    }
}
