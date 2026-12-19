package com.tml.pockethoster.readiness

import com.tml.pockethoster.compat.CompatStatus
import com.tml.pockethoster.install.InstallLayout
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Properties

/**
 * Device-specific check results in `filesDir/readiness/`, kept apart from the researched
 * compatibility data (assets/compat/compatibility.json), which no device check ever changes:
 *
 *  - `runtime-<distro>@<dotnet version>.properties`: the last .NET run inside a distribution.
 *  - `profile-<id>.properties`: the last readiness report of a server profile, with timestamps.
 */
class ReadinessStore(private val filesDir: File) {
    private val dir: File get() = File(filesDir, "readiness")

    fun saveRuntimeCheck(r: RuntimeCheckRecord) = write(
        runtimeFile(r.distroId, r.dotnetVersion),
        Properties().apply {
            setProperty("distro", r.distroId)
            setProperty("dotnet", r.dotnetVersion)
            setProperty("ok", r.ok.toString())
            setProperty("runtimes", r.runtimes.joinToString("\n"))
            r.hostArchitecture?.let { setProperty("hostArchitecture", it) }
            r.icu?.let { setProperty("icu", it.toString()) }
            r.processArchitecture?.let { setProperty("processArchitecture", it) }
            r.frameworkDescription?.let { setProperty("framework", it) }
            r.gcHeapHardLimit?.let { setProperty("gcHeapHardLimit", it) }
            setProperty("detail", r.detail.take(4000))
            setProperty("checkedAt", r.checkedAtMillis.toString())
        },
    )

    fun loadRuntimeCheck(distroId: String, dotnetVersion: String): RuntimeCheckRecord? = read(runtimeFile(distroId, dotnetVersion))?.let { p ->
        runCatching {
            RuntimeCheckRecord(
                distroId = p.getProperty("distro")!!,
                dotnetVersion = p.getProperty("dotnet")!!,
                ok = p.getProperty("ok").toBoolean(),
                runtimes = p.getProperty("runtimes").orEmpty().lines().filter { it.isNotBlank() },
                hostArchitecture = p.getProperty("hostArchitecture"),
                icu = p.getProperty("icu")?.toBooleanStrictOrNull(),
                processArchitecture = p.getProperty("processArchitecture"),
                frameworkDescription = p.getProperty("framework"),
                gcHeapHardLimit = p.getProperty("gcHeapHardLimit"),
                detail = p.getProperty("detail").orEmpty(),
                checkedAtMillis = p.getProperty("checkedAt")!!.toLong(),
            )
        }.getOrNull()
    }

    fun saveReport(r: ReadinessReport) = write(
        File(dir, "profile-${InstallLayout.safeSegment(r.profileId)}.properties"),
        Properties().apply {
            setProperty("profile", r.profileId)
            setProperty("state", r.state.name)
            setProperty("compatStatus", r.compatStatus.name)
            setProperty("blockers", r.blockers.joinToString("\n"))
            setProperty("checks", r.checks.joinToString("\n") { "${it.id}\t${it.status.name}\t${it.label}\t${it.detail.replace('\n', ' ')}" })
            r.lastVerifiedAtMillis?.let { setProperty("lastVerifiedAt", it.toString()) }
            setProperty("checkedAt", r.checkedAtMillis.toString())
        },
    )

    /** The saved state of a profile's last report, for showing before a new evaluation lands. */
    fun loadReportState(profileId: String): Pair<ReadinessState, Long>? =
        read(File(dir, "profile-${InstallLayout.safeSegment(profileId)}.properties"))?.let { p ->
            runCatching { ReadinessState.valueOf(p.getProperty("state")!!) to p.getProperty("checkedAt")!!.toLong() }.getOrNull()
        }

    fun loadReportCompat(profileId: String): CompatStatus? =
        read(File(dir, "profile-${InstallLayout.safeSegment(profileId)}.properties"))?.getProperty("compatStatus")
            ?.let { runCatching { CompatStatus.valueOf(it) }.getOrNull() }

    private fun runtimeFile(distroId: String, version: String) =
        File(dir, "runtime-${InstallLayout.safeSegment("$distroId@$version")}.properties")

    private fun read(file: File): Properties? {
        if (!file.isFile) return null
        return runCatching { Properties().apply { file.inputStream().use { load(it) } } }.getOrNull()
    }

    private fun write(file: File, p: Properties) {
        val parent = file.parentFile ?: throw IOException("No parent")
        if (!parent.isDirectory && !parent.mkdirs()) throw IOException("Could not create ${parent.name}")
        val temp = File(parent, ".${file.name}.tmp")
        temp.outputStream().use { out ->
            p.store(out, null)
            out.fd.sync()
        }
        Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }
}
