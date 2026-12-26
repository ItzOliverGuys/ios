package com.tml.pockethoster.linux

import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock

/** Phases of a dependency install, shown in its notification and in Installations. */
enum class DependencyPhase(val label: String) {
    PREPARING("Preparing"),
    REPAIRING("Repairing an interrupted install"),
    UPDATING_INDEXES("Updating indexes"),
    DOWNLOADING("Downloading packages"),
    INSTALLING("Installing"),
    VERIFYING("Verifying"),
}

data class DependencyProgress(val phase: DependencyPhase, val fraction: Double?, val message: String?)

/** One check of the verification step, e.g. "libicu76 installed (arm64)". */
data class VerificationItem(val name: String, val ok: Boolean, val detail: String)

data class DependencyVerification(
    val items: List<VerificationItem>,
    /** Installed packages of the set as dpkg lists them after the install. */
    val packages: List<DpkgPackage>,
    val checkedAtMillis: Long,
) {
    val ok: Boolean get() = items.isNotEmpty() && items.all { it.ok }

    /** Sum of the packages' Installed-Size, as dpkg records it. */
    val installedSizeBytes: Long get() = packages.sumOf { (it.installedSizeKib ?: 0) * 1024 }
}

data class DependencyInstallResult(
    val installedNow: List<String>,
    val alreadyInstalled: List<String>,
    val verification: DependencyVerification,
    /** Every package this run added, requested ones and their dependencies. */
    val addedPackages: List<String> = emptyList(),
    /** Installed-Size of [addedPackages] as dpkg records it. */
    val addedSizeBytes: Long = 0,
)

/** A dependency install that failed; [output] is the tail of the command output for details. */
class DependencyInstallException(message: String, val output: String = "") : Exception(message)

/** The install was cancelled before dpkg started changing the system. */
class DependencyCancelledException : Exception("Cancelled")

/** The install had to stop at once (e.g. Android's time limit); dpkg may need a repair. */
class DependencyInterruptedException(message: String) : Exception(message)

/**
 * One lock per distribution so two apt or dpkg runs never touch the same dpkg database at once
 * (an install job and a readiness check, for example). In-process only; the app is the only
 * thing that runs apt in its distributions.
 */
object DistroLocks {
    private val locks = ConcurrentHashMap<String, ReentrantLock>()

    fun lockFor(distroId: String): ReentrantLock = locks.getOrPut(distroId) { ReentrantLock() }

    fun <T> withLock(distroId: String, block: () -> T): T {
        val lock = lockFor(distroId)
        lock.lock()
        try {
            return block()
        } finally {
            lock.unlock()
        }
    }

    fun isBusy(distroId: String): Boolean = locks[distroId]?.isLocked == true
}

/**
 * Installs distribution packages with apt inside one distribution, through a [GuestRunner]
 * (PRoot in the app, fakes in tests). Never runs anything on the Android host.
 *
 *  1. Prepares the root filesystem ([RootfsPreparer]) and checks `dpkg --print-architecture`
 *     is arm64.
 *  2. Repairs an interrupted earlier run with `dpkg --configure -a`.
 *  3. Leaves out packages the dpkg database already lists as installed.
 *  4. Runs `apt-get update` when the package indexes are missing or older than [indexMaxAgeMillis].
 *  5. Checks with `apt-cache show` that every package exists for arm64 (or `all`).
 *  6. Runs `apt-get install -y --no-install-recommends <packages>`; on "dpkg was interrupted"
 *     it repairs and retries once, on a missing archive (stale index) it updates and retries once.
 *  7. Verifies from the dpkg database (installed, architecture) and the files each package must
 *     provide, plus the set's own check (ICU via `ldconfig -p`, Mono via `mono --version`).
 */
class AptDependencyInstaller(
    private val rootfs: File,
    private val distroId: String,
    private val runner: GuestRunner,
    private val clock: () -> Long = System::currentTimeMillis,
    private val indexMaxAgeMillis: Long = 24 * 60 * 60 * 1000L,
    private val log: (String) -> Unit = {},
    private val targetArch: GuestArch = GuestArch.ARM64,
) {
    private val guest = GuestFs(rootfs)
    private var ipv4Only = false
    private val aptCommand: List<String>
        get() = if (ipv4Only) APT_GET + listOf("-o", "Acquire::ForceIPv4=true") else APT_GET

    @Volatile
    private var abort: CancelSignal = CancelSignal { false }

    /** Throws the right exception for a run that was stopped by [abort] or cancel. */
    private fun stopped(r: GuestResult): Nothing {
        if (abort.isCancelled()) throw DependencyInterruptedException("stopped while running ${r.command.take(2).joinToString(" ")}")
        throw DependencyCancelledException()
    }

    private fun withAbort(cancel: CancelSignal) = CancelSignal { abort.isCancelled() || cancel.isCancelled() }

    /**
     * [cancel] is the user's Cancel: honoured until dpkg starts unpacking, after which stopping
     * would leave half-installed packages. [abort] stops at once whatever the phase (Android's
     * time limit); the next run repairs with `dpkg --configure -a`.
     */
    fun install(
        set: DependencySet,
        cancel: CancelSignal = CancelSignal { false },
        onProgress: (DependencyProgress) -> Unit = {},
        abort: CancelSignal = CancelSignal { false },
    ): DependencyInstallResult = DistroLocks.withLock(distroId) {
        this.abort = abort
        ipv4Only = false
        onProgress(DependencyProgress(DependencyPhase.PREPARING, null, null))
        val prepared = RootfsPreparer.prepare(rootfs)
        if (prepared.changed.isNotEmpty()) log("Prepared ${prepared.changed.joinToString()}")
        DebianHttps.ensure(rootfs, log)
        checkArchitecture(cancel)

        repairIfInterrupted(cancel, onProgress)

        val before = DpkgDatabase.read(rootfs)
        val missing = DependencySets.missing(set, before)
        val already = set.packageNames - missing.toSet()
        if (already.isNotEmpty()) log("Already installed: ${already.joinToString()}")

        if (missing.isNotEmpty()) {
            var updated = false
            if (!indexesFresh()) {
                updateIndexes(cancel, onProgress)
                updated = true
            }
            var unavailable = checkCandidates(missing, cancel)
            if (unavailable.isNotEmpty() && !updated) {
                updateIndexes(cancel, onProgress)
                updated = true
                unavailable = checkCandidates(missing, cancel)
            }
            if (unavailable.isNotEmpty()) {
                throw DependencyInstallException(
                    "Not available for ${targetArch.dpkgArch} in this distribution: " + unavailable.entries.joinToString { "${it.key} (${it.value})" },
                )
            }
            installPackages(missing, cancel, onProgress, updated)
        } else {
            log("Nothing to install")
        }

        onProgress(DependencyProgress(DependencyPhase.VERIFYING, null, null))
        val verification = verify(set)
        val after = DpkgDatabase.read(rootfs)
        val added = after.packages.values.filter { it.installed && before.get(it.name)?.installed != true }
        if (!verification.ok) {
            val failed = verification.items.filter { !it.ok }
            throw DependencyInstallException(
                "Verification failed: " + failed.joinToString("; ") { "${it.name}: ${it.detail}" },
                failed.joinToString("\n") { "${it.name}: ${it.detail}" },
            )
        }
        DependencyInstallResult(missing, already, verification, added.map { it.name }, added.sumOf { (it.installedSizeKib ?: 0) * 1024 })
    }

    /**
     * True when apt has package lists and this app ran `apt-get update` successfully less than
     * [indexMaxAgeMillis] ago. The lists' own timestamps cannot be used: apt sets them to the
     * mirror's Last-Modified time, so the app keeps its own marker.
     */
    fun indexesFresh(): Boolean {
        val lists = File(rootfs, "var/lib/apt/lists").listFiles().orEmpty()
            .filter { it.isFile && it.name.contains("_Packages") }
        if (lists.isEmpty()) return false
        val marker = updateMarker(rootfs)
        return marker.isFile && clock() - marker.lastModified() in 0 until indexMaxAgeMillis
    }

    private fun checkArchitecture(cancel: CancelSignal) {
        val r = runChecked(listOf("dpkg", "--print-architecture"), cancel, 60_000, "Could not read the distribution's architecture")
        val arch = r.stdout.trim()
        if (arch != targetArch.dpkgArch) throw DependencyInstallException("The distribution's dpkg architecture is '$arch', not ${targetArch.dpkgArch}")
    }

    private fun repairIfInterrupted(cancel: CancelSignal, onProgress: (DependencyProgress) -> Unit) {
        val db = DpkgDatabase.read(rootfs)
        if (db.interrupted.isEmpty() && !DpkgDatabase.hasPendingUpdates(rootfs)) return
        log("Interrupted packages: ${db.interrupted.joinToString { "${it.name} (${it.state})" }.ifEmpty { "pending dpkg updates" }}")
        repair(cancel, onProgress)
    }

    private fun repair(cancel: CancelSignal, onProgress: (DependencyProgress) -> Unit) {
        onProgress(DependencyProgress(DependencyPhase.REPAIRING, null, "dpkg --configure -a"))
        // Not cancelled half way by the user (it is the repair); only an abort stops it.
        runChecked(listOf("dpkg", "--force-confdef", "--force-confold", "--configure", "-a"), CancelSignal { false }, 30 * 60_000L, "dpkg --configure -a failed")
        if (cancel.isCancelled()) throw DependencyCancelledException()
    }

    private fun updateIndexes(cancel: CancelSignal, onProgress: (DependencyProgress) -> Unit) {
        onProgress(DependencyProgress(DependencyPhase.UPDATING_INDEXES, null, null))
        val marker = updateMarker(rootfs)
        if (marker.isFile && !marker.delete()) throw DependencyInstallException("Could not invalidate the package index timestamp")
        // A stale index ("Release file ... is expired", "File has unexpected size", "Hash Sum mismatch") comes
        // from a caching proxy between the phone and the Debian mirror on plain HTTP, not from the clock.
        // First ask caches for a fresh copy; if a proxy ignores that, switch the mirrors to HTTPS, which
        // no proxy can cache (using Android's own CA certificates until Debian's ca-certificates is installed).
        var staleRetry = emptyList<String>()
        var staleAttempts = 0
        var httpsReverted = false
        DebianHttps.ensure(rootfs, log)
        while (true) {
            if (abort.isCancelled()) throw DependencyInterruptedException("stopped before updating indexes")
            if (cancel.isCancelled()) throw DependencyCancelledException()
            val r = runner.run(aptCommand + UPDATE_OPTIONS + staleRetry + "update", timeoutMillis = 15 * 60_000L, cancel = withAbort(cancel)) { _, line ->
                logLine(line)
                if (line.startsWith("Get:") || line.startsWith("Hit:")) {
                    onProgress(DependencyProgress(DependencyPhase.UPDATING_INDEXES, null, AptDiagnostics.sanitize(line).take(120)))
                }
            }
            if (r.cancelled) stopped(r)
            if (!AptDiagnostics.updateFailed(r)) break
            if (!httpsReverted && AptDiagnostics.tlsVerifyFailed(r)) {
                httpsReverted = true
                DebianHttps.disable(rootfs, log)
                staleRetry = NO_CACHE
                continue
            }
            if (AptDiagnostics.staleIndex(r) && staleAttempts < 3) {
                staleAttempts++
                if (staleAttempts == 1) {
                    // apt sends If-Modified-Since from the local file's mtime. Files unpacked with the rootfs carry
                    // the unpack time, which is newer than the mirror's copy, so the mirror answers 304 and apt keeps
                    // the old, expired index. Deleting the local lists forces a full fresh download.
                    val cleared = clearAptLists()
                    staleRetry = NO_CACHE
                    log("Package index was stale; cleared $cleared cached index files and retrying")
                } else if (staleAttempts == 2 && DebianHttps.enable(rootfs, log)) {
                    staleRetry = NO_CACHE + listOf("-o", "Acquire::https::CAInfo=${DebianHttps.BUNDLE_GUEST_PATH}")
                    log("Still stale; retrying over HTTPS")
                } else {
                    // What worked before: accept an expired Release file (signatures are still verified).
                    staleAttempts = 3
                    staleRetry = staleRetry.ifEmpty { NO_CACHE } + listOf("-o", "Acquire::Check-Valid-Until=false")
                    log("Still stale; retrying without the Valid-Until check")
                }
                continue
            }
            if (ipv4Only || !AptDiagnostics.ipv6RouteFailed(r)) throw AptDiagnostics.failure("apt-get update failed", r)
            log("IPv6 route unreachable; retrying once over IPv4")
            ipv4Only = true
        }
        marker.parentFile?.mkdirs()
        marker.writeText(clock().toString())
        marker.setLastModified(clock())
    }

    /** Deletes apt's downloaded index files (keeps the lock and partial/ directory). Returns how many went. */
    private fun clearAptLists(): Int {
        val lists = File(rootfs, "var/lib/apt/lists")
        var n = 0
        lists.listFiles()?.forEach { f -> if (f.isFile && f.name != "lock" && f.delete()) n++ }
        File(lists, "partial").listFiles()?.forEach { it.delete() }
        return n
    }

    /** Package name to the reason it cannot be installed; empty when all are fine. */
    private fun checkCandidates(packages: List<String>, cancel: CancelSignal): Map<String, String> {
        val r = runner.run(listOf("apt-cache", "show", "--no-all-versions") + packages, timeoutMillis = 120_000, cancel = withAbort(cancel))
        if (r.cancelled) stopped(r)
        if (r.startError != null || r.timedOut) throw DependencyInstallException("apt-cache failed (${r.describe()})", tail(r))
        val found = AptOutput.parseShow(r.stdout)
        return packages.mapNotNull { pkg ->
            val stanza = found[pkg] ?: return@mapNotNull pkg to "no installation candidate"
            val arch = stanza["Architecture"]
            if (arch != targetArch.dpkgArch && arch != "all") pkg to "architecture $arch" else null
        }.toMap()
    }

    private fun installPackages(
        packages: List<String>,
        cancel: CancelSignal,
        onProgress: (DependencyProgress) -> Unit,
        indexesUpdated: Boolean,
    ) {
        var repaired = false
        var updated = indexesUpdated
        while (true) {
            val r = runInstall(packages, cancel, onProgress)
            if (r.ok) return
            if (r.cancelled) stopped(r)
            val all = r.stdout + "\n" + r.stderr
            when {
                !repaired && AptOutput.needsConfigure(all) -> {
                    log("dpkg reported an interrupted install; repairing and retrying")
                    repair(cancel, onProgress)
                    repaired = true
                }
                !updated && AptOutput.needsUpdate(all) -> {
                    log("Package archives missing; updating indexes and retrying")
                    updateIndexes(cancel, onProgress)
                    updated = true
                }
                else -> throw AptDiagnostics.failure("apt-get install failed", r)
            }
        }
    }

    private fun runInstall(packages: List<String>, cancel: CancelSignal, onProgress: (DependencyProgress) -> Unit): GuestResult {
        val counter = AptOutput.ProgressCounter(packages.size)
        val dpkgStarted = java.util.concurrent.atomic.AtomicBoolean(false)
        onProgress(DependencyProgress(DependencyPhase.DOWNLOADING, null, null))
        // Once dpkg unpacks, stopping would leave half-installed packages, so cancel is ignored.
        val guarded = CancelSignal { abort.isCancelled() || (!dpkgStarted.get() && cancel.isCancelled()) }
        return runner.run(
            aptCommand + listOf("install", "-y", "--no-install-recommends") + DPKG_OPTIONS + packages,
            timeoutMillis = 45 * 60_000L,
            cancel = guarded,
        ) { _, line ->
            logLine(line)
            counter.onLine(line)?.let { p ->
                if (p.phase == DependencyPhase.INSTALLING) dpkgStarted.set(true)
                onProgress(p)
            }
        }
    }

    fun verify(set: DependencySet): DependencyVerification {
        val db = DpkgDatabase.read(rootfs)
        val items = mutableListOf<VerificationItem>()
        val packages = mutableListOf<DpkgPackage>()
        set.packages.forEach { spec ->
            val pkg = db.get(spec.name)
            if (pkg == null || !pkg.installed) {
                items += VerificationItem(spec.name, false, "not installed (dpkg: ${pkg?.let { "${it.want} ${it.flag} ${it.state}" } ?: "unknown"})")
                return@forEach
            }
            packages += pkg
            val arch = pkg.architecture
            if (arch != targetArch.dpkgArch && arch != "all") {
                items += VerificationItem(spec.name, false, "installed for $arch, not ${targetArch.dpkgArch}")
                return@forEach
            }
            val path = spec.providesFileFor(targetArch)
            if (path == null) {
                items += VerificationItem(spec.name, true, "${pkg.version} ($arch)")
                return@forEach
            }
            val problem = fileProblem(path)
            items += if (problem == null) {
                VerificationItem(spec.name, true, "${pkg.version} ($arch), $path present")
            } else {
                VerificationItem(spec.name, false, problem)
            }
        }
        if (items.all { it.ok }) items += setCheck(set)
        return DependencyVerification(items, packages, clock())
    }

    /** Null when [path] exists in the guest and, if it is an ELF file, matches [targetArch]. */
    private fun fileProblem(path: String): String? {
        val host = guest.resolve(path)
        if (host == null || !host.isFile) return "$path is missing"
        if (!ElfReader.isElf(host)) return null
        val elf = runCatching { ElfReader.read(host) }.getOrNull() ?: return "$path is not a readable ELF file"
        return if (elf.matches(targetArch)) null else "$path is built for ${elf.machine.label}, not ${targetArch.archLabel}"
    }

    /** The set-specific proof that the installed files are usable inside the distribution. */
    private fun setCheck(set: DependencySet): List<VerificationItem> = when (set.id) {
        DependencySetId.DOTNET8 -> {
            val major = DependencySets.icuMajor(set.distro)
            val r = runner.run(listOf("/sbin/ldconfig", "-p"), timeoutMillis = 60_000)
            val lines = r.stdout.lines().filter { it.contains("libicuuc.so.$major") }
            listOf(
                VerificationItem(
                    "ICU $major loadable",
                    r.ok && lines.any { targetArch.ldconfigMatches(it) },
                    if (r.ok) lines.firstOrNull()?.trim() ?: "libicuuc.so.$major is not in the dynamic linker cache" else r.describe(),
                ),
            )
        }
        DependencySetId.MONO -> {
            val r = runner.run(listOf("mono", "--version"), timeoutMillis = 120_000)
            val parsed = MonoVersion.parse(r.stdout)
            listOf(
                VerificationItem(
                    "mono --version",
                    r.ok && parsed != null,
                    parsed?.let { "Mono ${it.version}" + (it.architecture?.let { a -> ", architecture $a" } ?: "") } ?: r.describe(),
                ),
            )
        }
    }

    private fun runChecked(command: List<String>, cancel: CancelSignal, timeout: Long, what: String): GuestResult {
        val r = runner.run(command, timeoutMillis = timeout, cancel = withAbort(cancel)) { _, line -> logLine(line) }
        if (r.cancelled) stopped(r)
        if (!r.ok) throw AptDiagnostics.failure(what, r)
        return r
    }

    private fun logLine(line: String) = log(AptDiagnostics.sanitize(line))

    private fun tail(r: GuestResult): String =
        (r.stdout.lines().takeLast(40) + r.stderr.lines().takeLast(40)).filter { it.isNotBlank() }.joinToString("\n")

    companion object {
        /** Written after each successful `apt-get update`. */
        fun updateMarker(rootfs: File): File = File(rootfs, "var/lib/tml-pocket-hoster/apt-updated")

        val APT_GET = listOf("apt-get", "-o", "APT::Sandbox::User=root", "-o", "Dpkg::Use-Pty=0", "-o", "Acquire::Retries=3")
        val UPDATE_OPTIONS = listOf("-o", "APT::Update::Error-Mode=any", "-o", "Acquire::Languages=none")
        /** Asks HTTP caches between the phone and the mirror for a fresh copy. */
        val NO_CACHE = listOf("-o", "Acquire::http::No-Cache=true")
        val DPKG_OPTIONS = listOf("-o", "Dpkg::Options::=--force-confdef", "-o", "Dpkg::Options::=--force-confold")
    }
}

/** Parsing of apt and dpkg output; pure so it is unit-tested. */
object AptOutput {
    /** `apt-cache show` stanzas by package name. */
    fun parseShow(stdout: String): Map<String, Map<String, String>> =
        stdout.split(Regex("\\n\\s*\\n"))
            .map { DpkgDatabase.parseStanza(it) }
            .filter { it["Package"] != null }
            .associateBy { it["Package"]!! }

    fun needsConfigure(output: String): Boolean =
        output.contains("dpkg was interrupted") || output.contains("dpkg --configure -a")

    fun needsUpdate(output: String): Boolean =
        output.contains("404  Not Found") || output.contains("404 Not Found") ||
            output.contains("Unable to fetch some archives") || output.contains("Unable to locate package")

    /** Turns apt-get install output into phase and progress. */
    class ProgressCounter(private val requested: Int) {
        private var total: Int = requested
        private var gets = 0
        private var setups = 0
        private var phase = DependencyPhase.DOWNLOADING

        fun onLine(line: String): DependencyProgress? {
            NEWLY.find(line)?.let { m ->
                total = (m.groupValues[2].toIntOrNull() ?: requested).coerceAtLeast(1)
                return null
            }
            return when {
                line.startsWith("Get:") -> {
                    gets++
                    DependencyProgress(DependencyPhase.DOWNLOADING, (gets.toDouble() / total).coerceAtMost(1.0), line.substringAfter(' ').take(120))
                }
                line.startsWith("Preparing to unpack") || line.startsWith("Unpacking ") || line.startsWith("Selecting previously unselected") -> {
                    phase = DependencyPhase.INSTALLING
                    DependencyProgress(DependencyPhase.INSTALLING, (setups.toDouble() / total).coerceAtMost(1.0), line.take(120))
                }
                line.startsWith("Setting up ") -> {
                    phase = DependencyPhase.INSTALLING
                    setups++
                    DependencyProgress(DependencyPhase.INSTALLING, (setups.toDouble() / total).coerceAtMost(1.0), line.take(120))
                }
                else -> null
            }
        }

        companion object {
            private val NEWLY = Regex("""(\d+) upgraded, (\d+) newly installed""")
        }
    }
}

/** `mono --version` output, e.g. "Mono JIT compiler version 6.12.0.199 (Debian 6.12.0.199+dfsg-6)". */
data class MonoVersion(val version: String, val architecture: String?) {
    companion object {
        private val VERSION = Regex("""Mono JIT compiler version (\S+)""")
        private val ARCH = Regex("""^\s*Architecture:\s*(\S+)""", RegexOption.MULTILINE)

        fun parse(output: String): MonoVersion? {
            val v = VERSION.find(output)?.groupValues?.get(1) ?: return null
            return MonoVersion(v, ARCH.find(output)?.groupValues?.get(1))
        }
    }
}
